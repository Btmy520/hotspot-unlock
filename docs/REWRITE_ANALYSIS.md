# hotspot unlock 重写可行性剖析与架构解耦规划

> **🕓 历史文档（2026-10）**：本文是当时的技术选型与可行性分析，不是当前状态说明。
> 文中“2882 Mbps 实测”“MLO 已打通”等结论已被后续实机报告纠正；当前状态见 [项目读本](GUIDE.md) 与 [阅读须知](notes/READ-FIRST.md)。

本文档针对 OPPO / OnePlus Wi-Fi 7 极速热点工具的工程演进，全面总结当前阶段的技术突破与成果，深入评估采用 **Kotlin**、**Go (Golang)** 与 **Rust** 进行长期重写的可行性、优劣势，并制定标准化的分层重构路线。

---

## 一、 当前工程阶段成果与架构现状

### 1. 核心技术突破与阶段成果（已完成并在真机验证）
- **160MHz 频宽回落 Bug 彻底解决**：
  - 明确了 Android hostapd 在手动指定信道时因缺少二次中心频率参数（`vht_oper_centr_freq_seg0_idx`）导致禁用 ACS 后回退至 40MHz/20MHz 的机制。
  - 通过注入 ColorOS 隐藏控制代码 `settings put secure wifi_cap_center_debug_routine 101` 激活 `OplusWIFICapCenterManager` 160M 射频能力。
  - 使用 `setBand(BAND_5GHZ)` 配合 `setAllowedAcsChannels(BAND_5GHZ, [36, 40, 44, 48, 52, 56, 60, 64])` 精准锚定 160MHz 连续信道集，实测稳定握手 **2882 Mbps**。
- **全栈零硬编码与国际化 (I18N)**：
  - UI 布局与指标展示彻底解耦，由 `res/values/strings.xml` 与 `res/values-zh/strings.xml` 统一管理。
  - 领域数据模型 [`RadioConfig.java`](../app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java) 通过 `Context` 动态检索文案，废除内联三元表达式。
  - 核心引擎 `HotspotEngine.java`（历史 Java 实现，已由 Rust `wifi7core` 替代） 实现多语言感知与 `--lang` 覆盖，控制台输出中英动态适配。
- **双运行时分离架构**：
  - 实现了应用内界面操作（Shizuku 模式）与独立命令行（`hotspotengine.dex` 由 `app_process` 独立运行）双通道，核心逻辑已初步具备独立性。

### 2. 后续长期演进痛点
- **Java 8 语言表达力受限**：当前构建工具链基于 Java 8 / 17 编译 Stubs，缺少现代语言的高级特性（如 Kotlin 密封类模式匹配、协程异步流式处理、Go 纯静态交叉编译、Rust 零运行时与系统级内存安全）。
- **进程生命周期与异步回调**：当前界面采用经典 `Handler` 轮询与文本流正则解析，后续重写可演进为统一的响应式状态机（MVI / StateFlow）。

---

## 二、 全栈 Kotlin vs Go+Kotlin vs Rust 三大方案深度对比

```mermaid
graph TD
    subgraph PathA["方案 A: 全栈 Kotlin (Android 原生体验首选)"]
        K_UI["Jetpack Compose MD3 界面"] -->|StateFlow| K_VM["MVI 状态中心"]
        K_VM -->|Coroutines| K_ENG["Kotlin 射频编排引擎"]
        K_ENG -->|AIDL Binder| K_SHZ["Shizuku 原生进程桥"]
    end

    subgraph PathB["方案 B: Go + Kotlin 混合架构 (极客/跨端开发首选)"]
        G_UI["Kotlin / Compose MD3 前端"] -->|Unix Domain Socket| G_CORE["Go wifi7-core (ARM64 静态 ELF)"]
        G_CORE -->|Netlink / Shell / /sys| G_SYS["Linux 内核射频控制"]
        G_CORE -.->|复用核心代码| G_CLI["PC 桌面端跨平台调试工具"]
    end

    subgraph PathC["方案 C: Rust 核心方案 (极致性能/系统级首选)"]
        R_UI["Kotlin / Compose MD3 前端"] -->|JNI 或 Socket| R_CORE["Rust wifi7-rs (lib.so 或 ELF)"]
        R_CORE -->|nl80211 / Netlink C-ABI| R_NL["Linux nl80211 无线子系统"]
        R_CORE -->|IPC / Binder| R_SYS["Android 系统底层服务"]
    end
```

### 核心维度综合对比矩阵

| 评估维度 | **方案 A：全栈 Kotlin (Kotlin 2.x)** | **方案 B：Go + Kotlin 混合架构** | **方案 C：Rust 核心方案 (Rust 2024)** |
| :--- | :--- | :--- | :--- |
| **Android 平台契合度** | **100% 原生顶级公民**。直接运行于 ART 运行时，无任何调用胶水开销。 | **混合架构**。需依赖 RPC / Socket / 管道桥接，无法原生绘制 UI。 | **双模支持**。可编译为 JNI 动态库内嵌，或编译为独立静态守护进程。 |
| **Android Binder / 隐藏 API** | **零成本直接访问**。原生支持 AIDL Binder 与系统隐藏服务反射。 | **无法直接调用**。Go 缺乏成熟 Android Binder 支持，需通过 Shell 间接封装。 | **支持但略繁琐**。可借助 AOSP `binder_ndk` 或 JNI 回调 Java 框架。 |
| **Linux 内核与射频交互 (nl80211)** | 较弱。必须依赖 Android Framework 或外部 Shell 命令。 | 良好。标准库与第三方库支持 Netlink，网络编程简便。 | **极致统治力**。对 C-ABI 零开销互操作，直接操作 `nl80211` / `ioctl`。 |
| **运行时开销与垃圾回收 (GC)** | 依赖 ART GC，受 Android 进程生命周期管控。 | 带有 Go Runtime 与并发 GC（内存占用约 15MB~30MB）。 | **零运行时 (Zero-Runtime)**。无 GC，内存开销极小（约 1MB~3MB）。 |
| **编译产物体积** | 打包在 APK DEX 中，体积微乎其微。 | 单个静态 ELF 约 5MB ~ 12MB。 | 单个静态 ELF 经过 Strip/LTO 后仅 **500KB ~ 2MB**。 |
| **开发效率与心智负担** | **最高**。生态完善，语法现代，IDE 支持极佳。 | **适中**。语法极简，并发直观，学习曲线平缓。 | **最低/最高门槛**。所有权、借用检查器与 NDK 交叉编译门槛高。 |
| **跨端 / PC 命令行复用** | 需借助 Kotlin Multiplatform (KMP)。 | **极佳**。同一套逻辑可轻松交叉编译为 Windows / Linux PC CLI。 | **极佳**。无外部依赖，可无缝编译为 PC 跨平台调试命令行。 |

---

## 三、 Rust 方案的独特优势与局限性剖析

### 1. 相比 全栈 Kotlin 的优势
- **脱离 Android Framework 限制**：
  Kotlin 强依赖 Android Framework 的 Java 抽象层，一旦厂商闭源系统服务做混淆或权限收紧，Java 反射容易失效；而 Rust 能够直接绕过 Framework，下沉至 Linux 内核无线子系统（`cfg80211` / `nl80211`），直接监控射频事件、信道拥塞度与物理层速率。
- **极致的启动速度与低资源开销**：
  无需拉起 JVM/ART 运行时，Rust 守护进程常驻后台仅占用 1MB 左右常驻内存，零 GC 停顿，适合作为设备长效常驻的网络管理守护进程。
- **AOSP 官方底层未来标准**：
  从 Android 13 开始，Google 已将 Rust 确立为 Android 底层开发的一等公民（蓝牙堆栈 Fluoride/Gabeldorsche、Keystore2、DNS 解析器等均采用 Rust 重写），长线技术方向与 Android 演进一致。

### 2. 相比 Go + Kotlin 的优势
- **无垃圾回收与确定性延迟**：
  Go 的三色标记清除 GC 在高吞吐或低内存环境下可能引起微秒至毫秒级抖动，而 Rust 拥有确定性的析构（RAII），对无线数据帧调度零延迟。
- **灵活的部署形态 (JNI 与 ELF 双模)**：
  Go 编译为 Android `.so` 动态库非常笨重（带有整套 Go 运行时调度器，JNI 交互极为别扭）；而 Rust 编写 JNI C-ABI 导出（`extern "C"`）原生自然，既可打包为 `libwifi7_core.so` 随 App 启动，也可编译为单文件静态 ELF 随 Shell 独立运行。
- **极小二进制体积**：
  Go 编译出来的可执行文件包含完整运行时（通常 8MB+），而 Rust 经过 `opt-level = "z"`、LTO 与 `strip` 优化后，二进制体积仅需几百 KB，便于快速部署至 `/data/local/tmp`。

### 3. Rust 方案的劣势与代价
- **开发门槛与心智负担极高**：
  Rust 的严格所有权系统、借用检查机制、生命周期标注以及 `unsafe` 边界处理，使得原型迭代与日常维护成本显著高于 Kotlin 和 Go。
- **Java Framework 隐藏接口交互成本**：
  诸如 `TetheringManager.startTethering`、ColorOS `wifi_cap_center_debug_routine` 等机制本质上是 Android Java 层独有的系统服务，Rust 若要操纵它们，仍必须借助 JNI 反射调用 Java 或执行 Shell 字符串，无法完全脱离 Java 胶水代码。

---

## 四、 最终技术选型决策树

```text
你追求什么？
├── 追求「纯 Android 客户端极佳体验 + 最快开发效率 + 零维护包袱」
│   └── 结论：【全栈 Kotlin 2.x】 (首选推荐)
│       - 理由：Shizuku 原生契合，Compose MD3 原生流畅，直接操作系统 Binder，无胶水层。
│
├── 追求「极客工具链 + 快速跨平台桌面 CLI + 简单易读的代码」
│   └── 结论：【Go 守护进程 + Kotlin UI】
│       - 理由：Go 学习成本最低，高并发极快，`GOOS=windows/linux` 一秒编译 PC 调试端。
│
└── 追求「系统底层硬核控制 + 零运行时开销 + 长期技术护城河」
    └── 结论：【Rust 核心 + Kotlin UI】
        - 理由：直通 Linux nl80211 无线内核，二进制仅几百 KB，零 GC 损耗，双模 JNI/ELF 自由切换。
```

---

## 五、 低耦合分层架构设计蓝图 (Clean Architecture)

为了保证后续无论选择 Kotlin、Go 还是 Rust 都能即插即用替换底层，系统维持严格的 **4 个解耦层级**：

```text
┌────────────────────────────────────────────────────────┐
│  1. 表现层 (Presentation Layer)                        │
│     - Activity / Compose MD3 视图组件                  │
│     - 仅负责 UI 状态渲染与用户交互触发                 │
└───────────────────────────▲────────────────────────────┘
                            │ (观察 StateFlow / 响应式事件)
┌───────────────────────────▼────────────────────────────┐
│  2. 领域模型层 (Domain Layer)                          │
│     - 纯业务数据实体 (HotspotState, RadioBand, Channel) │
│     - 状态机与用例 (ApplyRfProfileUseCase)             │
│     - 零平台依赖，纯逻辑抽象                          │
└───────────────────────────▲────────────────────────────┘
                            │ (调用抽象接口)
┌───────────────────────────▼────────────────────────────┐
│  3. 调度与编排引擎 (Orchestration Engine)              │
│     - Wifi7Orchestrator: 组装热点关闭、参数配置、重启   │
│     - RadioConfigValidator: 校验高通平台射频频段合规性 │
└───────────────────────────▲────────────────────────────┘
                            │ (通过抽象执行器调用)
┌───────────────────────────▼────────────────────────────┐
│  4. 权限与底层执行适配器 (Privilege Infrastructure)    │
│     - IPrivilegeExecutor 抽象接口                       │
│       ├── KotlinShizukuExecutor (Kotlin 原生 Binder)   │
│       ├── GoDaemonExecutor (通过 Unix Socket 调 Go)    │
│       └── RustNativeExecutor (通过 JNI / nl80211 调 Rust)│
└────────────────────────────────────────────────────────┘
```
