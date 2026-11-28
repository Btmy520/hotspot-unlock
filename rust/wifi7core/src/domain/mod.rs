//! Pure RF domain layer with zero platform dependencies.
//!
//! Contains pure data models, validation rules, and read-only protocol types testable on
//! host machines without processes, Binder, or filesystem access.
//!
//! 中文：【蓝图第 2 层】领域模型层（Domain Layer），纯业务数据实体与规则、**零平台依赖**
//! （不触碰进程、Binder、文件系统），全部类型可在宿主机单测。
//!
//! ## Module Map / 模块地图
//!
//! | Module | Responsibility / 职责 | Replaces / 消灭的旧分支 |
//! |---|---|---|
//! | [`band`] | Band enum and frequency conversion / 频段枚举与频率换算 | `"2.4g"/"5g"/"6g"` string chain |
//! | [`bandwidth`] | Bandwidth enum and PHY rate table / 频宽枚举与 PHY 速率表 | `if bw <= 20 ...` chain |
//! | [`security`] | Security mode enum / 安全认证枚举 | `"wpa2"/"open"/"wpa3"` chain |
//! | [`channel`] | Static channel tables / 信道常量数据表 | Hardcoded `RadioConfig` arrays |
//! | [`strategy`] | Pure ACS strategy derivation / ACS 策略纯函数推导 | 40-line strategy `if-else` chain |
//! | [`profile`] | RF profile aggregate and validation / 配置档案聚合与校验 | Scattered validation rules |

mod band;
mod bandwidth;
mod planner;
mod profile;
mod security;
mod strategy;

/// Static channel tables used as the data source for [`ChannelPlanner`].
/// 中文：信道常量数据表（规划器数据源，PR 可直接增删表项）。
pub mod channel;

pub use band::Band;
pub use bandwidth::Bandwidth;
pub use planner::ChannelPlanner;
pub use profile::{RadioProfile, ValidationError};
pub use security::Security;
pub use strategy::ChannelStrategy;

/// Measured associated-client PHY telemetry snapshots.
/// 中文：已关联客户端的实测 PHY 遥测快照。
pub mod client;

/// Read-only capability reports and sanitized query results.
/// 中文：只读能力报告与脱敏查询结果。
pub mod capabilities;

/// Observed AP interfaces, kept separate from MLO/HBS runtime claims.
/// 中文：实测 AP 接口观测模型，与 MLO/HBS 运行时断言严格分离。
pub mod links;

/// Saved and independently observed hotspot idle-shutdown policy.
/// 中文：已保存与独立观测的热点空闲自动关闭策略。
pub mod idle_timeout;

/// Root-only AP MLO prerequisite and AP-interface diagnostics.
/// 中文：仅 Root 可用的 AP MLO 前置条件与 AP 接口诊断模型。
pub mod mlo_diagnostics;

/// Pure two-link AP MLO geometry and read-only experiment reports.
/// 中文：纯双链路 AP MLO 信道几何与只读实验报告模型。
pub mod mlo_experiment;

/// Root-private saved-configuration checkpoint protocol.
/// 中文：Root 私有已保存配置检查点协议。
pub mod mlo_checkpoint;

/// Guarded saved-idle configuration transaction protocol.
/// 中文：受保护的已保存空闲开关配置事务协议。
pub mod config_transaction;
