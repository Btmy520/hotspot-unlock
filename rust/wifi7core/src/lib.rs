//! # `wifi7core` — Hotspot Unlock Core Engine (Rust Rewrite)
//!
//! Native static ELF engine replacing the legacy Java `HotspotEngine.java`, `wifi7.sh`,
//! and glue DEX layers with full RF orchestration capabilities.
//!
//! 中文：`wifi7core` 热点解锁核心引擎（Rust 重写版），替代旧 Java 实现的 `HotspotEngine.java`、
//! `wifi7.sh` 与多个胶水 dex，以单一静态 ELF 交付全部射频编排能力。
//!
//! ## Architecture / 架构定位 (`docs/REWRITE_ANALYSIS.md` §5 Clean Architecture)
//!
//! ```text
//! ┌─ Presentation / 表现层  Android MainActivity (Java, consumes `status --json`)
//! ├─ Domain       / 领域层  domain/          Band · Bandwidth · Security · ChannelStrategy · RadioProfile
//! ├─ Orchestrator / 编排层  orchestrator/    validate -> stop -> vendor unlock -> configure -> start
//! └─ Execution    / 执行层  exec/ + vendor/  PrivilegeExecutor trait · VendorAdapter registry
//! ```
//!
//! ## Design Guardrails / 设计红线
//!
//! 1. Avoid bare numeric branching (e.g. `if bw_id == 6`); use domain enum tables.
//!    中文：业务代码禁止出现裸数值判断（如 `if bw_id == 6`），一律走 domain 枚举查表。
//! 2. Keep vendor-private logic in `vendor/` adapters with zero vendor branches in core pipelines.
//!    中文：厂商私有逻辑一律收敛进 `vendor/` 适配器，核心流水线零厂商分支。
//! 3. Document every `pub` API with `///` (`missing_docs` lint enforced at compile time).
//!    中文：所有 `pub` API 必须有 `///` 文档注释（`missing_docs` lint 编译强制）。
//! 4. Avoid `unwrap()` on production paths (`clippy::unwrap_used` denied); return `thiserror` errors.
//!    中文：生产路径禁止 `unwrap()`（`clippy::unwrap_used` deny 强制），错误须经 `thiserror` 上抛。

pub mod domain;
pub mod exec;
pub mod i18n;
pub mod orchestrator;
pub mod status;
pub mod vendor;
