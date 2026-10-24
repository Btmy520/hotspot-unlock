//! Strict public protocol for a guarded saved idle-flag transaction.
//!
//! Correlation IDs never authorize a write. Exact complete configuration
//! comparisons and durable ownership checks remain in the Root Binder bridge.

use serde::{Deserialize, Deserializer, Serialize};
use std::str::FromStr;

/// Canonical lowercase UUID used only to correlate an explicitly selected journal.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(try_from = "String", into = "String")]
pub struct TransactionId(String);

impl FromStr for TransactionId {
    type Err = &'static str;

    fn from_str(value: &str) -> Result<Self, Self::Err> {
        let valid = value.len() == 36
            && value.bytes().enumerate().all(|(index, byte)| {
                if matches!(index, 8 | 13 | 18 | 23) {
                    byte == b'-'
                } else {
                    byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte)
                }
            });
        if valid {
            Ok(Self(value.to_owned()))
        } else {
            Err("expected lowercase UUID (8-4-4-4-12)")
        }
    }
}

impl TryFrom<String> for TransactionId {
    type Error = &'static str;

    fn try_from(value: String) -> Result<Self, Self::Error> {
        value.parse()
    }
}

impl From<TransactionId> for String {
    fn from(value: TransactionId) -> Self {
        value.0
    }
}

/// Fixed saved-configuration transaction operation.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionOperation {
    /// Save original and verified candidate without changing configuration.
    Prepare,
    /// Observe a compatible journal and its current exact byte relation.
    Status,
    /// Attempt the candidate once from an owned prepared original.
    Apply,
    /// Guardedly restore the original from a confirmed applied candidate.
    Restore,
    /// Delete compatible recovery material only while current matches original.
    Discard,
}

impl FromStr for TransactionOperation {
    type Err = &'static str;

    fn from_str(value: &str) -> Result<Self, Self::Err> {
        match value {
            "prepare" => Ok(Self::Prepare),
            "status" => Ok(Self::Status),
            "apply" => Ok(Self::Apply),
            "restore" => Ok(Self::Restore),
            "discard" => Ok(Self::Discard),
            _ => Err("expected prepare/status/apply/restore/discard"),
        }
    }
}

/// The only permitted candidate change; duration and radio settings are preserved.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AutoShutdown {
    /// Preserve all original bytes to exercise the transaction without a setter.
    Keep,
    /// Change only the saved idle auto-shutdown flag to true.
    Enabled,
    /// Change only the saved idle auto-shutdown flag to false.
    Disabled,
}

impl FromStr for AutoShutdown {
    type Err = &'static str;

    fn from_str(value: &str) -> Result<Self, Self::Err> {
        match value {
            "keep" => Ok(Self::Keep),
            "enabled" => Ok(Self::Enabled),
            "disabled" => Ok(Self::Disabled),
            _ => Err("expected keep/enabled/disabled"),
        }
    }
}

/// Typed request, validated after identity gates and before any bridge I/O.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TransactionRequest {
    /// Fixed operation.
    pub operation: TransactionOperation,
    /// Required for prepare, absent for every other operation.
    pub auto_shutdown: Option<AutoShutdown>,
    /// Required for apply/restore/discard, absent for prepare/status.
    pub transaction_id: Option<TransactionId>,
}

impl TransactionRequest {
    /// Whether arguments have the exact supported per-operation shape.
    #[must_use]
    pub fn is_valid(&self) -> bool {
        match self.operation {
            TransactionOperation::Prepare => self.auto_shutdown.is_some() && self.transaction_id.is_none(),
            TransactionOperation::Status => self.auto_shutdown.is_none() && self.transaction_id.is_none(),
            _ => self.auto_shutdown.is_none() && self.transaction_id.is_some(),
        }
    }
}

/// Durable journal phase; intent alone never establishes ownership of a change.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionPhase {
    /// Original and candidate are saved; no write has been attempted.
    Prepared,
    /// Apply intent was durable before the setter could run.
    ApplyIntent,
    /// Candidate was observed after a successful setter and committed durably.
    Applied,
    /// Restore intent was durable before the setter could run.
    RestoreIntent,
    /// Exact original bytes were confirmed and restoration committed durably.
    Restored,
    /// Original and candidate are identical; no setter was needed.
    Unchanged,
}

/// Current complete configuration bytes relative to the journal, never a hash.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ConfigurationRelation {
    /// Exactly the original and distinct from candidate.
    Original,
    /// Exactly the candidate and distinct from original.
    Candidate,
    /// Original and candidate are identical and both match current.
    Both,
    /// Neither complete snapshot matches current.
    Other,
    /// No accepted current configuration read was available.
    Unknown,
}

/// Sanitized transaction outcomes; no sensitive raw errors are returned.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionStatus {
    /// A validated original and candidate were saved without applying them.
    Prepared,
    /// Compatible journal and current relation were independently observed.
    Observed,
    /// Candidate setter/readback and durable ownership commit succeeded.
    Applied,
    /// Original setter/readback and durable restoration commit succeeded.
    Restored,
    /// Current already matched original; no setter was needed.
    AlreadyOriginal,
    /// Equal original/candidate completed without a setter.
    NoChange,
    /// Journal was removed while current matched original.
    Discarded,
    /// No journal exists.
    Absent,
    /// Preparation refused to overwrite existing recovery material.
    AlreadyExists,
    /// Current bytes no longer satisfy the requested operation's ownership check.
    Conflict,
    /// Outcome or ownership remains ambiguous; no automatic retry is permitted.
    Unconfirmed,
    /// The durable phase does not permit this operation.
    InvalidPhase,
    /// Actual effective UID zero is required.
    RootRequired,
    /// Local identity and state cannot be combined with a remote executor.
    LocalExecutionRequired,
    /// The input shape or requested values were invalid.
    InvalidRequest,
    /// A journal belongs to a different boot or build.
    IncompatibleTransaction,
    /// Journal structure or invariants were invalid.
    InvalidJournal,
    /// File ancestry, identity, ownership or permissions were unsafe.
    UnsafeStorage,
    /// Another operation owns the private storage lock.
    Busy,
    /// Required framework functionality or an accepted snapshot is unavailable.
    Unavailable,
    /// Storage or transport failed, possibly after a setter attempt.
    IoError,
    /// Bridge output failed strict validation and cannot be trusted.
    InvalidResponse,
    /// The requested UUID did not select the current journal; no ID is adopted.
    IdMismatch,
    /// Setter returned false and a fresh read confirmed unchanged configuration.
    WriteRejected,
}

impl TransactionStatus {
    /// Whether the requested operation reached a verified successful outcome.
    #[must_use]
    pub const fn is_success(self) -> bool {
        matches!(
            self,
            Self::Prepared
                | Self::Observed
                | Self::Applied
                | Self::Restored
                | Self::AlreadyOriginal
                | Self::NoChange
                | Self::Discarded
                | Self::Absent
        )
    }
}

fn required_nullable<'de, D, T>(deserializer: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::deserialize(deserializer)
}

/// Exact twelve-field public response shared by Binder, Rust and the App.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TransactionReport {
    /// Protocol version, exactly one.
    pub schema_version: u8,
    /// Echoed operation, nullable only for malformed bridge requests.
    #[serde(deserialize_with = "required_nullable")]
    pub operation: Option<TransactionOperation>,
    /// Independently observed effective UID.
    pub executor_uid: u32,
    /// Sanitized verified outcome or failure.
    pub status: TransactionStatus,
    /// Public correlation UUID, absent when no trusted journal metadata exists.
    #[serde(deserialize_with = "required_nullable")]
    pub transaction_id: Option<TransactionId>,
    /// Durable phase, not inferred from current configuration alone.
    #[serde(deserialize_with = "required_nullable")]
    pub phase: Option<TransactionPhase>,
    /// Fresh complete configuration relation, or unknown.
    pub configuration_relation: ConfigurationRelation,
    /// Whether this invocation reached the setter; never durable ownership proof.
    /// Null means an apply/restore was dispatched without a trusted bridge reply.
    #[serde(deserialize_with = "required_nullable")]
    pub write_attempted: Option<bool>,
    /// Original idle flag, nullable with the rest of the metadata.
    #[serde(deserialize_with = "required_nullable")]
    pub idle_before: Option<bool>,
    /// Verified candidate idle flag, nullable with the rest of the metadata.
    #[serde(deserialize_with = "required_nullable")]
    pub idle_candidate: Option<bool>,
    /// True only for this guarded saved-idle transaction restoration facility.
    pub restore_supported: bool,
    /// Always false: this protocol cannot activate AP MLO or alter AP lifecycle.
    pub activation_supported: bool,
}

impl TransactionReport {
    /// Construct an empty, redacted failure without asserting journal state.
    #[must_use]
    pub const fn empty(operation: TransactionOperation, uid: u32, status: TransactionStatus) -> Self {
        Self {
            schema_version: 1,
            operation: Some(operation),
            executor_uid: uid,
            status,
            transaction_id: None,
            phase: None,
            configuration_relation: ConfigurationRelation::Unknown,
            write_attempted: Some(false),
            idle_before: None,
            idle_candidate: None,
            restore_supported: true,
            activation_supported: false,
        }
    }

    fn metadata_valid(&self, request: &TransactionRequest) -> bool {
        let present = [
            self.transaction_id.is_some(),
            self.phase.is_some(),
            self.idle_before.is_some(),
            self.idle_candidate.is_some(),
        ];
        if present.iter().all(|value| !value) {
            return self.configuration_relation == ConfigurationRelation::Unknown;
        }
        if !present.iter().all(|value| *value)
            || request
                .transaction_id
                .as_ref()
                .is_some_and(|expected| self.transaction_id.as_ref() != Some(expected))
        {
            return false;
        }
        let equal = self.idle_before == self.idle_candidate;
        if self.configuration_relation == ConfigurationRelation::Both && !equal
            || equal
                && matches!(
                    self.configuration_relation,
                    ConfigurationRelation::Original | ConfigurationRelation::Candidate
                )
        {
            return false;
        }
        match self.phase {
            Some(TransactionPhase::Unchanged) => equal,
            Some(
                TransactionPhase::ApplyIntent
                | TransactionPhase::Applied
                | TransactionPhase::RestoreIntent
                | TransactionPhase::Restored,
            ) => !equal,
            _ => true,
        }
    }

    fn consistent(&self, request: &TransactionRequest, uid: u32) -> bool {
        if self.schema_version != 1
            || self.executor_uid != uid
            || !self.restore_supported
            || self.activation_supported
            || !self.metadata_valid(request)
            || !(self.operation == Some(request.operation)
                || self.operation.is_none() && self.status == TransactionStatus::InvalidRequest)
            || (uid != 0
                && !matches!(
                    self.status,
                    TransactionStatus::RootRequired | TransactionStatus::InvalidRequest
                ))
            || self.write_attempted.is_none()
            || (self.write_attempted == Some(true)
                && !matches!(
                    request.operation,
                    TransactionOperation::Apply | TransactionOperation::Restore
                ))
        {
            return false;
        }
        self.outcome_valid(request, uid)
    }

    fn outcome_valid(&self, request: &TransactionRequest, uid: u32) -> bool {
        use ConfigurationRelation as R;
        use TransactionOperation as O;
        use TransactionPhase as P;
        use TransactionStatus as S;
        let op = request.operation;
        let full = self.transaction_id.is_some();
        let phase = self.phase;
        let relation = self.configuration_relation;
        let no_write = self.write_attempted == Some(false);
        match self.status {
            S::Prepared => {
                op == O::Prepare
                    && full
                    && phase == Some(P::Prepared)
                    && no_write
                    && matches!(relation, R::Original | R::Both)
                    && match request.auto_shutdown {
                        Some(AutoShutdown::Keep) => self.idle_before == self.idle_candidate,
                        Some(AutoShutdown::Enabled) => self.idle_candidate == Some(true),
                        Some(AutoShutdown::Disabled) => self.idle_candidate == Some(false),
                        None => false,
                    }
            }
            S::Observed => op == O::Status && full && relation != R::Unknown && no_write,
            S::Applied => {
                op == O::Apply && full && phase == Some(P::Applied) && relation == R::Candidate && !no_write
            }
            S::Restored => {
                op == O::Restore && full && phase == Some(P::Restored) && relation == R::Original && !no_write
            }
            S::AlreadyOriginal => {
                op == O::Restore && full && phase == Some(P::Restored) && relation == R::Original && no_write
            }
            S::NoChange => {
                matches!(op, O::Apply | O::Restore)
                    && full
                    && phase == Some(P::Unchanged)
                    && relation == R::Both
                    && no_write
            }
            S::Discarded => op == O::Discard && full && matches!(relation, R::Original | R::Both) && no_write,
            S::Absent => op == O::Status && !full && no_write,
            S::AlreadyExists => op == O::Prepare && no_write,
            S::Conflict => {
                (matches!(op, O::Apply | O::Restore | O::Discard)
                    && (no_write || !full && matches!(op, O::Apply | O::Restore)))
                    || op == O::Prepare && no_write && !full
            }
            S::Unconfirmed => match op {
                O::Apply => !full || phase == Some(P::ApplyIntent),
                O::Restore => {
                    !full
                        || matches!(phase, Some(P::ApplyIntent | P::RestoreIntent))
                        || phase == Some(P::Restored) && no_write && relation == R::Candidate
                }
                _ => false,
            },
            S::InvalidPhase => {
                matches!(op, O::Apply | O::Restore)
                    && no_write
                    && (!full
                        || if op == O::Apply {
                            phase != Some(P::Prepared)
                        } else {
                            phase == Some(P::Prepared)
                        })
            }
            S::RootRequired => uid != 0 && !full && no_write,
            S::InvalidRequest => !full && no_write,
            S::IdMismatch => matches!(op, O::Apply | O::Restore | O::Discard) && !full && no_write,
            S::WriteRejected => {
                full && self.write_attempted == Some(true)
                    && match op {
                        O::Apply => phase == Some(P::ApplyIntent) && relation == R::Original,
                        O::Restore => phase == Some(P::RestoreIntent) && relation == R::Candidate,
                        _ => false,
                    }
            }
            // Local transport/gate statuses cannot be asserted by the bridge.
            S::LocalExecutionRequired | S::InvalidResponse => false,
            S::IncompatibleTransaction | S::Busy => no_write,
            S::InvalidJournal | S::UnsafeStorage | S::Unavailable | S::IoError => true,
        }
    }
}

/// Decode one bounded report and bind every assertion to the actual request/UID.
///
/// # Errors
/// Returns only `InvalidResponse`; raw errors/configuration text are never exposed.
pub fn decode_transaction_report(
    text: &str,
    request: &TransactionRequest,
    uid: u32,
) -> Result<TransactionReport, TransactionStatus> {
    if text.len() > 4096 || !request.is_valid() {
        return Err(TransactionStatus::InvalidResponse);
    }
    let report: TransactionReport =
        serde_json::from_str(text).map_err(|_| TransactionStatus::InvalidResponse)?;
    if report.consistent(request, uid) {
        Ok(report)
    } else {
        Err(TransactionStatus::InvalidResponse)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "12345678-1234-5678-9abc-123456789abc";
    const APPLIED: &str = r#"{"schema_version":1,"operation":"apply","executor_uid":0,"status":"applied","transaction_id":"12345678-1234-5678-9abc-123456789abc","phase":"applied","configuration_relation":"candidate","write_attempted":true,"idle_before":true,"idle_candidate":false,"restore_supported":true,"activation_supported":false}"#;

    fn request(operation: TransactionOperation) -> TransactionRequest {
        TransactionRequest {
            operation,
            auto_shutdown: (operation == TransactionOperation::Prepare).then_some(AutoShutdown::Disabled),
            transaction_id: matches!(
                operation,
                TransactionOperation::Apply | TransactionOperation::Restore | TransactionOperation::Discard
            )
            .then(|| ID.parse().expect("canonical ID")),
        }
    }

    #[test]
    fn uuid_is_exact_lowercase_canonical_but_does_not_assume_a_generation_version() {
        for valid in [
            ID,
            "00000000-0000-0000-0000-000000000000",
            "ffffffff-ffff-ffff-ffff-ffffffffffff",
        ] {
            let id: TransactionId = valid.parse().expect("valid UUID");
            assert_eq!(
                serde_json::to_string(&id).expect("serialize"),
                format!("\"{valid}\"")
            );
        }
        for invalid in [
            "",
            "12345678-1234-5678-9ABC-123456789ABC",
            "12345678123456789abc123456789abc",
            "12345678_1234-5678-9abc-123456789abc",
            "12345678-1234-5678-9abc-123456789abg",
            "12345678-1234-5678-9abc-123456789abc\n",
            "$(id)",
            "汉2345678-1234-5678-9abc-123456789abc",
        ] {
            assert!(invalid.parse::<TransactionId>().is_err());
            assert!(serde_json::from_value::<TransactionId>(serde_json::json!(invalid)).is_err());
        }
    }

    #[test]
    fn operation_shapes_cannot_smuggle_an_id_or_candidate_into_another_operation() {
        for operation in [
            TransactionOperation::Prepare,
            TransactionOperation::Status,
            TransactionOperation::Apply,
            TransactionOperation::Restore,
            TransactionOperation::Discard,
        ] {
            let valid = request(operation);
            assert!(valid.is_valid());
            let mut changed = valid.clone();
            changed.auto_shutdown = if changed.auto_shutdown.is_some() {
                None
            } else {
                Some(AutoShutdown::Keep)
            };
            assert!(!changed.is_valid());
            let mut changed = valid;
            changed.transaction_id = if changed.transaction_id.is_some() {
                None
            } else {
                Some(ID.parse().expect("ID"))
            };
            assert!(!changed.is_valid());
        }
    }

    #[test]
    fn shared_reports_cover_live_relations_intents_and_transport_uncertainty() {
        let mut count = 0;
        for line in include_str!("../../tests/fixtures/config-transaction-reports.jsonl").lines() {
            let report: TransactionReport = serde_json::from_str(line).expect("strict shared report");
            let mut selected = request(report.operation.unwrap_or(TransactionOperation::Prepare));
            if selected.operation == TransactionOperation::Prepare
                && report.idle_before == report.idle_candidate
            {
                selected.auto_shutdown = Some(AutoShutdown::Keep);
            }
            let local_failure = matches!(
                report.status,
                TransactionStatus::LocalExecutionRequired | TransactionStatus::InvalidResponse
            ) || report.write_attempted.is_none();
            let decoded = decode_transaction_report(line, &selected, report.executor_uid);
            if local_failure {
                assert_eq!(decoded, Err(TransactionStatus::InvalidResponse));
            } else {
                assert_eq!(decoded, Ok(report.clone()), "{line}");
            }
            assert_eq!(
                serde_json::to_value(&report).expect("serialize"),
                serde_json::from_str::<serde_json::Value>(line).expect("JSON")
            );
            count += 1;
        }
        assert_eq!(count, 46);
    }

    #[test]
    fn actual_java_engine_responses_pass_rust_protocol_validation() {
        for line in include_str!("../../tests/fixtures/config-transaction-bridge-responses.jsonl").lines() {
            let report: TransactionReport = serde_json::from_str(line).expect("Java response");
            let mut selected = request(report.operation.unwrap_or(TransactionOperation::Prepare));
            if selected.operation == TransactionOperation::Prepare {
                selected.auto_shutdown = Some(match (report.idle_before, report.idle_candidate) {
                    (Some(before), Some(candidate)) if before != candidate => {
                        if candidate {
                            AutoShutdown::Enabled
                        } else {
                            AutoShutdown::Disabled
                        }
                    }
                    _ => AutoShutdown::Keep,
                });
            }
            assert_eq!(
                decode_transaction_report(line, &selected, report.executor_uid),
                Ok(report),
                "{line}"
            );
        }
    }

    #[test]
    fn strict_shape_types_bounds_and_request_correlation_reject_malicious_responses() {
        let selected = request(TransactionOperation::Apply);
        assert!(decode_transaction_report(APPLIED, &selected, 0).is_ok());
        for wire in [
            APPLIED.replace("\"schema_version\":1", "\"schema_version\":2"),
            APPLIED.replace("\"schema_version\":1", "\"schema_version\":256"),
            APPLIED.replace("\"schema_version\":1", "\"schema_version\":1.0"),
            APPLIED.replace("\"executor_uid\":0", "\"executor_uid\":2000"),
            APPLIED.replace("\"executor_uid\":0", "\"executor_uid\":4294967296"),
            APPLIED.replace("\"executor_uid\":0", "\"executor_uid\":-1"),
            APPLIED.replace("\"operation\":\"apply\"", "\"operation\":\"restore\""),
            APPLIED.replace("\"operation\":\"apply\"", "\"operation\":null"),
            APPLIED.replace(ID, "12345678-1234-5678-9abc-123456789abd"),
            APPLIED.replace("\"phase\":\"applied\"", "\"phase\":\"apply_intent\""),
            APPLIED.replace("\"write_attempted\":true", "\"write_attempted\":false"),
            APPLIED.replace("\"write_attempted\":true", "\"write_attempted\":null"),
            APPLIED.replace("\"write_attempted\":true,", ""),
            APPLIED.replace("\"idle_before\":true", "\"idle_before\":1"),
            APPLIED.replace("\"idle_before\":true", "\"idle_before\":null"),
            APPLIED.replace("\"idle_candidate\":false", "\"idle_candidate\":true"),
            APPLIED.replace("\"restore_supported\":true", "\"restore_supported\":false"),
            APPLIED.replace("\"activation_supported\":false", "\"activation_supported\":true"),
            APPLIED.replace('{', "{\"secret\":\"never-echo\","),
            APPLIED.replace('{', "{\"phase\":null,"),
            format!("{APPLIED} trailing-secret"),
            format!("{APPLIED}{APPLIED}"),
            " ".repeat(4097),
        ] {
            assert_eq!(
                decode_transaction_report(&wire, &selected, 0),
                Err(TransactionStatus::InvalidResponse)
            );
        }
        assert_eq!(
            decode_transaction_report(APPLIED, &request(TransactionOperation::Restore), 0),
            Err(TransactionStatus::InvalidResponse)
        );
    }

    #[test]
    fn metadata_phase_and_byte_relation_cannot_contradict_candidate_equality() {
        let selected = request(TransactionOperation::Status);
        for phase in [
            TransactionPhase::Prepared,
            TransactionPhase::ApplyIntent,
            TransactionPhase::Applied,
            TransactionPhase::RestoreIntent,
            TransactionPhase::Restored,
            TransactionPhase::Unchanged,
        ] {
            for equal in [false, true] {
                for relation in [
                    ConfigurationRelation::Original,
                    ConfigurationRelation::Candidate,
                    ConfigurationRelation::Both,
                    ConfigurationRelation::Other,
                    ConfigurationRelation::Unknown,
                ] {
                    let report = TransactionReport {
                        transaction_id: Some(ID.parse().expect("ID")),
                        phase: Some(phase),
                        configuration_relation: relation,
                        idle_before: Some(true),
                        idle_candidate: Some(equal),
                        ..TransactionReport::empty(
                            TransactionOperation::Status,
                            0,
                            TransactionStatus::Unavailable,
                        )
                    };
                    let phase_valid = match phase {
                        TransactionPhase::Prepared => true,
                        TransactionPhase::Unchanged => equal,
                        _ => !equal,
                    };
                    let relation_valid = match relation {
                        ConfigurationRelation::Both => equal,
                        ConfigurationRelation::Original | ConfigurationRelation::Candidate => !equal,
                        _ => true,
                    };
                    assert_eq!(report.consistent(&selected, 0), phase_valid && relation_valid);
                }
            }
        }
    }

    #[test]
    fn success_requires_specific_verified_evidence_and_requested_candidate() {
        let mut report: TransactionReport = serde_json::from_str(APPLIED).expect("applied");
        for status in [
            TransactionStatus::Prepared,
            TransactionStatus::Observed,
            TransactionStatus::Restored,
            TransactionStatus::AlreadyOriginal,
            TransactionStatus::NoChange,
            TransactionStatus::Discarded,
            TransactionStatus::Absent,
            TransactionStatus::IdMismatch,
            TransactionStatus::RootRequired,
        ] {
            report.status = status;
            assert!(!report.consistent(&request(TransactionOperation::Apply), 0));
        }
        let line = include_str!("../../tests/fixtures/config-transaction-reports.jsonl")
            .lines()
            .nth(1)
            .expect("prepared change");
        let mut selected = request(TransactionOperation::Prepare);
        assert!(decode_transaction_report(line, &selected, 0).is_ok());
        selected.auto_shutdown = Some(AutoShutdown::Enabled);
        assert!(decode_transaction_report(line, &selected, 0).is_err());
        selected.auto_shutdown = Some(AutoShutdown::Keep);
        assert!(decode_transaction_report(line, &selected, 0).is_err());
    }
}
