//! Strict public protocol for a guarded saved idle-flag transaction.
//!
//! Correlation IDs never authorize a write. Exact complete configuration
//! comparisons and durable ownership checks remain in the Root Binder bridge.
//!
//! 中文：受保护的已保存空闲开关事务严格公开协议；关联 ID 绝不授权写入，
//! 完整配置字节比对与持久化归属校验均留在 Root Binder 桥接层完成。

use serde::{Deserialize, Deserializer, Serialize};
use std::str::FromStr;

/// Canonical lowercase UUID used only to correlate an explicitly selected journal.
/// 中文：仅用于关联显式选定事务日志的标准小写 UUID。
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
/// 中文：固定的已保存配置事务操作枚举。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionOperation {
    /// Save original and verified candidate without changing configuration.
    /// 中文：保存原始配置与已校验候选配置，不修改当前配置。
    Prepare,
    /// Observe a compatible journal and its current exact byte relation.
    /// 中文：观测兼容日志及其与当前配置的精确字节关系。
    Status,
    /// Attempt the candidate once from an owned prepared original.
    /// 中文：在归属已就绪的原始配置上尝试写入一次候选配置。
    Apply,
    /// Guardedly restore the original from a confirmed applied candidate.
    /// 中文：从已确认生效的候选配置受保护地恢复原始配置。
    Restore,
    /// Delete compatible recovery material only while current matches original.
    /// 中文：仅当当前配置与原始配置一致时删除兼容恢复材料。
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
/// 中文：唯一允许的候选变更项（时长与其他射频设置保持不变）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AutoShutdown {
    /// Preserve all original bytes to exercise the transaction without a setter.
    /// 中文：保留全部原始字节，在不触发写入的情况下演练事务流程。
    Keep,
    /// Change only the saved idle auto-shutdown flag to true.
    /// 中文：仅将已保存的空闲自动关闭开关改为开启 (`true`)。
    Enabled,
    /// Change only the saved idle auto-shutdown flag to false.
    /// 中文：仅将已保存的空闲自动关闭开关改为关闭 (`false`)。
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
/// 中文：类型化事务请求，在身份门禁之后、任意桥接 I/O 之前校验。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TransactionRequest {
    /// Fixed operation.
    /// 中文：固定事务操作类型。
    pub operation: TransactionOperation,
    /// Required for prepare, absent for every other operation.
    /// 中文：`prepare` 必填，其余所有操作必须省略。
    pub auto_shutdown: Option<AutoShutdown>,
    /// Required for apply/restore/discard, absent for prepare/status.
    /// 中文：`apply`/`restore`/`discard` 必填，`prepare`/`status` 必须省略。
    pub transaction_id: Option<TransactionId>,
}

impl TransactionRequest {
    /// Whether arguments have the exact supported per-operation shape.
    /// 中文：校验参数组合是否严格符合对应操作的协议形态。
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
/// 中文：持久化事务日志阶段；仅有写入意图不足以确立变更归属权。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionPhase {
    /// Original and candidate are saved; no write has been attempted.
    /// 中文：原始与候选快照已保存，尚未尝试写入。
    Prepared,
    /// Apply intent was durable before the setter could run.
    /// 中文：写入意图在调用 setter 前已落盘。
    ApplyIntent,
    /// Candidate was observed after a successful setter and committed durably.
    /// 中文：setter 成功后已读回确认候选配置并持久化提交。
    Applied,
    /// Restore intent was durable before the setter could run.
    /// 中文：恢复意图在调用 setter 前已落盘。
    RestoreIntent,
    /// Exact original bytes were confirmed and restoration committed durably.
    /// 中文：已核对完全一致的原始字节并持久化提交恢复状态。
    Restored,
    /// Original and candidate are identical; no setter was needed.
    /// 中文：原始配置与候选配置完全一致，无需调用 setter。
    Unchanged,
}

/// Current complete configuration bytes relative to the journal, never a hash.
/// 中文：当前完整配置字节与事务日志的精确比对关系（非哈希比对）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ConfigurationRelation {
    /// Exactly the original and distinct from candidate.
    /// 中文：与原始配置完全一致且不同于候选配置。
    Original,
    /// Exactly the candidate and distinct from original.
    /// 中文：与候选配置完全一致且不同于原始配置。
    Candidate,
    /// Original and candidate are identical and both match current.
    /// 中文：原始与候选配置相同且均与当前配置一致。
    Both,
    /// Neither complete snapshot matches current.
    /// 中文：当前配置与原始及候选完整快照均不匹配。
    Other,
    /// No accepted current configuration read was available.
    /// 中文：未能获取可信的当前配置读数。
    Unknown,
}

/// Sanitized transaction outcomes; no sensitive raw errors are returned.
/// 中文：脱敏后的事务执行结果状态码（不返回敏感原始错误）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionStatus {
    /// A validated original and candidate were saved without applying them.
    /// 中文：已保存经校验的原始与候选配置（尚未应用）。
    Prepared,
    /// Compatible journal and current relation were independently observed.
    /// 中文：已独立观测到兼容日志及其当前字节关系。
    Observed,
    /// Candidate setter/readback and durable ownership commit succeeded.
    /// 中文：候选配置写入、读回及持久化归属提交均成功。
    Applied,
    /// Original setter/readback and durable restoration commit succeeded.
    /// 中文：原始配置写回、读回及持久化恢复提交均成功。
    Restored,
    /// Current already matched original; no setter was needed.
    /// 中文：当前配置已与原始配置一致，无需调用 setter。
    AlreadyOriginal,
    /// Equal original/candidate completed without a setter.
    /// 中文：原始与候选配置一致，未调用 setter 即完成。
    NoChange,
    /// Journal was removed while current matched original.
    /// 中文：当前配置与原始一致，事务日志已清理。
    Discarded,
    /// No journal exists.
    /// 中文：当前不存在事务日志。
    Absent,
    /// Preparation refused to overwrite existing recovery material.
    /// 中文：准备阶段拒绝覆盖既有的恢复材料。
    AlreadyExists,
    /// Current bytes no longer satisfy the requested operation's ownership check.
    /// 中文：当前配置字节不再满足请求操作的归属校验。
    Conflict,
    /// Outcome or ownership remains ambiguous; no automatic retry is permitted.
    /// 中文：结果或归属状态未明，禁止自动重试。
    Unconfirmed,
    /// The durable phase does not permit this operation.
    /// 中文：当前持久化阶段不允许执行此操作。
    InvalidPhase,
    /// Actual effective UID zero is required.
    /// 中文：要求实际有效 UID 为 0 (Root)。
    RootRequired,
    /// Local identity and state cannot be combined with a remote executor.
    /// 中文：本地身份与状态不可与远程执行器混用。
    LocalExecutionRequired,
    /// The input shape or requested values were invalid.
    /// 中文：输入形态或请求参数值非法。
    InvalidRequest,
    /// A journal belongs to a different boot or build.
    /// 中文：日志属于不同的启动周期或系统构建版本。
    IncompatibleTransaction,
    /// Journal structure or invariants were invalid.
    /// 中文：日志结构或不变式校验失败。
    InvalidJournal,
    /// File ancestry, identity, ownership or permissions were unsafe.
    /// 中文：文件路径祖先、属主或权限不安全。
    UnsafeStorage,
    /// Another operation owns the private storage lock.
    /// 中文：另一操作正持有私有存储锁。
    Busy,
    /// Required framework functionality or an accepted snapshot is unavailable.
    /// 中文：所需框架接口或可信快照不可用。
    Unavailable,
    /// Storage or transport failed, possibly after a setter attempt.
    /// 中文：存储或传输失败（可能发生在尝试调用 setter 之后）。
    IoError,
    /// Bridge output failed strict validation and cannot be trusted.
    /// 中文：桥接输出未通过严格校验，不可采信。
    InvalidResponse,
    /// The requested UUID did not select the current journal; no ID is adopted.
    /// 中文：请求的 UUID 与当前日志不匹配，不采纳任何 ID。
    IdMismatch,
    /// Setter returned false and a fresh read confirmed unchanged configuration.
    /// 中文：setter 返回 false 且重新读回确认配置未变化。
    WriteRejected,
}

impl TransactionStatus {
    /// Whether the requested operation reached a verified successful outcome.
    /// 中文：所请求的操作是否达到了经核验的成功结果。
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
/// 中文：Binder、Rust 核心与 App 共享的严格十二字段公开响应结构。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TransactionReport {
    /// Protocol version, exactly one.
    /// 中文：协议版本号（固定为 1）。
    pub schema_version: u8,
    /// Echoed operation, nullable only for malformed bridge requests.
    /// 中文：回显操作类型（仅非法桥接请求时可为 null）。
    #[serde(deserialize_with = "required_nullable")]
    pub operation: Option<TransactionOperation>,
    /// Independently observed effective UID.
    /// 中文：独立观测到的有效 UID。
    pub executor_uid: u32,
    /// Sanitized verified outcome or failure.
    /// 中文：脱敏后的已核验结果或失败码。
    pub status: TransactionStatus,
    /// Public correlation UUID, absent when no trusted journal metadata exists.
    /// 中文：公开关联 UUID；无受信任日志元数据时为 null。
    #[serde(deserialize_with = "required_nullable")]
    pub transaction_id: Option<TransactionId>,
    /// Durable phase, not inferred from current configuration alone.
    /// 中文：持久化阶段（绝不仅凭当前配置推断）。
    #[serde(deserialize_with = "required_nullable")]
    pub phase: Option<TransactionPhase>,
    /// Fresh complete configuration relation, or unknown.
    /// 中文：最新完整配置字节比对关系（无法获取时为 unknown）。
    pub configuration_relation: ConfigurationRelation,
    /// Whether this invocation reached the setter; never durable ownership proof.
    ///
    /// Null means an apply/restore was dispatched without a trusted bridge reply.
    /// 中文：本次调用是否触达 setter（不作持久归属证明；null 表示已派发但无受信任回包）。
    #[serde(deserialize_with = "required_nullable")]
    pub write_attempted: Option<bool>,
    /// Original idle flag, nullable with the rest of the metadata.
    /// 中文：原始空闲关闭开关值（随元数据一同可为空）。
    #[serde(deserialize_with = "required_nullable")]
    pub idle_before: Option<bool>,
    /// Verified candidate idle flag, nullable with the rest of the metadata.
    /// 中文：经校验的候选空闲关闭开关值（随元数据一同可为空）。
    #[serde(deserialize_with = "required_nullable")]
    pub idle_candidate: Option<bool>,
    /// True only for this guarded saved-idle transaction restoration facility.
    /// 中文：仅针对此受保护已保存空闲开关恢复能力为 true。
    pub restore_supported: bool,
    /// Always false: this protocol cannot activate AP MLO or alter AP lifecycle.
    /// 中文：恒为 false：本协议不能激活 AP MLO 或改变 AP 生命周期。
    pub activation_supported: bool,
}

impl TransactionReport {
    /// Construct an empty, redacted failure without asserting journal state.
    /// 中文：构造不含日志状态断言的空脱敏失败报告。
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
/// 中文：解码单条受限长度的事务报告，并将所有断言与实际请求及 UID 绑定校验。
///
/// # Errors
/// Returns only `InvalidResponse`; raw errors/configuration text are never exposed.
/// 中文：仅返回 `InvalidResponse`，绝不暴露原始报错或配置内容。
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
