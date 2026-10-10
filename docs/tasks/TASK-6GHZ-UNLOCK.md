# 任务：OPPO Find X7 Ultra (SM8650) 6GHz Wi-Fi 7 热点解锁与国家码监管绕过 + 8 Gen 3 机型矩阵适配

> 本提示词可直接交付给任何具备终端执行能力的 AI Agent 独立执行。
> 执行前请完整阅读「第 0 节 不可违反约束」，任何违反即视为任务失败。

---

## 0. 不可违反约束（红线）

1. **合规声明**：本任务为私有设备上的射频技术可行性研究。6GHz 频段在中国大陆尚未对 Wi-Fi 分配，解锁仅限实验环境验证，产出代码须默认关闭、由用户显式开启，且 README 须保留监管风险提示。
2. **权限边界**：当前仅有 Shizuku / ADB UID 2000 (shell) 权限，**无 Root**。因此：
   - 禁止尝试 `mount`/`bind mount`/`remount` 任何分区（权限不足，浪费时间）；
   - 禁止修改 `/vendor`、`/odm`、`/system` 分区任何文件（只读评估允许）；
   - 所有 `settings put` / `cmd wifi` 改动必须**先记录原值**，任务结束或失败时一键回滚。
3. **工程红线**（合并门禁，一票否决）：
   - 业务代码禁止裸数值判断，一律走 `rust/wifi7core/src/domain` 枚举查表；
   - 厂商私有逻辑只能进 `vendor/` 适配器，编排流水线零厂商分支；
   - `cargo fmt --all -- --check`、`cargo clippy --all-targets`（pedantic warn 级，要求零告警）、`cargo test`（61 单测 + 8 doctest）必须全绿；
   - 生产路径禁止 `unwrap()`（lint deny 强制）；新文案同步 `i18n.rs` 中英穷尽 match 双表；
   - 全库代码与输出禁止 Emoji。
4. **主线保护**：在独立 git 分支（如 `exp/6ghz-unlock`）上实验；每个向量验证后必须回归 `wifi7core apply --band 5g --width 160 --sec wpa3 --be true` 并确认 `status --json` 仍报告 `phy_rate_mbps=2882`。

---

## 1. 项目背景与已验证基线

- **设备**：OPPO Find X7 Ultra（`PHY120`，SM8650 / 骁龙 8 Gen 3，FastConnect 7800 / WCN7850，驱动 `qca_cld3_wlan.ko`），ColorOS 14 / Android 14。
- **代码库**：`wifi7hotspot`，Rust 核心引擎 `rust/wifi7core`（Clean Architecture 四层：domain / orchestrator / vendor / exec，见 `docs/ARCHITECTURE.md`）。
- **已验证基线（真机实测）**：
  1. 5GHz 160MHz Wi-Fi 7 热点满血运行，`status --json` 报告 `phy_rate_mbps=2882`、`bandwidth_id=6`；
  2. ColorOS 160M 解锁路径：`settings put secure wifi_cap_center_debug_routine 101`（关为 102）；
  3. Framework overlay 已注入：`config_wifiSoftapIeee80211beSupported=true`（6G 档注入 `config_wifiSoftap6ghzSupported=true`）。
- **当前阻塞点（已收敛）**：`dumpsys wifi` 显示国家码来源 `mCountryCodeFromDriver=CN`，`SupportedChannelListIn6g=[]`。即：**CN 监管域下高通驱动 regdb 直接清空 6GHz 信道表**，Framework 层 overlay 无法填充。

## 2. 证据采集协议（任何实验前先建立基线）

每个向量执行前后，固定采集以下快照存入 `evidence/<向量名>/{before,after}/`：

```bash
adb shell "dumpsys wifi | grep -iE 'country|SupportedChannelListIn6g|mCurrentSoftApInfoMap'"
adb shell "cmd wifi get-overlay-config-values 2>/dev/null | head -30"
adb shell "iw list 2>/dev/null | grep -A5 'Frequencies:' | head -60"   # phy 层 ground truth
adb shell "getprop | grep -iE 'gsm.operator.iso|persist.sys.locale|ro.csc|region'"
adb shell "logcat -d -s Hostapd:V WifiHAL:V 2>/dev/null | tail -30"
```

判定真伪的唯一标准是 **`iw list` 与 `dumpsys wifi` 的实际输出**，不接受推断。

## 3. 攻坚向量（按 期望成功率 ÷ 成本 排序）

### 向量 A（最高优先）：国家码下压驱动层 —— `set-country-code` 通道

**假说**：CN 锁由驱动 regdb 执行；`cmd wifi set-country-code` 经 `WifiCountryCode → WifiNative → QCA vendor cmd` 下压国家码至驱动，驱动切换到 US 条目后 6GHz 信道表恢复。

```bash
adb shell "cmd wifi set-country-code US"
adb shell "settings put global wifi_country_code US"
adb shell "svc wifi disable && sleep 3 && svc wifi enable"   # 重启栈使驱动重载 regdomain
# 验证: dumpsys wifi | grep -i country 应显示 US 且来源不再是 FromDriverCN
#       iw list 6GHz 频段 (5955MHz+) 信道应出现
```

**判据**：`iw list` 出现 5955~7115 MHz 信道 且 `SupportedChannelListIn6g` 非空。
**已知失败模式**：厂商驱动忽略 SET_COUNTRY_CODE（logcat 出现 `ignore set country` 字样）→ 记录证据，转向量 B。
**回滚**：`cmd wifi set-country-code CN; settings put global wifi_country_code CN; svc wifi disable && sleep 3 && svc wifi enable`。

### 向量 B：Framework 6GHz 信道表 overlay 填充（与 A 叠加使用）

```bash
adb shell "cmd wifi force-overlay-config-value string-array config_wifiSoftap6gChannelList enabled '5,21,37,53,69,85,101,117,133,149,165,181,197,213,229'"
adb shell "cmd wifi reload-resources 2>/dev/null || svc wifi disable && sleep 3 && svc wifi enable"
```

**判据**：`get-overlay-config-values` 回显数组且 `SupportedChannelListIn6g` 填充。
**注意**：单独执行本向量大概率无效（驱动仍按 CN 清空）；它是向量 A 生效后的必要补充。

### 向量 C：ColorOS `OplusWIFICapCenterManager` routine 逆向挖掘

先验：routine `101` 开 160M、`102` 关。可能存在 6GHz 相关 routine 编号。

```bash
# 提取（UID 2000 可读 framework）
adb shell "pm path com.oplus.framework"  # 或 find /system_ext/framework -name '*oplus*'
adb pull /system_ext/framework/oplus-framework.jar work/
# 本地分析（若无 jadx：pip install androguard 后 androguard decompile，或 strings 扫描）
strings oplus-framework.jar | grep -iE 'routine|6g|320m|cap_center'
```

**产出**：routine 编号 → 语义映射表；对候选编号逐一 `settings put secure wifi_cap_center_debug_routine <N>` 实测并采集证据。**每次仅测一个编号，测后恢复 0 或原值。**

### 向量 D（仅评估，禁止实施）：regdb / 驱动层绕过

- `regdb.bin` 位于 `/odm/etc/wifi/` 或 `/vendor/etc/wifi/`，高通专有格式；
- Bind mount 需 root，**超出本任务权限边界**，仅输出《结构与可行性评估备忘录》；
- 探测只读节点：`/sys/module/qca_cld3_wlan/parameters/`、`/vendor/etc/wifi/vendor_cmd.xml`、`iwpriv` 可用性，记录可读写参数清单。

## 4. 8 Gen 3 机型矩阵适配（可行性 × 难点）

**可行性依据**：SM8650 全系共用 FastConnect 7800 / WCN7850 + `qca_cld3_wlan` 驱动栈，驱动层国家码锁定行为一致；差异集中在厂商 Framework 层——恰好是本架构 `VendorAdapter` 的扩展点。

| 机型 | 系统 | 适配可行性 | 难点 | 适配器归属 |
|---|---|---|---|---|
| OnePlus 12 / Ace 系列 | ColorOS | ★★★（直接复用） | 无，routine 码共享 | 现有 `OplusAdapter` |
| realme GT5 Pro | realme UI(ColorOS 同源) | ★★★ | detect 已含 realme 品牌 | 现有 `OplusAdapter` |
| 小米 14 系列 | HyperOS | ★★☆ | MiuiWifi 私有管理器、settings 键名不同、需实测 | 新建 `XiaomiAdapter` |
| iQOO 12 / vivo X100s | OriginOS | ★★☆ | VivoWifi 体系独立，逆向成本高 | 新建 `VivoAdapter` |
| 红魔 9 Pro / ROG 8 | 近原生 | ★★★ | 无厂商锁，直接走高通公版 | `GenericQualcommAdapter` |

**执行要求**：
1. 每接入一款机型，先采集 `DeviceInfo` 五元组（brand/model/manufacturer/soc/board）入档 `docs/devices/<model>.md`；
2. 新适配器实现 `VendorAdapter` 并注册进 `vendor/mod.rs` 的 `REGISTRY`（越具体越靠前），核心编排零改动；
3. 必须附 MockExecutor 录放单测（参考 `vendor/oplus.rs` 测试）。

## 5. 代码落地规范

成功路径沉淀至 `vendor/oplus.rs::pre_configure`（或新适配器）：
- 6GHz 解锁步骤编排为**幂等命令序列**，重复执行无副作用；
- `wifi7core apply --band 6g --width 160|320 --sec wpa3` 必须完成：overlay 注入 → 国家码下压（若向量 A 有效）→ routine 解锁（若向量 C 有效）→ bridge apply；
- `hostapd` 启动失败时必须从 logcat 提取原因并以 `OrchestratorError::Bridge` 类型化上抛，禁止静默吞错；
- i18n：新增文案同步 `i18n.rs` 的 `zh()`/`en()` 穷尽 match。

## 6. 验收标准（分层）

- **P0（必须）**：所有实验可回滚且已回滚验证；5GHz 160M 主线回归通过（`phy_rate_mbps=2882`）；全部质量门禁绿；
- **P1（核心目标）**：`iw list` 出现 6GHz 信道 且 `SupportedChannelListIn6g` 非空 且 `dumpsys wifi` 国家码为 US（非 FromDriver CN）；
- **P2（加分）**：6GHz 热点实际拉起，`mCurrentSoftApInfoMap` 频率 ≥ 5955MHz；`wifi7core apply --band 6g` 端到端通过。

## 7. 交付物

1. `evidence/` 目录：各向量 before/after 快照与结论（成功/失败 + 日志证据）；
2. Rust 补丁（独立分支 PR，过全部门禁 + 回归测试）；
3. 若全部向量失败：输出《6GHz CN 锁根因与边界分析报告》，明确阻塞层级（Framework / Driver regdb / Firmware OTP），作为后续 root 方案的设计输入。
EOF
