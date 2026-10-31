# 用这个项目学 Rust：从 0 到能改

> 适合：刚开始用 Rust 写程序，但已经会 Java / Kotlin / Python / C++ 中任意一门。
> 目标：**5 天**在这个真实项目里掌握 ownership、enum、`Result`、trait、测试，并能安全改一个小功能。
> 不建议先学完《The Rust Book》再来看——那样会失去上下文。

---

## 0. 先认识这个 Rust 工程

| 项 | 值 |
|---|---|
| crate | `wifi7core` v2.0.0，edition 2021，`rust-version = 1.85` |
| 形态 | 一个 library（`src/lib.rs`）+ 一个 binary（`src/main.rs`） |
| 源码 | 52 个 `.rs` 文件 |
| 依赖 | 只有 5 个：`clap`、`serde`、`serde_json`、`thiserror`、`libc` |
| 异步 | **没有**；全层阻塞式 `std::process::Command`（ADR-002，为了体积） |
| trait | 2 个核心 trait：`PrivilegeExecutor`、`VendorAdapter` |
| 测试 | 240 项（库内单测 + `tests/` 集成测试 + doctest） |
| 产物 | `aarch64-unknown-linux-musl` 静态 ELF，≤ 800000 字节 |
| 特殊点 | 它不是普通 CLI：会调 Android `dumpsys`、Binder dex、hostapd；宿主上很多命令跑不通是正常的 |

### 0.1 为什么有 `lib.rs` 和 `main.rs`

- `lib.rs` 暴露 `domain` / `orchestrator` / `vendor` / `exec` / `status` / `i18n`；
- `main.rs` 只做 CLI 参数解析和分发；
- 测试、未来的 JNI、其他工具都可以用 `wifi7core::...`；
- `main.rs` 里出现 `use wifi7core::...`，说明 binary 依赖同一个 crate 的 library。

---

## 1. 先别读这些（会劝退）

| 文件/目录 | 为什么先跳过 |
|---|---|
| `exec/netlink.rs`、`exec/hostapd_control.rs` | `unsafe` + libc + Netlink/Unix socket，属于系统编程 |
| `domain/config_transaction.rs`、`mlo_checkpoint.rs` | 状态机/文件事务/权限约束，业务复杂 |
| `domain/mlo_diagnostics.rs`、`mlo_experiment.rs` | 研究型领域模型，依赖大量设备背景 |
| `orchestrator/mlo_*`、`capabilities.rs` | 诊断/研究路径，不是主链路 |
| `binderbridge/` | 这是 Java，不是 Rust；先知道它存在即可 |
| `tools/research/` | Python 研究工具，不是产品 core |
| `status.rs` 全文 | 大解析器；先看它的测试和输入输出，不要逐行啃 |

---

## 2. 5 天路线

### Day 1 — 先跑起来，再读"纯领域"

```bash
cd rust
cargo test
cargo run -- --help
cargo doc --no-deps --open
```

读：

1. `rust/Cargo.toml`（依赖、lints、release profile）
2. `rust/wifi7core/src/lib.rs`（模块地图）
3. `rust/wifi7core/src/main.rs` 的 `Commands` 枚举（只看命令有哪些）
4. `domain/band.rs`
5. `domain/bandwidth.rs`
6. `domain/security.rs`
7. `domain/profile.rs`
8. `domain/strategy.rs`

要掌握的 Rust：

- `enum` + `match` 穷尽匹配；
- `Option` / `Option::map_or`；
- `const fn`、`&'static str`、`&'static [u8]`；
- `#[derive(Debug, Clone, Copy, PartialEq, Eq)]`；
- `#[serde(rename = "...")]`；
- doctest（文档里的 `assert_eq!` 会被 `cargo test` 执行）。

**当天练习**：给 `Band::from_key` 或 `Bandwidth::from_mhz_ceiling` 加一个测试，跑：

```bash
cargo test domain::band -- --nocapture
```

### Day 2 — 读一条完整纵切：`apply`

按数据流读，不要散读：

```text
main.rs 的 run_apply
  → orchestrator/apply.rs
  → orchestrator/payload.rs
  → orchestrator/bridge.rs
  → orchestrator/verify.rs
  → status.rs（只看 verify 用到的字段）
```

要掌握的 Rust：

- `Result<T, E>`、`?` 运算符；
- `thiserror` 的 `#[error]` / `#[from]`；
- `struct` + `impl` + 方法接收者 `&self`；
- `&dyn PrivilegeExecutor`（trait object）；
- 错误如何从 `ExecError` → `VendorError` → `OrchestratorError` 上抛。

**当天产出**：画一张 `apply` 流程图，标出每一步的输入/输出/失败类型。

### Day 3 — 读 trait 与厂商适配

读：

1. `exec/mod.rs`（`PrivilegeExecutor` trait）
2. `exec/shell.rs`、`exec/adb.rs`
3. `exec/mock.rs`（**重点**：测试怎么录放命令）
4. `vendor/mod.rs`（`VendorAdapter` trait + `REGISTRY`）
5. `vendor/oplus.rs`、`vendor/generic_qcom.rs`

要掌握的 Rust：

- trait 定义、默认方法、`Send + Sync`；
- `Box<dyn Trait>` 与 `&dyn Trait`；
- `Vec`、迭代器、`find` / `map_or`；
- `#[cfg(test)]` 条件编译；
- `Mutex` 的基本用法（MockExecutor 记录命令）。

**当天练习**：给 `MockExecutor` 加一个测试，断言某条命令被记录；理解"注册顺序即优先级"。

### Day 4 — 读 CLI / JSON / 状态解析

读：

1. `main.rs` 的 `#[derive(Parser)]` / `#[command]` / `#[arg]`
2. `orchestrator/payload.rs` 的 serde 结构
3. `status.rs` 的解析入口 + 测试
4. `i18n.rs` 的双语 match
5. `tests/` 下的集成测试和 `tests/fixtures/README.md`

要掌握的 Rust：

- `serde` 的 `Serialize` / `Deserialize` / `rename`；
- `clap` derive 的参数/子命令；
- `Iterator`、`str::lines`、`trim`、`split`；
- 错误信息如何同时保留中英文；
- 测试 fixture 的作用：真实脱敏输入 + 断言。

**当天练习**：跑一个集成测试（例如 `cargo test --test idle_timeout_cli`），看它如何用 fixture 断言 JSON。

### Day 5 — 读信道规划 + 构建 + 小改动

读：

1. `domain/channel.rs`（静态表）
2. `domain/planner.rs`
3. `domain/strategy.rs`（纯函数策略）
4. `orchestrator/channels.rs`（与设备能力求交）
5. `Cargo.toml` 的 `[profile.release]`、`build.sh` 的 core 体积门禁

要掌握的 Rust：

- `&'static [u8]` / `&'static [(Band, &[Bandwidth])]`；
- `const` 数据表；
- `iter().find` / `contains` / `filter`；
- 为什么没有 `tokio`：体积预算；
- 交叉编译到 musl。

**当天练习**：给 `domain/channel.rs` 或 `planner.rs` 加一个只读测试；跑全量：

```bash
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
```

---

## 3. 这个项目里的 Rust 概念地图

| 概念 | 项目里的例子 | 学习重点 |
|---|---|---|
| Ownership / Borrowing | `Output::stdout_lines(&self) -> Lines<'_>` | 为什么返回借用而不是 `String` |
| `String` vs `&str` | `Band::from_key(key: &str)`、`to_ascii_lowercase().as_str()` | 什么时候分配、什么时候借用 |
| `enum` + `match` | `Band`、`Bandwidth`、`ChannelStrategy`、`Commands` | 穷尽匹配是安全网 |
| `Option` | `from_key -> Option<Self>`、`channel: Option<u8>` | 不要用 `0`/空字符串表示"无" |
| `Result` + `?` | `exec() -> Result<Output, ExecError>` | 错误传播，不要 `unwrap` |
| 自定义错误 | `thiserror` 的 `ExecError` / `VendorError` / `OrchestratorError` | `#[from]` 自动转换 |
| trait | `PrivilegeExecutor`、`VendorAdapter` | 依赖倒置、测试替身 |
| trait object | `&dyn PrivilegeExecutor`、`Box<dyn Error>` | 运行时多态 |
| 泛型 | `verify_samples` 的闭包参数 | 只读高阶函数，不用深挖 |
| 模块系统 | `mod.rs` + `pub use` | `pub(crate)` 与公开 API |
| serde | `#[derive(Serialize, Deserialize)]` | JSON 协议边界 |
| clap | `#[derive(Parser)]` / `#[command(subcommand)]` | CLI 声明式解析 |
| 测试 | `#[cfg(test)] mod tests`、`tests/*.rs`、doctest | 测试即行为规格 |
| `unsafe` | `exec/netlink.rs` 的 libc 调用 | 先知道"被隔离"，不要先读 |
| 异步 | 没有 | 本项目不需要 tokio |
| 宏 | derive 宏为主 | 先会用，不写宏 |

---

## 4. 怎么读一个 `.rs` 文件

1. **先读 `//!` 模块文档**：作者已经写了职责和设计决策。
2. **读类型定义**：`struct` / `enum` / `trait`，以及 `#[derive]`。
3. **读方法签名**：先不看函数体，知道输入/输出/错误。
4. **读 `#[cfg(test)] mod tests`**：测试是最短的行为说明。
5. **再读函数体**：按数据流读，遇到不认识的 API 查 `cargo doc`。
6. **最后读调用方**：`rg "TypeName"` 找谁在用，理解上下文。

> Rust 代码通常"类型先行"。先把类型关系画出来，函数体自然好懂。

---

## 5. 常用命令

```bash
cd rust

cargo test                                  # 全部测试
cargo test domain::band -- --nocapture      # 只跑某个模块
cargo test --doc                            # 只跑文档示例
cargo run -- --help                         # CLI 帮助
cargo doc --no-deps --open                  # 本地 API 文档
cargo fmt --all -- --check                  # 格式
cargo clippy --all-targets -- -D warnings   # 严格 lint
cargo build --release --target aarch64-unknown-linux-musl
```

> 在宿主机跑 `cargo run -- status` 会失败：它要调 Android 的 `dumpsys`/shell。这不是代码坏了；看错误路径、用 `MockExecutor` 的测试理解行为。

---

## 6. 练习阶梯

### Level 1（只读/测试）

- 给 `Band::from_key` 增加一个别名测试；
- 给 `Bandwidth::from_mhz_ceiling` 增加边界测试（0/20/21/160/320）；
- 跑 `cargo test`，确认 240 项仍通过。

### Level 2（领域）

- 在 `domain/channel.rs` 增加一个只读常量/测试（不要改产品行为）；
- 在 `planner.rs` 增加一个纯函数测试；
- 理解为什么 `RadioProfile::validate` 要一次报全错误。

### Level 3（编排）

- 用 `MockExecutor` 写一个 `apply` 命令序列测试；
- 断言 `bridge_command` 生成的 JSON 包含哪些字段；
- 不要真的调设备。

### Level 4（可选）

- 给 `status.rs` 的某个解析分支加 fixture 测试；
- 读 `config_transaction` 的状态机，但不改。

> 先做 Level 1/2，能独立跑测试、看懂错误，就已经能维护大部分领域代码了。

---

## 7. 第一次贡献建议

适合新手的第一批改动：

- 补文档注释/修正过时注释；
- 给 domain 的纯函数补测试；
- 改进错误文案（中英同步）；
- 给 CLI `--help` 补示例；
- 修 `fixtures/README.md` 的说明。

暂时不要碰：

- `exec/netlink.rs` / `hostapd_control.rs`；
- `config_transaction` / `mlo_checkpoint`；
- `binderbridge` 的 Parcel 反射；
- 任何需要真机 Root 的实验。

---

## 8. 常见坑

1. **生产路径 `unwrap` 被 lint 禁止**：用 `?` 或 `ok_or`。
2. **`?` 不是万能的**：错误类型要能 `From` 转换；不能把 `Option` 直接 `?` 到 `Result` 函数。
3. **`String` 和 `&str` 别混**：需要拥有时 `to_string()`/`to_owned()`，只是读时用 `&str`。
4. **不要到处 `clone()`**：先想清楚借用关系；但初学阶段为了跑通，少量 clone 可以接受。
5. **`Box<dyn Error>` 只用在 CLI 边界**：内部用类型化错误。
6. **`unsafe` 不是洪水猛兽**：但先读安全封装，不要自己写 libc。
7. **宿主命令失败是正常的**：这个 core 的目标是 Android。
8. **别忽略 800KB 预算**：新增依赖前先看 `Cargo.toml` 的约束。
9. **`binderbridge` 是 Java**：Rust 侧只生成 JSON/命令，不要把它当 Rust 代码读。
10. **文档有历史结论**：先看 `docs/notes/READ-FIRST.md`。

---

## 9. 学习资源（按顺序）

1. 《The Rust Book》第 4 章（ownership）、第 6 章（enum/match）、第 9 章（error）、第 10 章（trait/lifetime）、第 11 章（test）。
2. `rustlings`（如果主人想练手）。
3. `cargo doc --no-deps --open` 看本项目的 API 文档。
4. `std` 文档：`Option`、`Result`、`Iterator`、`process::Command`。
5. Clippy 的 lint 说明（`unwrap_used`、`pedantic`）。

---

## 10. 一句话

**先用 `domain` 学类型和纯函数，再用 `apply` 学错误传播，最后用 `exec/vendor` 学 trait；`unsafe`、Netlink、MLO 留到后面。**
能独立加一个 domain 测试、跑通 240 项、说清 `apply` 的 7 步，就已经是这个 core 的合格维护者了。
