# Wi-Fi 7 Turbo Hotspot (OPPO / OnePlus 旗舰定制版)

专为 **OPPO (ColorOS)** 与 **OnePlus (一加)** 高通骁龙旗舰芯片（Snapdragon 8 Gen 2 / 8 Gen 3 / 8 至尊版及后续新一代处理器，基于 OPPO Find X7 Ultra、一加 12、一加 Ace 3 等机型）量身打造的高性能特权无线热点调优引擎。

借助 Shizuku (ADB UID 2000) 特权桥接或电脑 ADB 调试管道，免 Root 深度穿透厂商默认频宽策略，强开 160MHz DFS 满血超宽频宽与 Wi-Fi 7 (802.11be / 4096-QAM) 极速调制，实现 2882 Mbps 满血理论握手协商速率。

---

## 核心特性

1. **5GHz 160MHz 满血极速（主力推荐）**
   - 击穿 ColorOS 默认 80MHz (UNII-3) 频宽限制，激活 160MHz DFS 满血超大频宽。
   - 通过 ACS 连续信道集约束，将工作范围精确锚定在 `[36, 40, 44, 48, 52, 56, 60, 64]` 连续物理频段中。
   - 理论物理层握手协商速率达 **2882 Mbps**（Wi-Fi 7 / 2x2 MIMO 160MHz / 4096-QAM）。
   - 完美兼容所有支持 160MHz 的 PC（Intel Wi-Fi 6 AX200/AX210/BE200、Killer 系列网卡等）与手机客户端。

2. **Wi-Fi 7 (802.11be) 协议与 4096-QAM 强开**
   - 强制激活底层芯片 IEEE 802.11be 与 802.11ax 高级调制特性。
   - 开启 4096-QAM（每个符号调制 12 bit 数据，相比 Wi-Fi 6 1024-QAM 吞吐理论再提速 20%）。
   - 开启 EHT (Extremely High Throughput) 超高吞吐能力。

3. **双重特权权限架构与双运行时机制**
   - **Shizuku 运行时 (In-App)**：集成 Shizuku 官方 AIDL 客户端，普通用户免 Root 授予 ADB 权限即可在手机界面上一键生效。
   - **独立命令行运行时 (Native ELF)**：核心引擎为 Rust 编写的静态链接原生二进制 `wifi7core`（约 600KB，冷启动 < 5ms，零 ART 开销），可独立运行于终端、自动化脚本或 PC 桌面端（经 `adb shell` 远程驱动），零 Android UI 依赖。

4. **常驻防休眠锁 (Anti-Sleep Lock)**
   - 针对 ColorOS / Android 自动断连策略，强制将 `config_wifiFrameworkSoftApShutDownTimeoutMilliseconds` 锁定至 2147483647 毫秒（约 24.8 天）。
   - 强行关闭系统闲置关热点逻辑（`soft_ap_timeout_enabled = 0`），保证无设备接入时热点始终长效运行。

5. **全功能全球互联网网络共享 (NAT / DHCP 修复)**
   - 底层配置 `TetheringRequestParcel` 的 `connectivityScope = 1` (`CONNECTIVITY_SCOPE_GLOBAL`)，彻底解决第三方热点启动后无法分配 IP 或无网络连接的 Bug。
   - 自动开启蜂窝移动网络（5G/4G）NAT 转发与 DHCP 服务。

6. **Google Material Design 3 (MD3) 设计与多语言支持**
   - 界面严格遵循 Material Design 3 暗黑色彩体系（Dark Elevation Tokens）。
   - 动态英雄状态卡片、2x2 射频指标看板、实时内核日志控制台。
   - **零硬编码规范**：所有文案、指标、提示信息均由 Android 资源系统（`res/values/strings.xml` 与 `res/values-zh/strings.xml`）管理。
   - **CLI 动态国际化**：独立底层命令行根据系统语言环境（`persist.sys.locale`）自动在中英文之间无缝切换，并支持 `--lang zh/en` 手动指定。

---

## 技术栈剖析

| 模块层级 | 技术栈与核心组件 | 技术细节与设计原理 |
| :--- | :--- | :--- |
| **应用表现层 (UI)** | Android 14+ (API 34) 原生开发, MD3 | 基于原生组件构建，纯暗黑质感布局，零引入重型第三方 UI 库，极致轻巧。 |
| **特权 IPC 桥接** | Shizuku SDK, Binder IPC | 借助 Shizuku 建立特权进程 Binder 通信桥，免 Root 获得 UID 2000 (Shell) 系统级调度权。 |
| **底层核心引擎** | Rust 2021, 静态 musl ELF + 极简 Java Binder 传输桥 | 领域/编排/厂商逻辑全部在零运行时 Rust 侧；仅最终 Binder 落点由 `binderbridge.dex`（纯 JSON 传输层）反射 `ServiceManager`、`IWifiManager`、`ITetheringConnector` 完成。 |
| **射频调度策略** | ColorOS 隐藏调试通道 + hostapd ACS 算法 | 突破 ColorOS 底层 `wifi_cap_center_debug_routine` 160M 锁定，利用 ACS 约束算法规避手动锁信道跌频 Bug。 |
| **独立构建工具链** | AAPT2, D8/R8, uber-apk-signer, Bash | 完全脱离庞大臃肿的 Gradle/Android Studio，仅需几秒即可完成资源编译、Dex 生成与 v1/v2/v3 签名。 |

---

## 核心射频突破与原理剖析

### 1. 手动锁定信道 36 跌落至 40M/20M 的 Bug 根因

在以往的无线调优工具中，若直接通过 AIDL 接口调用 `setChannel(36, BAND_5GHZ)`，热点虽然能成功在信道 36 启动，但频宽往往会剧烈跌落至 40MHz 甚至 20MHz。其根因如下：

1. **Android hostapd AIDL 参数缺失**：
   当调用 `setChannel(channel)` 时，Android 框架会在内部自动置位 `enableAcs = false`（禁用自动信道选择）。而 Android 的标准 `SoftApConfiguration` AIDL 接口中**缺失**了配置从信道与捆绑中心频率（`vht_oper_centr_freq_seg0_idx` / `he_oper_centr_freq_seg0_idx`）的字段。
2. **hostapd 保护性回退**：
   在禁用 ACS 且缺乏中心频率索引时，底层的 `hostapd` 守护进程无法确定如何向上或向下捆绑相邻信道（例如 36+40+44+48+52+56+60+64），为了保证无线电合规，hostapd 会采取保守降级，安全回落至标准 40MHz（HT40+）或 20MHz。
3. **ColorOS 底层射频白名单限制**：
   在 ColorOS 体系内，`OplusWIFICapCenterManager` 默认将热点频段锁定为 `5Gband4`（80MHz 限制）。

### 2. 解决方案：ColorOS 射频控制器激活与 ACS 信道集约束

本工程通过双重机制彻底攻克了该问题：
1. **激活底层 160MHz 射频配置模式**：
   通过系统配置通道执行 `settings put secure wifi_cap_center_debug_routine 101`，触发 ColorOS 内部 `OplusWIFICapCenterManager.enable5g160MSoftAp(true)`，解除底层 160MHz 限制。
2. **ACS 约束信道集绑定**：
   保持 ACS 启用状态（`enableAcs = true`），调用 `setBand(BAND_5GHZ)`，并使用 `setAllowedAcsChannels(BAND_5GHZ, [36, 40, 44, 48, 52, 56, 60, 64])` 将 ACS 的选择空间严格限制在低频 UNII-1 + UNII-2A 的连续连续块中。这样既提供了捆绑拓扑所需的信道连续性，又让 hostapd 能够自动计算出正确的中心频率（5250 MHz，信道 50），成功以满血 160MHz 启动。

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
│           ├── binderbridge.dex       # 极简 Binder 传输桥 (JSON→隐藏 API，零业务逻辑)
│           ├── shizuku_watchdog.sh    # Shizuku 服务保活守护脚本
│           └── wifi7.sh               # 兼容薄壳 (转发至 wifi7core)
├── rust/                              # Rust 核心引擎 workspace (domain/orchestrator/vendor/exec)
├── binderbridge/                      # binderbridge.dex 的 Java 源码 (JSON 传输层)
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
├── wifi7hotspot-oppo.apk              # 编译输出的高兼容签名 APK
└── README.md                          # 项目说明文档
```

---

## 一键编译与安装

本工程内置全套绿色构建工具链，无需安装数十 GB 的 Android Studio，秒级极速编译：

### 1. 仅编译打包 APK
```bash
cd /home/btmy520/wifi7hotspot
./build.sh
```
编译产物位于 `wifi7hotspot-oppo.apk`。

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
sh /data/local/tmp/wifi7.sh apply --band 5g --width 160 --channel 36 --sec wpa3 --be true

# 2. 停止热点并释放射频资源
sh /data/local/tmp/wifi7.sh stop

# 3. 查询当前底层热点运行状态 (人类可读 / JSON 供脚本解析)
sh /data/local/tmp/wifi7.sh status
/data/local/tmp/wifi7core status --json

# 4. 直接调用 Rust 原生引擎 (指定语言环境)
/data/local/tmp/wifi7core apply --band 5g --width 160 --channel 36 --lang zh

# 5. PC 桌面端远程驱动 (wifi7core 交叉编译为桌面二进制后经 adb 执行)
wifi7core --adb apply --band 5g --width 160 --sec wpa3
```

---

## 架构演进与语言重写对比 (Kotlin vs Go vs Rust)

为了支撑长期的模块化演进与潜在的代码重构，工程深入评估了三大技术演进路线（详见完整剖析报告 [REWRITE_ANALYSIS.md](file:///home/btmy520/wifi7hotspot/docs/REWRITE_ANALYSIS.md)）：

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
