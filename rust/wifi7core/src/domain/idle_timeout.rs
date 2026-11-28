//! Strict saved-policy protocol, independent from an active manager observation.
//! 中文：严格的已保存空闲超时策略协议，与活跃管理器实时观测相互独立。

use serde::{Deserialize, Deserializer, Serialize};

/// Sentinel requesting the framework's system default, never a guessed duration.
/// 中文：请求框架系统默认值的哨兵常量（-1），绝不猜测具体时长。
pub const IDLE_TIMEOUT_SYSTEM_DEFAULT_MS: i64 = -1;
/// Product minimum for an explicitly selected duration, not an Android API limit.
/// 中文：显式指定时长的产品下限（60 秒，并非 Android API 限制）。
pub const IDLE_TIMEOUT_MIN_MS: i64 = 60_000;
/// Product maximum for an explicitly selected duration, not an Android API limit.
/// 中文：显式指定时长的产品上限（24 小时，并非 Android API 限制）。
pub const IDLE_TIMEOUT_MAX_MS: i64 = 86_400_000;

/// A validated duration write intent; existing saved durations have a wider range.
/// 中文：经校验的时长写入意图（历史已保存时长允许更宽范围）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct IdleTimeoutDuration(i64);

/// A requested duration was not an integer in the supported product range.
/// 中文：请求时长不是受支持产品范围内的整数。
#[derive(Debug, Clone, Copy, PartialEq, Eq, thiserror::Error)]
#[error(
    "timeout must be -1 (system default) or an integer from 60000 to 86400000 ms / 时长须为 -1（系统默认）或 60000 至 86400000 毫秒整数"
)]
pub struct IdleTimeoutDurationError;

impl IdleTimeoutDuration {
    /// Validate a write intent without limiting historical saved values.
    /// 中文：校验时长写入意图（不限制已保存的历史值范围）。
    ///
    /// # Errors
    /// Returns an error unless the value is -1 or between one minute and 24 hours.
    /// 中文：当值既非 -1 也不在 1 分钟至 24 小时区间内时返回错误。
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
    /// 中文：协议传输的精确毫秒值（含表示系统默认的 -1）。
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
/// 中文：单次不可变空闲策略请求，将开关与可选时长绑定到同一操作。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IdleTimeoutRequest {
    /// Read saved policy, without a duration or flag write intent.
    /// 中文：仅读取已保存策略，不含开关或时长写入意图。
    Status,
    /// Save the flag and only change the duration when explicitly supplied.
    /// 中文：保存开关，仅在显式提供时长参数时同步修改时长。
    Set {
        /// Whether idle shutdown is enabled.
        /// 中文：是否启用空闲自动关闭。
        enabled: bool,
        /// `None` preserves the current duration; `Some(-1)` requests system default.
        /// 中文：`None` 保留当前时长；`Some(-1)` 请求恢复系统默认。
        timeout: Option<IdleTimeoutDuration>,
    },
}

impl IdleTimeoutRequest {
    /// Flag echoed by a set response, or `None` for status.
    /// 中文：`set` 响应回显的开关值；`status` 请求返回 `None`。
    #[must_use]
    pub const fn enabled(self) -> Option<bool> {
        match self {
            Self::Status => None,
            Self::Set { enabled, .. } => Some(enabled),
        }
    }

    /// Explicit duration echoed by the bridge, or `None` for status/preserve.
    /// 中文：桥接层回显的显式时长；查询或保留原时长时返回 `None`。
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
/// 中文：用户显式请求的空闲超时操作类型。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleOperation {
    /// Read the saved policy only.
    /// 中文：仅读取已保存策略。
    Status,
    /// Change the flag and an explicitly supplied timeout.
    /// 中文：修改开关及显式指定的超时时长。
    Set,
}

/// How far a potentially mutating request reached.
/// 中文：可能发生写入的请求所到达的执行阶段。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleWriteState {
    /// Status commands never request a write.
    /// 中文：状态查询命令从不发起写入。
    NotRequested,
    /// Validation or setup failed before the setter was invoked.
    /// 中文：在调用 setter 之前校验或准备失败。
    NotAttempted,
    /// The system setter returned `Boolean.TRUE`.
    /// 中文：系统 setter 返回 `Boolean.TRUE`。
    Accepted,
    /// The system setter returned `Boolean.FALSE`.
    /// 中文：系统 setter 返回 `Boolean.FALSE`。
    Rejected,
    /// Invocation or transport failed, so whether a write happened is unknown.
    /// 中文：调用或传输失败，无法确认是否已发生写入。
    Unconfirmed,
}

/// Independent saved-configuration read result.
/// 中文：独立的已保存配置读回校验结果。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleReadbackState {
    /// A status request read the saved configuration.
    /// 中文：状态查询成功读回了已保存配置。
    Observed,
    /// The saved flag and every explicitly requested duration match the set request.
    /// 中文：已保存开关及所有显式请求时长均与写入请求一致。
    Matched,
    /// The saved flag or explicitly requested duration differs from the set request.
    /// 中文：已保存开关或显式请求时长与写入请求不一致。
    Mismatch,
    /// An attempted configuration read failed.
    /// 中文：尝试读取已保存配置失败。
    Unavailable,
    /// No post-write read was attempted or could be confirmed.
    /// 中文：未执行或未能确认写入后的读回校验。
    NotRead,
}

/// Sanitized protocol errors, never raw Android exception/configuration text.
/// 中文：脱敏后的协议错误类别（绝不包含原始 Android 异常或配置文本）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleError {
    /// No protocol error; a rejected setter or mismatch still is not success.
    /// 中文：无协议错误（但 setter 拒绝或读回不匹配仍不算成功）。
    None,
    /// The input request did not match the supported protocol.
    /// 中文：输入请求不符合受支持的协议规范。
    InvalidRequest,
    /// A required framework method is unavailable.
    /// 中文：所需的框架方法不可用。
    Unsupported,
    /// The verified caller lacks the required privilege.
    /// 中文：已核验的调用方缺少所需权限。
    PermissionDenied,
    /// A required system service could not be obtained.
    /// 中文：未能获取所需的系统服务。
    ServiceUnavailable,
    /// A remote call or transport did not complete reliably.
    /// 中文：远程调用或传输未能可靠完成。
    RemoteError,
    /// The response was malformed, contradictory or from the wrong identity.
    /// 中文：响应格式非法、自相矛盾或身份不匹配。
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
/// 中文：严格 Binder 响应结构，拒绝未知、重复或缺失字段。
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct IdleTimeoutResponse {
    /// Public report protocol version, exactly 2.
    /// 中文：公开报告协议版本号（固定为 2）。
    pub schema_version: u8,
    /// Echoed request operation.
    /// 中文：回显的请求操作类型。
    pub operation: IdleOperation,
    /// Independently checked executor UID, or null before identity verification.
    /// 中文：独立核验的执行器 UID；身份核验前为 null。
    #[serde(deserialize_with = "required_nullable")]
    pub executor_uid: Option<u32>,
    /// Explicit requested flag for set, or null for status.
    /// 中文：`set` 请求的显式开关值；`status` 时为 null。
    #[serde(deserialize_with = "required_nullable")]
    pub requested_enabled: Option<bool>,
    /// Explicit duration write intent; null means preserve or status, never default.
    /// 中文：显式时长写入意图；null 表示保留或查询，绝不代表默认值。
    #[serde(deserialize_with = "required_nullable")]
    pub requested_timeout_ms: Option<i64>,
    /// Write acceptance evidence, independent of readback.
    /// 中文：独立于读回的写入受理状态证据。
    pub write_state: IdleWriteState,
    /// Saved configuration observation evidence.
    /// 中文：已保存配置的观测/读回证据状态。
    pub readback_state: IdleReadbackState,
    /// Saved flag from a successful independent read, never a request echo.
    /// 中文：来自独立读回的已保存开关值（绝不直接回显请求值）。
    #[serde(deserialize_with = "required_nullable")]
    pub saved_enabled: Option<bool>,
    /// Configured timeout; -1 means system default and is never replaced by a guess.
    /// 中文：已配置的超时时长 (ms)；-1 表示系统默认且绝不猜测替换。
    #[serde(deserialize_with = "required_nullable")]
    pub saved_timeout_ms: Option<i64>,
    /// Sanitized error category.
    /// 中文：脱敏后的错误分类。
    pub error: IdleError,
}

impl IdleTimeoutResponse {
    /// Create an unsuccessful response before any bridge call is made.
    /// 中文：在发起任何桥接调用之前构造失败响应。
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
    /// 中文：已保存配置的读取或读回核对是否成功（不隐含当前活跃热点的生效状态）。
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
/// 中文：活跃的网络共享管理器是否提供了可用的空闲策略证据。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleRuntimeState {
    /// One unambiguous active tethered manager supplied its current flag.
    /// 中文：唯一明确的活跃共享管理器上报了当前策略开关。
    Observed,
    /// Recognized complete manager boundaries contained no active tethered manager.
    /// 中文：在完整的管理器边界内未发现活跃共享管理器。
    NoActive,
    /// The snapshot was unsupported, incomplete, ambiguous or unavailable.
    /// 中文：快照格式不受支持、不完整、存在歧义或不可用。
    Unknown,
}

/// Source of the independently observed active policy.
/// 中文：独立观测到的活跃策略数据来源。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum IdleRuntimeSource {
    /// No active policy was observed.
    /// 中文：未观测到任何活跃策略。
    None,
    /// A live manager before the graveyard, never a saved tracker or historical entry.
    /// 中文：墓碑区之前的活跃管理器（绝非已保存跟踪器或历史记录）。
    ActiveSoftapManager,
}

/// Active policy evidence; no absence is converted into `enabled=false`.
/// 中文：活跃策略观测证据（缺失数据绝不转换为 `enabled=false`）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct IdleTimeoutRuntime {
    /// Observation completeness and presence.
    /// 中文：观测的完整性与存在状态。
    pub state: IdleRuntimeState,
    /// Current manager's flag, or null without active evidence.
    /// 中文：当前活跃管理器的开关值；无活跃证据时为 null。
    pub enabled: Option<bool>,
    /// Effective timeout reported by the active manager, if available.
    /// 中文：活跃管理器上报的生效超时时长 (ms，如可用)。
    pub timeout_ms: Option<i64>,
    /// Explicit active-policy evidence source.
    /// 中文：明确的活跃策略证据来源。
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
/// 中文：面向用户的空闲策略报告：已保存配置与活跃运行时状态严格分离。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct IdleTimeoutReport {
    /// Validated response or a sanitized core-side failure.
    /// 中文：经校验的桥接响应或核心侧脱敏失败结果。
    #[serde(flatten)]
    pub response: IdleTimeoutResponse,
    /// Independently read active manager policy.
    /// 中文：独立读取的活跃管理器运行时策略。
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
