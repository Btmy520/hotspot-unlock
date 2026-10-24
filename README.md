# hotspot unlock (OPPO / OnePlus 旗舰定制版)

原项目名 wifi7hotspot；应用显示名称统一为 `hotspot unlock`。目录、Android 包名和 `wifi7core` 命令保持兼容。当前开发基线与历史文档差异见 [项目接手说明](docs/PROJECT-STATUS.md)。

1.8.0 新增 Root 保存闲置设置事务：准备完整原配置与候选、单次提交、完整读回、受保护恢复，以及冲突和不确定结果提示。默认“保留当前值”可验证完整流程而不写入设置；仍不启停热点或启用 MLO/HBS。详见 [设计](docs/tasks/DESIGN-APP-CONFIG-TRANSACTION-20261024.md) 与 [验证报告](docs/tasks/REPORT-APP-CONFIG-TRANSACTION-20261024.md)。

1.7.0 当时新增 Root 私密保存配置检查点（保存／查看／校验／清除），以及只发送 PING 的原生控制通道检查，入口继续放在调试中心。完整副本仅留在手机 Root 私有目录，报告脱敏；该版本未实现自动恢复或 MLO/HBS 启动。详见 [1.7.0 设计](docs/tasks/DESIGN-APP-MLO-CHECKPOINT-20261024.md) 与 [验证报告](docs/tasks/REPORT-APP-MLO-CHECKPOINT-20261024.md)。

1.6.0 将分散的诊断和日志入口收进默认折叠的调试中心，新增 Root 专用双 5 GHz AP MLO 实验计划与只读预检。两条链路独立校验频宽、主信道和频谱重叠；驱动 MLO 标志、命令声明及当前 SAP 信道分别展示。此版本不执行 MLD/link 创建或恢复，也不表示 HBS 已启用。详见 [1.6.0 报告](docs/tasks/REPORT-APP-MLO-EXPERIMENT-20261024.md)。

1.5.0 新增 Root 专用“MLO / 热点链路诊断”，分别读取系统热点声明、标准 Wi-Fi/hostapd 接口版本和当前 AP 接口快照；部分失败独立显示，未取得的运行证据保持未知。PHY120 当前标准接口均为 v1，系统未报告热点 MLO。实现与验证范围见 [1.5.0 报告](docs/tasks/REPORT-APP-MLO-DIAGNOSTICS-20261023.md)。

1.4.0 增加闲置自动关闭时长选择（保留当前、系统默认、1 / 10 / 30 / 60 分钟），并同时核对保存的开关和时长；保存配置与活动热点策略分别显示。新增“跟随系统 / 中文 / English”语言按钮，切换保留尚未提交的草稿。PHY120 已验证无人连接时的 1 分钟到期关闭。实现与验证边界见 [1.4.0 报告](docs/tasks/REPORT-APP-IDLE-DURATION-LANGUAGE-20261023.md)。此前功能见 [1.3.0 闲置策略](docs/tasks/REPORT-APP-IDLE-TIMEOUT-20261023.md) 和 [1.2.1 控制反馈](docs/tasks/REPORT-APP-CONTROL-STATUS-20261023.md)。

> **2026-10-12 实机校正**：当前固件未报告 bridged AP / SoftAP MLO，真正 MLO 尚未打通。原文中的 2882 Mbps 为理论估算，不能作为当前连接实测；802.11be 配置意图不等于运行协议。详见 [ADB 连接诊断与修正报告](docs/tasks/REPORT-MLO-ADB-CONNECTION-20261012.md)。

专为 **OPPO (ColorOS)** 与 **OnePlus (一加)** 高通骁龙旗舰芯片（Snapdragon 8 Gen 2 / 8 Gen 3 / 8 至尊版及后续新一代处理器，基于 OPPO Find X7 Ultra、一加 12、一加 Ace 3 等机型）量身打造的高性能特权无线热点调优引擎。

借助 Shizuku (ADB UID 2000) 特权桥接或电脑 ADB 调试管道，免 Root 深度穿透厂商默认频宽策略，强开 160MHz DFS 满血超宽频宽与 Wi-Fi 7 (802.11be / 4096-QAM) 极速调制，实现 2882 Mbps 满血理论握手协商速率。

---

## 核心特性

1. **5GHz 160MHz 满血极速（主力推荐）**
   - 击穿 ColorOS 默认 80MHz (UNII-3) 频宽限制，激活 160MHz DFS 满血超大频宽。
   - 向系统提交 ACS 候选集约束（实际结果受设备和厂商策略限制），基础 160 MHz 块为 `[36, 40, 44, 48, 52, 56, 60, 64]` 连续物理频段中。
   - 理论物理层握手协商速率达 **2882 Mbps**（Wi-Fi 7 / 2x2 MIMO 160MHz / 4096-QAM）。
   - 完美兼容所有支持 160MHz 的 PC（Intel Wi-Fi 6 AX200/AX210/BE200、Killer 系列网卡等）与手机客户端。

2. **Wi-Fi 7 (802.11be) 协议与 4096-QAM 强开**
   - 强制激活底层芯片 IEEE 802.11be 与 802.11ax 高级调制特性。
   - 开启 4096-QAM（每个符号调制 12 bit 数据，相比 Wi-Fi 6 1024-QAM 吞吐理论再提速 20%）。
   - 开启 EHT (Extremely High Throughput) 超高吞吐能力。

3. **双重特权权限架构与双运行时机制**
   - **Shizuku 运行时 (In-App)**：集成 Shizuku 官方 AIDL 客户端，普通用户免 Root 授予 ADB 权限即可在手机界面上一键生效。
   - **独立命令行运行时 (Native ELF)**：核心引擎为 Rust 编写的静态链接原生二进制 `wifi7core`（约 600KB，冷启动 < 5ms，零 ART 开销），可独立运行于终端、自动化脚本或 PC 桌面端（经 `adb shell` 远程驱动），零 Android UI 依赖。

4. **无人连接时自动关闭策略**
   - 通过系统保存配置明确开关及可选时长，复制当前配置后仅修改请求字段。未选时长时保留原值，“系统默认”不等于固定 10 分钟。
   - 保存回读与活动 `SoftApManager` 报告分别展示；PHY120 无客户端的 1 分钟到期测试已通过，其他固件及有客户端行为仍需分别验证。
   - 应用射频配置不再隐式覆盖防休眠设置；旧 CLI `antisleep` / `watchdog` 已弃用，改用 `idle-timeout status --json` 和 `idle-timeout set --enabled true|false --json`。

5. **全功能全球互联网网络共享 (NAT / DHCP 修复)**
   - 底层配置 `TetheringRequestParcel` 的 `connectivityScope = 1` (`CONNECTIVITY_SCOPE_GLOBAL`)，彻底解决第三方热点启动后无法分配 IP 或无网络连接的 Bug。
   - 自动开启蜂窝移动网络（5G/4G）NAT 转发与 DHCP 服务。

6. **Google Material Design 3 (MD3) 设计与多语言支持**
   - 界面严格遵循 Material Design 3 暗黑色彩体系（Dark Elevation Tokens）。
   - 动态英雄状态卡片、2x2 射频指标看板、实时内核日志控制台。
   - **零硬编码规范**：所有文案、指标、提示信息均由 Android 资源系统（`res/values/strings.xml` 与 `res/values-zh/strings.xml`）管理。
   - **App 语言按钮**：支持跟随系统、中文、English；独立偏好不修改手机语言，切换保留射频和闲置策略草稿。
   - **CLI 动态国际化**：独立底层命令行根据系统语言环境（`persist.sys.locale`）自动在中英文之间无缝切换，并支持 `--lang zh/en` 手动指定。

---

## 技术栈剖析

| 模块层级 | 技术栈与核心组件 | 技术细节与设计原理 |
| :--- | :--- | :--- |
| **应用表现层 (UI)** | Android 14+ (API 34) 原生开发, MD3 | 基于原生组件构建，纯暗黑质感布局，零引入重型第三方 UI 库，极致轻巧。 |
| **特权 IPC 桥接** | Shizuku SDK, Binder IPC | 借助 Shizuku 建立特权进程 Binder 通信桥，免 Root 获得 UID 2000 (Shell) 系统级调度权。 |
| **底层核心引擎** | Rust 2021, 静态 musl ELF + 极简 Java Binder 传输桥 | 领域/编排/厂商逻辑全部在零运行时 Rust 侧；Android 配置事务与最终 Binder 落点由 `binderbridge.dex` 适配，反射 `ServiceManager`、`IWifiManager`、`ITetheringConnector` 完成。 |
| **射频调度策略** | ColorOS 隐藏调试通道 + hostapd ACS 算法 | 突破 ColorOS 底层 `wifi_cap_center_debug_routine` 160M 锁定，利用 ACS 约束算法规避手动锁信道跌频 Bug。 |
| **独立构建工具链** | AAPT2, D8/R8, uber-apk-signer, Bash | 完全脱离庞大臃肿的 Gradle/Android Studio，仅需几秒即可完成资源编译、Dex 生成与 v1/v2/v3 签名。 |

---

## 核心射频突破与原理剖析

### 1. 160 MHz 带宽与主信道是两个独立要求

36、40、44、48 是主信道号，同属覆盖 36～64 的连续 160 MHz 块，中心信道为 50
（5250 MHz）。36～48 本身不是 DFS 主信道，但整个 160 MHz 块跨越 DFS 范围。
系统可按监管、驱动与厂商策略调整主信道或带宽；配置接口返回成功不代表运行结果满足请求。

PHY120 当前固件实测：直接调用 `setChannel(40, BAND_5GHZ)` 可得到主信道 40，
但请求 160 MHz 后运行宽度为 20 MHz；主信道 36 的一次启动样本为 40 MHz。
早期文档将其归因于 AIDL/中心频率参数，本次确认了降宽现象，未把该推断作为跨固件通用结论。

### 2. 自动 ACS、明确主信道与实测校验

ColorOS 适配器通过 `wifi_cap_center_debug_routine 101` 请求启用 160 MHz 模式。
核心将标准信道/频宽表与设备当前 SAP 可用信道求交；UI 与 apply 使用同一查询入口，
不再各自维护不同的候选列表。165 仅在 20 MHz 提供；52～64 等 DFS 主信道仅在设备允许时列出。

明确选择会保留为单候选 ACS。PHY120 的厂商 HAL 仍会覆盖这一范围，因此 Root 模式
在 ACS 启动后通过 hostapd CSA 指定主频、中心频率和次信道方向，在 DFS 等待期内重试。
实测 36、40、48 均能保持 160 MHz；149、161 可保持 80 MHz。该修正不修改 SELinux，
也不是持续锁频守护，后续监管或系统事件仍可能换频。

框架可能在约 60 秒 DFS CAC 完成前报告频率。修正预算 90 秒，最终核对预算 90 秒；
App 的 apply 命令期限为 210 秒。最终仍要求两次连续样本符合频段、主信道和频宽。

**当前 PHY120 的指定宽信道修正需要 Root。** ADB / Shizuku UID 2000 支持能力查询、
自动模式和框架配置提交，但固件忽略明确主信道时会返回失败，不能保证锁定，也不会隐式提权。
本轮双通道可靠指定信道的目标尚未全部完成。
详情见 [本轮修正与实测报告](docs/tasks/REPORT-CHANNEL-CORRECTION-20261019.md)。

### 3. 无线物理层协商速率数学公式

在 2x2 MIMO 双流天线下，常见 Wi-Fi 协议与频宽的物理层峰值协商速率对比如下：

| 协议标准 | 调制阶数 | 单符号承载 | 80MHz 理论峰值 | 160MHz 理论峰值 |
| :--- | :--- | :--- | :--- | :--- |
| **Wi-Fi 6 (802.11ax)** | 1024-QAM | 10 bits | 1201 Mbps | 2402 Mbps |
| **Wi-Fi 7 (802.11be)** | 4096-QAM | 12 bits (+20%) | **1441 Mbps** | **2882 Mbps** |

> **注**：
> - 搭载高通骁龙 8 至尊版处理器的设备（如 iQOO 13）若连接 80MHz 热点，握手速率恰好为 $1201 \times 1.2 = \mathbf{1441\text{ Mbps}}$。
> - 在开启 160MHz 频宽后，握手速率直接达到 $2402 \times 1.2 = \mathbf{2882\text{ Mbps}}$。
> - 若 Windows 电脑连接时握手仅显示 668 Mbps，通常由于客户端无线网卡为 Wi-Fi 6（上限 1201 Mbps 80MHz），且受距离信号衰减或节能机制影响回落到了 MCS 6/7 阶数。

---

## 源码目录结构

```text
wifi7hotspot/
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml        # 应用清单 (Target SDK 34, Shizuku Provider 配置)
│       ├── java/com/btmy/wifi7hotspot/
│       │   ├── MainActivity.java      # 主界面交互逻辑 (MD3 视图联动、指标监听、状态轮询)
│       │   ├── MainActivity.java      # 主界面交互逻辑 (消费 wifi7core status --json 渲染)
│       │   ├── RadioConfig.java       # 射频参数配置领域模型 (频段、频宽、信道、安全模式)
│       │   ├── ShellUtils.java        # Shizuku / Process 特权执行与资产同步工具
│       │   └── R.java                 # 资源映射类
│       ├── res/
│       │   ├── layout/activity_main.xml # MD3 界面布局
│       │   ├── layout/item_channel_*.xml# 信道下拉列表项布局
│       │   ├── values/colors.xml        # MD3 颜色与容器定义
│       │   ├── values/strings.xml       # 英文国际化文案
│       │   ├── values-zh/strings.xml    # 中文国际化文案
│       │   ├── values/styles.xml        # 主题样式
│       │   ├── drawable/                # MD3 卡片、按钮、徽标、波纹等样式资源
│       │   └── mipmap-*/                # 自适应 Bugdroid 启动器图标
│       └── assets/
│           ├── wifi7core              # Rust 静态原生引擎 (aarch64-musl ELF，领域/编排/厂商适配)
│           ├── binderbridge.dex       # Binder 与完整配置事务适配 (JSON→隐藏 API)
│           ├── shizuku_watchdog.sh    # Shizuku 服务保活守护脚本
│           └── wifi7.sh               # 兼容薄壳 (转发至 wifi7core)
├── rust/                              # Rust 核心引擎 workspace (domain/orchestrator/vendor/exec)
├── binderbridge/                      # binderbridge.dex 的 Java 源码 (Android 配置适配)
├── docs/
│   ├── REWRITE_ANALYSIS.md            # 项目长期演进与重写可行性评估报告
│   ├── ARCHITECTURE.md                # 四层架构落地映射与模块职责
│   └── CONTRIBUTING.md                # PR 贡献指南 (厂商适配三步扩展)
├── tools/                             # 独立构建工具链
│   ├── aapt2                          # 资源编译器
│   ├── android.jar                    # Android 34 Framework Stubs
│   ├── r8.jar                         # D8 字节码编译器
│   ├── uber-apk-signer.jar            # 自动化 APK 签名工具
│   └── shizuku-*                      # Shizuku API 依赖库
├── build.sh                           # 极简独立构建脚本 (一键编译/打包/签名/安装)
├── hotspot-unlock.apk              # 编译输出的高兼容签名 APK
└── README.md                          # 项目说明文档
```

---

## 一键编译与安装

本工程内置全套绿色构建工具链，无需安装数十 GB 的 Android Studio，秒级极速编译：

### 1. 仅编译打包 APK
```bash
cd /home/btmy520/RustroverProjects/wifi7hotspot
./build.sh
```
编译产物位于 `hotspot-unlock.apk`。

### 2. 编译并直接安装到手机
手机开启 USB 调试并连入电脑后运行：
```bash
./build.sh --install
```

---

## 命令行 (CLI) 调用指南

除了通过手机 App 操作外，本工具支持在终端中直接通过 ADB / Shell 特权执行：

```bash
# 1. 快速应用 5GHz 160MHz 极速配置并启动热点 (Wi-Fi 7 + WPA3-SAE)
sh /data/local/tmp/wifi7.sh apply --band 5g --width 160 --channel 0 --sec wpa3 --be true

# 2. 停止热点并释放射频资源
sh /data/local/tmp/wifi7.sh stop

# 3. 查询当前底层热点运行状态 (人类可读 / JSON 供脚本解析)
sh /data/local/tmp/wifi7.sh status
/data/local/tmp/wifi7core status --json

# 4. 直接调用 Rust 原生引擎 (指定语言环境)
/data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --lang zh

# 5. PC 桌面端远程驱动 (wifi7core 交叉编译为桌面二进制后经 adb 执行)
wifi7core --adb apply --band 5g --width 160 --sec wpa3
```

---

## 架构演进与语言重写对比 (Kotlin vs Go vs Rust)

为了支撑长期的模块化演进与潜在的代码重构，工程深入评估了三大技术演进路线（详见完整剖析报告 [REWRITE_ANALYSIS.md](docs/REWRITE_ANALYSIS.md)）：

| 路线方案 | 核心定位 | 核心优势 | 潜在短板 |
| :--- | :--- | :--- | :--- |
| **方案 A：全栈 Kotlin** | Android 原生顶级公民，Jetpack Compose + Coroutines + MVI | 1. 与 Android Binder、Shizuku 及系统隐藏服务无缝原生契合<br>2. 语法高度现代化（空安全、密封类模式匹配）<br>3. 手机端用户体验与开发维护效率最高 | 强依赖 Android ART 运行时，脱离 Framework 后无法作为独立的纯 Linux 二进制使用 |
| **方案 B：Go + Kotlin** | 跨端极客混合架构，Go 静态编译为 ARM64 独立 ELF 守护进程 | 1. 语法极简易维护，并发模型直观<br>2. 极佳的跨平台能力，一套代码可无缝编译为 Windows / Linux PC 桌面端热点调试 CLI<br>3. 可作为独立进程在后台常驻并通过 Socket 通信 | 1. 带有约 15MB~30MB 的 Go Runtime 与 GC 内存占用<br>2. 缺乏成熟的 Android Binder 原生库，需借助外部管道封装 |
| **方案 C：Rust 核心方案** | 系统级硬核底层，直通 Linux 内核 `nl80211` / Netlink | 1. 零运行时 (Zero-Runtime) 无 GC，常驻内存仅 ~1MB，二进制仅几百 KB<br>2. 原生对接 Linux C-ABI，直通 `nl80211` 射频接口，控制延迟微秒级<br>3. 部署灵活：既可编译为 JNI 动态库内嵌，也可编译为独立静态 ELF | 学习曲线最陡峭，所有权机制与 NDK 交叉编译心智负担最高 |

---

## 兼容性与机型说明

- **优先适配设备**：OPPO Find X7 Ultra 卫星版（PHY120）、OnePlus 12、OnePlus Ace 3 等 ColorOS 14+ 旗舰机型。
- **推荐处理器**：高通骁龙 8 Gen 2、高通骁龙 8 Gen 3、高通骁龙 8 至尊版（Snapdragon 8 Elite）及 2026 年后续高通旗舰平台。
- **6GHz 频段说明**：6GHz (Wi-Fi 6E/7 320MHz) 频段受国内无线电监管与高通固件区域代码锁定，在国行固件中默认不开放，本工具在界面上已对其进行防护置灰。

---

## Shizuku 无线 ADB 与自动保活守护（Watchdog）

### 电脑切换系统（如从 Linux 切换到 Windows）掉 Shizuku 的根本原因
1. **USB 物理链路重置**：当电脑关机、重启或切换系统时，主板 USB 供电与链路会产生瞬时复位（VBUS Reset），手机侧的 `adbd` 检测到 USB 链路挂起后会向子进程发送 `SIGHUP` 信号，从而杀死依附于该 session 的 `shizuku_server`。
2. **Windows 端 ADB 冲突与抢占**：Windows 启动时如果有各类手机助手、后台 ADB 服务或驱动加载，会在 USB 枚举时发送 ADB 重置包，重置手机侧的 ADB 认证与连接上下文。

### 自动化解决方案（已内置于本应用）
本工具内置了全局**无线 ADB 端口锁定**与**独立自愈守护进程 (`shizuku_watchdog.sh`)**：
1. **开启全局无线端口 5555**：执行 `setprop service.adb.tcp.port 5555`，使手机即使断开 USB 数据线，网络侧 ADB 监听仍然常驻（监听 `[::]:5555`）。
2. **电池与 Doze 白名单锁定**：将 Shizuku、Dhizuku 及本应用加入 `deviceidle whitelist`，防止 ColorOS 后台冻结。
3. **独立自愈守护进程 (`PPID 1`)**：
   - 守护进程运行在系统 `init` 根进程下（脱离 USB shell 生命周期）；
   - 每 8 秒自动检测 `shizuku_server`；
   - 若检测到被系统杀死或电脑切系统重置，立即动态寻址 `/data/app/.../lib/arm64/libshizuku.so` 原生引导二进制，**无需电脑介入自动秒级拉起 Shizuku**！
4. **无线使用与电脑双系统平滑切换**：
   - 当需要在电脑上使用或切系统测试热点时，**直接拔掉 USB 线**即可！由于脱离了 USB 物理总线，Windows 启动绝不会对手机上的 Shizuku 产生任何冲击；
   - 若在 Windows 下需要执行 ADB 调试，只需在 Windows 终端中运行：
     ```cmd
     adb connect <手机IP>:5555
     ```
     （手机热点默认网关为 `192.168.43.1:5555`，局域网 Wi-Fi 或 USB 网络共享 IP 亦可直接直连）。


### 6 GHz 测试与双频入口（2026-10-19）

2.4+5 GHz 双频/MLO 产品入口已移除。6 GHz 仅在直接 Root 通道验证 UID 0 后开放；
ADB/Shizuku 中灰显，点击提示需要 Root。Root 仍不代表设备已开放 6 GHz：实际可用
SAP 信道为空时拒绝提交。产品不自动修改国家码，后续设备实验按
`docs/tasks/TASK-6GHZ-UNLOCK.md` 当前计划单独确认。


6 GHz 标准表已补全常规主信道与特殊信道 2，并按设备完整频宽块过滤；PSC 仅作扫描标记。
ROM 不支持 `getUsableChannels` 时读取当前热点能力，空能力或查询失败仍拒绝启动，
不会把理论信道表当作已解锁信道。测试记录见
[6 GHz 信道与启动报告](docs/tasks/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md)。
