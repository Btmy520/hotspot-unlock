//! # 【蓝图第 2 层】领域模型层（Domain Layer）
//!
//! 纯业务数据实体与规则，**零平台依赖**（不触碰进程、Binder、文件系统），
//! 全部类型可在宿主机上单测。对应蓝图中的 `HotspotState / RadioBand / Channel` 抽象。
//!
//! ## 模块地图
//!
//! | 模块 | 职责 | 消灭的旧 if-else |
//! |---|---|---|
//! | [`band`] | 频段枚举与频率换算 | `"2.4g"/"5g"/"6g"` 字符串匹配链 |
//! | [`bandwidth`] | 频宽枚举与 PHY 速率表 | `if bw <= 20 ... else if bw <= 40 ...` |
//! | [`security`] | 安全认证枚举 | `"wpa2"/"open"/"wpa3"` 匹配链 |
//! | [`channel`] | 信道常量数据表 | RadioConfig 中信道清单的逐条硬编码 |
//! | [`strategy`] | ACS 策略纯函数推导 | Engine 中 40 行策略选择分支链 |
//! | [`profile`] | 配置档案聚合 + 合规校验矩阵 | 校验/强制规则散落三处 |

mod band;
mod bandwidth;
mod planner;
mod profile;
mod security;
mod strategy;

/// 信道常量数据表（规划器数据源，PR 可直接增删表项）。
pub mod channel;

pub use band::Band;
pub use bandwidth::Bandwidth;
pub use planner::ChannelPlanner;
pub use profile::{RadioProfile, ValidationError};
pub use security::Security;
pub use strategy::ChannelStrategy;

pub mod client;

/// Read-only capability reports and sanitized query results.
pub mod capabilities;

/// Observed AP interfaces, kept separate from MLO/HBS runtime claims.
pub mod links;

/// Saved and independently observed hotspot idle-shutdown policy.
pub mod idle_timeout;

/// Root-only AP MLO prerequisite and AP-interface diagnostics.
pub mod mlo_diagnostics;

/// Pure two-link AP MLO geometry and read-only experiment reports.
pub mod mlo_experiment;

/// Root-private saved-configuration checkpoint protocol.
pub mod mlo_checkpoint;

/// Guarded saved-idle configuration transaction protocol.
pub mod config_transaction;
