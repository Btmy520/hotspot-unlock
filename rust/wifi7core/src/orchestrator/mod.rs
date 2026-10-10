//! # 【蓝图第 3 层】调度与编排引擎（Orchestration Engine）
//!
//! 整合领域模型与特权执行适配器，实现高内聚、类型安全的业务流程用例。
//!
//! ## 包含用例
//!
//! - [`ApplyRfProfileUseCase`]：8 步流水线，完成热点调优参数下发与全功能互联网中继拉起；
//! - [`StopHotspotUseCase`]：安全关停热点并释放射频天线资源。

mod apply;
mod bridge;
mod error;
mod payload;
mod stop;

pub use apply::{ApplyRfProfileUseCase, ApplySummary, DEFAULT_BRIDGE_PATH};
pub use error::OrchestratorError;
pub use payload::{ApplyPayload, BridgeRequest};
pub use stop::StopHotspotUseCase;
