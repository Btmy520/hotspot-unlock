//! # Vendor Adaptation Layer (Layer 4 Extension Point)
//!
//! Decouples OEM-specific RF unlock routines, channel filtering, and telemetry from
//! the core orchestration pipeline.
//! 中文：【蓝图第 4 层扩展点】厂商射频适配层（Vendor Adaptation Layer），解耦各 OEM
//! 厂商（如 OPPO / `OnePlus` / 小米等）私有射频功率放大器解锁、定制例程注入与信道修正逻辑。
//!
//! ## 新增厂商适配（PR 三步指南）
//!
//! 1. 在 `vendor/` 目录下新建模块（如 `xiaomi.rs`），实现 [`VendorAdapter`] trait；
//! 2. 只需编写与 [`GenericQualcommAdapter`] 的**差异部分**（如私有 `settings put` 或合规信道过滤）；
//! 3. 在本模块的 [`REGISTRY`] 按**越具体越靠前**的顺序追加引用，提交 PR 即可——核心编排引擎零改动！
//!
//! ## 匹配契约（消灭硬伤 2）
//!
//! - [`REGISTRY`] **严格有序**；
//! - 运行时按顺序调用 [`VendorAdapter::detect`]，**首个命中即生效**；
//! - [`GenericQualcommAdapter`] 恒真，永远位于末尾作为全局兜底。

pub mod oplus_mlo_control;

mod generic_qcom;
mod oplus;
mod oplus_channel;
mod qca_station;
mod xiaomi;

pub use generic_qcom::GenericQualcommAdapter;
pub use oplus::OplusAdapter;
pub use xiaomi::XiaomiAdapter;

use crate::domain::RadioProfile;
use crate::exec::{ExecError, PrivilegeExecutor};

/// Hardware and system identity profile of the target Android device.
/// 中文：宿主设备硬件与系统特征档案。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct DeviceInfo {
    /// Device brand (`ro.product.brand`, e.g. `"OPPO"`).
    /// 中文：品牌（`ro.product.brand`，如 "OPPO"）。
    pub brand: String,
    /// Device model code (`ro.product.model`, e.g. `"PHY120"`).
    /// 中文：机型代码（`ro.product.model`，如 "PHY120"）。
    pub model: String,
    /// Device manufacturer (`ro.product.manufacturer`, e.g. `"OPPO"`).
    /// 中文：制造商（`ro.product.manufacturer`，如 "OPPO"）。
    pub manufacturer: String,
    /// SOC manufacturer (`ro.soc.manufacturer`, e.g. `"QTI"`).
    /// 中文：SOC 制造商（`ro.soc.manufacturer`，如 "QTI"）。
    pub soc_manufacturer: String,
    /// Board platform name (`ro.board.platform`, e.g. `"pineapple"`).
    /// 中文：主板平台（`ro.board.platform`，如 "pineapple"）。
    pub board_platform: String,
}

/// Batched `getprop` shell command reading all five device identity properties in one call.
/// 中文：单次批量读取设备属性命令，避免每次采样派生 5 个独立子进程。
pub const DEVICE_PROPS_CMD: &str = "getprop ro.product.brand; getprop ro.product.model; getprop ro.product.manufacturer; getprop ro.soc.manufacturer; getprop ro.board.platform";

impl DeviceInfo {
    /// Reads device properties in a single batched call via the privilege executor.
    /// 中文：经由特权执行器单次批量读取系统属性构建特征档案。
    ///
    /// # Errors
    /// 当底层特权执行器无法唤起进程时抛出 [`ExecError`]。
    pub fn from_executor(e: &dyn PrivilegeExecutor) -> Result<Self, ExecError> {
        let out = e.exec(DEVICE_PROPS_CMD).unwrap_or_default();
        let mut lines = out.stdout.lines().map(str::trim);
        Ok(Self {
            brand: lines.next().unwrap_or_default().to_string(),
            model: lines.next().unwrap_or_default().to_string(),
            manufacturer: lines.next().unwrap_or_default().to_string(),
            soc_manufacturer: lines.next().unwrap_or_default().to_string(),
            board_platform: lines.next().unwrap_or_default().to_string(),
        })
    }
}

/// Typed error domain for the vendor adaptation layer.
/// 中文：厂商适配层专用错误域（消灭裸 Exception 硬伤）。
#[derive(Debug, thiserror::Error)]
pub enum VendorError {
    /// Vendor RF pre-configuration or routine injection failed.
    /// 中文：厂商射频前置配置/例程注入失败。
    #[error("vendor RF pre-configuration failed: {0}")]
    RfPreConfigure(String),

    /// Read-only station collection failed.
    /// 中文：只读客户端站台遥测采集失败。
    #[error("client telemetry: {0}")]
    Telemetry(String),

    /// Vendor post-configuration compensation failed.
    /// 中文：厂商后置补偿操作（如防休眠锁）失败。
    #[error("vendor RF post-configuration failed: {0}")]
    RfPostConfigure(String),

    /// Underlying privileged command execution failed.
    /// 中文：执行底层命令 IO 失败。
    #[error("command execution error: {0}")]
    Exec(#[from] ExecError),

    /// Device or requested vendor operation is unsupported.
    /// 中文：设备或当前操作不受支持。
    #[error("unsupported vendor device: {0}")]
    Unsupported(String),
}

/// Contract trait for OEM-specific RF adapters.
/// 中文：厂商射频适配器契约接口。
pub trait VendorAdapter: Send + Sync {
    /// Returns the static adapter identifier used in logs and `status --json`.
    /// 中文：适配器名称（用于日志追溯与 `status --json` 强类型诊断）。
    fn name(&self) -> &'static str;

    /// Reports whether this adapter matches the given device profile.
    /// 中文：探测当前设备是否匹配本适配器。
    fn detect(&self, dev: &DeviceInfo) -> bool;

    /// Read current local AP peers without changing radio configuration.
    /// 中文：在不修改射频配置的前提下读取当前本地热点已连客户端。
    ///
    /// # Errors
    /// Returns an unsupported or telemetry error when the driver cannot provide measurements.
    fn query_clients(&self) -> Result<(bool, Vec<crate::domain::client::ClientLink>), VendorError> {
        Err(VendorError::Unsupported("client telemetry".to_string()))
    }

    /// Runs OEM-specific pre-configuration unlocks before writing RF parameters.
    /// 中文：射频参数写入前的厂商私有解锁逻辑（如 `ColorOS` `wifi_cap_center_debug_routine`）。
    ///
    /// # Errors
    /// 当私有解锁失败时抛出 [`VendorError::RfPreConfigure`]。
    fn pre_configure(&self, _p: &RadioProfile, _e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        Ok(())
    }

    /// Filters or refines the planner's base channel set for vendor RF constraints.
    /// 中文：针对特定厂商射频滤波特性，对规划器的基础合法信道集做过滤或细化（装饰器语义）。
    ///
    /// 默认原样透传基础规划集。
    fn refine_channels(&self, base: &'static [u8], _p: &RadioProfile) -> &'static [u8] {
        base
    }

    /// Correct firmware channel selection after asynchronous hotspot startup.
    /// 中文：在热点异步启动后修正固件自动选择的信道。
    ///
    /// # Errors
    /// Returns a vendor error when the correction interface is unavailable.
    fn settle_radio(
        &self,
        _profile: &RadioProfile,
        _executor: &dyn PrivilegeExecutor,
    ) -> Result<(), VendorError> {
        Ok(())
    }

    /// Runs OEM-specific post-configuration hooks after hotspot startup succeeds.
    /// 中文：热点服务启动成功后的厂商后置补偿逻辑（如防休眠锁定、特定电源策略）。
    ///
    /// # Errors
    /// 当后置配置失败时抛出 [`VendorError::RfPostConfigure`]。
    fn post_configure(&self, _e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        Ok(())
    }
}

pub(super) fn query_qca_clients() -> Result<(bool, Vec<crate::domain::client::ClientLink>), VendorError> {
    qca_station::query().map_err(|error| VendorError::Telemetry(error.to_string()))
}

/// Ordered static registry of all vendor adapter singletons (most specific first).
/// 中文：静态注册表：按优先级排列的全部厂商适配器单例切片。
///
/// **匹配契约**：首个 `detect() == true` 的适配器获胜；
/// [`GenericQualcommAdapter`] 恒真且位于末尾作为最终兜底。
pub static REGISTRY: &[&dyn VendorAdapter] = &[&OplusAdapter, &XiaomiAdapter, &GenericQualcommAdapter];

/// Detects and returns the first vendor adapter matching `dev`.
/// 中文：根据当前设备信息探测并返回首个匹配的厂商适配器。
#[must_use]
pub fn detect_adapter(dev: &DeviceInfo) -> &'static dyn VendorAdapter {
    for &adapter in REGISTRY {
        if adapter.detect(dev) {
            return adapter;
        }
    }
    &GenericQualcommAdapter
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::Output;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn registry_priority_matches_oplus_before_generic() {
        let oplus_dev = DeviceInfo {
            brand: "OnePlus".to_string(),
            model: "PJD110".to_string(),
            manufacturer: "OnePlus".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };

        let adapter = detect_adapter(&oplus_dev);
        assert_eq!(adapter.name(), "oplus(coloros)");

        let xiaomi_dev = DeviceInfo {
            brand: "Xiaomi".to_string(),
            model: "2211133C".to_string(),
            manufacturer: "Xiaomi".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "kalama".to_string(),
        };

        let xiaomi_adapter = detect_adapter(&xiaomi_dev);
        assert_eq!(xiaomi_adapter.name(), "xiaomi(hyperos)");

        let generic_dev = DeviceInfo {
            brand: "Meizu".to_string(),
            model: "M2481".to_string(),
            manufacturer: "Meizu".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };

        let fallback_adapter = detect_adapter(&generic_dev);
        assert_eq!(fallback_adapter.name(), "generic(qualcomm)");
    }

    #[test]
    fn device_info_reads_props_via_executor() {
        let exec = MockExecutor::new().on(
            DEVICE_PROPS_CMD,
            Output {
                status: 0,
                stdout: "OPPO\nPHY120\nOPPO\nQTI\npineapple\n".to_string(),
                stderr: String::new(),
            },
        );

        let dev = DeviceInfo::from_executor(&exec).expect("read device info");
        assert_eq!(dev.brand, "OPPO");
        assert_eq!(dev.model, "PHY120");
        assert_eq!(dev.manufacturer, "OPPO");
        assert_eq!(dev.soc_manufacturer, "QTI");
        assert_eq!(dev.board_platform, "pineapple");
    }
}
