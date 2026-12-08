//! Transactional in-memory Qualcomm `WCNSS_qcom_cfg.ini` driver injector (Layer 3).
//!
//! Executes [`InjectionPlan`] produced by [`crate::orchestrator::probe_6g`] using strict `[S1]`
//! (UID 0), `[S4]` (whitelisted vendor `.ko`/`.ini` + read-only `tmpfs` bind-mount), and `[S7]`
//! (safe `rmmod` without `-f`, unconditional `trap` unmount, and self-healing `insmod` rollback).
//! Never writes persistent system/vendor/persist flash partitions and never loads unsigned modules.
//!
//! 中文：【第 3 层 · 编排层】高通平台通用事务化内存 INI 驱动注入器。
//! 严格遵循 `[S1]`/`[S4]`/`[S7]` 红线：仅以只读 `tmpfs` 覆盖最小差量 INI 补丁、安全重载厂商原厂
//! `.ko` 驱动、失败自动卸载并回滚原厂 Wi-Fi，绝不写闪存、绝不执行 `rmmod -f`。

use crate::exec::PrivilegeExecutor;
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::probe_6g::{
    DriverFamily, InjectionPlan, IwPhy6gInfo, Probe6gReport, SupportVerdict, is_safe_module_name,
    is_whitelisted_ini_path, is_whitelisted_ko_path, kv_b, kv_s, kv_u, parse_iw_phy_6g, plan_6g_injection,
    probe_6g_support, push_escaped_str, push_key, push_u32,
};

/// Runtime-only state file in `/dev` tracking active in-memory driver injection across this boot.
/// Format: `boot_id|mod_name|ini_path|patch_mask`.
/// 中文：位于 `/dev` 的本次开机内存注入状态标记文件，格式为 `boot_id|mod_name|ini_path|patch_mask`。
pub const INJECT_STATE_MARKER: &str = "/dev/.hu6g_inject_state";

/// Shared transactional POSIX shell body for both Qualcomm INI overlay injection (`TX_MODE=inject`)
/// and symmetric stock reload (`TX_MODE=revert`). Enforces `[S1]` UID 0, `[S4]` read-only `tmpfs`
/// bind-mount, safe `rmmod` without `-f`, unconditional `trap`, and self-healing `insmod` rollback.
/// 中文：高通 INI 内存注入与对称回滚共享的事务脚本体，统一执行 `[S1]`/`[S4]`/`[S7]` 安全红线。
const QCOM_TX_SCRIPT_BODY: &str = r#"if [ "$(id -u)" != "0" ];then echo "${TX_TAG}=ROOT_REQUIRED";exit 1;fi
ensure_wifi_on(){
for _a in 1 2 3;do
cmd wifi set-wifi-enabled enabled >/dev/null 2>&1||svc wifi enable >/dev/null 2>&1||true
for _w in 1 2 3 4 5 6 7 8 9 10 11 12;do
if cmd wifi status 2>/dev/null|grep -qi '^Wifi is enabled';then
sleep 1;cmd wifi status 2>/dev/null|grep -qi '^Wifi is enabled'&&return 0;break
fi;sleep 0.4;done;done;return 0
}
wait_wifi_off(){
cmd wifi set-wifi-enabled disabled >/dev/null 2>&1||svc wifi disable >/dev/null 2>&1||true
for _d in 1 2 3 4 5 6 7 8 9 10 11 12 13 14;do
cmd wifi status 2>/dev/null|grep -qi '^Wifi is enabled'||return 0;sleep 0.35
done;return 0
}
STAGE="/dev/hu6g_ini_stage";I="$STAGE/WCNSS_qcom_cfg.ini";WIFI_WAS_ON=0
WS=$(settings get global wifi_on 2>/dev/null|tr -cd '0-9')
if [ "$WS" = "1" ]||[ "$WS" = "2" ]||[ "$WS" = "3" ]||cmd wifi status 2>/dev/null|grep -qi '^Wifi is enabled';then WIFI_WAS_ON=1;fi
cleanup_mount(){
while grep -Fq " $ORIG " /proc/mounts 2>/dev/null;do umount "$ORIG" 2>/dev/null||umount -l "$ORIG" 2>/dev/null||break;done
grep -Fq " $STAGE " /proc/mounts 2>/dev/null&&(umount "$STAGE" 2>/dev/null||umount -l "$STAGE" 2>/dev/null||true)
rm -rf "$STAGE" 2>/dev/null||true
}
trap cleanup_mount EXIT HUP INT TERM
cleanup_mount
if [ "$TX_MODE" = "inject" ];then
mkdir -m 0700 -p "$STAGE"||{ echo "${TX_TAG}=STAGE_FAIL";exit 1;}
mount -t tmpfs -o size=64k,mode=0755 tmpfs "$STAGE"||{ echo "${TX_TAG}=MOUNT_FAIL";exit 1;}
awk "$AWK_PROG" "$ORIG" > "$I"||{ echo "${TX_TAG}=AWK_FAIL";exit 1;}
chown system:wifi "$I" 2>/dev/null||true;chmod 0644 "$I"
CTX=$(ls -Z "$ORIG" 2>/dev/null|awk '{print $1}')
case "$CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0;;esac
chcon "$CTX" "$STAGE" "$I" 2>/dev/null||true
mount -o remount,ro "$STAGE"||{ echo "${TX_TAG}=REMOUNT_RO_FAIL";exit 1;}
mount --bind "$I" "$ORIG"||{ echo "${TX_TAG}=BIND_FAIL";exit 1;}
fi
cmd wifi stop-softap >/dev/null 2>&1||true
wait_wifi_off
ip link set wlan0 down 2>/dev/null||true
RM="$MOD_NAME";grep -q "^$RM " /proc/modules 2>/dev/null||RM="${MOD_NAME#qca_cld3_}"
if grep -q "^$RM " /proc/modules 2>/dev/null;then
for _ in 1 2 3 4 5 6 7 8 9 10;do ip link set wlan0 down 2>/dev/null||true;rmmod "$RM" 2>/dev/null&&break;sleep 0.4;done
if grep -q "^$RM " /proc/modules 2>/dev/null;then
cleanup_mount;[ "$WIFI_WAS_ON" = "1" ]&&ensure_wifi_on;echo "${TX_TAG}=RMMOD_BUSY";exit 1
fi
fi
if ! insmod "$MOD";then
if [ "$TX_MODE" = "inject" ];then
cleanup_mount;insmod "$MOD" 2>/dev/null||true;[ "$WIFI_WAS_ON" = "1" ]&&ensure_wifi_on;echo "${TX_TAG}=ROLLED_BACK";exit 1
fi
echo "${TX_TAG}=INSMOD_FAIL";exit 1
fi
for _ in $(seq 1 50);do
if [ -e /sys/class/net/wlan0/ifindex ]||[ -n "$(ls -1 /sys/class/ieee80211 2>/dev/null|head -n 1)" ];then break;fi
sleep 0.2
done
cleanup_mount;trap - EXIT HUP INT TERM
if [ "$TX_MODE" = "inject" ];then
BOOT_ID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null||echo boot)
printf '%s|%s|%s|%s\n' "$BOOT_ID" "$MOD_NAME" "$ORIG" "$PATCH_MASK" > /dev/.hu6g_inject_state
if [ "$RESTORE_WIFI" = "1" ]&&[ "$WIFI_WAS_ON" = "1" ];then ensure_wifi_on;else ip link set wlan0 up 2>/dev/null||true;fi
else
rm -f /dev/.hu6g_inject_state /dev/.hu6g_kiwi_driver_ready /dev/.hu6g_concurrency_bypass_ready 2>/dev/null||true
[ "$WIFI_WAS_ON" = "1" ]&&ensure_wifi_on
fi
echo "${TX_TAG}=OK""#;

/// High-level action performed by [`inject_qcom_driver`] or [`revert_qcom_driver`].
/// 中文：[`inject_qcom_driver`] 与 [`revert_qcom_driver`] 执行后的动作结论枚举。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum InjectAction {
    /// Target 6 GHz / concurrency driver state is already satisfied; no module reload needed.
    /// 中文：目标 6 GHz 与并发状态已就绪，无需卸载或重载驱动。
    AlreadyReady,
    /// Driver and INI already support Band 4; switched kernel regdom (`US`) without reloading.
    /// 中文：驱动与 INI 已就绪，仅通过切换监管域（`US`）即解锁 6 GHz，未重载模块。
    RegdomSwitched,
    /// Mounted read-only `tmpfs` minimal INI overlay, safely reloaded vendor `.ko`, and verified.
    /// 中文：已完成只读 `tmpfs` 最小差量 INI 注入、原厂驱动安全重载与二次核验。
    Injected,
    /// Reverted any in-memory overlay and reloaded stock vendor `.ko` cleanly.
    /// 中文：已清除内存覆盖并安全重载原厂默认驱动参数。
    Reverted,
    /// Overlay `insmod` failed; auto-unmounted `tmpfs` and reloaded stock `.ko` to restore Wi-Fi.
    /// 中文：补丁态 `insmod` 失败，已自动卸载覆盖并重载原厂 `.ko` 恢复 Wi-Fi。
    RolledBack,
    /// Blocked before mutating driver state (non-Root, non-Qualcomm, active holders, or missing path).
    /// 中文：前置安全拦截（非 Root、非高通、模块被占用或缺少白名单路径），零系统改动。
    Unsupported,
}

impl InjectAction {
    /// Stable lowercase wire key for JSON output.
    /// 中文：JSON 输出使用的稳定小写标识。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::AlreadyReady => "already_ready",
            Self::RegdomSwitched => "regdom_switched",
            Self::Injected => "injected",
            Self::Reverted => "reverted",
            Self::RolledBack => "rolled_back",
            Self::Unsupported => "unsupported",
        }
    }
}

/// Structured result emitted by [`inject_qcom_driver`] and [`revert_qcom_driver`].
/// 中文：驱动注入或回滚执行后的结构化结果快照。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DriverInjectReport {
    /// Whether the requested operation achieved a valid post-condition.
    /// 中文：本次注入或回滚操作是否达成预期就绪状态。
    pub ok: bool,
    /// Action taken by the injector.
    /// 中文：注入器实际执行的动作类别。
    pub action: InjectAction,
    /// Target kernel module name, if discovered.
    /// 中文：目标内核模块名。
    pub module_name: Option<String>,
    /// Whitelist-verified vendor `.ko` path, if discovered.
    /// 中文：经白名单校验的原厂 `.ko` 路径。
    pub module_path: Option<String>,
    /// Whitelist-verified `WCNSS_qcom_cfg.ini` path, if discovered.
    /// 中文：经白名单校验的 `WCNSS_qcom_cfg.ini` 路径。
    pub ini_path: Option<String>,
    /// Minimal `key=value` patches applied in memory during this run.
    /// 中文：本次在内存中应用的最小差量 `key=value` 补丁列表。
    pub applied_patches: Vec<String>,
    /// Post-operation `iw phy` Band 4 presence.
    /// 中文：操作后 `iw phy` 是否暴露 6 GHz Band 4。
    pub band4_present: bool,
    /// Post-operation usable 6 GHz Band 4 channel count.
    /// 中文：操作后可用的 6 GHz Band 4 信道数量。
    pub band4_usable_channels: u16,
    /// Post-operation max 6 GHz width reported by `iw phy` (`320`, `160`, `80`, or `0`).
    /// 中文：操作后 `iw phy` 报告的 6 GHz 最大频宽。
    pub max_6g_width_mhz: u16,
    /// Whether automatic rollback to stock vendor `.ko` was triggered.
    /// 中文：是否触发了自动回滚原厂 `.ko` 自愈流程。
    pub rolled_back: bool,
    /// Concise human-readable reason summarizing the outcome.
    /// 中文：说明执行结果与原因的摘要文本。
    pub reason: String,
}

impl DriverInjectReport {
    /// Serializes this report into a compact `schema_version=1` JSON string.
    /// 中文：将注入器执行结果序列化为紧凑的 `schema_version=1` JSON 字符串。
    #[must_use]
    pub fn to_json(&self) -> String {
        let mut o = String::with_capacity(384);
        o.push_str("{\"schema_version\":1");
        kv_b(&mut o, "ok", self.ok);
        kv_s(&mut o, "action", Some(self.action.key()));
        kv_s(&mut o, "module_name", self.module_name.as_deref());
        kv_s(&mut o, "module_path", self.module_path.as_deref());
        kv_s(&mut o, "ini_path", self.ini_path.as_deref());
        push_key(&mut o, "applied_patches");
        o.push('[');
        for (idx, patch) in self.applied_patches.iter().enumerate() {
            if idx > 0 {
                o.push(',');
            }
            push_escaped_str(&mut o, patch);
        }
        o.push(']');
        kv_b(&mut o, "band4_present", self.band4_present);
        kv_u(
            &mut o,
            "band4_usable_channels",
            Some(u32::from(self.band4_usable_channels)),
        );
        kv_u(&mut o, "max_6g_width_mhz", Some(u32::from(self.max_6g_width_mhz)));
        kv_b(&mut o, "rolled_back", self.rolled_back);
        kv_s(&mut o, "reason", Some(self.reason.as_str()));
        o.push('}');
        o
    }
}

/// Parsed record stored inside [`INJECT_STATE_MARKER`] for the current boot.
/// 中文：当前开机周期下存储在 [`INJECT_STATE_MARKER`] 中的已注入状态记录。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct InjectStateRecord {
    /// Kernel boot UUID (`/proc/sys/kernel/random/boot_id`).
    /// 中文：当前内核开机 UUID。
    pub boot_id: String,
    /// Reloaded module name.
    /// 中文：已重载的内核模块名。
    pub module_name: String,
    /// Target INI path that was overlaid during reload.
    /// 中文：重载期间被只读覆盖的 INI 路径。
    pub ini_path: String,
    /// Comma-separated `key=value` patch mask loaded into the driver.
    /// 中文：已载入驱动的逗号分隔 `key=value` 补丁掩码。
    pub patch_mask: String,
}

impl InjectStateRecord {
    /// Returns whether every requested `(key, value)` patch is already active in this state record.
    /// 中文：判断请求的每一项 `(key, value)` 补丁是否均已被当前开机注入记录覆盖。
    #[must_use]
    pub fn covers_patches(&self, patches: &[(&str, &str)]) -> bool {
        patches.iter().all(|&(k, v)| {
            self.patch_mask
                .split(',')
                .any(|entry| entry.split_once('=').is_some_and(|(ek, ev)| ek == k && ev == v))
        })
    }
}

/// Parses current boot ID and [`INJECT_STATE_MARKER`] output; returns `None` if missing or stale.
/// 中文：解析当前开机 ID 与 [`INJECT_STATE_MARKER`] 内容，若不存在或跨重启失效则返回 `None`。
#[must_use]
pub fn parse_inject_state(raw: &str) -> Option<InjectStateRecord> {
    let (boot_part, state_part) = raw.split_once("---STATE---")?;
    let current_boot = boot_part.trim();
    let line = state_part.trim();
    if current_boot.is_empty() || line.is_empty() {
        return None;
    }
    let mut parts = line.split('|');
    let boot_id = parts.next()?.trim();
    let module_name = parts.next()?.trim();
    let ini_path = parts.next()?.trim();
    let patch_mask = parts.next()?.trim();
    if parts.next().is_some()
        || boot_id != current_boot
        || !is_safe_module_name(module_name)
        || !is_whitelisted_ini_path(ini_path)
    {
        return None;
    }
    Some(InjectStateRecord {
        boot_id: boot_id.to_owned(),
        module_name: module_name.to_owned(),
        ini_path: ini_path.to_owned(),
        patch_mask: patch_mask.to_owned(),
    })
}

/// Reads active in-memory injection state from the target executor for the current boot.
/// 中文：从目标执行器读取本次开机周期下已生效的内存注入状态。
#[must_use]
pub fn read_inject_state(executor: &dyn PrivilegeExecutor) -> Option<InjectStateRecord> {
    let out = executor
        .exec("cat /proc/sys/kernel/random/boot_id 2>/dev/null; echo '---STATE---'; cat /dev/.hu6g_inject_state 2>/dev/null || true")
        .ok()?;
    parse_inject_state(&out.stdout)
}

/// Builds a canonical comma-separated `key=value` mask from minimal INI patches.
/// 中文：将最小差量 INI 补丁序列化为规范的逗号分隔 `key=value` 掩码。
#[must_use]
pub fn format_patch_mask(patches: &[(&str, &str)]) -> String {
    let mut items: Vec<String> = patches.iter().map(|&(k, v)| format!("{k}={v}")).collect();
    items.sort();
    items.dedup();
    items.join(",")
}

/// Generates a minimal-diff POSIX `awk` program updating ONLY the specified `(key, value)` pairs
/// in `WCNSS_qcom_cfg.ini` while preserving all other vendor keys, comments, and `END` sentinel.
///
/// 中文：生成仅修改指定 `(key, value)` 键值的最小差量 POSIX `awk` 程序，完整保留原厂其余参数、注释与 `END` 尾标。
///
/// # Errors
/// Returns [`OrchestratorError::RadioVerification`] if `patches` is empty or contains non-alphanumeric keys/values.
pub fn build_patch_awk_program(patches: &[(&str, &str)]) -> Result<String, OrchestratorError> {
    if patches.is_empty() {
        return Err(OrchestratorError::RadioVerification(
            "INI patch list must not be empty".into(),
        ));
    }
    let mut rules = String::with_capacity(patches.len() * 72 + 128);
    let mut missing = String::with_capacity(patches.len() * 48);
    for (idx, &(key, val)) in patches.iter().enumerate() {
        if key.is_empty()
            || !key.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
            || val.is_empty()
            || !val.bytes().all(|b| b.is_ascii_digit())
        {
            return Err(OrchestratorError::RadioVerification(
                "Unsafe INI patch key or value".into(),
            ));
        }
        let idx_u32 = u32::try_from(idx).unwrap_or(0);
        rules.push_str("/^");
        rules.push_str(key);
        rules.push_str("[ \\t]*=/{print \"");
        rules.push_str(key);
        rules.push('=');
        rules.push_str(val);
        rules.push_str("\";p");
        push_u32(&mut rules, idx_u32);
        rules.push_str("=1;next}");

        missing.push_str("if(!p");
        push_u32(&mut missing, idx_u32);
        missing.push_str(")print \"");
        missing.push_str(key);
        missing.push('=');
        missing.push_str(val);
        missing.push_str("\";");
    }
    rules.push_str("/^END[ \\t]*$/{");
    rules.push_str(&missing);
    rules.push_str("print \"END\";e=1;next}{print}END{if(!e){");
    rules.push_str(&missing);
    rules.push_str("}}");
    Ok(rules)
}

fn assemble_tx_script(
    is_inject: bool,
    module_name: &str,
    module_path: &str,
    ini_path: &str,
    patch_mask: &str,
    restore_wifi: bool,
    awk_prog: &str,
) -> String {
    let (mode, tag) = if is_inject {
        ("inject", "INJECT_RESULT")
    } else {
        ("revert", "REVERT_RESULT")
    };
    let mut s = String::with_capacity(QCOM_TX_SCRIPT_BODY.len() + awk_prog.len() + 256);
    for &(k, v) in &[
        ("TX_MODE", mode),
        ("TX_TAG", tag),
        ("ORIG", ini_path),
        ("MOD", module_path),
        ("MOD_NAME", module_name),
        ("PATCH_MASK", patch_mask),
        ("RESTORE_WIFI", if restore_wifi { "1" } else { "0" }),
    ] {
        s.push_str(k);
        s.push_str("=\"");
        s.push_str(v);
        s.push_str("\"\n");
    }
    s.push_str("AWK_PROG='");
    s.push_str(awk_prog);
    s.push_str("'\n");
    s.push_str(QCOM_TX_SCRIPT_BODY);
    s
}

/// Builds the transactional read-only `tmpfs` overlay + safe `rmmod`/`insmod` + self-healing
/// rollback script for a validated Qualcomm CLD3 driver target.
///
/// 中文：为通过 `[S4]` 白名单校验的高通 CLD3 目标生成事务化只读 `tmpfs` 覆盖、安全重载与失败自愈回滚脚本。
///
/// # Errors
/// Returns [`OrchestratorError::RadioVerification`] if module name, `.ko` path, `.ini` path, or patches fail validation.
pub fn build_qcom_overlay_reload_script(
    module_name: &str,
    module_path: &str,
    ini_path: &str,
    patches: &[(&str, &str)],
    restore_wifi_after: bool,
    state_mask: &str,
) -> Result<String, OrchestratorError> {
    if !is_safe_module_name(module_name)
        || !is_whitelisted_ko_path(module_path)
        || !is_whitelisted_ini_path(ini_path)
        || !state_mask
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'=' | b','))
    {
        return Err(OrchestratorError::RadioVerification(
            "Driver injection target failed [S4] whitelist validation".into(),
        ));
    }
    let awk_prog = build_patch_awk_program(patches)?;
    Ok(assemble_tx_script(
        true,
        module_name,
        module_path,
        ini_path,
        state_mask,
        restore_wifi_after,
        &awk_prog,
    ))
}

/// Builds the symmetric rollback script that unmounts any residual overlay, safely reloads the
/// stock vendor `.ko`, clears runtime injection markers, and restores Wi-Fi if previously enabled.
///
/// 中文：生成对称回滚脚本：卸载残留挂载、安全重载原厂未修改 `.ko`、清理运行态状态标记并按需恢复 Wi-Fi。
///
/// # Errors
/// Returns [`OrchestratorError::RadioVerification`] if module name, `.ko` path, or `.ini` path fail `[S4]` validation.
pub fn build_qcom_revert_script(
    module_name: &str,
    module_path: &str,
    ini_path: &str,
) -> Result<String, OrchestratorError> {
    if !is_safe_module_name(module_name)
        || !is_whitelisted_ko_path(module_path)
        || !is_whitelisted_ini_path(ini_path)
    {
        return Err(OrchestratorError::RadioVerification(
            "Driver revert target failed [S4] whitelist validation".into(),
        ));
    }
    Ok(assemble_tx_script(
        false,
        module_name,
        module_path,
        ini_path,
        "",
        true,
        "",
    ))
}

/// Applies the `US` regulatory domain in memory and polls `iw phy` until Band 4 unlocks (or times out).
/// 中文：在内存中切换 `US` 监管域并轮询 `iw phy` 核验 6 GHz Band 4 可用信道。
#[must_use]
pub fn apply_regdom_us(executor: &dyn PrivilegeExecutor) -> IwPhy6gInfo {
    executor.exec_quiet(
        "ip link set wlan0 up 2>/dev/null || true; \
         cmd wifi force-country-code enabled US 2>/dev/null || true; \
         iw reg set US 2>/dev/null || true; \
         touch /dev/.hu6g_country_forced 2>/dev/null || true",
    );
    let mut latest = IwPhy6gInfo::default();
    for attempt in 0..8 {
        if attempt == 3 {
            executor.exec_quiet(
                "{ cmd wifi set-wifi-enabled enabled; ip link set wlan0 up; cmd wifi force-country-code enabled US; iw reg set US; } 2>/dev/null || true",
            );
        }
        let raw = executor
            .exec("iw phy 2>/dev/null")
            .map(|o| o.stdout)
            .unwrap_or_default();
        latest = parse_iw_phy_6g(&raw);
        if latest.band4_usable_channels > 0 {
            return latest;
        }
        std::thread::sleep(std::time::Duration::from_millis(400));
    }
    latest
}

/// Runs the full generic Qualcomm 6 GHz driver readiness pipeline starting from a fresh [`probe_6g_support`].
/// 中文：执行完整的“只读探测 → 规划 → 幂等校验 → 事务化内存注入 → 二次 `iw phy` 核验”高通驱动就绪流程。
#[must_use]
pub fn inject_qcom_driver(
    include_concurrency_bypass: bool,
    restore_wifi_after: bool,
    executor: &dyn PrivilegeExecutor,
) -> DriverInjectReport {
    let probe = probe_6g_support(executor);
    inject_from_probe(&probe, include_concurrency_bypass, restore_wifi_after, executor)
}

/// Executes driver injection from an already-collected [`Probe6gReport`] (avoids redundant probes).
/// 中文：基于已采集的 [`Probe6gReport`] 执行驱动注入或监管域解锁，避免重复探测开销。
#[must_use]
pub fn inject_from_probe(
    probe: &Probe6gReport,
    include_concurrency_bypass: bool,
    restore_wifi_after: bool,
    executor: &dyn PrivilegeExecutor,
) -> DriverInjectReport {
    if probe.verdict == SupportVerdict::RootRequired {
        return make_report(
            probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            probe.reason.clone(),
        );
    }

    let plan = plan_6g_injection(probe, include_concurrency_bypass);
    match plan {
        InjectionPlan::NoOp => make_report(
            probe,
            true,
            InjectAction::AlreadyReady,
            Vec::new(),
            false,
            "6 GHz Band 4 and driver settings already ready".into(),
        ),
        InjectionPlan::RegdomOnly => {
            let phy = apply_regdom_us(executor);
            let ok = phy.band4_usable_channels > 0;
            let mut report = make_report(
                probe,
                ok,
                if ok {
                    InjectAction::RegdomSwitched
                } else {
                    InjectAction::Unsupported
                },
                Vec::new(),
                false,
                if ok {
                    "Switched regdom to US and unlocked 6 GHz Band 4 without reloading driver".into()
                } else {
                    "Regdom switch to US did not unlock usable 6 GHz channels".into()
                },
            );
            report.band4_present = phy.band4_present;
            report.band4_usable_channels = phy.band4_usable_channels;
            report.max_6g_width_mhz = phy.max_6g_width_mhz;
            report
        }
        InjectionPlan::Unsupported(reason) => {
            make_report(probe, false, InjectAction::Unsupported, Vec::new(), false, reason)
        }
        InjectionPlan::QcomIniOverlay {
            module_name,
            module_path,
            ini_path,
            patches,
        } => execute_overlay_plan(
            probe,
            &module_name,
            &module_path,
            &ini_path,
            &patches,
            include_concurrency_bypass,
            restore_wifi_after,
            executor,
        ),
    }
}

fn try_reuse_active_injection(
    probe: &Probe6gReport,
    module_name: &str,
    ini_path: &str,
    patches: &[(&str, &str)],
    include_concurrency_bypass: bool,
    executor: &dyn PrivilegeExecutor,
) -> Option<DriverInjectReport> {
    if !probe.module_loaded {
        return None;
    }
    let existing = read_inject_state(executor)?;
    if existing.module_name != module_name
        || existing.ini_path != ini_path
        || !existing.covers_patches(patches)
    {
        return None;
    }
    if probe.phy_6g.band4_usable_channels > 0 {
        return Some(make_report(
            probe,
            true,
            InjectAction::AlreadyReady,
            Vec::new(),
            false,
            "In-memory driver INI injection already active for this boot".into(),
        ));
    }
    let phy = apply_regdom_us(executor);
    let ok = phy.band4_usable_channels > 0 || include_concurrency_bypass;
    let mut rep = make_report(
        probe,
        ok,
        if ok {
            InjectAction::RegdomSwitched
        } else {
            InjectAction::Unsupported
        },
        Vec::new(),
        false,
        if ok {
            "Active in-memory injection verified; regdom US unlocked Band 4".into()
        } else {
            "In-memory injection active, but Band 4 remains unavailable after regdom US".into()
        },
    );
    rep.band4_present = phy.band4_present;
    rep.band4_usable_channels = phy.band4_usable_channels;
    rep.max_6g_width_mhz = phy.max_6g_width_mhz;
    Some(rep)
}

#[allow(clippy::too_many_arguments)]
fn execute_overlay_plan(
    probe: &Probe6gReport,
    module_name: &str,
    module_path: &str,
    ini_path: &str,
    patches: &[(&str, &str)],
    include_concurrency_bypass: bool,
    restore_wifi_after: bool,
    executor: &dyn PrivilegeExecutor,
) -> DriverInjectReport {
    if let Some(reused) = try_reuse_active_injection(
        probe,
        module_name,
        ini_path,
        patches,
        include_concurrency_bypass,
        executor,
    ) {
        return reused;
    }
    let patch_list: Vec<String> = patches.iter().map(|&(k, v)| format!("{k}={v}")).collect();
    let patch_mask = format_patch_mask(patches);

    let script = match build_qcom_overlay_reload_script(
        module_name,
        module_path,
        ini_path,
        patches,
        restore_wifi_after,
        &patch_mask,
    ) {
        Ok(s) => s,
        Err(err) => {
            return make_report(
                probe,
                false,
                InjectAction::Unsupported,
                Vec::new(),
                false,
                err.to_string(),
            );
        }
    };

    let output = match executor.exec(&script) {
        Ok(o) => o,
        Err(err) => {
            return make_report(
                probe,
                false,
                InjectAction::Unsupported,
                Vec::new(),
                false,
                format!("Driver reload command execution failed: {err}"),
            );
        }
    };

    if output.stdout.contains("INJECT_RESULT=ROLLED_BACK") {
        return make_report(
            probe,
            false,
            InjectAction::RolledBack,
            Vec::new(),
            true,
            "Patched insmod failed; unmounted tmpfs and reloaded stock vendor driver".into(),
        );
    }
    if output.stdout.contains("INJECT_RESULT=RMMOD_BUSY") {
        return make_report(
            probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            "Kernel module remained busy during safe rmmod; turn off Wi-Fi and retry".into(),
        );
    }
    if !output.success() || !output.stdout.contains("INJECT_RESULT=OK") {
        let detail = output.stderr.trim();
        let reason = if detail.is_empty() {
            "In-memory Qualcomm INI overlay reload did not complete".into()
        } else {
            format!("In-memory Qualcomm INI overlay reload failed: {detail}")
        };
        return make_report(probe, false, InjectAction::Unsupported, Vec::new(), false, reason);
    }

    // Post-reload verification: apply US regdom and re-sample `iw phy` Band 4.
    let phy = apply_regdom_us(executor);
    let ok = phy.band4_usable_channels > 0 || include_concurrency_bypass;
    let reason = if phy.band4_usable_channels > 0 {
        "In-memory Qualcomm INI injected and 6 GHz Band 4 verified".into()
    } else if include_concurrency_bypass {
        "In-memory concurrency bypass INI injected".into()
    } else if phy.band4_present {
        "INI injected and Band 4 appeared, but regdom still disables channels".into()
    } else {
        "INI injected and reloaded, but hardware/BDF exposes no 6 GHz Band 4".into()
    };

    let mut report = make_report(probe, ok, InjectAction::Injected, patch_list, false, reason);
    report.band4_present = phy.band4_present;
    report.band4_usable_channels = phy.band4_usable_channels;
    report.max_6g_width_mhz = phy.max_6g_width_mhz;
    report
}

/// Reverts any in-memory Qualcomm INI injection by safely reloading the unmodified stock `.ko`.
/// 中文：安全重载未修改的厂商原厂 `.ko` 以清除内存态 INI 注入并恢复默认驱动参数。
#[must_use]
pub fn revert_qcom_driver(executor: &dyn PrivilegeExecutor) -> DriverInjectReport {
    let probe = probe_6g_support(executor);
    if probe.verdict == SupportVerdict::RootRequired {
        return make_report(
            &probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            probe.reason.clone(),
        );
    }
    if probe.driver_family != DriverFamily::QcaCld3 {
        return make_report(
            &probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            "Revert applies only to Qualcomm CLD3 drivers".into(),
        );
    }
    let (Some(mod_name), Some(mod_path), Some(ini_path)) = (
        probe.module_name.as_deref(),
        probe.module_path.as_deref(),
        probe.ini_path.as_deref(),
    ) else {
        return make_report(
            &probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            "Whitelisted Qualcomm module or INI path not found for revert".into(),
        );
    };

    let script = match build_qcom_revert_script(mod_name, mod_path, ini_path) {
        Ok(s) => s,
        Err(err) => {
            return make_report(
                &probe,
                false,
                InjectAction::Unsupported,
                Vec::new(),
                false,
                err.to_string(),
            );
        }
    };
    let output = match executor.exec(&script) {
        Ok(o) => o,
        Err(err) => {
            return make_report(
                &probe,
                false,
                InjectAction::Unsupported,
                Vec::new(),
                false,
                format!("Driver revert execution failed: {err}"),
            );
        }
    };
    if !output.success() || !output.stdout.contains("REVERT_RESULT=OK") {
        return make_report(
            &probe,
            false,
            InjectAction::Unsupported,
            Vec::new(),
            false,
            "Failed to safely reload stock Qualcomm driver during revert".into(),
        );
    }

    let phy_raw = executor
        .exec("iw phy 2>/dev/null")
        .map(|o| o.stdout)
        .unwrap_or_default();
    let phy = parse_iw_phy_6g(&phy_raw);
    let mut rep = make_report(
        &probe,
        true,
        InjectAction::Reverted,
        Vec::new(),
        false,
        "Reverted in-memory INI overlay and reloaded stock vendor driver".into(),
    );
    rep.band4_present = phy.band4_present;
    rep.band4_usable_channels = phy.band4_usable_channels;
    rep.max_6g_width_mhz = phy.max_6g_width_mhz;
    rep
}

fn make_report(
    probe: &Probe6gReport,
    ok: bool,
    action: InjectAction,
    applied_patches: Vec<String>,
    rolled_back: bool,
    reason: String,
) -> DriverInjectReport {
    DriverInjectReport {
        ok,
        action,
        module_name: probe.module_name.clone(),
        module_path: probe.module_path.clone(),
        ini_path: probe.ini_path.clone(),
        applied_patches,
        band4_present: probe.phy_6g.band4_present,
        band4_usable_channels: probe.phy_6g.band4_usable_channels,
        max_6g_width_mhz: probe.phy_6g.max_6g_width_mhz,
        rolled_back,
        reason,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::{Output, mock::MockExecutor};
    use crate::orchestrator::probe_6g::evaluate_probe_evidence;

    #[test]
    fn builds_minimal_diff_awk_program_and_rejects_unsafe_tokens() {
        let prog = build_patch_awk_program(&[("BandCapability", "7"), ("g11dSupportEnabled", "0")])
            .expect("valid patch list");
        assert!(prog.contains("/^BandCapability[ \\t]*=/"));
        assert!(prog.contains("/^g11dSupportEnabled[ \\t]*=/"));
        assert!(!prog.contains("gSapAllowAllChannel"));
        assert!(!prog.contains("enable_sbs"));

        assert!(build_patch_awk_program(&[]).is_err());
        assert!(build_patch_awk_program(&[("Bad;Key", "1")]).is_err());
        assert!(build_patch_awk_program(&[("BandCapability", "7;id")]).is_err());
    }

    #[test]
    #[cfg(unix)]
    fn generated_scripts_pass_sh_syntax_and_awk_preserves_other_ini_keys() {
        use std::process::Command;

        let patches = [("BandCapability", "7"), ("enable_sbs", "1")];
        let reload = build_qcom_overlay_reload_script(
            "qca_cld3_kiwi_v2",
            "/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko",
            "/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini",
            &patches,
            true,
            &format_patch_mask(&patches),
        )
        .expect("reload script");
        assert!(reload.contains("mount -o remount,ro"));
        assert!(!reload.contains("rmmod -f"));
        assert!(reload.contains("${TX_TAG}=ROLLED_BACK"));

        let check_reload = Command::new("sh")
            .args(["-n", "-c", &reload])
            .output()
            .expect("sh -n reload");
        assert!(
            check_reload.status.success(),
            "reload script sh -n failed: {}",
            String::from_utf8_lossy(&check_reload.stderr)
        );

        let revert = build_qcom_revert_script(
            "qca_cld3_kiwi_v2",
            "/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko",
            "/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini",
        )
        .expect("revert script");
        assert!(!revert.contains("rmmod -f"));
        let check_revert = Command::new("sh")
            .args(["-n", "-c", &revert])
            .output()
            .expect("sh -n revert");
        assert!(
            check_revert.status.success(),
            "revert script sh -n failed: {}",
            String::from_utf8_lossy(&check_revert.stderr)
        );

        // Execute generated awk on sample INI and verify minimal-diff behavior.
        let awk_prog = build_patch_awk_program(&patches).expect("awk");
        let sample_ini = "gCustomVendorKey=42\nBandCapability=3\ngSapAllowAllChannel=1\nEND\n";
        let mut child = Command::new("awk")
            .arg(&awk_prog)
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .spawn()
            .expect("spawn awk");
        {
            use std::io::Write;
            child
                .stdin
                .as_mut()
                .expect("awk stdin")
                .write_all(sample_ini.as_bytes())
                .expect("write sample ini");
        }
        let out = child.wait_with_output().expect("awk output");
        assert!(out.status.success());
        let rendered = String::from_utf8_lossy(&out.stdout);
        assert!(rendered.contains("gCustomVendorKey=42\n"));
        assert!(rendered.contains("BandCapability=7\n"));
        assert!(!rendered.contains("BandCapability=3"));
        assert!(rendered.contains("gSapAllowAllChannel=1\n"));
        assert!(rendered.contains("enable_sbs=1\nEND\n"));
    }

    #[test]
    fn parses_boot_scoped_inject_state_and_detects_patch_coverage() {
        let raw = "boot-uuid-123\n---STATE---\nboot-uuid-123|qca_cld3_kiwi_v2|/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini|enable_sbs=1,gWlanMccToSccSwitchMode=0\n";
        let rec = parse_inject_state(raw).expect("matching boot state");
        assert!(rec.covers_patches(&[("enable_sbs", "1")]));
        assert!(rec.covers_patches(&[("gWlanMccToSccSwitchMode", "0"), ("enable_sbs", "1")]));
        assert!(!rec.covers_patches(&[("BandCapability", "7")]));

        // Stale state from a previous boot must be ignored.
        let stale = "boot-uuid-999\n---STATE---\nboot-uuid-123|qca_cld3_kiwi_v2|/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini|enable_sbs=1\n";
        assert!(parse_inject_state(stale).is_none());
    }

    #[test]
    fn injector_handles_regdom_only_overlay_success_rollback_and_busy_rmmod() {
        // 1. RegdomOnly -> switches US without touching module.
        let regdom_probe = evaluate_probe_evidence(
            0,
            Some("qca_cld3_kiwi_v2"),
            Some("/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"),
            "qca_cld3_kiwi_v2 12468224 0 - Live 0x0 (O)\n",
            Some("/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini"),
            "BandCapability=7\ngindoor_channel_support=1\ngSapAllowAllChannel=1\ng11dSupportEnabled=0\nEND\n",
            "Wiphy phy0\n\tBand 4:\n\t\tEHT PHY Capabilities:\n\t\t\t320 MHz in the 6 GHz band\n\t\t* 6135 MHz [37] (disabled)\n",
            Some("CN"),
            true,
            Some("/vendor/bin/hw/hostapd"),
            Some("/vendor/bin/hostapd_cli"),
        );
        let regdom_exec = MockExecutor::new().on_ok(
            "iw phy 2>/dev/null",
            "Wiphy phy0\n\tBand 4:\n\t\tEHT PHY Capabilities:\n\t\t\t320 MHz in the 6 GHz band\n\t\t* 6135 MHz [37] (24.0 dBm)\n",
        );
        let regdom_rep = inject_from_probe(&regdom_probe, false, true, &regdom_exec);
        assert!(regdom_rep.ok);
        assert_eq!(regdom_rep.action, InjectAction::RegdomSwitched);
        assert_eq!(regdom_rep.band4_usable_channels, 1);
        assert!(!regdom_exec.commands().iter().any(|c| c.contains("insmod")));

        // 2. Overlay reload -> verifies post-reload Band 4 and JSON serialization.
        let locked_probe = evaluate_probe_evidence(
            0,
            Some("qca_cld3_kiwi_v2"),
            Some("/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"),
            "qca_cld3_kiwi_v2 12468224 0 - Live 0x0 (O)\n",
            Some("/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini"),
            "BandCapability=3\ngSapAllowAllChannel=1\ng11dSupportEnabled=1\nEND\n",
            "Wiphy phy0\n\tBand 2:\n\t\t* 5180 MHz [36] (20.0 dBm)\n",
            Some("CN"),
            true,
            Some("/vendor/bin/hw/hostapd"),
            Some("/vendor/bin/hostapd_cli"),
        );
        let reload_prefix = "TX_MODE=\"inject\"";
        let ok_exec = MockExecutor::new()
            .on_ok(reload_prefix, "INJECT_RESULT=OK\n")
            .on_ok(
                "iw phy 2>/dev/null",
                "Wiphy phy0\n\tBand 4:\n\t\tEHT PHY Capabilities:\n\t\t\t320 MHz in the 6 GHz band\n\t\t* 6135 MHz [37] (24.0 dBm)\n",
            );
        let ok_rep = inject_from_probe(&locked_probe, false, true, &ok_exec);
        assert!(ok_rep.ok);
        assert_eq!(ok_rep.action, InjectAction::Injected);
        assert_eq!(ok_rep.band4_usable_channels, 1);
        assert!(ok_rep.applied_patches.contains(&"BandCapability=7".to_string()));
        assert!(
            !ok_rep
                .applied_patches
                .iter()
                .any(|p| p.starts_with("gSapAllowAllChannel"))
        );
        let json = ok_rep.to_json();
        assert!(json.contains("\"schema_version\":1"));
        assert!(json.contains("\"action\":\"injected\""));

        // 3. Patched insmod failure triggers self-healing rollback report.
        let rollback_exec = MockExecutor::new().on(
            reload_prefix,
            Output {
                status: 1,
                stdout: "INJECT_RESULT=ROLLED_BACK\n".into(),
                stderr: String::new(),
            },
        );
        let rb_rep = inject_from_probe(&locked_probe, false, true, &rollback_exec);
        assert!(!rb_rep.ok);
        assert_eq!(rb_rep.action, InjectAction::RolledBack);
        assert!(rb_rep.rolled_back);

        // 4. Busy rmmod fails safely without rmmod -f.
        let busy_exec = MockExecutor::new().on(
            reload_prefix,
            Output {
                status: 1,
                stdout: "INJECT_RESULT=RMMOD_BUSY\n".into(),
                stderr: String::new(),
            },
        );
        let busy_rep = inject_from_probe(&locked_probe, false, true, &busy_exec);
        assert!(!busy_rep.ok);
        assert_eq!(busy_rep.action, InjectAction::Unsupported);
        assert!(!busy_rep.rolled_back);
    }
}
