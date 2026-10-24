//! Exact, sanitized protocol for a Root-private saved-configuration checkpoint.
//!
//! This describes storage and comparison only. It cannot restore a hotspot or
//! prove that any native MLO link has been created or removed.

use serde::{Deserialize, Deserializer, Serialize};

/// Fixed checkpoint operation; none changes the framework configuration.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckpointOperation {
    /// Persist the current complete configuration without replacing a checkpoint.
    Create,
    /// Validate existing storage without reading live configuration.
    Status,
    /// Compare the saved bytes with a fresh complete configuration snapshot.
    Check,
    /// Remove only a structurally valid checkpoint owned by this implementation.
    Discard,
}

/// Sanitized outcomes; file contents and Android exception details stay private.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckpointStatus {
    /// A complete configuration checkpoint was saved and verified.
    Created,
    /// A compatible, valid checkpoint exists; live configuration was not read.
    Present,
    /// No checkpoint exists.
    Absent,
    /// A valid checkpoint was compared with current configuration bytes.
    Checked,
    /// An owned checkpoint was removed.
    Discarded,
    /// Creation refused to replace an existing checkpoint.
    AlreadyExists,
    /// Effective UID zero is required before any checkpoint or socket access.
    RootRequired,
    /// A remote executor cannot be combined with local identity or sockets.
    LocalExecutionRequired,
    /// The request did not match the supported protocol.
    InvalidRequest,
    /// The checkpoint belongs to a different build or boot.
    IncompatibleCheckpoint,
    /// The file did not pass complete format validation.
    InvalidCheckpoint,
    /// Ownership, permissions, file type or trusted ancestry was unsafe.
    UnsafeStorage,
    /// Another checkpoint operation owns the lock.
    Busy,
    /// The required framework snapshot facility is unavailable.
    Unavailable,
    /// Storage or bridge transport failed; no raw error is exposed.
    IoError,
    /// The bridge response was malformed, contradictory or from another UID.
    InvalidResponse,
}

impl CheckpointStatus {
    /// Whether the requested checkpoint operation completed successfully.
    #[must_use]
    pub const fn is_success(self) -> bool {
        matches!(
            self,
            Self::Created | Self::Present | Self::Absent | Self::Checked | Self::Discarded
        )
    }
}

// A nullable key must still be present; serde's default Option behavior is looser.
fn required_nullable<'de, D, T>(deserializer: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::deserialize(deserializer)
}

/// Complete bridge response; contains no configuration, identity token or hash.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct CheckpointResponse {
    /// Protocol version, exactly one.
    pub schema_version: u8,
    /// Echoed operation, nullable only for a rejected request.
    #[serde(deserialize_with = "required_nullable")]
    pub operation: Option<CheckpointOperation>,
    /// Independently observed effective UID, never a caller-supplied claim.
    pub executor_uid: u32,
    /// Storage/comparison outcome.
    pub status: CheckpointStatus,
    /// Exact configuration-byte comparison, or null when not performed.
    #[serde(deserialize_with = "required_nullable")]
    pub configuration_match: Option<bool>,
    /// Valid saved Parcel size, or null when no valid snapshot was established.
    #[serde(deserialize_with = "required_nullable")]
    pub parcel_bytes: Option<u32>,
}

impl CheckpointResponse {
    /// Construct a redacted failure or an empty-storage outcome.
    #[must_use]
    pub const fn empty(operation: CheckpointOperation, uid: u32, status: CheckpointStatus) -> Self {
        Self {
            schema_version: 1,
            operation: Some(operation),
            executor_uid: uid,
            status,
            configuration_match: None,
            parcel_bytes: None,
        }
    }

    fn consistent(&self, expected: CheckpointOperation, uid: u32) -> bool {
        if self.schema_version != 1
            || self.executor_uid != uid
            || (uid != 0
                && !matches!(
                    self.status,
                    CheckpointStatus::RootRequired | CheckpointStatus::InvalidRequest
                ))
            || !(self.operation == Some(expected)
                || (self.status == CheckpointStatus::InvalidRequest && self.operation.is_none()))
        {
            return false;
        }
        let has_parcel = self.parcel_bytes.is_some_and(|size| (1..=65_536).contains(&size));
        match self.status {
            CheckpointStatus::Created => {
                expected == CheckpointOperation::Create
                    && self.configuration_match == Some(true)
                    && has_parcel
            }
            CheckpointStatus::Present => {
                expected == CheckpointOperation::Status && self.configuration_match.is_none() && has_parcel
            }
            CheckpointStatus::Checked => {
                expected == CheckpointOperation::Check && self.configuration_match.is_some() && has_parcel
            }
            status => {
                self.configuration_match.is_none()
                    && self.parcel_bytes.is_none()
                    && match status {
                        CheckpointStatus::Absent => expected != CheckpointOperation::Create,
                        CheckpointStatus::Discarded => expected == CheckpointOperation::Discard,
                        CheckpointStatus::AlreadyExists => expected == CheckpointOperation::Create,
                        CheckpointStatus::RootRequired => uid != 0,
                        // These failures are produced locally, never by the bridge.
                        CheckpointStatus::LocalExecutionRequired | CheckpointStatus::InvalidResponse => false,
                        _ => true,
                    }
            }
        }
    }
}

/// Decode a bounded response, requiring exact keys, integer types and consistency.
///
/// # Errors
/// Returns only `InvalidResponse`; raw responses and deserializer errors must not
/// enter logs because a compromised or mismatched bridge may expose secrets.
pub fn decode_checkpoint_response(
    text: &str,
    operation: CheckpointOperation,
    uid: u32,
) -> Result<CheckpointResponse, CheckpointStatus> {
    if text.len() > 4096 {
        return Err(CheckpointStatus::InvalidResponse);
    }
    let response: CheckpointResponse =
        serde_json::from_str(text).map_err(|_| CheckpointStatus::InvalidResponse)?;
    if response.consistent(operation, uid) {
        Ok(response)
    } else {
        Err(CheckpointStatus::InvalidResponse)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const VALID: &str = r#"{"schema_version":1,"operation":"create","executor_uid":0,"status":"created","configuration_match":true,"parcel_bytes":1024}"#;

    #[test]
    fn valid_responses_roundtrip_and_enforce_operation_specific_evidence() {
        for (operation, status, matches, size) in [
            (
                CheckpointOperation::Create,
                CheckpointStatus::Created,
                Some(true),
                Some(1024),
            ),
            (
                CheckpointOperation::Status,
                CheckpointStatus::Present,
                None,
                Some(65_536),
            ),
            (
                CheckpointOperation::Check,
                CheckpointStatus::Checked,
                Some(true),
                Some(1),
            ),
            (
                CheckpointOperation::Check,
                CheckpointStatus::Checked,
                Some(false),
                Some(4096),
            ),
            (
                CheckpointOperation::Discard,
                CheckpointStatus::Discarded,
                None,
                None,
            ),
            (CheckpointOperation::Status, CheckpointStatus::Absent, None, None),
            (CheckpointOperation::Check, CheckpointStatus::Absent, None, None),
            (CheckpointOperation::Discard, CheckpointStatus::Absent, None, None),
        ] {
            let response = CheckpointResponse {
                configuration_match: matches,
                parcel_bytes: size,
                ..CheckpointResponse::empty(operation, 0, status)
            };
            let wire = serde_json::to_string(&response).expect("serialize");
            assert_eq!(decode_checkpoint_response(&wire, operation, 0), Ok(response));
            assert!(status.is_success());
        }
    }

    #[test]
    fn malformed_unknown_missing_duplicate_overflow_and_inconsistent_fields_are_rejected() {
        let invalid = [
            VALID.replace("\"schema_version\":1", "\"schema_version\":2"),
            VALID.replace("\"schema_version\":1", "\"schema_version\":1.0"),
            VALID.replace("\"schema_version\":1", "\"schema_version\":256"),
            VALID.replace("\"executor_uid\":0", "\"executor_uid\":4294967296"),
            VALID.replace("\"executor_uid\":0", "\"executor_uid\":2000"),
            VALID.replace("\"executor_uid\":0", "\"executor_uid\":-1"),
            VALID.replace("\"executor_uid\":0", "\"executor_uid\":null"),
            VALID.replace("\"operation\":\"create\"", "\"operation\":\"check\""),
            VALID.replace("\"operation\":\"create\"", "\"operation\":null"),
            VALID.replace("\"operation\":\"create\",", ""),
            VALID.replace("\"configuration_match\":true,", ""),
            VALID.replace("\"parcel_bytes\":1024", "\"parcel_bytes\":null"),
            VALID.replace("\"parcel_bytes\":1024", "\"parcel_bytes\":0"),
            VALID.replace("\"parcel_bytes\":1024", "\"parcel_bytes\":65537"),
            VALID.replace("\"parcel_bytes\":1024", "\"parcel_bytes\":\"1024\""),
            VALID.replace("\"configuration_match\":true", "\"configuration_match\":false"),
            VALID.replace("\"configuration_match\":true", "\"configuration_match\":1"),
            VALID.replace("\"status\":\"created\"", "\"status\":\"future_status\""),
            VALID.replace('{', "{\"secret\":\"do-not-echo\","),
            VALID.replace('{', "{\"schema_version\":1,"),
            format!("{VALID} trailing-secret"),
            format!("{VALID}{VALID}"),
            " ".repeat(4097),
        ];
        for wire in invalid {
            assert_eq!(
                decode_checkpoint_response(&wire, CheckpointOperation::Create, 0),
                Err(CheckpointStatus::InvalidResponse)
            );
        }
    }

    #[test]
    fn failures_never_carry_snapshot_data_and_rust_only_statuses_cannot_be_forged() {
        for status in [
            CheckpointStatus::AlreadyExists,
            CheckpointStatus::InvalidRequest,
            CheckpointStatus::IncompatibleCheckpoint,
            CheckpointStatus::InvalidCheckpoint,
            CheckpointStatus::UnsafeStorage,
            CheckpointStatus::Busy,
            CheckpointStatus::Unavailable,
            CheckpointStatus::IoError,
        ] {
            let mut response = CheckpointResponse::empty(CheckpointOperation::Create, 0, status);
            assert!(response.consistent(CheckpointOperation::Create, 0));
            assert!(!status.is_success());
            response.parcel_bytes = Some(1);
            assert!(!response.consistent(CheckpointOperation::Create, 0));
        }
        for status in [
            CheckpointStatus::RootRequired,
            CheckpointStatus::LocalExecutionRequired,
            CheckpointStatus::InvalidResponse,
            CheckpointStatus::Absent,
            CheckpointStatus::Discarded,
        ] {
            let response = CheckpointResponse::empty(CheckpointOperation::Create, 0, status);
            assert!(!response.consistent(CheckpointOperation::Create, 0));
        }
        let mut invalid =
            CheckpointResponse::empty(CheckpointOperation::Create, 0, CheckpointStatus::InvalidRequest);
        invalid.operation = None;
        assert!(invalid.consistent(CheckpointOperation::Create, 0));
    }
}
