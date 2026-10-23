//! # wifi7core — hotspot unlock 核心引擎（Rust 重写版）
//!
//! 替代旧 Java 实现的 `HotspotEngine.java` / `wifi7.sh` / 多个胶水 dex，
//! 以单一静态 ELF 交付全部射频编排能力。
//!
//! ## 架构定位（对应 `docs/REWRITE_ANALYSIS.md` 第五节 Clean Architecture 蓝图）
//!
//! ```text
//! ┌─ 表现层   Android MainActivity (Java, 经 status --json 消费本引擎输出)
//! ├─ 领域层   domain/    Band · Bandwidth · Security · ChannelStrategy · RadioProfile
//! ├─ 编排层   orchestrator/  校验 → 关旧 → 厂商解锁 → 配置 → 启动 流水线
//! └─ 执行层   exec/ + vendor/  PrivilegeExecutor trait · VendorAdapter 注册表
//! ```
//!
//! ## 设计红线（PR 审查必读）
//!
//! 1. 业务代码禁止出现裸数值判断（如 `if bw_id == 6`），一律走 domain 枚举查表；
//! 2. 厂商私有逻辑一律收敛进 `vendor/` 适配器，核心流水线零厂商分支；
//! 3. 所有 pub API 必须有 `///` 文档注释（`missing_docs` lint 编译强制）；
//! 4. 生产路径禁止 `unwrap()`（`clippy::unwrap_used` deny 强制），
//!    错误必须经 `thiserror` 类型化上抛。

pub mod domain;
pub mod exec;
pub mod i18n;
pub mod orchestrator;
pub mod status;
pub mod vendor;
