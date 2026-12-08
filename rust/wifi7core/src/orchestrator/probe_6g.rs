//! Generic Qualcomm 6 GHz read-only capability probe and INI injection planner (Layer 3).
//!
//! Discovers active kernel Wi-Fi modules, `WCNSS_qcom_cfg.ini` paths and keys, `iw phy` Band 4
//! capabilities, and `hostapd` / `hostapd_cli` binaries dynamically without device or chip
//! hardcoding. Performs zero system writes and enforces `[S1]` (UID 0) and `[S4]` (strict
//! `/vendor` / `/odm` / `/mnt/vendor/persist` path whitelists).
//!
//! 中文：【第 3 层 · 编排层】高通平台通用 6 GHz 只读适配探测与 INI 注入规划引擎。
//! 通过动态扫描 `/proc/modules`、`firmware_class`、`WCNSS_qcom_cfg.ini`、`iw phy` 与 `hostapd`
//! 工具链完成适配判定，全程零机型/芯片代号硬编码、零系统写入，严守 `[S1]`/`[S4]` 红线。

use crate::domain::Band;
use crate::exec::PrivilegeExecutor;

/// Known 6 GHz Preferred Scanning Channels (PSC) in ascending order.
/// 中文：6 GHz 优先扫描信道（PSC）升序表。
const PSC_CHANNELS_6G: &[u8] = &[5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213];

/// Detected Wi-Fi kernel driver family.
/// 中文：探测到的无线内核驱动族。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DriverFamily {
    /// Qualcomm `qcacld-3.0` (`qca_cld3_*.ko` / `WCNSS_qcom_cfg.ini`).
    /// 中文：高通 `qcacld-3.0` 驱动族。
    QcaCld3,
    /// Non-Qualcomm or unrecognized driver family (never blindly unloaded).
    /// 中文：非高通或未识别驱动族（绝不盲目卸载）。
    Unsupported,
}

impl DriverFamily {
    /// Stable lowercase wire key for JSON output.
    /// 中文：JSON 输出使用的稳定小写标识。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::QcaCld3 => "qca_cld3",
            Self::Unsupported => "unsupported",
        }
    }
}

/// Discovered `hostapd` launch strategy on the target ROM.
/// 中文：目标固件上探测到的 `hostapd` 启动模式。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HostapdLaunchMode {
    /// Both `hostapd` and `hostapd_cli` are available for global-socket control.
    /// 中文：`hostapd` 与 `hostapd_cli` 均存在，可使用全局控制套接字模式。
    GlobalCli,
    /// Only `hostapd` is available (e.g. ROMs omitting `hostapd_cli`); launch directly with config.
    /// 中文：仅存在 `hostapd`（固件裁剪了 `hostapd_cli`），直接携带配置文件启动。
    DirectConf,
    /// No executable `hostapd` binary found on the system.
    /// 中文：未找到可执行 `hostapd` 二进制文件。
    Unavailable,
}

impl HostapdLaunchMode {
    /// Stable lowercase wire key for JSON output.
    /// 中文：JSON 输出使用的稳定小写标识。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::GlobalCli => "global_cli",
            Self::DirectConf => "direct_conf",
            Self::Unavailable => "unavailable",
        }
    }
}

/// Final readiness verdict emitted by [`probe_6g_support`].
/// 中文：[`probe_6g_support`] 给出的 6 GHz 适配综合结论。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SupportVerdict {
    /// Caller is not UID 0; 6 GHz probe and driver injection require Root.
    /// 中文：调用方非 UID 0，6 GHz 探测与驱动注入需要 Root 权限。
    RootRequired,
    /// At least one 6 GHz Band 4 channel is already usable; launch directly without driver reload.
    /// 中文：`iw phy` 已有可用 6 GHz Band 4 信道，免驱动注入即可直接启动。
    ReadyDirect,
    /// Band 4 exists in hardware/driver and INI is ready, but current regdom blocks 6 GHz channels.
    /// 中文：硬件与 INI 已就绪但当前监管域禁用 6 GHz，仅需切换监管域无需重载驱动。
    NeedsRegdomOnly,
    /// Qualcomm CLD3 driver and INI were located and can be safely reloaded with in-memory INI overrides.
    /// 中文：高通 CLD3 驱动与 INI 已定位且可安全重载，需通过内存只读 INI 注入器启用 6 GHz。
    NeedsIniInject,
    /// Platform lacks required `hostapd`, Qualcomm driver/INI, or safe reload capability.
    /// 中文：缺少 `hostapd`、非高通未开放 Band 4 或驱动模块不支持安全重载。
    Unsupported,
}

impl SupportVerdict {
    /// Stable lowercase wire key for JSON output.
    /// 中文：JSON 输出使用的稳定小写标识。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::RootRequired => "root_required",
            Self::ReadyDirect => "ready_direct",
            Self::NeedsRegdomOnly => "needs_regdom_only",
            Self::NeedsIniInject => "needs_ini_inject",
            Self::Unsupported => "unsupported",
        }
    }
}

/// Parsed 6 GHz and concurrency-relevant keys from `WCNSS_qcom_cfg.ini`.
/// 中文：从 `WCNSS_qcom_cfg.ini` 解析出的 6 GHz 与并发关键参数。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct QcomIniKeys {
    /// `BandCapability` bitmask (bit 0 = 2.4G, bit 1 = 5G, bit 2 = 6G; `7` = all three).
    /// 中文：`BandCapability` 频段能力位掩码（bit 2 = 6 GHz，`7` 表示全开）。
    pub band_capability: Option<u32>,
    /// `gindoor_channel_support` (`1` enables indoor 6 GHz LPI/SAP channels).
    /// 中文：`gindoor_channel_support`（`1` 允许室内 6 GHz 信道）。
    pub indoor_channel_support: Option<u32>,
    /// `gSapAllowAllChannel` (`1` permits SAP across non-restricted channels).
    /// 中文：`gSapAllowAllChannel`（`1` 允许 `SoftAP` 使用全频段合规信道）。
    pub sap_allow_all_channel: Option<u32>,
    /// `g11dSupportEnabled` (`0` prevents 802.11d beacon country override back to CN).
    /// 中文：`g11dSupportEnabled`（`0` 禁止 802.11d 周边信标将国家码拉回 CN）。
    pub dot11d_enabled: Option<u32>,
    /// `gWlanMccToSccSwitchMode` (`0` disables forced STA+AP SCC lock).
    /// 中文：`gWlanMccToSccSwitchMode`（`0` 关闭强制 STA+AP 同频并发锁）。
    pub mcc_to_scc_switch_mode: Option<u32>,
    /// `enable_sbs` (`1` enables Dual-MAC Simultaneous Band Selection).
    /// 中文：`enable_sbs`（`1` 开启双射频同步异频并发 SBS）。
    pub enable_sbs: Option<u32>,
}

impl QcomIniKeys {
    /// Returns whether the INI already carries all four required 6 GHz SAP keys.
    /// 中文：返回当前 INI 是否已满足全部 4 项 6 GHz SAP 必需参数。
    #[must_use]
    pub const fn has_6g_sap_ready(&self) -> bool {
        matches!(self.band_capability, Some(v) if (v & 4) != 0)
            && matches!(self.indoor_channel_support, Some(1))
            && matches!(self.sap_allow_all_channel, Some(1))
            && !matches!(self.dot11d_enabled, Some(1))
    }

    /// Returns whether the INI already carries STA+AP concurrency bypass keys (`SCC=0`, `SBS=1`).
    /// 中文：返回当前 INI 是否已满足 STA+AP 并发绕过参数（`SCC=0`、`SBS=1`）。
    #[must_use]
    pub const fn has_concurrency_bypass_ready(&self) -> bool {
        matches!(self.mcc_to_scc_switch_mode, Some(0)) && matches!(self.enable_sbs, Some(1))
    }
}

/// Parsed `iw phy` Band 4 (6 GHz) capability summary.
/// 中文：从 `iw phy` 解析出的 Band 4（6 GHz）实测能力摘要。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct IwPhy6gInfo {
    /// Whether `Band 4:` appears in `iw phy`.
    /// 中文：`iw phy` 中是否存在 `Band 4:` 段。
    pub band4_present: bool,
    /// Total number of 6 GHz channels listed under `Band 4:`.
    /// 中文：`Band 4:` 下声明的 6 GHz 总信道数。
    pub band4_total_channels: u16,
    /// Number of 6 GHz channels neither `disabled` nor `no ir`.
    /// 中文：当前既非 `disabled` 也非 `no ir` 的可用 6 GHz 信道数。
    pub band4_usable_channels: u16,
    /// First usable 6 GHz channel (preferring PSC channels), if any.
    /// 中文：首个可用 6 GHz 主信道（优先 PSC 信道）。
    pub first_usable_channel: Option<u8>,
    /// Maximum 6 GHz channel width supported by `iw phy` (`320`, `160`, `80`, or `0`).
    /// 中文：`iw phy` 报告的 6 GHz 最大频宽（`320`/`160`/`80` 或 `0`）。
    pub max_6g_width_mhz: u16,
    /// Whether EHT (802.11be / Wi-Fi 7) capabilities appear under `Band 4:`.
    /// 中文：`Band 4:` 下是否包含 EHT（802.11be / Wi-Fi 7）能力声明。
    pub eht_6g_supported: bool,
}

/// Complete read-only 6 GHz hardware, driver, INI, and userspace probe snapshot.
/// 中文：完整的只读 6 GHz 硬件、内核驱动、INI 参数与用户态工具链探测快照。
#[derive(Debug, Clone, PartialEq, Eq)]
#[allow(clippy::struct_excessive_bools)]
pub struct Probe6gReport {
    /// Caller UID observed on the target executor.
    /// 中文：在目标执行器上观测到的调用方 UID。
    pub executor_uid: i32,
    /// Detected kernel Wi-Fi driver family.
    /// 中文：探测到的无线驱动族。
    pub driver_family: DriverFamily,
    /// Kernel module name (from `/proc/modules` or `.ko` basename).
    /// 中文：内核模块名（来自 `/proc/modules` 或 `.ko` 文件基名）。
    pub module_name: Option<String>,
    /// Whitelist-verified absolute path to the vendor `.ko` file.
    /// 中文：经白名单校验的厂商原厂 `.ko` 绝对路径。
    pub module_path: Option<String>,
    /// Whether the module is currently loaded in `/proc/modules`.
    /// 中文：模块当前是否已加载于 `/proc/modules`。
    pub module_loaded: bool,
    /// Whether safe unload/reload is allowed (no blocking dependent modules and valid `.ko` path).
    /// 中文：是否具备安全卸载并重载条件（无外部依赖模块且 `.ko` 路径合法）。
    pub module_reloadable: bool,
    /// Whitelist-verified active `WCNSS_qcom_cfg.ini` path.
    /// 中文：经白名单校验的生效 `WCNSS_qcom_cfg.ini` 绝对路径。
    pub ini_path: Option<String>,
    /// Parsed key values from `ini_path`.
    /// 中文：从 `ini_path` 解析出的关键射频参数。
    pub ini_keys: QcomIniKeys,
    /// Parsed `iw phy` Band 4 hardware/regulatory snapshot.
    /// 中文：解析得到的 `iw phy` Band 4 硬件与监管状态。
    pub phy_6g: IwPhy6gInfo,
    /// Current kernel regulatory country code (e.g. `"CN"`, `"US"`).
    /// 中文：当前内核监管国家码（如 `"CN"`、`"US"`）。
    pub regdom_country: Option<String>,
    /// Whether at least one Qualcomm `bdwlan*` BDF file was detected in vendor firmware.
    /// 中文：是否在厂商固件目录检测到 `bdwlan*` 射频校准文件（BDF）。
    pub bdf_present: bool,
    /// Resolved executable path to `hostapd`.
    /// 中文：动态解析到的可执行 `hostapd` 路径。
    pub hostapd_path: Option<String>,
    /// Resolved executable path to `hostapd_cli`, if present on the ROM.
    /// 中文：动态解析到的可执行 `hostapd_cli` 路径（ROM 裁剪时为 `None`）。
    pub hostapd_cli_path: Option<String>,
    /// Selected `hostapd` launch mode derived from binary availability.
    /// 中文：根据工具链探测结果自动确定的 `hostapd` 启动模式。
    pub launch_mode: HostapdLaunchMode,
    /// Authoritative readiness verdict.
    /// 中文：综合适配判定结论。
    pub verdict: SupportVerdict,
    /// Human-readable bilingual reason summarizing the verdict.
    /// 中文：说明判定原因的双语摘要。
    pub reason: String,
}

/// Pure, testable action plan computed from [`Probe6gReport`].
/// 中文：由 [`Probe6gReport`] 纯函数计算出的 6 GHz 驱动注入策略计划。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InjectionPlan {
    /// Band 4 is already usable and all requested driver traits are satisfied.
    /// 中文：Band 4 与请求参数均已就绪，无需注入或切换监管域。
    NoOp,
    /// Only regulatory domain update (`US`) is needed; do not reload the kernel module.
    /// 中文：仅需切换监管域（`US`），不卸载或重载内核模块。
    RegdomOnly,
    /// In-memory read-only `tmpfs` bind-mount overlay of minimal INI patches + module reload.
    /// 中文：通过只读 `tmpfs` 覆盖最小差量 INI 补丁并安全重载原厂驱动。
    QcomIniOverlay {
        /// Loaded module name to unload via `rmmod` (without `-f`).
        /// 中文：用于安全 `rmmod` 的模块名。
        module_name: String,
        /// Whitelist-verified vendor `.ko` path for `insmod`.
        /// 中文：经白名单校验的原厂 `.ko` 路径。
        module_path: String,
        /// Whitelist-verified target `WCNSS_qcom_cfg.ini` path for `mount --bind`.
        /// 中文：经白名单校验的目标 `WCNSS_qcom_cfg.ini` 路径。
        ini_path: String,
        /// Minimal `(key, value)` pairs missing or conflicting in the active INI.
        /// 中文：当前 INI 缺失或冲突的最小差量 `(key, value)` 补丁列表。
        patches: Vec<(&'static str, &'static str)>,
    },
    /// Cannot proceed safely; explains exact blocker without touching system state.
    /// 中文：无法安全继续，返回明确阻断原因且不修改系统状态。
    Unsupported(String),
}

fn is_safe_path_chars(path: &str) -> bool {
    !path.contains("..")
        && path
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'/' | b'_' | b'-' | b'.'))
}

/// Strict `[S4]` whitelist check for vendor kernel module paths.
/// 中文：严格的 `[S4]` 厂商 `.ko` 驱动路径白名单校验。
#[must_use]
pub fn is_whitelisted_ko_path(path: &str) -> bool {
    let valid_root = path.starts_with("/vendor/lib/modules/")
        || path.starts_with("/vendor_dlkm/lib/modules/")
        || path.starts_with("/odm/lib/modules/")
        || path.starts_with("/odm_dlkm/lib/modules/");
    valid_root && path.as_bytes().ends_with(b".ko") && is_safe_path_chars(path)
}

/// Strict `[S4]` whitelist check for vendor/persist `WCNSS_qcom_cfg.ini` paths.
/// 中文：严格的 `[S4]` 厂商/persist `.ini` 配置路径白名单校验。
#[must_use]
pub fn is_whitelisted_ini_path(path: &str) -> bool {
    let valid_root =
        path.starts_with("/mnt/vendor/persist/") || path.starts_with("/vendor/") || path.starts_with("/odm/");
    valid_root && path.as_bytes().ends_with(b".ini") && is_safe_path_chars(path)
}

/// Strict check for kernel module identifiers passed to `rmmod`.
/// 中文：校验传给 `rmmod` 的合法内核模块名，防参数注入。
#[must_use]
pub fn is_safe_module_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 64
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

/// Parses 6 GHz and concurrency parameters from raw `WCNSS_qcom_cfg.ini` text.
/// 中文：纯函数解析 `WCNSS_qcom_cfg.ini` 文本中的 6 GHz 与并发关键参数。
#[must_use]
pub fn parse_qcom_ini(raw: &str) -> QcomIniKeys {
    let mut keys = QcomIniKeys::default();
    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') || trimmed.starts_with("//") {
            continue;
        }
        if trimmed.eq_ignore_ascii_case("END") {
            break;
        }
        let Some((k, v_raw)) = trimmed.split_once('=') else {
            continue;
        };
        let key = k.trim();
        let val_str = v_raw.split('#').next().unwrap_or("").trim();
        let Ok(val) = val_str.parse::<u32>() else {
            continue;
        };
        match key {
            "BandCapability" => keys.band_capability = Some(val),
            "gindoor_channel_support" => keys.indoor_channel_support = Some(val),
            "gSapAllowAllChannel" => keys.sap_allow_all_channel = Some(val),
            "g11dSupportEnabled" => keys.dot11d_enabled = Some(val),
            "gWlanMccToSccSwitchMode" => keys.mcc_to_scc_switch_mode = Some(val),
            "enable_sbs" => keys.enable_sbs = Some(val),
            _ => {}
        }
    }
    keys
}

/// Parses `iw phy` output for Band 4 (6 GHz) channel availability, max width, and 11be support.
/// 中文：纯函数解析 `iw phy` 输出中的 Band 4（6 GHz）信道可用性、最大频宽与 11be 支持度。
#[must_use]
pub fn parse_iw_phy_6g(raw: &str) -> IwPhy6gInfo {
    let mut info = IwPhy6gInfo::default();
    let mut in_band4 = false;
    let mut saw_160 = false;
    let mut saw_320 = false;
    let mut first_any_usable: Option<u8> = None;
    let mut first_psc_usable: Option<u8> = None;

    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("Wiphy ") {
            in_band4 = false;
            continue;
        }
        if trimmed.starts_with("Band ") && trimmed.ends_with(':') {
            in_band4 = trimmed == "Band 4:";
            if in_band4 {
                info.band4_present = true;
            }
            continue;
        }
        if !in_band4 {
            continue;
        }
        if trimmed.contains("EHT ") || trimmed.contains("EHT-") {
            info.eht_6g_supported = true;
        }
        if trimmed.contains("320 MHz") {
            saw_320 = true;
        } else if trimmed.contains("160 MHz") || trimmed.contains("160/80+80") {
            saw_160 = true;
        }
        if let Some(freq_mhz) = parse_iw_channel_freq(trimmed)
            && let Some(ch) = Band::B6G.channel_of(freq_mhz)
        {
            info.band4_total_channels = info.band4_total_channels.saturating_add(1);
            let blocked = trimmed.contains("disabled")
                || trimmed.contains("DISABLED")
                || trimmed.contains("no IR")
                || trimmed.contains("no ir");
            if !blocked {
                info.band4_usable_channels = info.band4_usable_channels.saturating_add(1);
                if first_any_usable.is_none() {
                    first_any_usable = Some(ch);
                }
                if first_psc_usable.is_none() && PSC_CHANNELS_6G.contains(&ch) {
                    first_psc_usable = Some(ch);
                }
            }
        }
    }

    info.first_usable_channel = first_psc_usable.or(first_any_usable);
    info.max_6g_width_mhz = if saw_320 {
        320
    } else if saw_160 {
        160
    } else if info.band4_present {
        80
    } else {
        0
    };
    info
}

fn parse_iw_channel_freq(trimmed: &str) -> Option<u32> {
    let rest = trimmed.strip_prefix("* ")?.trim_start();
    let bytes = rest.as_bytes();
    let mut i = 0;
    while i < bytes.len() && bytes[i].is_ascii_digit() {
        i += 1;
    }
    let freq: u32 = rest.get(..i)?.parse().ok()?;
    if bytes.get(i) == Some(&b'.') {
        i += 1;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
    }
    rest.get(i..)?.trim_start().starts_with("MHz").then_some(freq)
}

/// Checks `/proc/modules` output to determine whether `mod_name` is loaded and has no external holders.
/// 中文：解析 `/proc/modules` 输出判断指定模块是否已加载及是否存在阻止卸载的依赖模块。
#[must_use]
pub fn parse_proc_module_state(proc_modules: &str, mod_name: &str) -> (bool, bool) {
    let short_name = mod_name.strip_prefix("qca_cld3_").unwrap_or(mod_name);
    for line in proc_modules.lines() {
        let mut cols = line.split_whitespace();
        let Some(name) = cols.next() else {
            continue;
        };
        if name == mod_name || name == short_name {
            let _size = cols.next();
            let _refs = cols.next();
            let deps = cols.next().unwrap_or("-");
            let no_blocking_deps = deps == "-" || deps.is_empty();
            return (true, no_blocking_deps);
        }
    }
    (false, true)
}

#[inline(never)]
fn clean_opt(raw: Option<&str>, pred: fn(&str) -> bool) -> Option<String> {
    let s = raw?.trim();
    pred(s).then(|| s.to_owned())
}

fn is_abs_path(s: &str) -> bool {
    s.starts_with('/')
}

fn is_regdom_token(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_alphanumeric())
}

/// Evaluates raw probe evidence into a [`Probe6gReport`] with deterministic [`SupportVerdict`].
/// 中文：基于原始探测数据纯函数计算 [`Probe6gReport`] 与唯一确定性的 [`SupportVerdict`]。
#[must_use]
#[allow(clippy::too_many_arguments)]
pub fn evaluate_probe_evidence(
    executor_uid: i32,
    raw_mod_name: Option<&str>,
    raw_mod_path: Option<&str>,
    proc_modules: &str,
    raw_ini_path: Option<&str>,
    raw_ini_content: &str,
    raw_iw_phy: &str,
    raw_regdom: Option<&str>,
    bdf_present: bool,
    hostapd_path: Option<&str>,
    hostapd_cli_path: Option<&str>,
) -> Probe6gReport {
    let module_name = clean_opt(raw_mod_name, is_safe_module_name);
    let module_path = clean_opt(raw_mod_path, is_whitelisted_ko_path);
    let ini_path = clean_opt(raw_ini_path, is_whitelisted_ini_path);
    let ini_keys = if ini_path.is_some() {
        parse_qcom_ini(raw_ini_content)
    } else {
        QcomIniKeys::default()
    };
    let phy_6g = parse_iw_phy_6g(raw_iw_phy);
    let regdom_country = clean_opt(raw_regdom.map(|s| s.trim_end_matches(':')), is_regdom_token);

    let (module_loaded, no_blocking_deps) = module_name
        .as_deref()
        .map_or((false, false), |name| parse_proc_module_state(proc_modules, name));
    let module_reloadable = module_path.is_some() && (!module_loaded || no_blocking_deps);

    let is_qca = module_path.as_deref().is_some_and(|p| p.contains("qca_cld3_"))
        || ini_path
            .as_deref()
            .is_some_and(|p| p.ends_with("WCNSS_qcom_cfg.ini"));
    let driver_family = if is_qca {
        DriverFamily::QcaCld3
    } else {
        DriverFamily::Unsupported
    };

    let clean_hostapd = clean_opt(hostapd_path, is_abs_path);
    let clean_cli = clean_opt(hostapd_cli_path, is_abs_path);
    let launch_mode = match (&clean_hostapd, &clean_cli) {
        (Some(_), Some(_)) => HostapdLaunchMode::GlobalCli,
        (Some(_), None) => HostapdLaunchMode::DirectConf,
        (None, _) => HostapdLaunchMode::Unavailable,
    };

    let (verdict, reason_str) = compute_verdict(
        executor_uid,
        launch_mode,
        driver_family,
        &phy_6g,
        &ini_keys,
        module_path.is_some(),
        ini_path.is_some(),
        module_loaded,
        module_reloadable,
    );

    Probe6gReport {
        executor_uid,
        driver_family,
        module_name,
        module_path,
        module_loaded,
        module_reloadable,
        ini_path,
        ini_keys,
        phy_6g,
        regdom_country,
        bdf_present,
        hostapd_path: clean_hostapd,
        hostapd_cli_path: clean_cli,
        launch_mode,
        verdict,
        reason: reason_str.to_owned(),
    }
}

#[allow(clippy::too_many_arguments, clippy::fn_params_excessive_bools)]
fn compute_verdict(
    executor_uid: i32,
    launch_mode: HostapdLaunchMode,
    driver_family: DriverFamily,
    phy_6g: &IwPhy6gInfo,
    ini_keys: &QcomIniKeys,
    has_module_path: bool,
    has_ini_path: bool,
    module_loaded: bool,
    module_reloadable: bool,
) -> (SupportVerdict, &'static str) {
    if executor_uid != 0 {
        (SupportVerdict::RootRequired, "Root (UID 0) required")
    } else if launch_mode == HostapdLaunchMode::Unavailable {
        (SupportVerdict::Unsupported, "hostapd binary not found")
    } else if phy_6g.band4_usable_channels > 0 {
        (SupportVerdict::ReadyDirect, "6 GHz Band 4 ready")
    } else if driver_family != DriverFamily::QcaCld3 {
        (SupportVerdict::Unsupported, "Non-Qualcomm driver without Band 4")
    } else if phy_6g.band4_present && ini_keys.has_6g_sap_ready() {
        (
            SupportVerdict::NeedsRegdomOnly,
            "Band 4/INI ready; regdom switch needed",
        )
    } else if module_loaded
        && !phy_6g.band4_present
        && ini_keys.has_6g_sap_ready()
        && ini_keys.dot11d_enabled == Some(0)
    {
        (
            SupportVerdict::Unsupported,
            "INI enables 6 GHz but driver exposes no Band 4",
        )
    } else if has_module_path && has_ini_path && module_reloadable {
        (
            SupportVerdict::NeedsIniInject,
            "Qualcomm CLD3/INI ready for overlay reload",
        )
    } else if has_module_path && !module_reloadable {
        (
            SupportVerdict::Unsupported,
            "Qualcomm module has active kernel holders",
        )
    } else {
        (
            SupportVerdict::Unsupported,
            "Whitelisted Qualcomm .ko or INI not found",
        )
    }
}

/// Computes the minimal, deterministic [`InjectionPlan`] from a [`Probe6gReport`].
/// 中文：根据 [`Probe6gReport`] 与并发绕过选项纯函数计算最小差量 [`InjectionPlan`]。
#[must_use]
pub fn plan_6g_injection(report: &Probe6gReport, include_concurrency_bypass: bool) -> InjectionPlan {
    let mut patches: Vec<(&'static str, &'static str)> = Vec::new();
    if !matches!(report.ini_keys.band_capability, Some(v) if (v & 4) != 0) {
        patches.push(("BandCapability", "7"));
    }
    if report.ini_keys.indoor_channel_support != Some(1) {
        patches.push(("gindoor_channel_support", "1"));
    }
    if report.ini_keys.sap_allow_all_channel != Some(1) {
        patches.push(("gSapAllowAllChannel", "1"));
    }
    if report.ini_keys.dot11d_enabled == Some(1) || report.ini_keys.dot11d_enabled.is_none() {
        patches.push(("g11dSupportEnabled", "0"));
    }
    if include_concurrency_bypass {
        if report.ini_keys.mcc_to_scc_switch_mode != Some(0) {
            patches.push(("gWlanMccToSccSwitchMode", "0"));
        }
        if report.ini_keys.enable_sbs != Some(1) {
            patches.push(("enable_sbs", "1"));
        }
    }

    match report.verdict {
        SupportVerdict::RootRequired | SupportVerdict::Unsupported => {
            InjectionPlan::Unsupported(report.reason.clone())
        }
        SupportVerdict::ReadyDirect => {
            if include_concurrency_bypass
                && report.driver_family == DriverFamily::QcaCld3
                && !report.ini_keys.has_concurrency_bypass_ready()
            {
                build_qcom_overlay_plan(report, patches)
            } else {
                InjectionPlan::NoOp
            }
        }
        SupportVerdict::NeedsRegdomOnly => {
            if include_concurrency_bypass
                && report.driver_family == DriverFamily::QcaCld3
                && !report.ini_keys.has_concurrency_bypass_ready()
            {
                build_qcom_overlay_plan(report, patches)
            } else {
                InjectionPlan::RegdomOnly
            }
        }
        SupportVerdict::NeedsIniInject => build_qcom_overlay_plan(report, patches),
    }
}

fn build_qcom_overlay_plan(
    report: &Probe6gReport,
    patches: Vec<(&'static str, &'static str)>,
) -> InjectionPlan {
    let (Some(mod_name), Some(mod_path), Some(ini_path)) = (
        report.module_name.as_ref(),
        report.module_path.as_ref(),
        report.ini_path.as_ref(),
    ) else {
        return InjectionPlan::Unsupported(
            "Missing whitelisted Qualcomm module or INI path for injection".into(),
        );
    };
    if !report.module_reloadable {
        return InjectionPlan::Unsupported("Qualcomm module is not safely reloadable".into());
    }
    if patches.is_empty() {
        return if report.phy_6g.band4_usable_channels > 0 {
            InjectionPlan::NoOp
        } else {
            InjectionPlan::RegdomOnly
        };
    }
    InjectionPlan::QcomIniOverlay {
        module_name: mod_name.clone(),
        module_path: mod_path.clone(),
        ini_path: ini_path.clone(),
        patches,
    }
}

/// Generic read-only shell probe script (zero hardcoded chip/model names).
/// 中文：零机型/芯片硬编码的只读探测脚本，单次收集模块、INI、工具链、BDF 与监管域。
const PROBE_6G_COLLECT_CMD: &str = r#"rl(){ readlink -f "$1" 2>/dev/null||echo "$1";}
D='/vendor_dlkm/lib/modules /vendor/lib/modules /odm_dlkm/lib/modules /odm/lib/modules'
N='';MP=''
for n in $(awk '{print $1}' /proc/modules 2>/dev/null);do
case "$n" in cnss*|icnss*|rmnet*|qmi*|cfg80211|mac80211|wlan_firmware_service) continue;;esac
for d in $D;do
[ -f "$d/qca_cld3_$n.ko" ]&&N="$n"&&MP=$(rl "$d/qca_cld3_$n.ko")&&break 2
case "$n" in qca_cld3_*|wlan)
[ -f "$d/$n.ko" ]&&N="$n"&&MP=$(rl "$d/$n.ko")&&break 2
fk=$(find "$d" -maxdepth 3 -name "$n.ko" 2>/dev/null|head -n 1)
[ -n "$fk" ]&&[ -f "$fk" ]&&N="$n"&&MP=$(rl "$fk")&&break 2;;esac
done;done
if [ -z "$MP" ];then
for d in $D;do for f in "$d"/qca_cld3_*.ko "$d/wlan.ko";do
[ -f "$f" ]&&MP=$(rl "$f")&&bn="${f##*/}"&&N="${bn%.ko}"&&break 2
done;done
fi
if [ -z "$MP" ];then
f=$(find $D -maxdepth 3 \( -name 'qca_cld3_*.ko' -o -name 'wlan.ko' \) 2>/dev/null|head -n 1)
[ -n "$f" ]&&[ -f "$f" ]&&MP=$(rl "$f")&&bn="${f##*/}"&&N="${bn%.ko}"
fi
[ -z "$N" ]&&N=$(awk '$1~/^(wlan_drv_|bcmdhd|dhd|mt79|iwlwifi)/{print $1;exit}' /proc/modules 2>/dev/null)
C="${N#qca_cld3_}";F=WCNSS_qcom_cfg.ini;Q=wlan/qca_cld;P=/mnt/vendor/persist/wlan;INI=''
[ -f "$P/$F" ]&&INI=$(rl "$P/$F")
if [ -z "$INI" ];then
for d in $(tr , ' ' </sys/module/firmware_class/parameters/path 2>/dev/null);do
for p in "$d/wlan/$F" "$d/$Q/$C/$F" "$d/$F";do [ -f "$p" ]&&INI=$(rl "$p")&&break 2;done
done
fi
R="/vendor/firmware/$Q /vendor/firmware_mnt/image/$Q /odm/firmware/$Q /vendor/etc/wifi /odm/etc/wifi"
if [ -z "$INI" ]&&[ -n "$C" ];then for r in $R;do [ -f "$r/$C/$F" ]&&INI=$(rl "$r/$C/$F")&&break;done;fi
if [ -z "$INI" ];then for r in $R;do [ -f "$r/$F" ]&&INI=$(rl "$r/$F")&&break;done;fi
[ -z "$INI" ]&&p=$(find /vendor/firmware /vendor/firmware_mnt /odm/firmware "$P" /vendor/etc/wifi /odm/etc/wifi -maxdepth 5 -name "$F" 2>/dev/null|head -n 1)&&[ -n "$p" ]&&INI=$(rl "$p")
HP='';HC=''
for b in /vendor/bin/hw/hostapd /vendor/bin/hostapd /system/bin/hostapd;do [ -x "$b" ]&&HP="$b"&&break;done
for b in /vendor/bin/hostapd_cli /system/bin/hostapd_cli /vendor/bin/hw/hostapd_cli;do [ -x "$b" ]&&HC="$b"&&break;done
BDF=0;[ -n "$(find /vendor/firmware /vendor/firmware_mnt /odm/firmware -maxdepth 5 -name 'bdwlan*' 2>/dev/null|head -n 1)" ]&&BDF=1
REG=$(cmd wifi get-country-code 2>/dev/null|awk '{print $NF;exit}'|tr -cd 'A-Za-z0-9')
[ -z "$REG" ]&&REG=$(iw reg get 2>/dev/null|awk '/country /{c=$2}END{print c}'|tr -cd 'A-Za-z0-9')
printf 'MOD_NAME=%s\nMOD_PATH=%s\nINI_PATH=%s\nHOSTAPD=%s\nHOSTAPD_CLI=%s\nBDF=%s\nREG=%s\n' "$N" "$MP" "$INI" "$HP" "$HC" "$BDF" "$REG"
echo '---PROC_MODULES---';cat /proc/modules 2>/dev/null||true
echo '---INI_CONTENT---';[ -n "$INI" ]&&[ -r "$INI" ]&&cat "$INI" 2>/dev/null||true
echo '---IW_PHY---';iw phy 2>/dev/null||true"#;

/// Executes the read-only generic 6 GHz probe on `executor` and returns a typed [`Probe6gReport`].
/// 中文：在目标执行器上运行只读通用 6 GHz 探测并返回强类型 [`Probe6gReport`]。
#[must_use]
pub fn probe_6g_support(executor: &dyn PrivilegeExecutor) -> Probe6gReport {
    let uid = executor
        .exec("id -u")
        .ok()
        .and_then(|o| o.stdout.trim().parse::<i32>().ok())
        .unwrap_or(-1);
    if uid != 0 {
        return evaluate_probe_evidence(uid, None, None, "", None, "", "", None, false, None, None);
    }

    let raw = executor
        .exec(PROBE_6G_COLLECT_CMD)
        .map(|o| o.stdout)
        .unwrap_or_default();
    parse_probe_collection(uid, &raw)
}

/// Parses the sectioned output of [`PROBE_6G_COLLECT_CMD`] into a [`Probe6gReport`].
/// 中文：解析 [`PROBE_6G_COLLECT_CMD`] 的分段探测输出并生成 [`Probe6gReport`]。
#[must_use]
pub fn parse_probe_collection(executor_uid: i32, raw: &str) -> Probe6gReport {
    let (header, rest_after_mod) = raw.split_once("---PROC_MODULES---").unwrap_or((raw, ""));
    let (proc_modules, rest_after_ini) = rest_after_mod
        .split_once("---INI_CONTENT---")
        .unwrap_or((rest_after_mod, ""));
    let (ini_content, iw_phy) = rest_after_ini
        .split_once("---IW_PHY---")
        .unwrap_or((rest_after_ini, ""));

    let mut mod_name = None;
    let mut mod_path = None;
    let mut ini_path = None;
    let mut hostapd = None;
    let mut hostapd_cli = None;
    let mut bdf = false;
    let mut reg = None;

    for line in header.lines() {
        let Some((k, v)) = line.trim().split_once('=') else {
            continue;
        };
        let val = v.trim();
        let non_empty = (!val.is_empty()).then_some(val);
        match k {
            "MOD_NAME" => mod_name = non_empty,
            "MOD_PATH" => mod_path = non_empty,
            "INI_PATH" => ini_path = non_empty,
            "HOSTAPD" => hostapd = non_empty,
            "HOSTAPD_CLI" => hostapd_cli = non_empty,
            "BDF" => bdf = val == "1",
            "REG" => reg = non_empty,
            _ => {}
        }
    }

    evaluate_probe_evidence(
        executor_uid,
        mod_name,
        mod_path,
        proc_modules,
        ini_path,
        ini_content,
        iw_phy,
        reg,
        bdf,
        hostapd,
        hostapd_cli,
    )
}

impl Probe6gReport {
    /// Serializes this probe report into a compact `schema_version=1` JSON string.
    /// 中文：将 6 GHz 探测报告序列化为紧凑的 `schema_version=1` JSON 字符串。
    #[must_use]
    pub fn to_json(&self) -> String {
        let mut o = String::with_capacity(512);
        o.push_str("{\"schema_version\":1,\"executor_uid\":");
        push_i32(&mut o, self.executor_uid);
        kv_s(&mut o, "driver_family", Some(self.driver_family.key()));
        kv_s(&mut o, "module_name", self.module_name.as_deref());
        kv_s(&mut o, "module_path", self.module_path.as_deref());
        kv_b(&mut o, "module_loaded", self.module_loaded);
        kv_b(&mut o, "module_reloadable", self.module_reloadable);
        kv_s(&mut o, "ini_path", self.ini_path.as_deref());
        o.push_str(",\"ini_keys\":{\"band_capability\":");
        push_opt_u32(&mut o, self.ini_keys.band_capability);
        kv_u(
            &mut o,
            "indoor_channel_support",
            self.ini_keys.indoor_channel_support,
        );
        kv_u(
            &mut o,
            "sap_allow_all_channel",
            self.ini_keys.sap_allow_all_channel,
        );
        kv_u(&mut o, "dot11d_enabled", self.ini_keys.dot11d_enabled);
        kv_u(
            &mut o,
            "mcc_to_scc_switch_mode",
            self.ini_keys.mcc_to_scc_switch_mode,
        );
        kv_u(&mut o, "enable_sbs", self.ini_keys.enable_sbs);
        o.push('}');
        kv_b(&mut o, "band4_present", self.phy_6g.band4_present);
        kv_u(
            &mut o,
            "band4_total_channels",
            Some(u32::from(self.phy_6g.band4_total_channels)),
        );
        kv_u(
            &mut o,
            "band4_usable_channels",
            Some(u32::from(self.phy_6g.band4_usable_channels)),
        );
        kv_u(
            &mut o,
            "first_usable_channel",
            self.phy_6g.first_usable_channel.map(u32::from),
        );
        kv_u(
            &mut o,
            "max_6g_width_mhz",
            Some(u32::from(self.phy_6g.max_6g_width_mhz)),
        );
        kv_b(&mut o, "eht_6g_supported", self.phy_6g.eht_6g_supported);
        kv_s(&mut o, "regdom_country", self.regdom_country.as_deref());
        kv_b(&mut o, "bdf_present", self.bdf_present);
        kv_s(&mut o, "hostapd_path", self.hostapd_path.as_deref());
        kv_s(&mut o, "hostapd_cli_path", self.hostapd_cli_path.as_deref());
        kv_s(&mut o, "launch_mode", Some(self.launch_mode.key()));
        kv_s(&mut o, "verdict", Some(self.verdict.key()));
        kv_s(&mut o, "reason", Some(self.reason.as_str()));
        o.push('}');
        o
    }
}

#[inline(never)]
pub(crate) fn push_key(out: &mut String, k: &str) {
    out.push_str(",\"");
    out.push_str(k);
    out.push_str("\":");
}

#[inline(never)]
pub(crate) fn kv_b(out: &mut String, k: &str, v: bool) {
    push_key(out, k);
    out.push_str(if v { "true" } else { "false" });
}

#[inline(never)]
pub(crate) fn kv_u(out: &mut String, k: &str, v: Option<u32>) {
    push_key(out, k);
    push_opt_u32(out, v);
}

#[inline(never)]
pub(crate) fn kv_s(out: &mut String, k: &str, v: Option<&str>) {
    push_key(out, k);
    match v {
        Some(s) => push_escaped_str(out, s),
        None => out.push_str("null"),
    }
}

#[inline(never)]
pub(crate) fn push_u32(out: &mut String, mut v: u32) {
    let mut buf = [0u8; 10];
    let mut i = buf.len();
    loop {
        i -= 1;
        buf[i] = b'0' + u8::try_from(v % 10).unwrap_or(0);
        v /= 10;
        if v == 0 {
            break;
        }
    }
    if let Ok(s) = std::str::from_utf8(&buf[i..]) {
        out.push_str(s);
    }
}

#[inline(never)]
fn push_i32(out: &mut String, v: i32) {
    if v < 0 {
        out.push('-');
    }
    push_u32(out, v.unsigned_abs());
}

#[inline(never)]
fn push_opt_u32(out: &mut String, v: Option<u32>) {
    match v {
        Some(n) => push_u32(out, n),
        None => out.push_str("null"),
    }
}

#[inline(never)]
pub(crate) fn push_escaped_str(out: &mut String, s: &str) {
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if c < ' ' => out.push(' '),
            c => out.push(c),
        }
    }
    out.push('"');
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn parses_qcom_ini_respecting_comments_and_end_sentinel() {
        let ini = "\
# Qualcomm WCNSS config
BandCapability=3 # 2.4G+5G only
gindoor_channel_support = 0
gSapAllowAllChannel=1
g11dSupportEnabled=1
gWlanMccToSccSwitchMode=4
enable_sbs=0
END
BandCapability=7
";
        let keys = parse_qcom_ini(ini);
        assert_eq!(keys.band_capability, Some(3));
        assert_eq!(keys.indoor_channel_support, Some(0));
        assert_eq!(keys.sap_allow_all_channel, Some(1));
        assert_eq!(keys.dot11d_enabled, Some(1));
        assert_eq!(keys.mcc_to_scc_switch_mode, Some(4));
        assert_eq!(keys.enable_sbs, Some(0));
        assert!(!keys.has_6g_sap_ready());
        assert!(!keys.has_concurrency_bypass_ready());
    }

    #[test]
    fn parses_iw_phy_band4_channels_width_and_eht() {
        let wifi7_phy = "\
Wiphy phy0
\tBand 2:
\t\t* 5180 MHz [36] (20.0 dBm)
\tBand 4:
\t\tHE PHY Capabilities:
\t\t\t160 MHz in the 5 GHz band
\t\tEHT PHY Capabilities:
\t\t\t320 MHz in the 6 GHz band
\t\tFrequencies:
\t\t\t* 5955.0 MHz [1] (disabled)
\t\t\t* 5975.0 MHz [5] (24.0 dBm)
\t\t\t* 6135.0 MHz [37] (24.0 dBm)
";
        let info = parse_iw_phy_6g(wifi7_phy);
        assert!(info.band4_present);
        assert_eq!(info.band4_total_channels, 3);
        assert_eq!(info.band4_usable_channels, 2);
        assert_eq!(info.first_usable_channel, Some(5));
        assert_eq!(info.max_6g_width_mhz, 320);
        assert!(info.eht_6g_supported);

        let wifi6e_phy = "\
Wiphy phy0
\tBand 4:
\t\tHE PHY Capabilities:
\t\t\t160 MHz in the 5 GHz band
\t\tFrequencies:
\t\t\t* 6135 MHz [37] (disabled)
";
        let info6e = parse_iw_phy_6g(wifi6e_phy);
        assert!(info6e.band4_present);
        assert_eq!(info6e.band4_usable_channels, 0);
        assert_eq!(info6e.max_6g_width_mhz, 160);
        assert!(!info6e.eht_6g_supported);
    }

    #[test]
    fn enforces_strict_s4_whitelists_and_root_gate() {
        assert!(is_whitelisted_ko_path(
            "/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"
        ));
        assert!(is_whitelisted_ko_path("/vendor/lib/modules/qca_cld3_qca6490.ko"));
        assert!(!is_whitelisted_ko_path("/data/local/tmp/evil.ko"));
        assert!(!is_whitelisted_ko_path("/vendor/lib/modules/../evil.ko"));

        assert!(is_whitelisted_ini_path(
            "/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini"
        ));
        assert!(is_whitelisted_ini_path(
            "/vendor/firmware_mnt/image/wlan/qca_cld/kiwi_v2/WCNSS_qcom_cfg.ini"
        ));
        assert!(!is_whitelisted_ini_path("/data/local/tmp/WCNSS_qcom_cfg.ini"));

        let nonroot = MockExecutor::new().on_ok("id -u", "2000\n");
        let report = probe_6g_support(&nonroot);
        assert_eq!(report.verdict, SupportVerdict::RootRequired);
        assert_eq!(nonroot.commands(), vec!["id -u"]);
    }

    #[test]
    fn plans_minimal_ini_diff_and_blocks_non_qcom_without_band4() {
        let qcom = evaluate_probe_evidence(
            0,
            Some("kiwi_v2"),
            Some("/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"),
            "kiwi_v2 11534336 0 - Live 0x0 (O)\n",
            Some("/vendor/firmware_mnt/image/wlan/qca_cld/kiwi_v2/WCNSS_qcom_cfg.ini"),
            "BandCapability=3\ngSapAllowAllChannel=1\ng11dSupportEnabled=1\nEND\n",
            "Wiphy phy0\n\tBand 2:\n\t\t* 5180 MHz [36]\n",
            Some("CN"),
            true,
            Some("/vendor/bin/hw/hostapd"),
            None,
        );
        assert_eq!(qcom.driver_family, DriverFamily::QcaCld3);
        assert_eq!(qcom.launch_mode, HostapdLaunchMode::DirectConf);
        assert_eq!(qcom.verdict, SupportVerdict::NeedsIniInject);
        assert!(qcom.module_reloadable);

        let plan = plan_6g_injection(&qcom, true);
        let InjectionPlan::QcomIniOverlay {
            module_name, patches, ..
        } = plan
        else {
            panic!("expected QcomIniOverlay plan, got {plan:?}");
        };
        assert_eq!(module_name, "kiwi_v2");
        assert!(patches.contains(&("BandCapability", "7")));
        assert!(patches.contains(&("gindoor_channel_support", "1")));
        assert!(patches.contains(&("g11dSupportEnabled", "0")));
        assert!(patches.contains(&("gWlanMccToSccSwitchMode", "0")));
        assert!(patches.contains(&("enable_sbs", "1")));
        // gSapAllowAllChannel is already 1 -> omitted from minimal diff!
        assert!(!patches.iter().any(|&(k, _)| k == "gSapAllowAllChannel"));

        // Non-Qualcomm module without Band 4 must return Unsupported cleanly.
        let mtk = evaluate_probe_evidence(
            0,
            Some("wlan_drv_gen4m_6639"),
            None,
            "wlan_drv_gen4m_6639 5000000 1 conninfra, Live 0x0 (O)\n",
            None,
            "",
            "Wiphy phy0\n\tBand 2:\n\t\t* 5180 MHz [36]\n",
            Some("CN"),
            false,
            Some("/vendor/bin/hw/hostapd"),
            Some("/vendor/bin/hostapd_cli"),
        );
        assert_eq!(mtk.driver_family, DriverFamily::Unsupported);
        assert_eq!(mtk.verdict, SupportVerdict::Unsupported);
        assert!(matches!(
            plan_6g_injection(&mtk, false),
            InjectionPlan::Unsupported(_)
        ));
    }
}
