# REPORT: 2026-11-29 全栈工具链升级、MD3E 胶囊与 27 图形质心旋动、全仓双语 API 文档及开源合规收尾

- **日期**：2026-11-29
- **分支**：`dev`（与 `feature/6ghz-standalone-hotspot` 同步）
- **版本**：`1.10.0` / `versionCode 13`（应用名 `hotspot unlock`，包名 `com.btmy.wifi7hotspot`）
- **验证真机**：OPPO Find X7 Ultra（`PHY120`，Android 16 / ColorOS，无线 ADB 逐阶段实机部署与冷启动复核）

---

## 一、本轮核心工程交付（Steps 1 ~ 6）

### 1. 代码风格与规范基线（Step 1）
- 建立根目录 `.editorconfig` 与 `gradle.properties`（`kotlin.code.style=official`），编写并定稿 [代码规范与安全红线（S1–S10）](../../CODING-STANDARDS-AND-SECURITY.md)。
- 对 Rust 源码执行 `cargo fmt --all` 全量格式化，消除 Kotlin 测试中全部通配符导入（全仓 `0` 通配符导入），并为 `HotspotRuntimeModels.kt` 的 `@Suppress("UNCHECKED_CAST")` 补齐类型安全说明。

### 2. 全栈工具链与语言现代基线升级（Step 2 & Step 2.5）
| 组件 | 升级前 | 升级后（已真机验证） |
| --- | --- | --- |
| JDK / JVM Target | JDK 17 / 21 | **OpenJDK 25.0.5**（`JavaVersion.VERSION_25` + `JvmTarget.JVM_25` + AGP D8/R8 脱糖至 `minSdk 33`） |
| Android Lint 门禁 | 默认 | `lint { error 'NewApi' }` 强门禁（阻断 `minSdk 33` 缺失的 JDK 21–25 运行时 API） |
| Gradle / AGP | Gradle 9.4.1 / AGP 9.x | **Gradle 9.9.3** / **AGP 9.5.3** |
| Compile SDK | 37.0 | **`compileSdk 37.1`**（`release(37) { minorApiLevel = 1 }`） |
| Kotlin & Compose 编译器 | 2.2.x | **Kotlin `2.4.21`** + Compose Compiler `2.4.21`（修复 `HotspotApp.kt` 冗余安全调用告警，0 编译告警） |
| Compose UI / Material 3 | 1.12 / `1.5.0-beta02` | **Compose UI `1.13.0`** / **Material 3 Expressive `1.5.0` 正式稳定版** |
| Rust Edition | `2021` | **Rust Edition `2024`**（`wifi7core` 静态体积由 `879,912 B` 缩减至 **`879,704 / 880,000 B`**，余量 `296 B`） |

- 新增 `compat/Jdk25SyntaxContract.java` 与 `Jdk25CompatibilityTest.java`，验证 `record`、`sealed`、`SwitchBootstraps`、`MatchException`、未命名 `_` 与 JEP 513 构造器语法在 `major version 69` 字节码下经 D8/R8 完整脱糖至 `minSdk 33` DEX。

### 3. 遗留构建脚本与 19 项主机侧回归升级（Step 3）
- 将 `build.sh` 与全部 19 个 `scripts/test-*.sh` 升级至 JDK 25 `--release 17`（兼容 D8，同时兼容 `--enable-native-access=ALL-UNNAMED`）。
- 修复 `RadioConfigTest.java` 中滞后的 `--hidden-ssid false` 断言，19 / 19 主机侧回归脚本全部通过，并在 `PHY120` 上实测重编的 `binderbridge.dex`（`81,148 B`）实时查询 5 GHz 160 MHz 信道返回正常。

### 4. MD3E 胶囊导航栏规范对齐与 27 精选图形质心旋动（Step 4）
- 严格对齐官方 `FloatingToolbarDefaults` 规范：Classic 统一胶囊 Dock、Arc 底部胶囊及大屏 `AdaptiveNavigationRail` 统一为 `64.dp` 容器高度、`8.dp` 内边距、`48.dp` 触控目标、`4.dp` 项间距、`8.dp` `ToolbarToFabGap`（紧邻 `64.dp` FAB）、`16.dp` `ScreenOffset`、无描边 `surfaceContainerHigh` + `6.dp` 阴影、`secondaryContainer`/`onSecondaryContainer` 选中胶囊与 `labelLarge` 字号。
- 从 Material 3 Expressive 官方 35 个 `MaterialShapes` 中精选 **27 个旋转视觉均衡图形**（剔除 8 个深凹/扁平/方向性强图形：`Heart`、`Boom`、`SoftBoom`、`SemiCircle`、`PixelTriangle`、`Arrow`、`Bun`、`Fan`），采用洗牌袋 `Md3eShapeDeck` + 64 项 LRU `Md3eMorphCache`。
- 用精确 Shoelace 二维面积质心 `(centroidX, centroidY)` 替代外接框中心作为旋转枢轴，配合 `0.54` 径向包络缩放与 `0.46x` 凸圆投影，消除偏心图形旋转偏摆；新增 `FloatingDockShapesTest.kt`（5 项单测；Gradle 单测增至 **64 / 64**）。

### 5. 全仓公开 API 中英双语文档覆盖（Step 5）
- 在 **零可执行逻辑改动**、严守受保护文件（`AndroidManifest.xml` 与 `MainActivity.java` 零触碰）的前提下，为全仓 **142 个源文件**补齐统一格式（英文主述 + `中文：...`）的公开 API 文档注释：
  - Rust (`rust/wifi7core/src` 53 文件)：**186 / 186**（100%，含全部 doctest）；
  - Kotlin (`app/src/main/java/.../*.kt` 29 文件)：**53 / 53** 顶层公开及内部 API（100%）；
  - App Java (`app/src/main/java/.../*.java` 44 文件)：**89 / 89** 公开类型及方法（100%）；
  - BinderBridge Java (`binderbridge/src/` 16 文件)：**100%** 公开类型、枚举与方法。

### 6. GitHub 开源合规整改与 `dev` 历史脱壳（Step 5.5）
- **移除第三方 SDK / JAR 二进制并重写 `dev` 历史**：将 `tools/android.jar`（26.3 MB）、`tools/r8.jar`（15.3 MB）、`tools/aapt2`（6.4 MB）、`tools/uber-apk-signer.jar`（3.2 MB）及 `tools/shizuku-*` 从 `dev` 全部历史提交中彻底清除（本地保留只读安全分支 `backup/pre-oss-purge-4242e27`），经 `git rev-list --objects dev` 复核 **0 残留对象**，`dev` 远端推送包体积由 ~74 MB 缩减至 **~9.8 MB**。
- **纯净克隆态本机 SDK 自动解析**：新增 `scripts/_resolve-android-sdk.sh`，改造 `build.sh`、`scripts/test-radio-config.sh` 与 `scripts/test-security-contract.sh` 自动从 `ANDROID_HOME` / `local.properties` / Gradle 缓存解析工具链与 Shizuku AAR，无第三方二进制的纯净目录实测全部构建与测试一次通过。
- **开源协议、无线电监管与商标免责声明**：新增根目录 [LICENSE](../../../LICENSE)（MIT License），在 [README.md](../../../README.md) 补齐中英双语无线电监管合规声明与独立开源商标免责声明，并对活跃源码与工具脚本中的测试序列号与本机绝对路径完成脱敏。

---

## 二、最终质量门禁汇总（2026-11-29 实测）

| 检查项 | 实测结果 | 门禁要求 |
| --- | --- | --- |
| Rust 2024（`fmt` / `clippy -D warnings` / 全套测试） | **235 单测 + 8 CLI + 11 集成 + 8 doctest 全通过** | 零告警、全通过 |
| `wifi7core` ARM64 musl 静态体积 | **879,704 字节**（余量 296 B） | `≤ 880,000` B |
| `binderbridge.dex`（Android SDK `d8.jar` 编译） | **81,148 字节**（`PHY120` 实测 5G 160MHz 查询通过） | 随源码同步 |
| Android Gradle（`:app:testDebugUnitTest` / `:app:lintDebug` / `:app:assembleRelease`） | **64 / 64 单测通过，0 编译告警，0 Lint Error** | `NewApi` 硬门禁 |
| 主机侧 Java / Bridge 回归脚本 + Python 工具单测 | **19 / 19 脚本 + 68 / 68 Python 单测通过** | 纯净克隆态通过 |
| EN / ZH 字符串资源对称性 + Markdown 相对链接 | **683 / 683 键完全一致，全仓 0 断链** | 强制一致 |
| `dev` 历史第三方 SDK/JAR 二进制审计 | **0 残留对象，洁净推送体积 ~9.8 MB** | 符合公开开源合规 |
| 真机 `PHY120` 安装与冷启动 | **原签名 R8 Release 包覆盖安装成功，0 `AndroidRuntime:E`** | 逐阶段实机复核 |

---

## 三、远端推送说明

- **切勿执行 `git push --all`**（本地保留了脱壳前备份分支 `backup/pre-oss-purge-4242e27` 及历史研究分支）。
- 仅推送已清洗的 `dev` 分支即可将干净的 ~9.8 MB 开源历史发布到 GitHub：

```bash
git remote add origin <your-github-repo-url>
git push -u origin dev:main   # 或 git push -u origin dev
```
