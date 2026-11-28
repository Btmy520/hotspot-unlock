//! Exact, sanitized protocol for a Root-private saved-configuration checkpoint.
//!
//! This describes storage and comparison only. It cannot restore a hotspot or
//! prove that any native MLO link has been created or removed.
//!
//! 中文：Root 私有已保存配置检查点的严格脱敏协议；仅描述存储与字节比对，
//! 不能恢复热点，也不证明任何原生 MLO 链路已创建或移除。

use serde::{Deserialize, Deserializer, Serialize};

/// Fixed checkpoint operation; none changes the framework configuration.
/// 中文：固定的检查点操作枚举（均不修改框架配置）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckpointOperation {
    /// Persist the current complete configuration without replacing a checkpoint.
    /// 中文：持久化保存当前完整配置，且不覆盖已有检查点。
    Create,
    /// Validate existing storage without reading live configuration.
    /// 中文：仅校验已有存储状态，不读取当前实时配置。
    Status,
    /// Compare the saved bytes with a fresh complete configuration snapshot.
    /// 中文：将已保存字节与最新完整配置快照逐字节比对。
    Check,
    /// Remove only a structurally valid checkpoint owned by this implementation.
    /// 中文：仅移除属于本实现且结构合法的检查点文件。
    Discard,
}

/// Sanitized outcomes; file contents and Android exception details stay private.
/// 中文：脱敏后的检查点结果状态码（文件内容与 Android 异常详情保持私有）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckpointStatus {
    /// A complete configuration checkpoint was saved and verified.
    /// 中文：完整配置检查点已保存并核验通过。
    Created,
    /// A compatible, valid checkpoint exists; live configuration was not read.
    /// 中文：存在兼容且合法的检查点（未读取实时配置）。
    Present,
    /// No checkpoint exists.
    /// 中文：当前不存在检查点。
    Absent,
    /// A valid checkpoint was compared with current configuration bytes.
    /// 中文：已将合法检查点与当前配置字节完成比对。
    Checked,
    /// An owned checkpoint was removed.
    /// 中文：归属本实现的检查点已移除。
    Discarded,
    /// Creation refused to replace an existing checkpoint.
    /// 中文：创建操作拒绝覆盖既有的检查点。
    AlreadyExists,
    /// Effective UID zero is required before any checkpoint or socket access.
    /// 中文：访问检查点或套接字前必须具备有效 UID 0 (Root)。
    RootRequired,
    /// A remote executor cannot be combined with local identity or sockets.
    /// 中文：远程执行器不可与本地身份或本地套接字混用。
    LocalExecutionRequired,
    /// The request did not match the supported protocol.
    /// 中文：请求不符合受支持的协议规范。
    InvalidRequest,
    /// The checkpoint belongs to a different build or boot.
    /// 中文：检查点属于不同的系统构建版本或启动周期。
    IncompatibleCheckpoint,
    /// The file did not pass complete format validation.
    /// 中文：文件未通过完整格式校验。
    InvalidCheckpoint,
    /// Ownership, permissions, file type or trusted ancestry was unsafe.
    /// 中文：属主、权限、文件类型或路径祖先不安全。
    UnsafeStorage,
    /// Another checkpoint operation owns the lock.
    /// 中文：另一检查点操作正持有存储锁。
    Busy,
    /// The required framework snapshot facility is unavailable.
    /// 中文：所需的框架快照能力不可用。
    Unavailable,
    /// Storage or bridge transport failed; no raw error is exposed.
    /// 中文：存储或桥接传输失败（不暴露原始错误）。
    IoError,
    /// The bridge response was malformed, contradictory or from another UID.
    /// 中文：桥接响应格式错误、自相矛盾或来自其他 UID。
    InvalidResponse,
}

impl CheckpointStatus {
    /// Whether the requested checkpoint operation completed successfully.
    /// 中文：所请求的检查点操作是否成功完成。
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
/// 中文：完整桥接响应结构（不含配置内容、身份令牌或哈希）。
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct CheckpointResponse {
    /// Protocol version, exactly one.
    /// 中文：协议版本号（固定为 1）。
    pub schema_version: u8,
    /// Echoed operation, nullable only for a rejected request.
    /// 中文：回显的操作类型（仅请求被拒时可为 null）。
    #[serde(deserialize_with = "required_nullable")]
    pub operation: Option<CheckpointOperation>,
    /// Independently observed effective UID, never a caller-supplied claim.
    /// 中文：独立观测的有效 UID（绝不采信调用方自报）。
    pub executor_uid: u32,
    /// Storage/comparison outcome.
    /// 中文：存储或比对操作结果状态。
    pub status: CheckpointStatus,
    /// Exact configuration-byte comparison, or null when not performed.
    /// 中文：完整配置字节比对结果；未执行比对时为 null。
    #[serde(deserialize_with = "required_nullable")]
    pub configuration_match: Option<bool>,
    /// Valid saved Parcel size, or null when no valid snapshot was established.
    /// 中文：已保存合法 Parcel 的字节长度；未建立有效快照时为 null。
    #[serde(deserialize_with = "required_nullable")]
    pub parcel_bytes: Option<u32>,
}

impl CheckpointResponse {
    /// Construct a redacted failure or an empty-storage outcome.
    /// 中文：构造脱敏失败结果或空存储状态响应。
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
/// 中文：解码受限长度的检查点响应，强制校验精确字段名、整数类型与一致性。
///
/// # Errors
/// Returns only `InvalidResponse`; raw responses and deserializer errors must not
/// enter logs because a compromised or mismatched bridge may expose secrets.
/// 中文：仅返回 `InvalidResponse`，绝不记录原始响应或反序列化错误，防止桥接泄漏敏感信息。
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
