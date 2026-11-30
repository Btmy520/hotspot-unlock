# 维护开发者阅读路线

> 目标：**快速建立全仓代码地图，安全地修改并验证每一层。**

---

## 0. 当前工程坐标

| 项 | 当前基线 |
| --- | --- |
| App 版本 | `1.10.0` / `versionCode 13`（Compose MD3E `1.5.0` 正式入口 `ComposeMainActivity`，保留 `MainActivity.java` 兼容） |
| 工具链 | Gradle `9.9.3` · AGP `9.5.3` · `compileSdk 37.1` · JDK `25` · Kotlin `2.4.21` · Rust Edition `2024` |
| Rust 核心 | `wifi7core` `879,704 / 880,000` 字节（`aarch64-unknown-linux-musl` 全静态 ELF） |
| 自动化测试 | Rust 235 单测 + 8 CLI + 11 集成 + 8 doctest；Gradle 64 项单测；19 个宿主机回归脚本；68 项 Python 单测 |
| 中英字符串 | EN / ZH 各 683 条对称键；全仓公开 API 中英双语文档 |
| 分支 | `dev` / `main`（GitHub 公开洁净分支） |

### 真相优先级

发生冲突时，按以下顺序取信：

```text
实际代码 + 当前测试 / 真机实测输出
  > ARCHITECTURE.md + notes/CAPABILITY-MATRIX.md
  > GUIDE.md + CODING-STANDARDS-AND-SECURITY.md
  > README.md / notes/
```

---

## 1. 快速上手路线

| 阶段 | 读什么 | 目标 |
| --- | --- | --- |
| 1 | [根 README](../README.md) → [文档导航](README.md) | 了解项目边界与文档入口 |
| 2 | [项目读本](GUIDE.md) → [能力矩阵](notes/CAPABILITY-MATRIX.md) | 分清哪些能力已可用、哪些受限或禁用 |
| 3 | [阅读须知](notes/READ-FIRST.md) → [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md) | 掌握证据分级（L0–L4）与 S1–S10 安全红线 |
| 4 | [系统架构文档](ARCHITECTURE.md) + 下文代码地图 | 理解 `Compose UI → Rust wifi7core → binderbridge / hostapd` 两条链路 |
| 5 | [贡献指南](CONTRIBUTING.md) + 本地跑通一次构建与测试 | 确认本地 Rust / JDK 25 / Android SDK 环境就绪 |

---

## 2. 代码阅读顺序

> 如果刚接触 Rust，先看 [Rust 阅读路线](RUST-READING-GUIDE.md) 再回到本节。

### 2.1 Rust 核心纵切
```text
rust/wifi7core/src/lib.rs               # 模块边界
rust/wifi7core/src/main.rs              # CLI 命令与 dispatch
rust/wifi7core/src/domain/              # 频段 / 频宽 / 信道 / 安全 / 事务模型
rust/wifi7core/src/orchestrator/apply.rs # 2.4/5 GHz 下发与 verify.rs 两次回读
rust/wifi7core/src/orchestrator/standalone_6g.rs # 独立 6 GHz hostapd + 单播 DHCP + NAT
rust/wifi7core/src/vendor/              # OplusAdapter / qca_station / GenericQualcommAdapter
rust/wifi7core/src/exec/                # Shell / ADB / Netlink / hostapd_control / Wiphy
```

### 2.2 Binder 桥与 Android App
```text
binderbridge/src/.../Main.java          # app_process 隐藏 API 反射入口
app/src/main/java/.../ComposeMainActivity.kt     # Compose MD3E 正式入口
app/src/main/java/.../HotspotBackendController.kt # 状态流与核心调度
app/src/main/java/.../RegulatoryUnlockHelper.kt  # Root 内存 tmpfs 监管区/并发重载
app/src/main/java/.../ui/               # Theme / FloatingDock / SignalHero / 三页界面
app/src/main/java/.../ShellUtils.java   # Shizuku / Root 会话与资产同步
```

### 2.3 构建与脚本
```text
app/build.gradle                        # 主线 Gradle 构建（JDK 25 + Kotlin 2.4.21 + Compose + R8）
build.sh                                # 兼容旧版 Java UI 及重编 wifi7core / binderbridge.dex
scripts/_resolve-android-sdk.sh         # 自动从本地 ANDROID_HOME 解析 SDK 工具
scripts/test-*.sh                       # 19 个主机侧 Java / Bridge 回归脚本
rust/Cargo.toml                         # Rust workspace lints 与 880 KB 体积优化配置
```

---

## 3. 按主题直达

| 主题 | 入口 |
| --- | --- |
| 产品能力与限制 | [能力矩阵](notes/CAPABILITY-MATRIX.md) |
| 五层架构、6 GHz 单播 DHCP 与安全隔离 | [系统架构文档](ARCHITECTURE.md) |
| 前端设计与组件规范 | [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md) · [桌面图标适配](design/LAUNCHER-ICON.md) |
| MLO / SBS / SCC 研究原型 | `tools/research/phy120-mlo/README.md` |
| CLI 全部子命令 | [CLI 参考](notes/CLI.md) |
| 编码规范与 S1–S10 红线 | [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md) |
| 提交约定与质量门禁 | [贡献指南](CONTRIBUTING.md) |
| 版本演进记录 | [时间线](notes/TIMELINE.md) |

---

## 4. 本地验证命令

```bash
# 1. Rust 核心格式化、Lint、测试与体积检查（<= 880,000 B）
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl
cd ..

# 2. Android Compose 单测、NewApi Lint 与 Release 构建
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

# 3. 19 个主机侧回归脚本（不碰设备，自动复用本地 ANDROID_HOME）
for f in scripts/test-*.sh; do bash "$f" || break; done
```

---

## 5. 修改前自查清单

1. 改的是哪一层（UI / domain / orchestrator / vendor / exec / bridge）？
2. 是否严守 [S1–S10 安全红线](CODING-STANDARDS-AND-SECURITY.md)（特别是未触碰受保护的 `AndroidManifest.xml` 与 `MainActivity.java`，未引入第三方 SDK 二进制）？
3. 是否保持 `wifi7core ≤ 880,000 B`、EN/ZH 683 键对称及公开 API 双语注释？
4. 若涉及真机射频操作，失败回滚与清理路径是否对称闭合？
