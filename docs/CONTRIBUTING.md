# 贡献指南（CONTRIBUTING）

感谢提交 PR！本项目核心引擎为 Rust（`rust/wifi7core`），UI 为 Java（`app/`）。
合并前请确保通过本文全部质量门禁。

---

## 一、质量门禁（必过）

```bash
cd rust
cargo fmt --all -- --check        # 1. 风格统一
cargo clippy --all-targets        # 2. pedantic 零告警（含 missing_docs / deny unwrap）
cargo test                        # 3. 全部单测 + doctest 通过
cargo build --release --target aarch64-unknown-linux-musl  # 4. 目标平台可构建
```

## 二、设计红线（PR 审查一票否决项）

1. **禁止裸数值业务判断**（如 `if bw_id == 6`）——一律走 `domain` 枚举查表；
2. **厂商私有逻辑只能出现在 `vendor/` 适配器**——编排流水线零厂商分支；
3. **所有 pub API 必须有 `///` 文档注释**（编译强制）；文档中的代码示例会被
   `cargo test` 真实执行（doctest），请保证示例可运行；
4. **生产路径禁止 `unwrap()`**（编译强制）——错误经 `thiserror` 类型化上抛；
5. **新增依赖必须是纯 Rust crate**（无 C 依赖），并在 PR 描述中说明体积影响
   （release 预算：ARM64 ELF ≤ 800KB）。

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

格式：`type(scope): summary`，如 `feat(vendor): add Xiaomi HyperOS adapter`、
`fix(status): correct 6GHz channel reverse mapping`。
