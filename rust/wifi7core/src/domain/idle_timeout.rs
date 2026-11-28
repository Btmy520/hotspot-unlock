//! Strict saved-policy protocol, independent from an active manager observation.

use serde::{Deserialize, Deserializer, Serialize};

/// Sentinel requesting the framework's system default, never a guessed duration.
pub const IDLE_TIMEOUT_SYSTEM_DEFAULT_MS: i64 = -1;
/// Product minimum for an explicitly selected duration, not an Android API limit.
pub const IDLE_TIMEOUT_MIN_MS: i64 = 60_000;
/// Product maximum for an explicitly selected duration, not an Android API limit.
pub const IDLE_TIMEOUT_MAX_MS: i64 = 86_400_000;

/// A validated duration write intent; existing saved durations have a wider range.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct IdleTimeoutDuration(i64);

/// A requested duration was not an integer in the supported product range.
#[derive(Debug, Clone, Copy, PartialEq, Eq, thiserror::Error)]
#[error(
    "timeout must be -1 (system default) or an integer from 60000 to 86400000 ms / 时长须为 -1（系统默认）或 60000 至 86400000 毫秒整数"
)]
pub struct IdleTimeoutDurationError;

impl IdleTimeoutDuration {
    /// Validate a write intent without limiting historical saved values.
    ///
    /// # Errors
    /// Returns an error unless the value is -1 or between one minute and 24 hours.
    pub const fn from_millis(value: i64) -> Result<Self, IdleTimeoutDurationError> {
        if value == IDLE_TIMEOUT_SYSTEM_DEFAULT_MS
            || (value >= IDLE_TIMEOUT_MIN_MS && value <= IDLE_TIMEOUT_MAX_MS)
        {
            Ok(Self(value))
        } else {
            Err(IdleTimeoutDurationError)
        }
    }

    /// Exact wire value, including -1 for system default.
    #[must_use]
    pub const fn millis(self) -> i64 {
        self.0
    }
}

impl std::str::FromStr for IdleTimeoutDuration {
    type Err = IdleTimeoutDurationError;

    fn from_str(text: &str) -> Result<Self, Self::Err> {
        if text != "-1" && (text.is_empty() || !text.bytes().all(|byte| byte.is_ascii_digit())) {
            return Err(IdleTimeoutDurationError);
        }
        Self::from_millis(text.parse().map_err(|_| IdleTimeoutDurationError)?)
    }
}

/// One immutable request binds the flag and optional duration to the same operation.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IdleTimeoutRequest {
    /// Read saved policy, without a duration or flag write intent.
    Status,
    /// Save the flag and only change the duration when explicitly supplied.
    Set {
        /// Whether idle shutdown is enabled.
        enabled: bool,
        /// None preserves the current duration; Some(-1) requests system default.
        timeout: Option<IdleTimeoutDuration>,
    },
}

impl IdleTimeoutRequest {
    /// Flag echoed by a set response, or None for status.
    #[must_use]
    pub const fn enabled(self) -> Option<bool> {
        match self {
            Self::Status => None,
            Self::Set { enabled, .. } => Some(enabled),
        }
    }

    /// Explicit duration echoed by the bridge, or None for status/preserve.
    #[must_use]
    pub const fn timeout_ms(self) -> Option<i64> {
        match self {
            Self::Set {
                timeout: Some(value), ..
            } => Some(value.millis()),
            _ => None,
        }
    }
}

impl From<Option<bool>> for IdleTimeoutRequest {
    fn from(enabled: Option<bool>) -> Self {
        enabled.map_or(Self::Status, |enabled| Self::Set {
            enabled,
            timeout: None,
        })
    }
}

/// Operation explicitly requested by the user.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleOperation {
    /// Read the saved policy only.
    Status,
    /// Change the flag and an explicitly supplied timeout.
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
    /// The saved flag and every explicitly requested duration match the set request.
    Matched,
    /// The saved flag or explicitly requested duration differs from the set request.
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
    /// Public report protocol version, exactly 2.
    pub schema_version: u8,
    /// Echoed request operation.
    pub operation: IdleOperation,
    /// Independently checked executor UID, or null before identity verification.
    #[serde(deserialize_with = "required_nullable")]
    pub executor_uid: Option<u32>,
    /// Explicit requested flag for set, or null for status.
    #[serde(deserialize_with = "required_nullable")]
    pub requested_enabled: Option<bool>,
    /// Explicit duration write intent; null means preserve or status, never default.
    #[serde(deserialize_with = "required_nullable")]
    pub requested_timeout_ms: Option<i64>,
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
    pub fn not_attempted(request: IdleTimeoutRequest, error: IdleError) -> Self {
        let requested = request.enabled();
        Self {
            schema_version: 2,
            operation: if requested.is_some() {
                IdleOperation::Set
            } else {
                IdleOperation::Status
            },
            executor_uid: None,
            requested_enabled: requested,
            requested_timeout_ms: request.timeout_ms(),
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
    pub(crate) fn valid_for(&self, request: IdleTimeoutRequest, uid: u32) -> bool {
        let requested = request.enabled();
        if self.schema_version != 2
            || self.executor_uid != Some(uid)
            || !matches!(uid, 0 | 2000)
            || self.requested_enabled != requested
            || self.requested_timeout_ms != request.timeout_ms()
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
        let requested_values_match = self.saved_enabled == requested
            && self
                .requested_timeout_ms
                .is_none_or(|timeout| self.saved_timeout_ms == Some(timeout));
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
                has_saved && !has_error && requested_values_match
            }
            (IdleOperation::Set, IdleWriteState::Accepted, IdleReadbackState::Mismatch) => {
                has_saved && !has_error && !requested_values_match
            }
            _ => false,
        }
    }
}

/// Bridge protocol actually observed before normalizing the public report.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum IdleBridgeProtocol {
    LegacyV1,
    DurationV2,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct LegacyIdleTimeoutResponse {
    schema_version: u8,
    operation: IdleOperation,
    #[serde(deserialize_with = "required_nullable")]
    executor_uid: Option<u32>,
    #[serde(deserialize_with = "required_nullable")]
    requested_enabled: Option<bool>,
    write_state: IdleWriteState,
    readback_state: IdleReadbackState,
    #[serde(deserialize_with = "required_nullable")]
    saved_enabled: Option<bool>,
    #[serde(deserialize_with = "required_nullable")]
    saved_timeout_ms: Option<i64>,
    error: IdleError,
}

impl LegacyIdleTimeoutResponse {
    fn normalize(self) -> IdleTimeoutResponse {
        IdleTimeoutResponse {
            schema_version: 2,
            operation: self.operation,
            executor_uid: self.executor_uid,
            requested_enabled: self.requested_enabled,
            requested_timeout_ms: None,
            write_state: self.write_state,
            readback_state: self.readback_state,
            saved_enabled: self.saved_enabled,
            saved_timeout_ms: self.saved_timeout_ms,
            error: self.error,
        }
    }
}

/// Validate one exact bridge schema, and normalize supported legacy reads/flag writes.
pub(crate) fn decode_idle_response(
    text: &str,
    request: IdleTimeoutRequest,
    uid: u32,
) -> Option<(IdleTimeoutResponse, IdleBridgeProtocol)> {
    if let Ok(response) = serde_json::from_str::<IdleTimeoutResponse>(text) {
        return response
            .valid_for(request, uid)
            .then_some((response, IdleBridgeProtocol::DurationV2));
    }
    if request.timeout_ms().is_some() {
        return None;
    }
    let legacy: LegacyIdleTimeoutResponse = serde_json::from_str(text).ok()?;
    if legacy.schema_version != 1 {
        return None;
    }
    let response = legacy.normalize();
    response
        .valid_for(request, uid)
        .then_some((response, IdleBridgeProtocol::LegacyV1))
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
            let legacy: LegacyIdleTimeoutResponse =
                serde_json::from_str(line).expect("actual v1 bridge response");
            assert_eq!(legacy.schema_version, 1);
            let response = legacy.normalize();
            count += 1;
            if let Some(uid @ (0 | 2000)) = response.executor_uid {
                if response.operation == IdleOperation::Status || response.requested_enabled.is_some() {
                    assert!(
                        response.valid_for(response.requested_enabled.into(), uid),
                        "{line}"
                    );
                    validated += 1;
                }
            }
        }
        assert_eq!(count, 55);
        assert!(validated >= 40);
    }

    #[test]
    fn all_nullable_keys_are_required_and_error_states_cannot_claim_success() {
        let source = r#"{"schema_version":2,"operation":"status","executor_uid":0,"requested_enabled":null,"requested_timeout_ms":null,"write_state":"not_requested","readback_state":"observed","saved_enabled":false,"saved_timeout_ms":-1,"error":"none"}"#;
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
        assert!(response.valid_for(IdleTimeoutRequest::Status, 0));
        assert!(!response.valid_for(Some(false).into(), 0));
        assert!(!response.valid_for(IdleTimeoutRequest::Status, 2000));
    }

    #[test]
    fn duration_write_limits_and_strict_integer_syntax_do_not_restrict_saved_values() {
        for value in [
            -1,
            IDLE_TIMEOUT_MIN_MS,
            600_000,
            1_800_000,
            3_600_000,
            IDLE_TIMEOUT_MAX_MS,
        ] {
            assert_eq!(
                value
                    .to_string()
                    .parse::<IdleTimeoutDuration>()
                    .expect("valid duration")
                    .millis(),
                value
            );
        }
        for text in [
            "",
            "0",
            "1",
            "59999",
            "86400001",
            "-2",
            "+60000",
            " 60000",
            "60000 ",
            "60000.0",
            "6e4",
            "0xea60",
            "true",
            "null",
            "9223372036854775808",
            "-9223372036854775809",
        ] {
            assert!(text.parse::<IdleTimeoutDuration>().is_err(), "{text}");
        }
        let preserve = IdleTimeoutRequest::Set {
            enabled: true,
            timeout: None,
        };
        let default = IdleTimeoutRequest::Set {
            enabled: true,
            timeout: Some(IdleTimeoutDuration::from_millis(-1).expect("default")),
        };
        assert_eq!(preserve.timeout_ms(), None);
        assert_eq!(default.timeout_ms(), Some(-1));
        for value in [0, i64::MAX] {
            let text = format!(
                r#"{{"schema_version":2,"operation":"status","executor_uid":0,"requested_enabled":null,"requested_timeout_ms":null,"write_state":"not_requested","readback_state":"observed","saved_enabled":true,"saved_timeout_ms":{value},"error":"none"}}"#
            );
            assert!(decode_idle_response(&text, IdleTimeoutRequest::Status, 0).is_some());
        }
    }

    #[test]
    fn actual_schema_two_bridge_responses_validate_both_requested_fields() {
        let mut count = 0;
        let mut validated = 0;
        for line in include_str!("../../tests/fixtures/idle-timeout-bridge-responses-v2.jsonl").lines() {
            let response: IdleTimeoutResponse = serde_json::from_str(line).expect("actual v2 response");
            assert_eq!(response.schema_version, 2);
            count += 1;
            let Some(uid @ (0 | 2000)) = response.executor_uid else {
                continue;
            };
            let request = if response.operation == IdleOperation::Status {
                IdleTimeoutRequest::Status
            } else if let Some(enabled) = response.requested_enabled {
                let timeout = response
                    .requested_timeout_ms
                    .map(IdleTimeoutDuration::from_millis)
                    .transpose()
                    .expect("echo range");
                IdleTimeoutRequest::Set { enabled, timeout }
            } else {
                continue;
            };
            assert!(response.valid_for(request, uid), "{line}");
            assert_eq!(
                decode_idle_response(line, request, uid).expect("v2 decode").1,
                IdleBridgeProtocol::DurationV2
            );
            validated += 1;
        }
        assert!(count >= 100);
        assert!(validated >= 75);
    }

    #[test]
    fn timeout_mismatch_and_false_match_are_not_hidden_by_a_matching_flag() {
        let request = IdleTimeoutRequest::Set {
            enabled: true,
            timeout: Some(IdleTimeoutDuration::from_millis(600_000).expect("ten minutes")),
        };
        let good = r#"{"schema_version":2,"operation":"set","executor_uid":0,"requested_enabled":true,"requested_timeout_ms":600000,"write_state":"accepted","readback_state":"matched","saved_enabled":true,"saved_timeout_ms":600000,"error":"none"}"#;
        assert!(
            decode_idle_response(good, request, 0)
                .expect("matched")
                .0
                .is_success()
        );
        for (field, changed) in [
            ("saved_enabled\":true", "saved_enabled\":false"),
            ("saved_timeout_ms\":600000", "saved_timeout_ms\":1800000"),
        ] {
            let wrong = good.replace(field, changed);
            assert!(decode_idle_response(&wrong, request, 0).is_none());
            let mismatch = wrong.replace("\"matched\"", "\"mismatch\"");
            let response = decode_idle_response(&mismatch, request, 0)
                .expect("truthful mismatch")
                .0;
            assert_eq!(response.readback_state, IdleReadbackState::Mismatch);
            assert!(!response.is_success());
        }
        for replacement in ["null", "600000.0", "true", "\"600000\"", "1800000", "-2"] {
            let wrong = good.replace(
                "\"requested_timeout_ms\":600000",
                &format!("\"requested_timeout_ms\":{replacement}"),
            );
            assert!(
                decode_idle_response(&wrong, request, 0).is_none(),
                "{replacement}"
            );
        }
        let missing = good.replace("\"requested_timeout_ms\":600000,", "");
        assert!(decode_idle_response(&missing, request, 0).is_none());
        let duplicate = good.replace(
            "\"requested_timeout_ms\":600000",
            "\"requested_timeout_ms\":600000,\"requested_timeout_ms\":600000",
        );
        assert!(decode_idle_response(&duplicate, request, 0).is_none());
    }
}
