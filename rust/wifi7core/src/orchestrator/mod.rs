//! # Orchestration Engine (Layer 3)
//!
//! Combines domain models, vendor adapters, and privilege executors into cohesive,
//! type-safe hotspot orchestration and diagnostic use cases.
//! 中文：【蓝图第 3 层】调度与编排引擎（Orchestration Engine），整合领域模型与特权执行
//! 适配器，实现高内聚、类型安全的业务流程用例。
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
pub mod driver_inject;
mod error;
mod idle_timeout;
mod links;
mod mlo_checkpoint;
mod mlo_diagnostics;
mod mlo_experiment;
mod mlo_preflight;
mod payload;
pub mod probe_6g;
pub mod standalone_6g;
mod stop;
mod verify;

pub use apply::{ApplyRfProfileUseCase, ApplySummary, DEFAULT_BRIDGE_PATH};
pub use bridge::{BridgeApiProbe, ControlResponse, parse_control_response, probe_bridge_api};
pub use driver_inject::{
    DriverInjectReport, INJECT_STATE_MARKER, InjectAction, InjectStateRecord, inject_from_probe,
    inject_qcom_driver, revert_qcom_driver,
};
pub use error::OrchestratorError;
pub use payload::{ApplyPayload, BridgeRequest};
pub use probe_6g::{
    DriverFamily, HostapdLaunchMode, InjectionPlan, IwPhy6gInfo, Probe6gReport, QcomIniKeys, SupportVerdict,
    plan_6g_injection, probe_6g_support,
};
pub use stop::StopHotspotUseCase;

pub use clients::query_clients;

/// Read currently usable SAP channels, filtered by requested channel width.
/// 中文：读取当前可用 SAP 信道并按请求频宽过滤。
pub use channels::query_channels;

/// Collect bounded, read-only capability evidence without configuring the radio.
/// 中文：采集有界、只读的框架与驱动能力证据，不修改射频配置。
pub use capabilities::query_capabilities;

/// Observe AP-role interfaces without changing radio or hotspot configuration.
/// 中文：观测当前 AP 角色接口快照，不修改射频或热点配置。
pub use links::query_links;

/// Read or change only saved idle-shutdown policy, with independent active evidence.
/// 中文：读取或修改已保存的空闲自动关闭策略，并独立采样活跃运行时状态。
pub use idle_timeout::execute_idle_timeout;

/// Read standard AP MLO prerequisites and AP snapshots without changing settings.
/// 中文：只读检查标准 AP MLO 前置条件与 AP 接口快照，不修改任何设置。
pub use mlo_diagnostics::query_mlo_diagnostics;

/// Plan and observe two-link AP MLO experiments without activating them.
/// 中文：规划并预检双链路 AP MLO 实验，不执行激活。
pub use mlo_experiment::execute_mlo_experiment;

/// Manage a private saved-configuration checkpoint without restoring or activating.
/// 中文：管理 Root 私有热点配置检查点，不执行恢复或激活。
pub use mlo_checkpoint::{MloCheckpointReport, execute_mlo_checkpoint};

/// Execute a Root-local saved-idle transaction without changing AP lifecycle.
/// 中文：执行本地 Root 已保存空闲策略事务，不改变热点生命周期。
pub use config_transaction::execute_config_transaction;
