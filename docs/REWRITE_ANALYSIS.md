# Wi-Fi 7 极速热点重写可行性剖析与架构解耦计划

本规划针对当前 OPPO / OnePlus Wi-Fi 7 极速热点工具的长期架构演进，深入评估采用 **Kotlin** 或 **Go (Golang)** 进行重写的可行性、优劣势，并制定了一套**高内聚、低耦合、高度可读**的现代化分层重构方案。

---

## 一、 当前工程架构现状与重构动因

### 1. 现状痛点
* **UI 与底层逻辑交织**：在当前原型阶段，[`MainActivity.java`](file:///home/btmy520/wifi7hotspot/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java) 同时承担了 Android 视图事件、Shizuku 跨进程调用、底层 Shell 指令拼接、`dumpsys` 文本正则解析等多种职责。
* **语言与运行时扩展受限**：若未来希望将核心热点调优能力迁移到 PC 命令行工具、远程守护进程或模块化 SDK，紧耦合的 Java Activity 结构难以直接复用。

### 2. 重构核心目标
* **低耦合 (Low Coupling)**：界面渲染（UI）、权限调度（Bridge/Privilege）、射频核心策略（Core Engine）彻底隔离，接口面向抽象编程。
* **高可读性 (High Readability)**：消除模板代码，引入强类型领域模型（Domain Models）与显式状态流。
* **灵活可替换**：底层执行核心可在 Kotlin 内部实现与 Go 独立守护进程之间自由切换。

---

## 二、 Go 与 Kotlin 语言重写优势与可行性对比

```mermaid
graph TD
    subgraph KotlinPath["方案 A: 全栈 Kotlin (推荐)"]
        K_UI["Jetpack Compose MD3 界面"] -->|StateFlow| K_VM["MVI / MVVM 状态中心"]
        K_VM -->|Coroutines| K_ENG["Kotlin 射频编排引擎"]
        K_ENG -->|AIDL Binder| K_SHZ["Shizuku 原生进程桥"]
    end

    subgraph GoPath["方案 B: Go + Kotlin 混合架构 (极客/跨端)"]
        G_UI["Kotlin / Compose MD3 视图壳"] -->|Unix Domain Socket / RPC| G_CORE["Go wifi7-core (arm64 独立静态二进制)"]
        G_CORE -->|Netlink / Shell / /sys| G_SYS["Linux 内核射频控制"]
        G_CORE -.->|也可作为| G_CLI["PC 端 ADB 命令行调试工具"]
    end
```

### 1. 核心维度全方位对比

| 评估维度 | **Kotlin 重写** | **Go (Golang) 重写** |
| :--- | :--- | :--- |
| **Android 平台契合度** | **100% 原生顶级公民**。完全融入 Android ART 运行时，无任何兼容性层开销。 | **混合架构 (Hybrid)**。Go 无法原生绘制 Android 原生 MD3 控件，需保留轻量前端或采用 RPC 桥接。 |
| **Shizuku / Binder 访问** | **零成本直接调用**。Shizuku 官方 SDK 原生采用 Java/Kotlin 编写，直接进行 AIDL Binder IPC 通信。 | **需经过桥接**。Go 原生无法直接调用 Android Binder 接口，必须通过外部管道调用封装脚本或 Shell。 |
| **并发与异步处理** | **Coroutines (协程) + Flow**：响应式状态流（StateFlow）天然契合 Android 界面异步刷新，可读性极佳。 | **Goroutine + Channel**：极低内存开销的高并发模型，擅长长连接监听、网络套接字与流式日志转发。 |
| **代码可读性与现代化** | 空安全、数据类（`data class`）、密封接口（`sealed interface` 模式匹配）、高阶函数，语义清晰。 | 少即是多（Simplicity）、显式错误处理（`if err != nil`）、正交组合，结构极其规整，无隐藏行为。 |
| **编译产物与跨端部署** | 编译为标准 Android APK (`.dex`)，需安装在 Android 系统内运行。 | **单个静态 ARM64 ELF 二进制**（无外部依赖）。可直接丢到 `/data/local/tmp` 独立运行，也可直接作为 PC 端 CLI。 |

---

## 三、 技术选型建议

### 建议 1：若追求最佳的「Android 手机端用户体验与开发效率」
> **首选：全栈 Kotlin (Kotlin 2.x + Coroutines + 状态机架构)**

* **为什么最好**：
  1. Shizuku 和 Android 隐藏系统服务（`TetheringManager`、`SoftApConfiguration`）是 Java/Kotlin 的天下。全栈 Kotlin 能在不脱离类型安全的前提下，直接与系统底层 Binder 通信。
  2. 使用 Kotlin 密封类（`sealed class`）建模射频状态与热点配置，状态转移一目了然，Bug 率极低。
  3. 构建链最平滑，可无缝对接 Google 最新工具链。

### 建议 2：若追求「跨端 CLI、极客工具链、脱离 Android 框架的独立核心」
> **首选：Go (核心引擎/CLI) + Kotlin (MD3 UI 交互前端)**

* **为什么有独特优势**：
  1. 使用 Go 编写 `wifi7-core`，打包成仅几 MB 的纯静态 `arm64` Linux 原生可执行文件。
  2. 该二进制无需 Android 系统签名，只要拥有 ADB Shell (UID 2000) 即可独立在后台常驻运行，并通过 Unix Domain Socket 向外提供状态查询与模式切换接口。
  3. **额外收益**：同一个 Go 核心代码，直接 `go build` 即可在你的 Linux 笔记本或 Windows 电脑上编译出控制手机热点的桌面端 CLI 工具！

---

## 四、 极低耦合的分层架构设计蓝图 (Clean Architecture)

为了保证不论未来选择 Kotlin 还是 Go 都能无缝替换，系统被清晰拆分为 **4 个解耦层**：

```text
┌────────────────────────────────────────────────────────┐
│  1. 表现层 (Presentation Layer)                        │
│     - Activity / Compose 视图组件                      │
│     - 仅负责 MD3 UI 渲染与捕获用户点击                 │
└───────────────────────────▲────────────────────────────┘
                            │ (观察 StateFlow / Event)
┌───────────────────────────▼────────────────────────────┐
│  2. 领域模型层 (Domain Layer)                          │
│     - 纯业务数据实体 (HotspotState, RadioBand, Channel) │
│     - 状态机与用例 (SwitchTo160MhzUseCase)             │
│     - 零 Android SDK 依赖，纯逻辑抽象                  │
└───────────────────────────▲────────────────────────────┘
                            │ (调用抽象接口)
┌───────────────────────────▼────────────────────────────┐
│  3. 调度与策略引擎 (Engine / Orchestrator)              │
│     - Wifi7Orchestrator: 组装热点关闭、配置下发、重启   │
│     - RadioConfigValidator: 校验 OPPO/一加 机型射频合规 │
└───────────────────────────▲────────────────────────────┘
                            │ (通过抽象执行器调用)
┌───────────────────────────▼────────────────────────────┐
│  4. 权限与底层执行适配器 (Privilege Infrastructure)    │
│     - IPrivilegeExecutor 接口                           │
│       ├── ShizukuExecutor (Kotlin 原生 Binder)         │
│       ├── AdbProcessExecutor (进程管道执行)            │
│       └── GoDaemonExecutor (通过 Unix Socket 调 Go)    │
└────────────────────────────────────────────────────────┘
```

---

## 五、 三阶段重构实施路线图 (Action Plan)

### 阶段一：当前 Java 代码的接口解耦与分层重构（已就绪）
* **目标**：在不改变现有运行机制的前提下，将 `MainActivity.java` 拆解为单一职责模块。
* **行动清单**：
  1. 建立 `model/` 包：定义 `HotspotConfig`、`HotspotMetrics` 实体。
  2. 建立 `engine/` 包：将 `wifi7.sh`、`wifi7ap.dex` 的参数编排封装为 `Wifi7Controller`。
  3. 建立 `executor/` 包：抽象 `CommandExecutor` 接口，解耦 Shizuku 与底层命令。

### 阶段二：语言迁移落地（二选一路径）

#### 路径 A：迁移为 Kotlin 现代化架构
1. **引入 Kotlin 编译器支持**：在构建脚本中接入 `kotlinc`。
2. **重写 Domain & Engine**：
   - 使用 Kotlin Coroutines `suspend fun` 替代阻塞式执行。
   - 使用 `Flow<String>` 实现控制台日志的实时背压发射。
   - 使用 `sealed interface HotspotAction` 统一所有操作意图。
3. **重写 UI 交互层**：保持极度精简的 UI 控制器，彻底与底层 Shell 字符串解耦。

#### 路径 B：迁移为 Go 引擎 + 混合架构
1. **编写 Go 核心引擎 (`wifi7-core`)**：
   - 使用 Go 编写 `cmd/wifi7d/main.go`。
   - 实现高通骁龙 8 Gen 3 射频接口检测、国家码强制写入、DFS 信道监控。
   - 暴露简易 Unix Domain Socket `/dev/socket/wifi7.sock` 或标准输入输出协议。
2. **交叉编译**：
   ```bash
   CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -ldflags="-s -w" -o wifi7-core
   ```
3. **轻量前端对接**：
   - Android App 仅负责启动/守护 `wifi7-core`，通过 Socket 发送 JSON 指令：`{"action": "switch_5g_160m"}`。

### 阶段三：自动化构建与工程化沉淀
* 编写双模编译支持脚本，一键生成：
  - Android 最终签名安装包 (`wifi7hotspot-oppo.apk`)。
  - PC 端直接调试手机热点的独立可执行文件（若采用 Go 路径）。
* 完善单测覆盖，确立 OPPO Find X7 Ultra 与一加 12 的硬件参数回归用例。
