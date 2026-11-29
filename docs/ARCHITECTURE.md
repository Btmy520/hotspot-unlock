# hotspot unlock — 系统架构文档（v1.10.0）

> 更新日期：2026-11-28 · 基线版本：`1.10.0`（`versionCode 13`，分支 `dev`）
> 目标平台：OPPO / 一加高通旗舰机（主验证机 `PHY120` · Snapdragon 8 Gen 3 · FastConnect 7800 `qca_cld3_kiwi_v2` · Android 16 / ColorOS）
> 历史选型背景参考 [`REWRITE_ANALYSIS.md`](./REWRITE_ANALYSIS.md)（含早期已取代的旧结论，阅读前请先看 [`notes/READ-FIRST.md`](./notes/READ-FIRST.md)）。

---

## 一、系统总体分层架构

`hotspot unlock` 采用**五层职责分离架构**：Jetpack Compose Material 3 Expressive 表现层、Android 权限与生命周期编排层、零运行时 Rust 静态原生核心层、双通路底层特权执行层（Binder Bridge 与 Root 原生 `hostapd` / 驱动内存覆盖），以及底层 Android Framework / 内核 `nl80211` 射频栈。

```mermaid
flowchart TD
    subgraph L1["1. 表现层 · Jetpack Compose MD3E (app/.../ui/)"]
        ACT["ComposeMainActivity · Edge-to-Edge · 动态取色 · 双语上下文"]
        SHELL["HotspotApp 导航壳 · Classic 胶囊 / Arc 轨道 / 折叠屏 Rail"]
        PAGES["三页业务视图 · Dashboard (SignalHero) / Profiles / Settings"]
        LEGACY["旧版兼容入口 MainActivity.java · 保留给 build.sh 与调试面板"]
    end

    subgraph L2["2. Android 状态与特权编排层 (app/.../)"]
        CTRL["HotspotBackendController · 生命周期轮询 / 互斥锁 / 漂移检测"]
        PRIV["ShellUtils & ShellSession · Shizuku (UID 2000) / Root (UID 0)"]
        REG["RegulatoryUnlockHelper (Root-only) · 内存 tmpfs 覆盖 / 6G / 并发绕过"]
        MB["MultiBandHotspotHelper · 休眠门禁 (ENABLED = false)"]
    end

    subgraph L3["3. Rust 静态原生核心 · wifi7core (879,912 / 880,000 B)"]
        DOM["domain/ · Band / Bandwidth / Security / Channel / Profile / 事务协议"]
        ORCH["orchestrator/ · apply / verify / stop / channels / clients / standalone_6g"]
        VEND["vendor/ · OplusAdapter (CSA) / qca_station / GenericQualcommAdapter"]
        EXEC["exec/ · ShellExecutor / AdbExecutor / Netlink / hostapd_control / Wiphy"]
    end

    subgraph L4["4. 双通路底层特权执行"]
        PATH_A["通路 A · 2.4/5 GHz · binderbridge.dex (app_process) + hostapd CSA"]
        PATH_B["通路 B · 6 GHz Root · /vendor/bin/hw/hostapd + 0700 /dev/hu6g_rt + 单播 DHCP/NAT"]
    end

    subgraph L5["5. 系统与硬件层"]
        FW["Android Framework / Wi-Fi HAL (AIDL)"]
        DRV["Linux cfg80211 / nl80211 · QCA qcacld-3.0 (kiwi_v2 / peach_v2)"]
        RF["射频前端 FEM / PA / 滤波器 / 天线"]
    end

    ACT --> SHELL --> PAGES
    PAGES <-->|"Unidirectional State / Callbacks"| CTRL
    LEGACY -.->|"共用底层资产与会话"| PRIV
    CTRL --> PRIV
    CTRL --> REG
    CTRL -.->|"门禁关闭时直通单射频"| MB
    PRIV -->|"CLI / JSON"| ORCH
    ORCH --> DOM
    ORCH --> VEND
    ORCH --> EXEC
    EXEC -->|"BridgeRequest JSON"| PATH_A
    ORCH -->|"standalone_6g"| PATH_B
    REG -->|"tmpfs ro bind-mount + rmmod/insmod"| DRV
    PATH_A --> FW --> DRV
    PATH_B --> DRV
    DRV --> RF
```

---

## 二、代码仓库与模块全景映射

当前主开发分支（`dev`）的代码规模与职责分布如下：

| 子系统 / 目录 | 技术栈与规模 | 核心职责 |
|---|---|---|
| `app/src/main/java/.../ui/` | Kotlin `2.4.21` · Jetpack Compose `1.13.0` + Material 3 Expressive `1.5.0`（29 个 Kotlin 源码文件，含主控） | `HotspotApp` 导航与手势分页、`FloatingDock`（严格对齐 `FloatingToolbarDefaults` 的 Classic / Arc 胶囊与大屏 Rail，27 个精选 MD3E 图形 + Shoelace 2D 面积质心旋动）、`HotspotActionFab`（`Circle ↔ Cookie12Sided` 变形）、`SignalHero`（802.11 频谱尺 + 实测/理论速率卡）、`HomeScreen`（Dashboard / Profiles / Settings 三页）、`RadioDraftPolicy` & `RadioDraftStore`、`TactileCard`、`AppTheme`（G2 连续曲率圆角 + 动态色） |
| `app/src/main/java/.../*.kt` | Kotlin `2.4.21`（`ComposeMainActivity` / `HotspotBackendController` / `HotspotRuntimeModels` / `RegulatoryUnlockHelper` / `MultiBandHotspotHelper`） | Compose 入口生命周期绑定、单向状态流汇总、后台轮询停表、CLI JSON 解析、Root 监管区/并发绕过内存重载、休眠态多射频辅助器 |
| `app/src/main/java/.../*.java` | Java（JDK 25 / D8 脱糖至 `minSdk 33`），46 个源码文件（含 `compat/Jdk25SyntaxContract.java`，不含生成 `R.java`） | `ShellUtils` / `ShellSession` 特权会话与资产同步、`PrivilegeState`、`ControlOperationState`、`HotspotCardState`、`LanguageSettings`、既有 `MainActivity.java` 与调试/检查点/事务/MLO 诊断面板 |
| `app/src/main/res/` | Android XML 资源 | 完整对称中英文资源（EN / ZH 各 **683 条**字符串键：`strings.xml` 482 + `ui_home.xml` 127 + `ui_legacy_layout.xml` 59 + `ui_navigation.xml` 15）、ColorOS ART+ 自适应矢量图标 |
| `rust/wifi7core/src/` | Rust Edition `2024`（`aarch64-unknown-linux-musl` 静态链接），53 个 `.rs` 文件 | 零 ART 启动开销的核心引擎：`domain/`（16 模块）、`orchestrator/`（20 模块）、`vendor/`（6 模块）、`exec/`（7 模块）、`status.rs`、`i18n.rs`、`main.rs`（100% 中英双语 API 文档） |
| `binderbridge/src/` | Java（JDK 25 `--release 17`），16 个源码文件，产物 `binderbridge.dex`（81,148 B） | 通过 `app_process` 在 UID 2000 或 UID 0 进程内反射调用 `ServiceManager` / `IWifiManager` / `ITetheringConnector`，以及完整 Parcel 往返的 `CheckpointBackend`、`TransactionBackend`、`IdleTimeoutReflectionBackend`、`MloHalReflectionBackend` |
| `app/src/main/assets/` | 随 APK 打包跟踪资产 | `wifi7core`（879,704 / 880,000 B）、`binderbridge.dex`（81,148 B）、`hu-mlo-kernel-read`（354,056 B）、`mlo-control.sh`、`shizuku_watchdog.sh`、`wifi7.sh`、`test_6g_unlock.sh` |
| `scripts/` & `tools/` | Bash / Python / Rust 研究工具 | 19 个无设备主机侧回归脚本、`scripts/_resolve-android-sdk.sh` 本机 Android SDK 自动解析器、`tools/legacy-coexist/` 原版 1.0.0 共存构建器、`tools/research/phy120-mlo/` 隔离研究工具链（不含第三方 SDK 二进制） |

---

## 三、单向数据流与前端状态管理

### 3.1 草稿意图与运行事实严格隔离

系统在 UI、Android 控制层与 Rust 核心三层均坚持同一原则：**用户草稿（Intent）与设备运行态（Observed Reality）彻底解耦**，绝不因命令退出码为 0 或配置下发成功而伪造生效状态。

| 状态对象 | 所在模块 | 职责与边界 |
|---|---|---|
| `RadioDraftState` / `RadioDraftStore` | `ui/screens/profiles/` | 持久化用户编辑中的草稿（Wi-Fi 制式、频段、频宽、主信道、加密模式、SSID 隐藏开关、并发偏好等），经 `RadioDraftPolicy` 执行合规归一化与硬件上限裁剪 |
| `ControlOperationState` | `ControlOperationState.java` | 跨页面重建的进程级互斥锁与操作阶段机（`SUBMITTING` / `VERIFYING` / `FINISHED`），防止并发启停或页面旋转导致重复提交 |
| `RuntimeHotspotStatus` | `HotspotRuntimeModels.kt` | 仅由独立 `wifi7core status --json` 采样更新，承载真实运行频段、频率、主信道、频宽、标准与安全模式；进入后台时自动停止轮询并标记过期 |
| `HotspotCardState` | `HotspotCardState.java` | 仅在 Root（UID 0）前台空闲时接收 `wifi7core clients --json` 的 netlink/QCA 客户端实测 PHY 速率，实施 3 秒时效淘汰；无客户端时明确回退为“2×2 理论估算” |
| `RegulatoryDomainState` | `RegulatoryUnlockHelper.kt` | 实时回读内核国家码（`cmd wifi get-country-code` / `iw reg get`）、Band 4 可用 6 GHz 信道数、客户端解锁标志及 `STA+AP` 并发绕过标志 |
| `PrivilegeState` | `PrivilegeState.java` | 维护所选通道（`ROOT` / `SHIZUKU`）、可用状态（`READY` / `CHECKING` / `NEEDS_PERMISSION` / `DENIED` / `DISCONNECTED`）与实测 `uid` |

### 3.2 动态 Root 权限 UI 收缩策略

所有强依赖 Root（`UID 0`）的能力通过 `PrivilegeState.canUse6Ghz()` 统一驱动界面与草稿收敛：

- **无已验证 Root 时（如 Shizuku `UID 2000` 或权限未就绪）**：
  - Profiles 频段选择器自动过滤 `6 GHz`，渲染为 **`2.4 GHz / 5 GHz` 两段胶囊**，不再展示不可用的 6 GHz 灰态告警；
  - Settings 自动隐藏「6 GHz 监管区解锁（连接端）」与「STA+AP 并发限制绕过（Root 实验）」卡片；
  - Wi-Fi 制式选择器隐藏 `Wi-Fi 6E`，并将 `Wi-Fi 7` 摘要文案收缩为 `2.4 / 5 GHz · 160 MHz · 2882 Mbps`；
  - `RadioDraftPolicy.fallbackFromSixGhzIfNeeded(canUse6Ghz = false)` 自动把残留的 `6G` / `WIFI_6E` / 非单频草稿安全回落为 `5 GHz` / `WIFI_6` / `SINGLE`，不干扰正在运行的热点。
- **多射频并发热点门禁（当前休眠）**：
  - `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED = false` 与 `MultiBandHotspotHelper.ENABLED = false` 为全局主控开关，隐藏双频并发选择 UI、自动将历史草稿归一化为 `SINGLE`，并对直接调用实施 fail-closed 拦截。详见 [`REPORT-MULTIBAND-DISABLED-20261128.md`](./tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md)。

---

## 四、两条核心射频控制链路

### 4.1 通路 A：2.4 GHz / 5 GHz（Framework Binder + Root CSA 修正）

```text
UI / CLI 参数
   │  Band / Bandwidth / Security / HiddenSSID / ax / be
   ▼
RadioProfile::normalized() → validate()（WIDTH_MATRIX + 信道合规矩阵）
   ▼
VendorAdapter::detect(DeviceInfo)（有序 REGISTRY：OplusAdapter → GenericQualcommAdapter）
   │  pre_configure()：ColorOS 160 MHz 调试开关（wifi_cap_center_debug_routine 101）
   ▼
ChannelPlanner::plan() ∩ IWifiManager.getUsableChannels(SAP)
   ▼
BridgeRequest::Apply(JSON) ──(shell_quote)──▶ binderbridge.dex (app_process)
   │  复制当前 SoftApConfiguration → 清空旧 ACS 限制 → 写入频段/频宽/安全/11be
   │  → stopSoftAp + startTethering(GLOBAL)
   ▼
[可选 · Root] OplusAdapter::settle_radio()
   │  在 90 s 预算内等待 DFS/CAC，通过 hostapd Unix 数据报套接字发送 CHAN_SWITCH
   ▼
orchestrator/verify.rs：要求连续两次状态采样匹配频段/频宽/显式主信道
```

- **权限覆盖**：Shizuku `UID 2000` 可走完整标准 Framework 通路与自动 ACS；若固件忽略显式主信道，编排层如实报错而不静默接受回退；Root `UID 0` 额外具备 `hostapd` `CHAN_SWITCH` 启动后信道修正能力。
- **AIDL V1 802.11be 识别修正**：在部分 ColorOS / AIDL V1 固件上，Framework 对已生效的 5 GHz 11be 热点仍报告 `11ax`，核心层结合内核/配置真值做实测判别，避免误报降级。

### 4.2 通路 B：6 GHz 独立热点（Root Direct `hostapd` + 原生单播 DHCP + NAT）

针对国行固件在 Android Framework 层屏蔽 `forbidden_6GHz` 导致 SAP 6 GHz 列表为空的限制，`rust/wifi7core/src/orchestrator/standalone_6g.rs` 实现了一条纯内存、零分区修改的 Root 独立射频链路：

1. **驱动与 INI 动态发现（通用高通适配）**：
   - 自动从 `/proc/modules` 与 `/vendor|/vendor_dlkm|/odm_dlkm/lib/modules` 识别在载的高通无线模块（如 `qca_cld3_kiwi_v2`、`qca_cld3_peach_v2`、`wlan`），并按 `persist → firmware_class/parameters/path → vendor/odm` 优先级发现 `WCNSS_qcom_cfg.ini`。
   - 所有路径均经过严格白名单正则校验，禁止任意路径加载。
2. **内存 `tmpfs` 覆盖与热重载（免刷机、重启即还原）**：
   - 先通过 `wait_wifi_off` 避免 ColorOS `ActiveModeWarden` 异步关闭竞态；
   - 在内存中创建修改后的 `WCNSS_qcom_cfg.ini`（启用 `BandCapability=7`、`gindoor_channel_support=1`、`gSapAllowAllChannel=1`，开启并发绕过时额外注入 `gWlanMccToSccSwitchMode=0`、`enable_sbs=1`、`g11dSupportEnabled=0`），以只读 `bind-mount` 覆盖原文件；
   - 执行厂商无参数 `rmmod` / `insmod` 使驱动重读配置，随后执行 `ensure_wifi_on`（含 1 秒二次复检防状态回落），确认 `WifiHal` 初始化完成后卸载临时挂载。
3. **直接拉起 6 GHz `hostapd`（最高 320 MHz · IEEE 802.11be `op_class 137`）**：
   - `layout_6g(primary, width)` 精确计算 `op_class`（131/132/133/134/136/137）、HE/EHT 中心频点（含 320-1 / 320-2 双重叠块）与 `eht_oper_chwidth=4`；
   - 6 GHz 强制纯 `WPA3-SAE` + `ieee80211w=2`（PMF 必需）+ `sae_pwe=1`（H2E），配置以 `0640 root:wifi` 写入隔离目录，由原厂 `/vendor/bin/hw/hostapd` 在 `swlan0` 上直接发射。
4. **解决 6 GHz 广播丢包：内置原生单播 DHCP 服务端**：
   - `wifi7core dhcp-server <iface>`（`standalone_6g.rs`）监听独立子网（`swlan0 → 192.168.60.1/24`，并预留 `*1 → 192.168.61.1/24` 扩展），强制以**单播（Unicast）**向客户端 MAC/IP 响应 `DHCPOFFER` / `DHCPACK`（跨网段漫游时返回 `DHCPNAK` 触发快速续租），绕过 6 GHz L2 广播帧丢弃问题，实现客户端零手动静态 IP 配置直连。
5. **NAT 转发与上游路由守护**：
   - 在 `0700 root:root /dev/hu6g_rt` 中运行 `hu6g_forwarding_daemon.sh`，通过 `ip route get 223.5.5.5` 动态探测蜂窝/Wi-Fi 活跃上游出口，配置策略路由表与 `iptables` `MASQUERADE` / `FORWARD` 规则，并在 `wifi7core stop` 时按 PID 完整回收所有守护进程、接口与策略规则。

---

## 五、权限模型与安全架构

### 5.1 双通道权限边界

| 能力 | Shizuku（`UID 2000`） | Direct Root（`UID 0`） | 后端校验机制 |
|---|---|---|---|
| 2.4 / 5 GHz 热点启停、自动 ACS、三安全模式、Wi-Fi 7 配置位、闲置自动关闭 | ✅ 可用 | ✅ 可用 | Framework Binder 权限校验 |
| 5 GHz 显式主信道 + 160 MHz 纠偏（`hostapd` CSA） | ⚠️ 依赖固件是否服从 | ✅ 可用 | 连续两次状态采样核对，不符即失败 |
| 6 GHz 独立 AP（最高 320 MHz）、监管区解锁、STA+AP 并发绕过 | ❌ 界面隐藏 + 后端拒绝 | ✅ 可用（需硬件支持） | UI 过滤 + Core 实测 `id -u == 0` 门禁 |
| 客户端实测 PHY（netlink/QCA）、MLO 诊断/检查点/事务 | ❌ 后端拒绝 | ✅ 可用 | 仅限本机 `UID 0`，`--adb` 显式拒绝 |

### 5.2 Root 运行时安全加固（`d74c782` 落地）

- **私有运行时隔离**：6 GHz 独立热点运行时配置、PID 文件、转发守护脚本与日志已全部从全局可写的 `/data/local/tmp` 迁移至 **`0700 root:root` 的 `/dev/hu6g_rt`**，执行上下文强制 `umask 0077`，仅向原厂 `hostapd` 授予 `0640 root:wifi` 配置文件读权限，彻底消除普通 shell（`UID 2000`）借临时目录劫持 Root 执行链的风险。
- **dm-verity 路径白名单**：驱动模块加载严格限定 `^/(vendor|vendor_dlkm|odm|odm_dlkm)/lib/modules/[A-Za-z0-9_./-]+\.ko$`；INI 覆盖严格限定 `^/(mnt/vendor/persist|vendor|odm)/[A-Za-z0-9_./-]+\.ini$`。
- **零持久分区写入**：所有驱动参数调整均走内存 `tmpfs` bind-mount，不修改 `/vendor`、`/odm` 或 `/persist` 分区，手机重启后自动恢复出厂原始状态。
- **独立历史资产说明**：普通 2.4/5 GHz 启动路径中 `ShellUtils.ensureAssets` 仍将共享给 Shizuku `UID 2000` 的 `wifi7core` / `binderbridge.dex` 部署在 `/data/local/tmp`（受 SHA-256 资产印记校验）；后续可将 Root 专属二进制一并迁入 `/data/adb` 私有目录。

---

## 六、关键历史模块与既有子系统说明

以下模块属于架构的重要组成部分，已在既有版本中稳定运行并保留测试覆盖：

1. **客户端实时 PHY 采集（`domain/client.rs`、`orchestrator/clients.rs`、`exec/netlink.rs`、`vendor/qca_station.rs`）**：仅 Root 下只读查询，通过通用 nl80211 与 QCA 私有属性独立采集双向最近帧速率，与热点理论速率严格区分。详见 [`REPORT-LIVE-CLIENT-PHY-20261019.md`](./tasks/reports/REPORT-LIVE-CLIENT-PHY-20261019.md)。
2. **设备 SAP 信道交集与 6 GHz 完整信道表（`domain/channel.rs`、`orchestrator/channels.rs`）**：覆盖 2.4 GHz、5 GHz（含 UNII-1/2A/2C/3）以及 6 GHz 全部 59 个常规 20 MHz 主信道 + 5935 MHz 特殊信道 2（`op_class 136`）与 320-1 / 320-2 双重叠信道化；Android 层不维护第二份静态信道表。
3. **保存配置检查点与闲置开关事务（`mlo_checkpoint` / `config_transaction` / `TransactionBackend`）**：Root 私有完整 `SoftApConfiguration` Parcel 存档与单次受保护事务，支持逐字节回读校验与受控恢复；不确定写入状态绝不静默重试。详见 [`DESIGN-APP-CONFIG-TRANSACTION-20261024.md`](./tasks/designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md)。
4. **单链路 MLO 研究控制与双链路驱动阻断**：单条 36/80 MHz `mld_ap=1` 独立 AP 已在 Root 私有目录 `/data/adb/hu-mlo` 具备运行证据；但因高通 `wlan_hdd_cfg80211_add_intf_link` 为空实现且 `mlo_ap_vdev_attach` 不创建新 vdev，第二条链路无法在同 MLD 激活（返回 `-114` 或停留在 `HT_SCAN`），因此 **AP MLO / HBS 双链路并发仍未作为产品功能开放**。详见 [`REPORT-MLO-APP-CONTROL-20261024.md`](./tasks/reports/REPORT-MLO-APP-CONTROL-20261024.md)。

---

## 七、跨射频芯片与多平台适配模型

在 6 GHz 独立热点链路中，约 **70%**（`nl80211` / `hostapd` 配置生成、单播 DHCP、NAT 策略路由、UI 状态机）与芯片无关；约 **25%** 的驱动解禁策略按**驱动家族**而非逐颗芯片型号适配：

| 芯片平台 / 驱动家族 | 典型代表 | 6 GHz / 并发解锁入口 | 当前项目适配状态 |
|---|---|---|---|
| **高通 `qcacld-3.0`** | FastConnect 7800 (`kiwi_v2`) · FastConnect 7900 (`peach_v2`) · WCN685x (`hastings`) | 动态定位 `.ko` 与 `WCNSS_qcom_cfg.ini`，内存 `tmpfs` 覆盖 `BandCapability=7` / `gindoor_channel_support=1` / `gSapAllowAllChannel=1` | ✅ 已实现通用高通动态发现，在 `PHY120` (`kiwi_v2`) 上真机验证 6 GHz 320 MHz |
| **联发科 `connac3` / `gen4m`** | 天玑 9300 / 9400 配套 MT6639 / MT7925 | `wifi.cfg` 参数覆盖 + `iwpriv` 私有通道 + `conninfra` 协同重载 | 🗺️ 预留 `VendorAdapter` 扩展位，尚未接入 |
| **博通 `bcmdhd`** | 三星 / Pixel 部分机型（BCM4389 / BCM4398） | `nvram.txt` + `clm_blob` 区域限制解耦 + 固件加载路径覆盖 | 🗺️ 预留 `VendorAdapter` 扩展位，尚未接入 |

> **不可绕过的硬件前提**：任何软件层的驱动解锁仅能释放芯片固件的监管/策略封锁；手机主板上必须物理焊接 **6 GHz 射频前端（FEM / PA / 滤波器）与天线通路**，若出厂硬件本身省略 6 GHz 射频链路，则软件无法使其发射。

---

## 八、关键架构决策记录（ADR）

| 编号 | 决策 | 核心理由 |
|---|---|---|
| ADR-001 | `wifi7core` 使用 `aarch64-unknown-linux-musl` + `rust-lld` 静态链接 | 免 1 GB NDK，零 bionic 版本依赖，单文件跨 Android 版本运行 |
| ADR-002 | 全核心采用阻塞式 `std::process::Command`，不引入 `tokio` | 流水线严格顺序执行；节省 ~700 KB 体积，守住 `≤ 880,000 B` 预算 |
| ADR-003 | Android 隐藏 API 统一收口于 `binderbridge.dex`（JSON 协议） | 避免在 Rust 侧维护易碎的跨版本手写 Parcel 偏移 |
| ADR-004 | `status` 采用原生 `dumpsys wifi` / `iw` 解析，零 ART 启动 | 快速状态回读，UI 仅消费强类型 JSON，不依赖框架回调缓存 |
| ADR-005 | `vendor::REGISTRY` 静态有序注册表，首命中生效，`GenericQualcommAdapter` 兜底 | 行为确定、扩展新 OEM 厂商时编排层零改动 |
| ADR-006 | Jetpack Compose MD3E 与旧 `MainActivity.java` 共存，`app/build.gradle` 动态生成清单 | 完整保留 `build.sh` 兼容性与保护清单文件不变，同时支持 AGP 9 + Compose + R8 Release 构建 |
| ADR-007 | 6 GHz 独立热点内置原生单播 DHCP 服务端（`wifi7core dhcp-server`） | 解决 6 GHz 独立 `hostapd` 环境下 L2 广播 DHCP 丢包，实现客户端免静态 IP 零配置直连 |
| ADR-008 | Root 独立热点运行时隔离至 `0700 root:root /dev/hu6g_rt` + `dm-verity` 路径白名单 | 消除 `/data/local/tmp` 被普通 shell 篡改提权的风险，且全程内存覆盖不刷写持久分区 |
| ADR-009 | 无 Root 时动态隐藏所有 Root-only 控件而非灰显报错 | 降低 Shizuku 用户心智干扰，确保配置页与设置页只展示当前通道真实可执行选项 |
| ADR-010 | 多射频双频并发热点置为编译期休眠门禁（`MULTI_RADIO_FEATURE_ENABLED = false`） | 在双 `vdev` 并发稳定性和客户端跨频段握手通过有线真机闭环前，隔离风险并保持单射频路径零开销 |

---

## 九、构建链路、体积与质量门禁

### 9.1 双构建通道

1. **主线构建（Gradle + Compose MD3E + R8 Release）**：
   - 环境：JDK 25、Gradle 9.9.3、AGP 9.5.3、Kotlin 2.4.21、Compose 1.13.0 / Material 3 1.5.0、Compile SDK 37.1 / Target SDK 34 / Min SDK 33；
   - 命令：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease`（自带调试签名；若需保持既有历史签名原地升级，可额外使用本机 `uber-apk-signer --allowResign`）。
   - 另提供零权限 `uiPreview` 变体（包名后缀 `.uipreview`）供界面设计独立验收。
2. **兼容构建（`./build.sh`）**：
   - 通过 `scripts/_resolve-android-sdk.sh` 自动复用本机 `ANDROID_HOME` 中的 `android.jar`、`aapt2`、`d8.jar`、`zipalign` / `apksigner` 及 Gradle 缓存中的 Shizuku AAR 与 `cargo`，编译旧版 Java `MainActivity` 并同步重编译 `wifi7core` 与 `binderbridge.dex`。

### 9.2 质量与性能基线（2026-11-29 实测）

| 指标 | 当前基线 | 门禁预算 / 要求 |
|---|---|---|
| `wifi7core` ARM64 静态 ELF 体积 | **879,704 字节**（Rust Edition `2024`） | `≤ 880,000` 字节（剩余 296 字节余量） |
| `binderbridge.dex` 体积 | **81,148 字节**（SDK `d8.jar` 编译） | 随源码同步更新 |
| Rust 测试与静态检查 | **235 单测 + 8 CLI + 11 集成 + 8 doctest**，`fmt` + `clippy --all-targets -- -D warnings` | 全通过、零告警、生产路径禁止 `unwrap()` |
| Android Gradle 单元测试与 Lint | **64 / 64** 通过（`:app:testDebugUnitTest`）+ `:app:lintDebug`（0 Error） | 涵盖 `FloatingDockShapesTest`、`Jdk25CompatibilityTest`、`RadioDraftPolicy`、`HotspotRuntimeModels`、`RegulatoryUnlockHelper`、`MultiBandHotspotHelper`、`ThemeTokens`；`NewApi` 硬门禁 |
| 主机侧 Java / Bridge 回归脚本与 Python 测试 | **19 / 19** 脚本（JDK 25 `--release 17`，自动解析 SDK）+ **68** 项 Python 单测 | 纯净克隆态全通过 |
| 双语资源与公开 API 文档 | EN / ZH 各 **683 条**字符串键完全对称；142 个源文件公开 API **100%** 中英双语文档 | 新增文案与公开 API 必须双语同步 |
| 开源合规与文档链接 | MIT `LICENSE`、`dev` 历史 **0** 第三方 SDK/JAR 对象（推送包 ~9.8 MB）、全仓 Markdown **0** 断链 | 每次发版前自动校验 |
