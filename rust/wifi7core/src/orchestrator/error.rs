//! Typed error domain for the orchestration pipeline (Layer 3).
//! 中文：【第 3 层 · 编排层】编排流水线类型化错误域。

use crate::domain::ValidationError;
use crate::exec::ExecError;
use crate::vendor::VendorError;

/// Complete typed error enum for the orchestration layer.
/// 中文：编排层完整类型化错误枚举。
#[derive(Debug, thiserror::Error)]
pub enum OrchestratorError {
    /// Single radio-profile compliance validation failure.
    /// 中文：射频配置档案合规校验失败（单项）。
    #[error("radio profile validation failed: {0}")]
    Validation(#[from] ValidationError),

    /// Multiple radio-profile compliance validation failures.
    /// 中文：射频配置档案合规校验失败（多项）。
    #[error("radio profile validation failed: {0:?}")]
    ValidationMulti(Vec<ValidationError>),

    /// Vendor-specific RF unlock or post-configuration hook failed.
    /// 中文：厂商专有射频解锁或补偿逻辑失败。
    #[error("vendor adaptation failed: {0}")]
    Vendor(#[from] VendorError),

    /// Underlying privileged process spawn or command execution failed.
    /// 中文：底层特权进程启动或执行失败。
    #[error("privilege execution failed: {0}")]
    Exec(#[from] ExecError),

    /// Bridge protocol JSON serialization or deserialization failed.
    /// 中文：协议 JSON 序列化失败。
    #[error("bridge payload serialization failed: {0}")]
    Serialization(#[from] serde_json::Error),

    /// 6 GHz configuration is restricted to a verified root execution identity.
    /// 中文：6 GHz 配置仅限经核验的 Root（UID 0）执行身份使用。
    #[error("6 GHz testing requires Root (UID 0) / 6 GHz 测试需要 Root 权限（UID 0）")]
    RootRequired,

    /// Running radio did not match the requested channel and bandwidth before the deadline.
    /// 中文：截止时间内实测运行射频未与请求的信道和频宽匹配。
    #[error("radio verification failed: {0}")]
    RadioVerification(String),

    /// No unambiguous current `SoftAP` capability is available for a fallback query.
    /// 中文：无法获取明确无歧义的当前 `SoftAP` 信道能力用于回退查询。
    #[error("SAP channel capability unavailable: {0} / 无法确认当前热点信道能力，未修改热点")]
    ChannelCapability(String),

    /// Java Binder bridge reported an execution error or exception.
    /// 中文：Java Binder 桥接执行抛出异常。
    #[error("binder bridge execution error: {0}")]
    Bridge(String),
}

impl From<Vec<ValidationError>> for OrchestratorError {
    fn from(errs: Vec<ValidationError>) -> Self {
        Self::ValidationMulti(errs)
    }
}
