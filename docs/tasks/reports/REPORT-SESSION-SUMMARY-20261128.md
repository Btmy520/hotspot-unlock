# REPORT: 2026-11-25 ~ 11-28 会话工程成果、安全加固、射频技术纪要与架构整理

- **日期**：2026-11-28（Asia/Shanghai）
- **设备**：`PHY120`（OPPO Find X7 Ultra · Snapdragon 8 Gen 3 · FastConnect 7800 `qca_cld3_kiwi_v2` · Android 16 / ColorOS）
- **版本 / 分支**：`1.10.0`（`versionCode 13`） · 分支 `dev`（同步 `feature/6ghz-standalone-hotspot`）
- **覆盖提交**：`6d1d0ce` → `6f0203e`（及本轮架构与文档同步提交）
- **证据级别**：`L2 / L3 / L4`（含宿主全量单测、R8 Release 构建与原签名真机覆盖安装、真机 `6 GHz 320 MHz + STA` 并发启动与日志核验；多射频双 AP 保留为休眠门禁）

---

## 一、本轮交付总览（Commits `6d1d0ce` → `6f0203e`）

| 提交 | 主题 | 关键改动与验证结论 | 主要涉及文件 |
|---|---|---|---|
| `6d1d0ce` | 修复 6 GHz 转发守护脚本语法崩溃 | 修复 `hu6g_forwarding_daemon.sh` 嵌套 `EOF` heredoc 碰撞导致的 `/system/bin/sh: syntax error: unexpected 'done'`；隔离定界符为 `HU6G_DAEMON_EOF` / `HU6G_CONF_EOF`，新增 `/bin/sh -n` 静态校验单测 | `rust/wifi7core/src/orchestrator/standalone_6g.rs` |
| `255c5ec` → `f880300` | Classic 底部导航栏精修 | 保持 Classic `FloatingDock` 为整体统一胶囊外观，激活项标签于右侧展示并在 2.2 s 静止后平滑自动收起 | `app/src/main/java/com/btmy/wifi7hotspot/ui/navigation/FloatingDock.kt` |
| `975b6e0` | Root STA+AP 并发限制绕过开关 | 在 Settings 新增「STA+AP 并发限制绕过（Root 实验）」开关：内存 `tmpfs` 只读 bind-mount 注入 `gWlanMccToSccSwitchMode=0`、`enable_sbs=1`、`g11dSupportEnabled=0`、`BandCapability=7`、`gindoor_channel_support=1`、`gSapAllowAllChannel=1`；上游 NAT 探测切换至 `ip route get 223.5.5.5`；移除顶部冗余快速切换条。`PHY120` 实测 `wlan0`（STA）与 `swlan0`（6 GHz 320 MHz AP）并发运行 | `RegulatoryUnlockHelper.kt`、`HomeScreen.kt`、`HotspotBackendController.kt`、`standalone_6g.rs` |
| `d74c782` | ColorOS Wi-Fi 竞态修复与 Root 安全加固 | 新增 `wait_wifi_off` 与带 1 s 二次复检的 `ensure_wifi_on`，消除 ColorOS `ActiveModeWarden` 在 `rmmod/insmod` 与射频应用后的异步关闭竞态；将 6 GHz Root 运行时、守护脚本与日志迁入 `0700 root:root /dev/hu6g_rt`（`umask 0077`，hostapd 配置 `0640 root:wifi`）；为 `.ko` 与 `.ini` 路径增加 `dm-verity` 正则白名单；清理过期分支并将 `app/.idea/` 纳入 `.gitignore` | `RegulatoryUnlockHelper.kt`、`standalone_6g.rs`、`.gitignore` |
| `56acd09` | 无 Root 动态隐藏特权 UI 与可选三双频方案初版 | **无 Root 权限动态收缩**：未验证 Root 时，Profiles 频段胶囊自动收缩为 **`2.4 GHz / 5 GHz` 两段胶囊**，Settings 自动隐藏「6 GHz 监管区解锁」「STA+AP 并发绕过」及代际选择器中的 `Wi-Fi 6E`，并将 `Wi-Fi 7` 摘要调整为 `2.4 / 5 GHz · 160 MHz · 2882 Mbps`，残留草稿自动回落至 5 GHz；同时构建可选 `2.4+5G` / `2.4+6G` / `5+6G` 多射频双 AP 初版 | `RadioDraftPolicy.kt`、`RadioDraftStore.kt`、`HomeScreen.kt`、`SignalHero.kt`、`HotspotApp.kt`、`MultiBandHotspotHelper.kt`、`ui_home.xml` |
| `9ca0a1d` | 多射频双 AP 故障定位与 L3 双子网重构 | 实机排查三套双频方案首链失败根因：L2 `bridge=hu_br0` 导致 `cfg80211_change_iface -EBUSY` 及接口 UP 状态改 MAC 被拒、量产 `hostapd` 不支持 `noscan=1`、`ieee80211be=1` 与 `WPA-PSK` 互斥以及 `WCNSS_qcom_cfg.ini` 卸载过早。改为无网桥 L3 双子网（`swlan0` `192.168.60.1/24` + `swlan1` `192.168.61.1/24`），在 `standalone_6g.rs` 增加 `dhcp_subnet_octet` 与漫游 `DHCPNAK`（ELF 压缩至 `879,912 / 880,000 B`），修正 `RegulatoryUnlockHelper` 在 `ensure_wifi_on` 完成后再卸载 INI 挂载 | `MultiBandHotspotHelper.kt`、`RegulatoryUnlockHelper.kt`、`standalone_6g.rs` |
| `6f0203e` | 暂缓关闭多射频功能并保留休眠门禁 | 按产品决策设置 `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED = false` 与 `MultiBandHotspotHelper.ENABLED = false`：隐藏双频选择 UI、自动归一化旧草稿为 `SINGLE`、直接调用 fail-closed 拦截、单射频控制链零额外包装；完整保留无 Root 动态界面隐藏与全部单射频能力，并产出 [REPORT-MULTIBAND-DISABLED-20261128.md](REPORT-MULTIBAND-DISABLED-20261128.md) | `RadioDraftPolicy.kt`、`MultiBandHotspotHelper.kt`、`HotspotBackendController.kt`、`RadioDraftPolicyTest.kt`、`MultiBandHotspotHelperTest.kt` |

---

## 二、质量门禁与真机验证基线

在 `6f0203e` 基线上已完成全量构建、测试与真机安装验收：

- **Rust 核心（`rust/wifi7core`）**：
  - `cargo fmt --all -- --check`：通过
  - `cargo clippy --all-targets -- -D warnings`：0 warning
  - `cargo test -- --test-threads=4`：**235 项单元测试 + 8 项 doctest** 全部通过（注：32 线程并发下 `stale_socket_is_unavailable` 偶发定时抖动，限并发 4 线程确定性通过）
  - 静态 ARM64 musl ELF `app/src/main/assets/wifi7core`：**879,912 / 880,000 字节**（剩余 88 字节安全余量）
- **Android App（Kotlin / Compose MD3E）**：
  - `./gradlew :app:testDebugUnitTest`：**57 / 57** 单元测试全部通过（含 `RadioDraftPolicyTest`、`MultiBandHotspotHelperTest`、`RegulatoryUnlockHelperTest`、`HotspotRuntimeModelsTest`、`ThemeTokensTest`、`ContinuousCornerShapeTest`）
  - `./gradlew :app:assembleRelease` + `tools/uber-apk-signer.jar --allowResign`：R8 混淆压缩与 v1/v2/v3 对齐签名通过
  - 双语资源对称校验：EN / ZH 各 **683 条**字符串键（`strings.xml` 482 + `ui_home.xml` 127 + `ui_legacy_layout.xml` 59 + `ui_navigation.xml` 15）完全一致
- **真机安装与启动（`PHY120`）**：
  - 原签名覆盖安装通过，`ComposeMainActivity` 冷启动与运行无异常；`6 GHz 320 MHz` 独立热点与 `STA+AP` 并发绕过均已在实机验证。

---

## 三、本轮会话沉淀的射频与芯片架构技术结论

本轮围绕 Wi-Fi 7 底层硬件机制与跨平台扩展性进行了三项关键技术澄清，特此归档供后续架构演进参考：

### 3.1 HBS 与 MLO 的层级关系

- **MLO（Multi-Link Operation，多链路操作）** 是 IEEE 802.11be（Wi-Fi 7）协议层的标准总称，定义同一 MLD（Multi-Link Device）下多条链路聚合或无缝切换的 MAC 协议框架。
- **HBS（High-Band Simultaneous，高频并发多连接）** 是高通在硬件射频拓扑层面实现的 **MLO 顶级形态（上位硬件实现）**：
  - **EMLSR / 单射频切换**：芯片仅单高频射频，轮流监听并在单链路传输，降延迟但不叠加带宽；
  - **DBS（Dual-Band Simultaneous，双频并发）**：`2.4 GHz + 5 GHz` 或 `2.4 GHz + 6 GHz`（低频 + 高频各 1 套射频）；
  - **HBS（高频双并发）**：芯片内部集成**两套独立高频射频前端与基带通路**，支持 `5 GHz + 6 GHz` 或双 5 GHz（如 `5.2 GHz + 5.8 GHz`）同时收发，是真正跑满 Wi-Fi 7 MLO 峰值带宽的硬件基座。
- **项目现状边界**：`PHY120` 搭载的 FastConnect 7800 硬件支持 **STA（客户端）侧 HBS MLO**；但在 **AP（热点）侧**，手机端高通驱动中 `wlan_hdd_cfg80211_add_intf_link` 为空实现，导致无法在同 MLD 下创建第二条 AP 链路。

### 3.2 FastConnect 7800（`kiwi_v2`）与 FastConnect 7900（`peach_v2`）的核心射频差异

两者在 Wi-Fi 7 空中接口理论峰值上保持一致（均支持 `2×2 MIMO`、`320 MHz`、`4K-QAM`、HBS MLO、理论峰值 `5764 Mbps`），代际核心差异集中在工艺、集成度与射频共存管理：

| 对比维度 | FastConnect 7800（`kiwi_v2`，8 Gen 2/3） | FastConnect 7900（`peach_v2`，8 Elite） |
|---|---|---|
| **制程工艺与功耗** | 14 nm | 升级至 **6 nm**，核心射频与基带功耗降低约 **40%** |
| **UWB 单芯片集成** | 无内置 UWB（需外挂独立芯片） | 全球首款将 **UWB（6.5–8 GHz）** 与 Wi-Fi 7 / 蓝牙集成于单颗 SoC，原生解决 UWB 与 6 GHz Wi-Fi 邻频共存干扰 |
| **蓝牙规格** | Bluetooth 5.3 / 5.4 | **Bluetooth 6.0**（支持 Channel Sounding 厘米级测距） |
| **射频前端与调度** | 分立/常规 FEM | 新一代整合 FEM 架构 + 芯片级 **AI 射频资源管理**（动态优化功耗、吞吐与抗干扰） |

### 3.3 跨射频芯片的 6 GHz 适配模型（是否需要逐芯适配）

6 GHz 独立热点能力**不需要为每一颗芯片完全重写**，而是呈现“**通用核心 + 三大驱动家族适配 + 硬件前提**”的三层结构：

1. **约 70% 平台无关通用层（无需改代码）**：标准 Linux `cfg80211` / `nl80211`、`hostapd` 6 GHz `op_class 131–137` 配置生成、Rust 原生单播 DHCP 服务端、`iptables` NAT 转发守护与 Compose UI 状态机。
2. **约 25% 按驱动家族适配（而非逐颗芯片型号）**：
   - **高通 `qcacld-3.0` 家族（已通用化）**：本项目已实现 `/proc/modules` 与 `firmware_class` 动态发现，自动覆盖 `kiwi_v2`（FC7800）、`peach_v2`（FC7900）、`wcn685x` 等同族高通芯片的 `WCNSS_qcom_cfg.ini` 内存覆盖，无需按型号硬编码。
   - **联发科 `connac3` / `gen4m` 家族（待接入）**：需针对 `wifi.cfg` 参数、`iwpriv` 私有通道及 `conninfra` 重载机制新增独立适配器。
   - **博通 `bcmdhd` 家族（待接入）**：需针对 `nvram.txt` 与 `clm_blob` 监管限制文件新增独立适配器。
3. **不可绕过的 5% 物理硬件前提**：手机主板上必须实际焊接 **6 GHz 射频前端（FEM / PA / 滤波器）与天线通路**；若硬件本身省略 6 GHz 射频器件，任何软件解锁均无法发射信号。

---

## 四、远程仓库推送准备与仓库卫生核查

为确保代码与文档可安全推送至远端 Git 仓库，本轮执行了全仓核查：

1. **架构与规范文档全面同步**：
   - 重写并更新根目录 [README.md](../../../README.md) 与 [docs/ARCHITECTURE.md](../../ARCHITECTURE.md)（含五层 Mermaid 架构图、双射频控制链路、安全模型、跨芯片适配表及 ADR-001~010）；
   - 同步更新 [docs/GUIDE.md](../../GUIDE.md)、[docs/PROJECT-STATUS.md](../../PROJECT-STATUS.md)、[docs/notes/CAPABILITY-MATRIX.md](../../notes/CAPABILITY-MATRIX.md)、[docs/notes/CLI.md](../../notes/CLI.md)、[docs/notes/TIMELINE.md](../../notes/TIMELINE.md)、[docs/notes/READ-FIRST.md](../../notes/READ-FIRST.md)、[docs/README.md](../../README.md) 与 [docs/tasks/README.md](../README.md)；
   - 校验全仓 Markdown 相对链接为 **0 条断裂**。
2. **隐私、敏感信息与大文件审查**：
   - `git ls-files` 与关键词扫描确认：无私密密钥/口令、无真实 Wi-Fi 密码/MAC、无未脱敏 `sessions/` 或 `private/` 研究日志被纳入 Git 跟踪；
   - `.git` 目录总大小约 71 MB，历史中最大单文件为 `tools/android.jar`（26.3 MB），均满足主流 Git 平台单文件 `< 100 MB` 限制；
   - 更新 `.gitignore` 增加 `scratch/` 与 `*.rpm`，防止本地未跟踪的 167 MB 内核源码包与临时实验目录在后续操作中被误暂存（本地文件保持原样不删除）。
3. **远端配置状态**：
   - 当前仓库尚未配置 `git remote`（`git remote -v` 为空）；完成文档提交后，只需按需添加远端地址并推送 `dev` 分支即可。

---

## 五、当前已知限制与下一阶段建议

1. **多射频双 AP 复启路径**：后续如需重新开启多射频并发，请优先通过有线 ADB 按 [REPORT-MULTIBAND-DISABLED-20261128.md](REPORT-MULTIBAND-DISABLED-20261128.md) 第 4 节验证双 `vdev` 原生启停与客户端跨频段漫游，再打开 `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED`。
2. **`wifi7core` 体积余量**：当前 ELF 为 `879,912 / 880,000` 字节（仅余 88 字节），后续向 Rust 核心新增功能前应先做代码精简或显式评审预算。
3. **扩展其他芯片家族**：若需支持联发科（天玑）或博通平台 6 GHz 热点，可在 `rust/wifi7core/src/vendor/` 与 Android 驱动发现层按驱动家族新增适配器实现，复现本项目的零分区内存覆盖模式。
