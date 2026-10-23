//! 【第 3 层 · 编排层】编排流水线类型化错误域。

use crate::domain::ValidationError;
use crate::exec::ExecError;
use crate::vendor::VendorError;

/// 编排层完整类型化错误枚举。
#[derive(Debug, thiserror::Error)]
pub enum OrchestratorError {
    /// 射频配置档案合规校验失败（单项）
    #[error("radio profile validation failed: {0}")]
    Validation(#[from] ValidationError),

    /// 射频配置档案合规校验失败（多项）
    #[error("radio profile validation failed: {0:?}")]
    ValidationMulti(Vec<ValidationError>),

    /// 厂商专有射频解锁或补偿逻辑失败
    #[error("vendor adaptation failed: {0}")]
    Vendor(#[from] VendorError),

    /// 底层特权进程启动或执行失败
    #[error("privilege execution failed: {0}")]
    Exec(#[from] ExecError),

    /// 协议 JSON 序列化失败
    #[error("bridge payload serialization failed: {0}")]
    Serialization(#[from] serde_json::Error),

    /// 6 GHz configuration is restricted to a verified root execution identity.
    #[error("6 GHz testing requires Root (UID 0) / 6 GHz 测试需要 Root 权限（UID 0）")]
    RootRequired,

    /// Running radio did not match the requested channel and bandwidth before the deadline.
    #[error("radio verification failed: {0}")]
    RadioVerification(String),

    /// No unambiguous current `SoftAP` capability is available for a fallback query.
    #[error("SAP channel capability unavailable: {0} / 无法确认当前热点信道能力，未修改热点")]
    ChannelCapability(String),

    /// Java Binder 桥接执行抛出异常
    #[error("binder bridge execution error: {0}")]
    Bridge(String),
}

impl From<Vec<ValidationError>> for OrchestratorError {
    fn from(errs: Vec<ValidationError>) -> Self {
        Self::ValidationMulti(errs)
    }
}
