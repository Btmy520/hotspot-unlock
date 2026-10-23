//! Strict saved-policy protocol, independent from an active manager observation.

use serde::{Deserialize, Deserializer, Serialize};

/// Operation explicitly requested by the user.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleOperation {
    /// Read the saved policy only.
    Status,
    /// Change just the auto-shutdown flag.
    Set,
}

/// How far a potentially mutating request reached.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleWriteState {
    /// Status commands never request a write.
    NotRequested,
    /// Validation or setup failed before the setter was invoked.
    NotAttempted,
    /// The system setter returned Boolean.TRUE.
    Accepted,
    /// The system setter returned Boolean.FALSE.
    Rejected,
    /// Invocation or transport failed, so whether a write happened is unknown.
    Unconfirmed,
}

/// Independent saved-configuration read result.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleReadbackState {
    /// A status request read the saved configuration.
    Observed,
    /// The independently read flag matches the accepted set request.
    Matched,
    /// The independently read flag differs from the accepted set request.
    Mismatch,
    /// An attempted configuration read failed.
    Unavailable,
    /// No post-write read was attempted or could be confirmed.
    NotRead,
}

/// Sanitized protocol errors, never raw Android exception/configuration text.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleError {
    /// No protocol error; a rejected setter or mismatch still is not success.
    None,
    /// The input request did not match the supported protocol.
    InvalidRequest,
    /// A required framework method is unavailable.
    Unsupported,
    /// The verified caller lacks the required privilege.
    PermissionDenied,
    /// A required system service could not be obtained.
    ServiceUnavailable,
    /// A remote call or transport did not complete reliably.
    RemoteError,
    /// The response was malformed, contradictory or from the wrong identity.
    InvalidResponse,
}

// Unlike a plain Option field, this requires the key while allowing explicit null.
fn required_nullable<'de, D, T>(deserializer: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::deserialize(deserializer)
}

/// Exact Binder response. Unknown, duplicate and missing fields are rejected.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct IdleTimeoutResponse {
    /// Protocol version, exactly 1.
    pub schema_version: u8,
    /// Echoed request operation.
    pub operation: IdleOperation,
    /// Independently checked executor UID, or null before identity verification.
    #[serde(deserialize_with = "required_nullable")]
    pub executor_uid: Option<u32>,
    /// Explicit requested flag for set, or null for status.
    #[serde(deserialize_with = "required_nullable")]
    pub requested_enabled: Option<bool>,
    /// Write acceptance evidence, independent of readback.
    pub write_state: IdleWriteState,
    /// Saved configuration observation evidence.
    pub readback_state: IdleReadbackState,
    /// Saved flag from a successful independent read, never a request echo.
    #[serde(deserialize_with = "required_nullable")]
    pub saved_enabled: Option<bool>,
    /// Configured timeout; -1 means system default and is never replaced by a guess.
    #[serde(deserialize_with = "required_nullable")]
    pub saved_timeout_ms: Option<i64>,
    /// Sanitized error category.
    pub error: IdleError,
}

impl IdleTimeoutResponse {
    /// Create an unsuccessful response before any bridge call is made.
    #[must_use]
    pub fn not_attempted(requested: Option<bool>, error: IdleError) -> Self {
        Self {
            schema_version: 1,
            operation: if requested.is_some() {
                IdleOperation::Set
            } else {
                IdleOperation::Status
            },
            executor_uid: None,
            requested_enabled: requested,
            write_state: if requested.is_some() {
                IdleWriteState::NotAttempted
            } else {
                IdleWriteState::NotRequested
            },
            readback_state: if requested.is_some() {
                IdleReadbackState::NotRead
            } else {
                IdleReadbackState::Unavailable
            },
            saved_enabled: None,
            saved_timeout_ms: None,
            error,
        }
    }

    /// Saved read/readback success; active adoption is deliberately not implied.
    #[must_use]
    pub fn is_success(&self) -> bool {
        self.error == IdleError::None
            && matches!(
                (self.operation, self.write_state, self.readback_state),
                (
                    IdleOperation::Status,
                    IdleWriteState::NotRequested,
                    IdleReadbackState::Observed
                ) | (
                    IdleOperation::Set,
                    IdleWriteState::Accepted,
                    IdleReadbackState::Matched
                )
            )
    }

    /// Validate request echo, identity, nullable pairs and all state combinations.
    pub(crate) fn valid_for(&self, requested: Option<bool>, uid: u32) -> bool {
        if self.schema_version != 1
            || self.executor_uid != Some(uid)
            || !matches!(uid, 0 | 2000)
            || self.requested_enabled != requested
            || (self.operation == IdleOperation::Set) != requested.is_some()
            || self.saved_enabled.is_some() != self.saved_timeout_ms.is_some()
            || self.saved_timeout_ms.is_some_and(|timeout| timeout < -1)
        {
            return false;
        }
        if self.error == IdleError::InvalidRequest
            && (self.readback_state != IdleReadbackState::NotRead
                || !matches!(
                    self.write_state,
                    IdleWriteState::NotAttempted | IdleWriteState::NotRequested
                ))
        {
            return false;
        }
        let has_saved = self.saved_enabled.is_some();
        let has_error = self.error != IdleError::None;
        match (self.operation, self.write_state, self.readback_state) {
            (IdleOperation::Status, IdleWriteState::NotRequested, IdleReadbackState::Observed) => {
                has_saved && !has_error
            }
            (IdleOperation::Status, IdleWriteState::NotRequested, IdleReadbackState::Unavailable)
            | (
                IdleOperation::Set,
                IdleWriteState::NotAttempted,
                IdleReadbackState::Unavailable | IdleReadbackState::NotRead,
            )
            | (IdleOperation::Set, IdleWriteState::Unconfirmed, IdleReadbackState::NotRead)
            | (IdleOperation::Set, IdleWriteState::Accepted, IdleReadbackState::Unavailable) => {
                !has_saved && has_error
            }
            (IdleOperation::Status, IdleWriteState::NotRequested, IdleReadbackState::NotRead) => {
                !has_saved && self.error == IdleError::InvalidRequest
            }
            (IdleOperation::Set, IdleWriteState::Rejected, IdleReadbackState::NotRead) => {
                !has_saved && !has_error
            }
            (IdleOperation::Set, IdleWriteState::Accepted, IdleReadbackState::Matched) => {
                has_saved && !has_error && self.saved_enabled == requested
            }
            (IdleOperation::Set, IdleWriteState::Accepted, IdleReadbackState::Mismatch) => {
                has_saved && !has_error && self.saved_enabled != requested
            }
            _ => false,
        }
    }
}

/// Whether an active tethered manager supplied usable policy evidence.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleRuntimeState {
    /// One unambiguous active tethered manager supplied its current flag.
    Observed,
    /// Recognized complete manager boundaries contained no active tethered manager.
    NoActive,
    /// The snapshot was unsupported, incomplete, ambiguous or unavailable.
    Unknown,
}

/// Source of the independently observed active policy.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleRuntimeSource {
    /// No active policy was observed.
    None,
    /// A live manager before the graveyard, never a saved tracker or historical entry.
    ActiveSoftapManager,
}

/// Active policy evidence; no absence is converted into enabled=false.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct IdleTimeoutRuntime {
    /// Observation completeness and presence.
    pub state: IdleRuntimeState,
    /// Current manager's flag, or null without active evidence.
    pub enabled: Option<bool>,
    /// Effective timeout reported by the active manager, if available.
    pub timeout_ms: Option<i64>,
    /// Explicit active-policy evidence source.
    pub source: IdleRuntimeSource,
}

impl Default for IdleTimeoutRuntime {
    fn default() -> Self {
        Self {
            state: IdleRuntimeState::Unknown,
            enabled: None,
            timeout_ms: None,
            source: IdleRuntimeSource::None,
        }
    }
}

/// User-facing report: saved configuration and active runtime remain separate.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct IdleTimeoutReport {
    /// Validated response or a sanitized core-side failure.
    #[serde(flatten)]
    pub response: IdleTimeoutResponse,
    /// Independently read active manager policy.
    pub runtime: IdleTimeoutRuntime,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn actual_bridge_responses_decode_and_valid_requests_pass_cross_language_contract() {
        let mut count = 0;
        let mut validated = 0;
        for line in include_str!("../../tests/fixtures/idle-timeout-bridge-responses.jsonl").lines() {
            let response: IdleTimeoutResponse = serde_json::from_str(line).expect("actual bridge response");
            count += 1;
            if let Some(uid @ (0 | 2000)) = response.executor_uid {
                if response.operation == IdleOperation::Status || response.requested_enabled.is_some() {
                    assert!(response.valid_for(response.requested_enabled, uid), "{line}");
                    validated += 1;
                }
            }
        }
        assert_eq!(count, 55);
        assert!(validated >= 40);
    }

    #[test]
    fn all_nullable_keys_are_required_and_error_states_cannot_claim_success() {
        let source = r#"{"schema_version":1,"operation":"status","executor_uid":0,"requested_enabled":null,"write_state":"not_requested","readback_state":"observed","saved_enabled":false,"saved_timeout_ms":-1,"error":"none"}"#;
        for key in [
            "executor_uid",
            "requested_enabled",
            "saved_enabled",
            "saved_timeout_ms",
        ] {
            let mut object: serde_json::Value = serde_json::from_str(source).expect("source");
            object.as_object_mut().expect("object").remove(key);
            assert!(
                serde_json::from_value::<IdleTimeoutResponse>(object).is_err(),
                "{key}"
            );
        }
        let response: IdleTimeoutResponse = serde_json::from_str(source).expect("source");
        assert!(response.valid_for(None, 0));
        assert!(!response.valid_for(Some(false), 0));
        assert!(!response.valid_for(None, 2000));
    }
}
