# 贡献指南（CONTRIBUTING）

感谢提交 PR！本项目核心引擎为 Rust（`rust/wifi7core`），主线 UI 为 Kotlin Jetpack Compose Material 3 Expressive（`app/`，同时保留兼容 Java 层与 `binderbridge/`）。
合并前请确保遵守 [**代码规范与安全红线（S1–S10）**](CODING-STANDARDS-AND-SECURITY.md) 并通过本文全部质量门禁。

---

## 一、质量门禁（必过）

```bash
cd rust
cargo fmt --all -- --check        # 1. 风格统一
cargo clippy --all-targets -- -D warnings  # 2. pedantic 零告警（含 missing_docs / deny unwrap）
cargo test -- --test-threads=4    # 3. 全部单测 + doctest 通过
cargo build --release --target aarch64-unknown-linux-musl  # 4. 目标平台可构建（<= 880,000 B）

# Android Compose 主线单测、NewApi Lint 与 Release 构建（JDK 25 + Kotlin 2.4.21）：
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

# 主机侧 19 项回归脚本（自动解析本机 ANDROID_HOME 中的 android.jar）：
for s in scripts/test-*.sh; do bash "$s"; done
```

## 二、设计红线（PR 审查一票否决项）

1. **禁止裸数值业务判断**（如 `if bw_id == 6`）——一律走 `domain` 枚举查表；
2. **厂商私有逻辑只能出现在 `vendor/` 适配器**——编排流水线零厂商分支；
3. **所有公开 API 必须提供中英双语文档注释**（Rust `///` + Kotlin KDoc + Java Javadoc：英文主述 + `中文：...`）；Rust 文档中的代码示例会被
   `cargo test` 真实执行（doctest），请保证示例可运行；
4. **生产路径禁止 `unwrap()`**（编译强制）——错误经 `thiserror` 类型化上抛；
5. **新增依赖必须是纯 Rust crate**（无 C 依赖），并在 PR 描述中说明体积影响
   （release 预算：ARM64 ELF `≤ 880,000` 字节，当前 `879,704` 字节）；
6. **严禁向仓库提交 Google Android SDK 或第三方工具二进制**（如 `android.jar`、`aapt2`、`r8.jar` 等）。

## 三、常见扩展点（按 PR 类型索引）

### 1. 新增厂商适配（最常见 PR）

以小米（HyperOS）为例，**核心引擎零改动**：

```rust
// 1. 新建 rust/wifi7core/src/vendor/xiaomi.rs
pub struct XiaomiAdapter;

impl VendorAdapter for XiaomiAdapter {
    fn name(&self) -> &'static str { "xiaomi(hyperos)" }

    fn detect(&self, dev: &DeviceInfo) -> bool {
        dev.brand.eq_ignore_ascii_case("xiaomi") || dev.brand.eq_ignore_ascii_case("redmi")
    }

    fn pre_configure(&self, p: &RadioProfile, e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        // 仅编写与 GenericQualcommAdapter 的差异（如 HyperOS 私有解锁命令）
        Ok(())
    }
}
```

```rust
// 2. 在 vendor/mod.rs 的 REGISTRY 追加一行（越具体越靠前，Generic 恒居末尾）
pub static REGISTRY: &[&dyn VendorAdapter] = &[
    &OplusAdapter,
    &XiaomiAdapter,          // ← 新增
    &GenericQualcommAdapter,
];
```

3. 为新适配器补 `#[cfg(test)]` 单测（参考 `vendor/oplus.rs` 的 MockExecutor 录放测试）。

### 2. 新增 CLI 子命令

在 `main.rs` 的 `Commands` 枚举追加 clap 变体（声明式），业务逻辑放入
`orchestrator/` 新用例，禁止在 `main.rs` 内堆积实现细节。

### 3. 新增射频档位 / 信道

只改 `domain` 数据表：`channel.rs`（信道集）、`bandwidth.rs`（速率表）、
`profile.rs`（`WIDTH_MATRIX`）。所有 match 均为**穷尽匹配**，
漏处理新变体会直接编译失败——这是刻意设计的安全网。

### 4. 修改 Binder 协议

`orchestrator/payload.rs`（Rust 侧）与 `binderbridge/.../Main.java`（Java 侧）
必须同 PR 修改，并更新 `orchestrator/bridge.rs` 的测试。

## 四、测试约定

- 领域层 / 编排层逻辑必须有单测；命令发出行为用 `exec::mock::MockExecutor` 录放断言；
- 解析器改动必须附真实 `dumpsys wifi` 样本 fixture（见 `status.rs` 测试）；
- 文案改动需同步 `i18n.rs` 的中英 match 双表（编译器会强制检查缺漏）。

## 五、提交信息

用户自 2026-10-24 起指定日常开发分支为 `dev`。开发前检查当前分支，后续功能、修复与文档提交默认写入 `dev`。本分支从 `a1e96be` 创建，`master` 保留该基线。

格式：`type(scope): summary`，如 `feat(vendor): add Xiaomi HyperOS adapter`、
`fix(status): correct 6GHz channel reverse mapping`。

一个提交表达一个完整目的，带上该改动必要的测试。跨 Rust/Java 的协议修改放在同一提交，避免留下一端无法理解另一端的中间版本；App 接入与发布产物可以分别提交。提交正文说明原因、行为变化和实际完成的验证，未完成的设备测试明确列出。

已有大量未提交代码时，先核对来源并获得用户同意，再用明确标注的基线提交记录现状；不要把历史功能包装成本轮开发，也不要改写已有历史。只暂存核对过的文件，排除 scratch 实验、构建缓存和临时 APK。仓库已跟踪的 core/dex 应在发布提交中与源码构建保持一致。

交付时列出提交编号、修改文件与代码位置，贴出关键实现，并提供完整 diff。代码优先使用职责明确的小类/函数、语义化状态和必要注释，避免仅为分拆提交而引入难以阅读的中间接口。

## 六、Root 功能和每轮交接

MLO/HBS 控制保持 Root-only。新激活入口必须以实际执行进程的 UID 0 为后端门禁，App 同时核对已验证会话；不能只相信界面选项、请求 JSON 或主机身份。普通 Shizuku UID 2000 不得触发控制。现有 UID 0 Shizuku 诊断与未来激活分别定义权限契约。Root 权限不代表固件、硬件或运行链路已经支持所请求能力。

Root 执行资产应放入可信私有目录，隔离 shell 运行资产。文件本身归 root 不足以保护 shell 可替换的父目录。当前 6 GHz 独立热点的 Root 守护与运行态已于 `d74c782` 迁入 `0700 root:root /dev/hu6g_rt` 并对 `.ko`/`.ini` 路径实施 `dm-verity` 白名单校验；普通与 Shizuku 共用的 `wifi7core` / `binderbridge.dex` 仍经 SHA-256 资产印记部署于 `/data/local/tmp`，后续演进方向见 [2026-11-28 会话成果报告](tasks/reports/REPORT-SESSION-SUMMARY-20261128.md)。

每轮结束前复读本轮开发记录、测试结果、交接文档和 Git 状态，再报告：

1. 本轮完成了什么，实际验证到哪一层；
2. 哪些目标仍未实现，不能把研究结果写成可用功能；
3. 每项未实现功能的技术难点、当前阻断和证据缺口；
4. 下一轮具体推进内容及验收条件。

报告区分磁盘配置、当前配置缓存、有效驱动策略、固件确认、实际射频、客户端协商和吞吐。历史结果标明时间，不与本轮采样混作即时状态。代码位置、关键摘录、完整补丁与分目的 dev 提交继续随轮交付；用户已有的暂存修改不得混入。


## 七、研究顺序：从浅入深

用户自 2026-10-24 明确优先最短的具体开关试验：先定位当前值与来源，一次只改一个变量，依次验证配置加载、有效策略、固件确认和实际链路。普通触发无效时用证据决定下一层，不重复同一级无效开关，也不先扩大到全面逆向。每级都记录失败、恢复结果与未证实项；文件改值不等于运行值，运行配置不等于射频能力。

SBS 已实测同模块完整重载才能在本次试验读到候选值，采用厂商无参数 insmod 并在前后核对模块参数；不得把 sysfs 读数直接作为可安全传入的模块初始化参数。研究脚本先保留原始失败证据，退出码、恢复成功及临时文件清理分别报告。
