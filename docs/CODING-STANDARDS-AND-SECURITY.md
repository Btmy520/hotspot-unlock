# 代码规范与安全红线（Coding Standards & Security Redlines）

> 更新日期：2026-11-29 · 适用范围：本仓库全部代码层（Rust `wifi7core`、Kotlin Jetpack Compose、Java 兼容层与 `binderbridge`、Android/Host Shell 脚本、资源与文档）
> 本文档为本项目的**确定性工程标准与一票否决级安全红线**，与 [`.editorconfig`](../.editorconfig)、[`rust/rustfmt.toml`](../rust/rustfmt.toml)、[`rust/Cargo.toml`](../rust/Cargo.toml) 及 [`CONTRIBUTING.md`](./CONTRIBUTING.md) 配套执行。

---

## 一、当前代码质量与工具链统一基线（2026-11-29 实测）

经过 Step 1–Step 5 系统治理，全仓已达成以下统一基线：

| 维度 | 当前已达成的统一状态 |
|---|---|
| 缩进、换行与空白 | ✅ 全仓 **0 个 Tab**（4 空格 / Shell 2 空格）、**0 个 CRLF**（Unix `LF`）、**0 处行尾空白**，由 [`.editorconfig`](../.editorconfig) 强制统一 |
| Rust 工具链与规范 | ✅ **Rust Edition `2024`**（`rustc 1.99.0`，MSRV `1.85`）、`cargo fmt --check` 0 差异、`clippy --all-targets -- -D warnings` 0 告警、生产代码 **0 处 `.unwrap()`**、`wifi7core` 体积 **`879,704 / 880,000` B** |
| Android Gradle 主线 | ✅ **Gradle `9.9.3`** + **AGP `9.5.3`** + **`compileSdk 37.1`** + **JDK `25.0.5` (`JavaVersion.VERSION_25`)** + **Kotlin `2.4.21` (`JvmTarget.JVM_25`)** + **Compose `1.13.0`** + **Material 3 Expressive `1.5.0` 正式版**；0 编译告警、Android Lint `NewApi` 硬门禁 |
| 旧版 `build.sh` 与 19 回归脚本 | ✅ 全部告别 Java 1.8，统一由 **JDK 25 编译 `--release 17`**（兼容仓内 `D8 8.2.42`），19/19 主机回归脚本通过 |
| 导入与注解卫生 | ✅ 全仓 Kotlin/Java（含单测）**0 处通配符导入**；所有 `@Suppress` 均有原因说明 |
| 公开 API 中英双语注释 | ✅ 全仓公开 API 统一遵循下文 **2.2 节分级双语注释契约** |
| Shell 与双语资源 | ✅ 设备脚本统一 `#!/system/bin/sh` 且通过 `sh -n`；EN/ZH 各 **683 条**字符串键 100% 对称 |

> **留存演进项（持续跟踪）**：
> 1. 4 个历史超大文件（`MainActivity.java` 受保护、`standalone_6g.rs`、`HotspotBackendController.kt`、`HomeScreen.kt`）与 `standalone_6g.rs` 顶部的存量局部 Clippy 豁免，后续按模块职责逐步拆分消减；
> 2. 与 Shizuku `UID 2000` 共用的 `/data/local/tmp/wifi7core` 及 `binderbridge.dex`（当前受 SHA-256 资产印记核验），后续演进中拆出 Direct Root 私有部署副本（见红线 S2）。

---

## 二、跨语言通用代码规范

### 2.1 基础格式（由 `.editorconfig` 锁定）

- **编码与换行**：全仓强制 `UTF-8`（无 BOM）、Unix `LF`、文件末尾保留单一空行、禁止行尾多余空格。
- **缩进**：Rust / Kotlin / Java / XML / Gradle / TOML 统一 **4 空格**；Shell 脚本统一 **2 空格**；严禁使用 Tab。
- **行宽**：Rust 上限 **110 列**（`rust/rustfmt.toml`）；Kotlin / Java 上限 **120 列**（仅测试夹具 JSON 与难以折行的原始 POSIX Shell 命令允许例外）。

### 2.2 中英双语注释契约（分级双语制）

本项目面向国内外开发者与底层射频维护场景，采用**“公开 API 双语摘要 + 行内 Why 中英融合 + 零用户文案硬编码”**的三级标准：

1. **公开 API / 模块 / 核心类型文档注释（`///` / `//!` / `/** ... */`）——必须中英双语**：
   - **英文在前**：简洁准确描述接口契约、参数含义、返回值与错误条件（适配 IDE 提示、开源阅读与 Rust `doctest`）；
   - **中文紧随**：使用 `中文：...` 说明业务语境、ColorOS/高通硬件背景与边界约束。
   - **Rust 标准示例**（保持 `# Errors` / `# Examples` 与 doctest 代码块不变）：
     ```rust
     /// Resolves the IEEE 802.11 operating class and center frequency for a 6 GHz channel.
     /// 中文：计算 6 GHz 主信道与目标频宽对应的 IEEE 802.11 工作类别及中心频点。
     ```
   - **Kotlin / Java 标准示例**：
     ```kotlin
     /**
      * Normalizes a draft profile against active privilege capabilities and feature gates.
      * 中文：按当前权限通道与功能门禁对草稿执行合规归一化，无 Root 时自动回落至 5 GHz。
      */
     ```
     简短公开常量/字段允许单行紧凑格式：`/** English summary. 中文：中文说明。 */`。
2. **行内实现注释（`//`）——只写 Why，不机械逐句双翻**：
   - 仅解释“为什么这样做”（安全红线 `[S1]`–`[S10]`、ColorOS/高通驱动坑点、数学公式如鞋带面积质心），推荐单行“中文原因 + 英文专业术语/符号”（例：`// [S4] 仅允许 dm-verity 分区下的 .ko，防止任意路径 insmod`），避免无意义翻译把代码行翻倍。
3. **代码符号、协议与用户可见文案**：
   - 所有标识符、枚举名、JSON 字段、技术日志一律使用英文；
   - 面向终端用户的中英文文案**严禁硬编码在逻辑代码中**，必须分别放入 Android `values/` + `values-zh/`（683/683 键对称）或 Rust `i18n.rs`。

### 2.3 模块化与单一真相源

- 新增源码文件目标 **≤ 600 行**，超过 **800 行** 须按职责拆分；单个函数原则上 **≤ 80 行**。
- 禁止裸数值业务判断（如 `if bw_id == 6`），一律走领域枚举与常量表；Android UI 不得维护第二份静态信道许可表。

---

## 三、分语言编码规范

### 3.1 Rust（`rust/wifi7core` · Edition 2024）

| 规则项 | 强制要求 |
|---|---|
| 格式化与 Clippy | 提交前必须通过 `cargo fmt --all -- --check` 与 `cargo clippy --all-targets -- -D warnings` |
| 零 `unwrap()` | 生产路径绝对禁止 `.unwrap()` / `.expect()`（仅 `#[cfg(test)]` 允许带说明的 `.expect("reason")`） |
| 豁免规范 | **禁止新增文件级 `#![allow(...)]`**；局部 `#[allow(clippy::...)]` 必须精确到最小项并说明原因 |
| 公共 API 双语文档 | 所有 `pub` 类型、函数、常量、模块必须具备符合 2.2 节规范的中英双语 `///` / `//!` 注释；doctest 必须真实可运行 |
| 错误处理 | 使用 `thiserror` 定义类型化分层错误，严禁吞掉错误或将非零退出码静默转为成功 |
| 依赖与体积红线 | 仅允许纯 Rust crate（零 C/NDK 依赖），禁止引入异步运行时（如 `tokio`）；`aarch64-unknown-linux-musl` release ELF 严守 **`≤ 880,000` 字节**（当前 `879,704` 字节） |
| 厂商扩展边界 | OEM 私有适配仅允许写入 `vendor/` 并挂载至有序静态表 `vendor::REGISTRY`（`GenericQualcommAdapter` 恒居末尾）；`domain/` 零平台依赖、`orchestrator/` 零厂商硬编码分支 |

### 3.2 Kotlin 与 Jetpack Compose（`app/src/main/java/...` · Kotlin 2.4.21 / JVM 25）

| 规则项 | 强制要求 |
|---|---|
| 代码风格 | 严格遵循 `kotlin.code.style=official`；**生产与测试代码均禁止通配符导入（`import ...*`）** |
| 状态与重组 | 状态载体标记 `@Immutable`；Composable 保持无状态/纯渲染，严禁在 Composable 内直接发阻塞 IO、`ShellUtils` 命令或线程休眠 |
| 单向数据流 | 所有特权操作、异步轮询、互斥锁（`ControlOperationState`）与生命周期停表统一收口在 `HotspotBackendController`；退后台立即停轮询并失效瞬态快照 |
| 草稿与事实分离 | `RadioDraftState`（意图）与 `RuntimeHotspotStatus`（运行事实）严格隔离，绝不以草稿回填运行态 |
| MD3E 设计合规 | 严格遵循 Material 3 Expressive `1.5.0` 官方组件与 token（`FloatingToolbarDefaults` 64 dp 高度 / 8 dp 内边距 / 4 dp 项距 / 8 dp ToolbarToFabGap / 16 dp ScreenOffset / 无硬描边 tonal 层级 / `secondaryContainer` 导航选中色）；多边形旋转必须以真实二维面积质心为轴，高频动效放在 `graphicsLayer` / `drawBehind` 阶段保持 0 重组，并尊重 `AppTheme.reducedMotion` |
| 权限驱动 UI | 所有 Root-only 控件由 `PrivilegeState.canUse6Ghz()` 统一控制可见性——无已验证 Root 时直接隐藏并自动回退草稿 |
| 抑制注解 | `@Suppress(...)` 必须附带单行注释说明为何框架 API / JVM 类型擦除不可避免 |

### 3.3 Java（JDK 25 脱糖兼容 `minSdk 33` + `build.sh` `--release 17`）

| 规则项 | 强制要求 |
|---|---|
| 编译与向下兼容边界 | Gradle 主线使用 **JDK 25 (`JavaVersion.VERSION_25`)** + D8/R8 脱糖兼容 Android 13+（`minSdk 33`）；允许使用的 JDK 17–25 **可脱糖语言特性**：`var`、`switch` 表达式、文本块、`instanceof` 模式匹配、`record`、`sealed`、`switch` 模式匹配、未命名变量 `_`、JDK 25 JEP 513 灵活构造体（`super()` 前置校验） |
| Android ART 禁用运行时 API 黑名单 | **严禁在 Android 端调用 ART 13/14 缺失的 JDK 21–25 运行时标准库/VM API**：虚拟线程 `Thread.ofVirtual()`、`ScopedValue`、`StructuredConcurrency`、`java.lang.foreign.*`、`Stream.gather()`、`SequencedCollection`（如 `List.getFirst()`）；由 `app/build.gradle` 的 **`lint { error 'NewApi' }`** 硬拦截 |
| 兼容链边界 | 由 `build.sh` 与 `scripts/test-*.sh` 共享编译的 `app/src/main/java/com/btmy/wifi7hotspot/*.java` 及 `binderbridge/` 须兼容 **`--release 17`**（匹配仓内 `D8 8.2.42`） |
| 导入与受保护文件 | 禁止通配符导入；未经明确批准不得修改 `app/src/main/AndroidManifest.xml` 与 `MainActivity.java`；变更 `BridgeRequest` JSON Schema 必须同提交同步 Rust、BinderBridge 与双端单测 |

### 3.4 Shell 脚本与嵌入式 POSIX Shell

| 规则项 | 强制要求 |
|---|---|
| 解释器区分 | 手机端脚本（`app/src/main/assets/*.sh` 及嵌入 Rust/Kotlin 的设备命令）必须严格兼容 Android `mksh` / POSIX `sh`（`#!/system/bin/sh`），**禁止使用 Bash 专有语法**（数组 `arr=()`、`[[ ... ]]`、`<(...)`、`local -n`）；主机脚本使用 `#!/usr/bin/env bash` + `set -euo pipefail` |
| 静态语法测试 | 任何嵌入式 Shell 生成器（`standalone_6g.rs`、`RegulatoryUnlockHelper.kt`、`MultiBandHotspotHelper.kt`）必须配备单元测试，调用宿主 `/bin/sh -n` 校验零语法错误 |
| Heredoc 隔离 | 嵌套 heredoc 必须使用全局唯一前缀定界符（如 `HU6G_DAEMON_EOF` / `HU6G_CONF_EOF` / `HUMB_*_EOF`），单引号禁止意外展开（`<<'SENTINEL'`），闭合符**必须顶格列 0** |
| 变量引用与自杀防护 | 所有变量必须双引号包裹（`"$VAR"`）；禁止在 inline `su -c` 中用 `pkill -f` 误匹配自身命令行，优先按 PID / `pidof` 精确终止 |

---

## 四、安全红线（S1–S10，一票否决，不可妥协）

> 本项目直接操作 Android Root（`UID 0`）、内核无线模块（`rmmod`/`insmod`）、`hostapd` 与网络策略路由。以下 **10 条安全红线**在代码评审与发版前具有最高否决权。

### S1. 特权能力双层校验，绝不轻信 UI 或客户端声明
- 所有 Root 专属能力（6 GHz 独立热点、驱动重载、监管区解锁、并发绕过、客户端 PHY、检查点、配置事务、MLO 诊断）必须在 **Rust 核心 / 执行层实测目标执行身份 `id -u == 0`**。
- 严禁仅凭前端隐藏控件、请求 JSON 标志或 PC 侧 `--adb` 放行 Root 操作；普通 Shizuku（`UID 2000`）不得隐式提权。

### S2. Root 运行时最小权限隔离，禁止在 `/data/local/tmp` 生成 Root 执行链
- 所有 Root 守护脚本、运行时状态文件、PID 文件与日志**必须位于 `0700 root:root` 私有目录**（如 `/dev/hu6g_rt` 或 `/data/adb/...`），子 shell 强制执行 `umask 0077`。
- 传递给原厂 `hostapd` 的配置文件仅授予最小必要权限 **`0640 root:wifi`**，严禁 `chmod 666` / `777`。
- **严禁** Root 进程执行或 `source` 任何由非 Root 可写目录动态生成的脚本。
- **已知演进项（安全债追踪）**：当前 `wifi7core` 与 `binderbridge.dex` 因需与 Shizuku `UID 2000` 共用而位于 `/data/local/tmp`（受 SHA-256 资产印记校验）；后续架构升级应将 Direct Root 通道执行的静态二进制独立部署至 `0700 root:root` 私有目录（如 `/data/adb/hotspot-unlock/`），彻底消除 TOCTOU 替换面。

### S3. 命令注入与配置注入零容忍
- 任何动态参数（密码、SSID、桥接路径、接口名、JSON 负载）传入 Shell 前必须经过 `exec::shell_quote()` 单引号转义，或经过严格字符集白名单校验（如接口名仅允许 `^[a-zA-Z0-9_.-]+$`）。
- 写入 `hostapd.conf` 的 `ssid=` 与 `wpa_passphrase=` / `sae_password=` **必须拒绝包含 `\r`、`\n`、`\0` 控制字符**，防止借 SSID/口令向 `hostapd.conf` 注入任意配置指令。
- 严禁使用 `eval`、`sh -c "$USER_INPUT"` 或未引号包裹的命令拼接。

### S4. `dm-verity` 路径白名单与零持久分区写入
- `insmod` 允许加载的内核模块路径必须经 `readlink -f` 规范化后严格匹配：
  `^/(vendor|vendor_dlkm|odm|odm_dlkm)/lib/modules/[A-Za-z0-9_./-]+\.ko$`
- 内存覆盖的目标 INI 路径必须经 `readlink -f` 规范化后严格匹配：
  `^/(mnt/vendor/persist|vendor|odm)/[A-Za-z0-9_./-]+\.ini$`
- **绝对禁止** `mount -o remount,rw` 修改 `/system`、`/vendor`、`/odm`、`/persist` 或直接写盘覆盖原厂驱动与固件文件；所有射频/驱动调优必须采用**内存 `tmpfs` 只读 `bind-mount`**，保证设备重启后 100% 自动恢复出厂状态。

### S5. 失败即闭合（Fail-Closed）与加密安全不可降级
- 功能开关关闭（例如 `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED == false`）、权限失效、参数异常或设备能力未知时，必须直接阻断并抛出显式错误，严禁静默降级继续执行。
- **6 GHz 强制安全红线**：6 GHz 频段强制纯 **WPA3-SAE + PMF（`ieee80211w=2`）**，严禁降级为 Open、WPA2-PSK 或混合模式。
- **无 CAS 事务红线**：对于 Android Framework 不提供 Compare-And-Swap 的配置写入（如 `config-transaction`），若桥接响应丢失或结果未知，严禁自动重试或伪报未写入。

### S6. 观测诚实性红线（禁止造假与夸大）
- 严禁以命令退出码 `0` 冒充热点运行成功；2.4 / 5 GHz `apply` 必须通过连续两次独立状态采样核对频段、频宽与显式主信道，6 GHz `apply` 必须核对真实内核 6 GHz 频率并拦截 2.4/5 GHz 静默劫持。
- 严禁把 `2882 Mbps` / `5764 Mbps` 理论 PHY 峰值展示为实测吞吐，严禁把“请求了 Wi-Fi 7”等同于“客户端已按 802.11be 关联”，严禁把休眠门禁或单链路研究包装为已上线多射频 / AP MLO 产品能力。

### S7. 生命周期对称回收与系统稳定护栏
- 任何创建的 `bind-mount`、`swlan*` 虚拟接口、`hostapd` / `dhcp-server` / 转发守护进程、`ip rule` / `iptables` 规则都必须具备对应的清理逻辑；启动中途失败时必须立即回滚，严禁残留孤儿进程、错误频段 AP 或永久悬挂的挂载点。
- 执行驱动 `rmmod`/`insmod` 前必须先执行 `wait_wifi_off`，重载与射频启动后必须执行带二次复检的 `ensure_wifi_on`，且必须在 `WifiHal` 初始化完成后再卸载 INI 临时挂载，防止手机 Wi-Fi 状态机假死。

### S8. 隐私保护与仓库卫生红线
- **严禁**在应用日志、`logcat`、脱敏诊断报告、单元测试夹具、Markdown 文档或 Git 提交中出现：
  - 真实 Wi-Fi 密码 / 预共享密钥 / 完整未脱敏 `SoftApConfiguration` Parcel；
  - 真实 BSSID / MAC 地址、设备序列号、个人路由器 SSID、个人内网/公网 IP；
  - 签名私钥文件（`*.jks`、`*.keystore`、`*.pem`）、API Token、个人宿主机绝对路径（如 `/home/<username>/...`）；
  - 未脱敏的真机研究会话目录（`sessions/`、`checks/`、`private/`）、构建产物（`*.apk`、`build/`、`target/`）与本地临时大文件（`scratch/`、`*.rpm`）。

### S9. 供应链与可复现构建红线
- 仓库内跟踪的自研预编译资产（`app/src/main/assets/wifi7core`、`binderbridge.dex`）必须与当前分支源码一一对应，不得提交来源不明的二进制文件；**严禁向仓库提交 Google Android SDK 或第三方工具二进制**（如 `tools/android.jar`、`tools/aapt2`、`tools/r8.jar`、`tools/uber-apk-signer.jar`、`tools/shizuku-*`，均已由 `.gitignore` 拦截并改由 `scripts/_resolve-android-sdk.sh` 从本机 `ANDROID_HOME` / Gradle 自动解析），仓库根目录遵循 [MIT License](../LICENSE)。
- 发布构建必须开启 R8 压缩（`minifyEnabled true`、`shrinkResources true`）并保留 `proguard-rules.pro` 最小 keep 集；禁止在 Release 构建中关闭签名校验或引入明文 HTTP 远端更新。

### S10. 无线电合规与真机实验授权红线
- 严禁在用户不知情的情况下自动静默篡改设备监管国家码；启用 6 GHz 发射必须保留明确法规提示与用户确认流程。
- 面向真机的底层驱动/内核实验必须每次获得明确授权，实验前保存完整配置基线，实验后逐字节核对恢复结果并记录失败与清理证据。

---

## 五、提交与发版前强制门禁清单（Pre-flight Checklist）

每次向 `dev` 提交代码或准备推送至远程仓库前，依次执行以下门禁：

```bash
# 1. Rust 2024 格式化、静态分析、测试与体积红线（修改 rust/ 时必跑）
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl
test "$(wc -c < target/aarch64-unknown-linux-musl/release/wifi7core)" -le 880000
cd ..

# 2. Android Compose (JDK 25 + Kotlin 2.4.21) 单元测试、NewApi Lint 与 Release 构建
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease --offline

# 3. 19 个主机回归脚本（JDK 25 --release 17）与资产 Shell POSIX 语法校验
for f in scripts/test-*.sh; do bash "$f" || exit 1; done
for f in app/src/main/assets/*.sh; do sh -n "$f"; done

# 4. 中英双语资源键对称校验（EN / ZH 各 683 键）
for name in strings.xml ui_home.xml ui_legacy_layout.xml ui_navigation.xml; do
  en=$(grep -c '<string ' "app/src/main/res/values/$name")
  zh=$(grep -c '<string ' "app/src/main/res/values-zh/$name")
  test "$en" -eq "$zh" || { echo "MISMATCH $name: en=$en zh=$zh"; exit 1; }
done

# 5. Git 空白、零通配符导入、隐私扫描与文档链接核验
git diff --check
! grep -rnE '^\s*import\s+.*\.\*\s*$' app/src/ binderbridge/src/
git status -sb
```
