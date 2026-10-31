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
mod capabilities;
mod channels;
mod clients;
mod config_transaction;
mod diagnostics;
mod error;
mod idle_timeout;
mod links;
mod mlo_checkpoint;
mod mlo_diagnostics;
mod mlo_experiment;
mod mlo_preflight;
mod payload;
pub mod standalone_6g;
mod stop;
mod verify;

pub use apply::{ApplyRfProfileUseCase, ApplySummary, DEFAULT_BRIDGE_PATH};
pub use error::OrchestratorError;
pub use payload::{ApplyPayload, BridgeRequest};
pub use stop::StopHotspotUseCase;

pub use clients::query_clients;

/// Read currently usable SAP channels, filtered by requested channel width.
pub use channels::query_channels;

/// Collect bounded, read-only capability evidence without configuring the radio.
pub use capabilities::query_capabilities;

/// Observe AP-role interfaces without changing radio or hotspot configuration.
pub use links::query_links;

/// Read or change only saved idle-shutdown policy, with independent active evidence.
pub use idle_timeout::execute_idle_timeout;

/// Read standard AP MLO prerequisites and AP snapshots without changing settings.
pub use mlo_diagnostics::query_mlo_diagnostics;

/// Plan and observe two-link AP MLO experiments without activating them.
pub use mlo_experiment::execute_mlo_experiment;

/// Manage a private saved-configuration checkpoint without restoring or activating.
pub use mlo_checkpoint::{execute_mlo_checkpoint, MloCheckpointReport};

/// Execute a Root-local saved-idle transaction without changing AP lifecycle.
pub use config_transaction::execute_config_transaction;
