# 代码规范与安全红线（Coding Standards & Security Redlines）

> 生效日期：2026-11-29 · 适用范围：本仓库全部代码层（Rust `wifi7core`、Kotlin Jetpack Compose、Java 兼容层与 `binderbridge`、Android/Host Shell 脚本、资源与文档）
> 本文档为本项目的**确定性工程标准与一票否决级安全红线**，与 [`.editorconfig`](../.editorconfig)、[`rust/rustfmt.toml`](../rust/rustfmt.toml)、[`rust/Cargo.toml`](../rust/Cargo.toml) 及 [`CONTRIBUTING.md`](./CONTRIBUTING.md) 配套执行。

---

## 一、现状体检：当前代码风格是否统一？（2026-11-29 实测）

**结论：底层卫生高度整洁，但跨语言规范尚未完全统一（存在 6 项可量化的客观漂移）。**

### 1.1 已达到统一的部分

| 检查维度 | 实测结果（Kotlin 36 / Java 89 / Rust 53 文件） |
|---|---|
| 缩进字符与换行符 | ✅ 全仓 **0 个 Tab**（统一 4 空格）、**0 个 CRLF**（统一 Unix `LF`）、**0 处行尾空白** |
| Rust 生产路径 `unwrap()` | ✅ 工作区强制 `clippy::unwrap_used = "deny"`，生产代码 **0 处 `.unwrap()`** |
| 生产代码通配符导入 | ✅ Java（89 文件）与 Kotlin 生产源码均为 **0 处**通配符导入 |
| Shell 平台分层与语法 | ✅ 设备端脚本统一 `#!/system/bin/sh` 且全部通过 `sh -n`；主机回归脚本统一 `#!/usr/bin/env bash` |
| 双语资源对称性 | ✅ EN / ZH 各 **683 条**字符串键 100% 一一对应 |

### 1.2 客观存在的 6 处不统一（后续治理基线）

1. **自动化格式化覆盖不对称**：此前仅 Rust 有 `rustfmt.toml` + Clippy，根目录缺少 `.editorconfig`（本次已补齐），`gradle.properties` 未声明 `kotlin.code.style=official`（本次已补齐），Kotlin/Java 侧尚未接入强制 `ktlint`/`detekt`。
2. **Rust 有 5 个文件存在 `rustfmt` 格式漂移，且 `standalone_6g.rs` 含文件级批量 Clippy 豁免**：
   - `cargo fmt --all -- --check` 检出 5 个文件存在行宽/换行偏离：`main.rs`、`status.rs`、`orchestrator/payload.rs`、`orchestrator/verify.rs`、`orchestrator/standalone_6g.rs`；
   - `standalone_6g.rs` 顶部存在文件级 `#![allow(...)]` 批量豁免 14 条 Clippy 规则（其余 52 个 Rust 文件仅有 2 处精确到函数/结构体级的局部 `#[allow]`）。
3. **源码注释语言混用**：Rust 层中文（475 行）与英文（868 行）注释并存；Kotlin（英文 398 / 中文 1）与 Java（英文 287 / 中文 0）几乎全英文。
4. **单文件膨胀与超长行**：
   - 4 个核心文件超过 1,400 行：`MainActivity.java`（1,634 行）、`standalone_6g.rs`（1,614 行）、`HotspotBackendController.kt`（1,548 行）、`HomeScreen.kt`（1,478 行）；
   - `>120` 字符行集中在内嵌 Shell 模板与测试 JSON 夹具中（Kotlin 87 行 / Rust 100 行 / Java 715 行）；测试文件 `ThemeTokensTest.kt` 存在 2 处通配符导入。
5. **Java 双编译级别并存**：`build.sh` 固定 `-source 1.8 -target 1.8`（minSdk 29），Gradle 侧使用 `JavaVersion.VERSION_11`（minSdk 33），`app/src/main/java/*.java` 与 `binderbridge/` 必须维持 Java 8 语法兼容。
6. **Root 运行时路径新旧分层**：6 GHz 独立热点运行态已加固至 `0700 root:root /dev/hu6g_rt`，但与 Shizuku `UID 2000` 共享执行的 `/data/local/tmp/wifi7core` 及 `/data/local/tmp/binderbridge.dex` 仍位于 `shell` 可写目录（当前依靠 SHA-256 资产印记核验，尚未拆分 Root 独立二进制路径）。

---

## 二、跨语言通用代码规范

### 2.1 基础格式（由 `.editorconfig` 统一锁定）

- **编码与换行**：全仓强制 `UTF-8`（无 BOM）、Unix `LF`、文件末尾保留单一空行、禁止行尾多余空格。
- **缩进**：Rust / Kotlin / Java / XML / Gradle / TOML 统一 **4 空格**；Shell 脚本统一 **2 空格**；严禁使用 Tab。
- **行宽**：Rust 上限 **110 列**（`rust/rustfmt.toml`）；Kotlin / Java 上限 **120 列**（仅测试夹具 JSON 与难以折行的原始 POSIX Shell 命令允许例外）。

### 2.2 命名、注释与模块化

- **标识符与注释语言**：
  - 所有代码标识符、日志键名、错误枚举、JSON 协议字段必须使用**清晰英文**；
  - **新增/修改的代码注释优先统一使用英文**（避免跨层中英混杂）；存量中文注释按“触碰即顺手统一”原则演进，不为了改注释制造无意义大 diff；
  - 面向用户的中英文展示文案**严禁硬编码在业务逻辑中**，必须分别进入 Android `values/` + `values-zh/`（保持键 100% 对称）或 Rust `i18n.rs`。
- **单文件与函数体量红线**：
  - 新增源码文件目标 **≤ 600 行**，超过 **800 行** 必须按职责拆分为内聚子模块；
  - 单个函数原则上 **≤ 80 行**；禁止继续向 `standalone_6g.rs`、`HotspotBackendController.kt`、`HomeScreen.kt` 堆叠非核心职责，新增独立能力应拆出独立文件（如 `standalone_6g/dhcp.rs`、`standalone_6g/daemon.rs`）。
- **禁止裸魔法数与重复真相源**：
  - 频段、频宽、安全类型、信道映射一律走领域枚举与常量表；Android UI 不得维护第二份静态信道许可表，必须以 `wifi7core` 返回值为准。

---

## 三、分语言编码规范

### 3.1 Rust（`rust/wifi7core`）

| 规则项 | 强制要求 |
|---|---|
| 格式化与 Clippy | 提交前必须通过 `cargo fmt --all -- --check` 与 `cargo clippy --all-targets -- -D warnings` |
| 零 `unwrap()` | 生产路径绝对禁止 `.unwrap()` / `.expect()`（仅 `#[cfg(test)]` 测试代码允许带说明的 `.expect("reason")`） |
| 豁免规范 | **禁止新增文件级 `#![allow(...)]`**；局部 `#[allow(clippy::...)]` 必须精确到最小项并在上一行写明原因；逐步消减 `standalone_6g.rs` 顶部存量豁免 |
| 公共 API 文档 | 所有 `pub` 类型、函数、字段必须有 `///` 文档注释（编译告警 `missing_docs`）；doctest 示例必须真实可运行 |
| 错误处理 | 使用 `thiserror` 定义领域/编排/执行分层错误枚举，严禁吞掉错误或将非零退出码静默转为成功 |
| 依赖与体积红线 | 仅允许纯 Rust crate（零 C/NDK 依赖），禁止引入异步运行时（如 `tokio`）；`aarch64-unknown-linux-musl` release ELF 严守 **`≤ 880,000` 字节**（当前 `879,912` 字节，新增逻辑必须先评估或腾挪体积） |
| 厂商扩展边界 | OEM 私有适配仅允许写入 `vendor/` 并挂载至有序静态表 `vendor::REGISTRY`（`GenericQualcommAdapter` 恒居末尾）；`domain/` 零平台依赖、`orchestrator/` 零厂商硬编码分支 |

### 3.2 Kotlin 与 Jetpack Compose（`app/src/main/java/...`）

| 规则项 | 强制要求 |
|---|---|
| 代码风格 | 严格遵循 `kotlin.code.style=official`；**生产与测试代码均禁止通配符导入（`import ...*`）** |
| 状态与重组 | 状态载体标记 `@Immutable`；Composable 保持无状态/纯渲染，严禁在 Composable 内直接发阻塞 IO、`ShellUtils` 命令或线程休眠 |
| 单向数据流 | 所有特权操作、异步轮询、互斥锁（`ControlOperationState`）与生命周期停表统一收口在 `HotspotBackendController`；进入后台必须立即停轮询并失效瞬态快照 |
| 草稿与事实分离 | `RadioDraftState`（意图）与 `RuntimeHotspotStatus`（运行事实）必须保持独立对象，不得将草稿参数回填到运行态展示 |
| 权限驱动 UI | 所有 Root-only 控件必须由 `PrivilegeState.canUse6Ghz()` 统一控制可见性——无已验证 Root 时直接隐藏而非展示无效报错入口，并触发 `fallbackFromSixGhzIfNeeded(false)` |
| 动效与性能 | 高频动画（按压缩放、轨道变形、频谱绘制）须在 `graphicsLayer` / `drawBehind` / `Canvas` 阶段完成以实现 0 重组，并尊重 `AppTheme.reducedMotion` |
| 抑制注解 | `@Suppress(...)` 必须附带单行注释说明为何类型擦除/框架 API 不可避免 |

### 3.3 Java（`app/` 兼容层与 `binderbridge/`）

| 规则项 | 强制要求 |
|---|---|
| 语言兼容 | `app/src/main/java/*.java` 与 `binderbridge/` 必须严格兼容 **Java 8** 语法（禁止使用 `var`、record、switch 表达式等 Java 10+ 特性，确保 `./build.sh` 不被破坏） |
| 导入与可见性 | 禁止通配符导入；核心字段尽量 `final` 不可变；包级私有常量仅在 `com.btmy.wifi7hotspot` 内部共享 |
| 受保护文件 | 未经明确批准，不得修改 `app/src/main/AndroidManifest.xml`、`MainActivity.java` 及 `app/build.gradle` 锁定依赖版本 |
| 跨端协议同步 | 凡变更 `BridgeRequest` / JSON Schema，必须在同一提交内同步修改 Rust `orchestrator/payload.rs`、`binderbridge/.../Main.java` 及双端单元测试 |

### 3.4 Shell 脚本与嵌入式 POSIX Shell

| 规则项 | 强制要求 |
|---|---|
| 解释器区分 | 手机端脚本（`app/src/main/assets/*.sh` 及嵌入 Rust/Kotlin 的设备命令）必须严格兼容 Android `mksh` / POSIX `sh`（`#!/system/bin/sh`），**禁止使用 Bash 专有语法**（数组 `arr=()`、`[[ ... ]]`、进程替换 `<(...)`、`local -n`）；主机脚本使用 `#!/usr/bin/env bash` + `set -euo pipefail` |
| 静态语法测试 | 任何嵌入式 Shell 生成器（如 `standalone_6g.rs`、`RegulatoryUnlockHelper.kt`、`MultiBandHotspotHelper.kt`）必须配备单元测试，直接调用宿主 `/bin/sh -n` 校验生成脚本零语法错误 |
| Heredoc 隔离 | 嵌套 heredoc 必须使用全局唯一、语义化的定界符（如 `HU6G_DAEMON_EOF` / `HU6G_CONF_EOF` / `HUMB_WRAP_EOF`），使用单引号禁止意外展开（`<<'SENTINEL'`），且闭合定界符**必须顶格位于第 0 列**（禁止被 `.trimIndent()` 留出前导空格） |
| 变量引用与清理 | 所有路径与变量展开必须双引号包裹（`"$VAR"`）；禁止在脚本中使用无保护 `rm -rf $VAR/*` |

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
- 写入 `hostapd.conf` 的 `ssid=` 与 `wpa_passphrase=` / `sae_password=` **必须拒绝包含 `\r`、`\n`、`\0` 控制字符**，防止攻击者借 SSID/口令向 `hostapd.conf` 注入任意配置指令（如 `ctrl_interface` 或脚本钩子）。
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
- 仓库内跟踪的预编译资产（`app/src/main/assets/wifi7core`、`binderbridge.dex`）必须与当前分支源码一一对应，不得提交来源不明的二进制文件。
- 发布构建必须开启 R8 压缩（`minifyEnabled true`、`shrinkResources true`）并保留 `proguard-rules.pro` 最小 keep 集；禁止在 Release 构建中关闭签名校验或引入明文 HTTP 远端更新。

### S10. 无线电合规与真机实验授权红线
- 严禁在用户不知情的情况下自动静默篡改设备监管国家码；启用 6 GHz 发射必须保留明确法规提示与用户确认流程。
- 面向真机的底层驱动/内核实验必须每次获得明确授权，实验前保存完整配置基线，实验后逐字节核对恢复结果并记录失败与清理证据。

---

## 五、提交与发版前强制门禁清单（Pre-flight Checklist）

每次向 `dev` 提交代码或准备推送至远程仓库前，依次执行以下门禁：

```bash
# 1. Rust 格式化、静态分析、测试与体积红线（修改 rust/ 时必跑）
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl
test "$(wc -c < target/aarch64-unknown-linux-musl/release/wifi7core)" -le 880000
cd ..

# 2. Android Compose 单元测试与 Release 构建（修改 app/ 时必跑）
./gradlew :app:testDebugUnitTest :app:assembleRelease

# 3. 嵌入式与资产 Shell 脚本 POSIX 语法校验
for f in app/src/main/assets/*.sh; do sh -n "$f"; done

# 4. 中英双语资源键对称校验
for name in strings.xml ui_home.xml ui_legacy_layout.xml ui_navigation.xml; do
  en=$(grep -c '<string ' "app/src/main/res/values/$name")
  zh=$(grep -c '<string ' "app/src/main/res/values-zh/$name")
  test "$en" -eq "$zh" || { echo "MISMATCH $name: en=$en zh=$zh"; exit 1; }
done

# 5. Git 空白、隐私扫描与文档链接核验
git diff --check
git status -sb
```
