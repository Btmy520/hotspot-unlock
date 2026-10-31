# 维护开发者阅读路线

> 目标：**4 小时建立项目地图，1 周内能安全改代码。**
> 不要从 60+ 份文档的第一篇读到最后一篇——那是考古，不是维护。

---

## 0. 先记住当前坐标

| 项 | 当前值 |
|---|---|
| App | 1.9.0 / code12 |
| Rust core | 799480 / 800000 字节 |
| Rust 测试 | 240 项 |
| App/Bridge 主机脚本 | 18 个 |
| 中英字符串 | 各 452 条 |
| 分支 | `dev`（开发），`master` 保留基线 |
| 当前活跃工作流 | 产品 1.9.0 维护、MLO 射频研究、Compose UI 迁移（尚未实现） |

### 0.1 真相优先级

发生冲突时，按这个顺序取信：

```text
实际代码 + 当前测试/实机输出
  > 最新一份带日期/设备/权限/证据级别的报告
  > PROJECT-STATUS 的当前基线 + CAPABILITY-MATRIX
  > GUIDE
  > README / notes
  > 历史任务书、日志、REWRITE_ANALYSIS（只用于追溯）
```

> 文档里的"完成"是当时那一轮的范围，不是今天的 App 能力。

---

## 1. 4 小时路线（第一次接手）

| 时间 | 读什么 | 目标 | 产出 |
|---|---|---|---|
| 0:00–0:20 | [根 README](../README.md) → [文档导航](README.md) | 知道项目是什么、文档怎么放 | 能说出 3 个入口 |
| 0:20–1:00 | [项目读本](GUIDE.md) 第 1–5 节 → [能力矩阵](notes/CAPABILITY-MATRIX.md) | 知道能做什么、不能做什么、架构长什么样 | 一张"可用/未实现"清单 |
| 1:00–1:30 | [项目接手说明](PROJECT-STATUS.md) 的"可信开发基线" + 最近 4 节；[阅读须知](notes/READ-FIRST.md) | 知道当前版本、最近变更、哪些旧结论已失效 | 标出 3 个不能相信的旧说法 |
| 1:30–2:30 | [架构映射](ARCHITECTURE.md) + 代码地图（第 3 节） | 建立"UI → Rust → dex → Framework"的链路 | 能画出 apply 的 7 步 |
| 2:30–3:30 | [任务索引](tasks/README.md) 的"先读 6 份"中挑 4 份 | 知道最近在解决什么、卡在哪 | 说出 3 个当前阻断 |
| 3:30–4:00 | [贡献指南](CONTRIBUTING.md) + [构建/测试](#5-构建与测试) | 知道怎么改、怎么验、怎么提交 | 跑通一次测试 |

> 4 小时不是"读完"，是"建立地图"。细节按主题再深入。

---

## 2. 三条阅读原则

### 原则 1：先读最新报告，再读设计和历史

同一主题通常有三层文档：

```text
TASK/PLAN/DESIGN（当时想做什么）
  → REPORT（实际做了什么、证据到哪一层）
  → LOG（跨多轮的过程）
```

维护者先读 **REPORT 的"结论 / 实际观察 / 未实现 / 下一轮"**，再回头看 DESIGN。历史日志只在排查"为什么走过这条弯路"时读。

### 原则 2：先看证据级别，再看结论

报告里的"成功"必须能回答：

- 哪台设备、哪个构建、哪个权限？
- 到 L0（配置意图）/ L1（Framework）/ L2（运行快照）/ L3（驱动/内核）/ L4（客户端）哪一层？
- 实验后配置、checkpoint、接口恢复了吗？

答不上来，就降级为"历史观察"。

### 原则 3：历史文档不删，但不当当前事实

`docs/history/`、`docs/logs/`、`docs/tasks/briefs/`、`REWRITE_ANALYSIS.md` 里有很多已被推翻的结论。看到顶部"已被 X 报告取代"的横幅，先信横幅。

---

## 3. 代码阅读顺序（不要按文件名字母读）

> 如果主人是 Rust 新手，先走 [Rust 阅读路线](RUST-READING-GUIDE.md) 的 5 天计划，再回到本节。

### 3.1 先看模块地图

```text
rust/wifi7core/src/lib.rs          # 模块边界
rust/wifi7core/src/main.rs         # CLI 命令与 dispatch
rust/wifi7core/src/orchestrator/mod.rs  # 用例出口
rust/wifi7core/src/domain/mod.rs   # 领域模型
```

读完回答：**每个模块的输入/输出/权限/失败方式是什么？**

### 3.2 再读一条完整纵切：apply

按数据流读，不要散读：

```text
orchestrator/apply.rs       # 8 步流水线
  → orchestrator/payload.rs # JSON 协议
  → orchestrator/bridge.rs  # 桥命令构造/校验
  → orchestrator/verify.rs  # 两次连续采样核对
  → status.rs               # dumpsys wifi 解析
```

然后读厂商修正：

```text
vendor/oplus.rs             # ColorOS 160M 调试开关
vendor/oplus_channel.rs     # hostapd CSA 修正
vendor/generic_qcom.rs      # 兜底
```

最后读执行层：

```text
exec/shell.rs / adb.rs / netlink.rs / hostapd_control.rs
```

### 3.3 再读桥与应用

```text
binderbridge/src/.../Main.java          # 反射与 Parcel 落点
binderbridge/src/.../TransactionBackend.java / TransactionStorage.java
app/src/main/java/.../MainActivity.java # 现有 Java UI
app/src/main/java/.../ShellUtils.java   # 资产同步/命令执行
```

### 3.4 最后读构建

```text
build.sh                    # AAPT2 + javac + D8 + 签名 + core 体积门禁
app/build.gradle            # 仅版本参考；日常不用 Gradle
rust/Cargo.toml             # core 依赖/体积
```

> 每读一个模块，记下：它改什么、需要什么权限、失败怎么报、证据落在哪。

---

## 4. 按主题的最短路径

### 4.1 产品与架构

1. [项目读本](GUIDE.md) 第 4–5 节
2. [架构映射](ARCHITECTURE.md)
3. [能力矩阵](notes/CAPABILITY-MATRIX.md)
4. 代码：`lib.rs` → `main.rs` → `orchestrator/mod.rs`

### 4.2 5 GHz / 160 MHz / 信道

1. [信道选择报告](tasks/reports/REPORT-CHANNEL-SELECTION-20261019.md)
2. [信道修正报告](tasks/reports/REPORT-CHANNEL-CORRECTION-20261019.md)
3. 代码：`domain/channel.rs`、`band.rs`、`bandwidth.rs`、`strategy.rs`、`planner.rs`、`profile.rs`
4. 编排：`orchestrator/channels.rs`、`apply.rs`、`verify.rs`
5. 厂商：`vendor/oplus_channel.rs`

### 4.3 6 GHz

1. [6 GHz 信道与启动报告](tasks/reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md)
2. [Root 6 GHz 门禁/MLO 移除报告](tasks/reports/REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md)
3. [6 GHz 任务书](tasks/briefs/TASK-6GHZ-UNLOCK.md)（只看顶部当前计划）
4. 代码：`domain/channel.rs`、`orchestrator/channels.rs`、`PrivilegeState.java`

### 4.4 MLO / HBS

1. [MLO 射频启动方案](MLO-RF-STARTUP-SOLUTION.md)（先读"一页结论"和 Phase 0–3）
2. [MLO 真机激活报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md)
3. [MLO 运行时报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md)
4. [Root 策略报告](tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md)
5. [SBS 报告](tasks/reports/REPORT-SBS-SWITCH-20261024.md)
6. 工具：`tools/research/phy120-mlo/README.md`、`RESEARCH-RUNNER.md`
7. 不要把 `docs/tasks/briefs/` 的早期 MLO 任务书当当前计划。

### 4.5 App / UI

1. [项目读本](GUIDE.md) 第 7 节
2. `MainActivity.java`、`ShellUtils.java`、`res/layout/activity_main.xml`
3. [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md)（前端重构目标）
4. [UI Agent 提示词](agents/UI-COMPOSE-AGENT-PROMPT.md)（如果交给 agent 做）
5. 当前仍是 Java UI；Compose 迁移尚未实现。

### 4.6 配置检查点 / 闲置事务

1. [1.7.0 检查点设计](tasks/designs/DESIGN-APP-MLO-CHECKPOINT-20261024.md) + [报告](tasks/reports/REPORT-APP-MLO-CHECKPOINT-20261024.md)
2. [1.8.0 事务设计](tasks/designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md) + [报告](tasks/reports/REPORT-APP-CONFIG-TRANSACTION-20261024.md)
3. 代码：`domain/config_transaction.rs`、`domain/mlo_checkpoint.rs`、`orchestrator/config_transaction.rs`、`orchestrator/mlo_checkpoint.rs`
4. 桥：`TransactionBackend.java`、`TransactionStorage.java`、`CheckpointStorage.java`

### 4.7 测试 / 构建

1. [贡献指南](CONTRIBUTING.md)
2. `build.sh`
3. `rust/wifi7core/tests/` + `app/src/test/`
4. `scripts/test-*.sh`（18 个主机脚本，不碰设备）
5. [CLI 参考](notes/CLI.md)

### 4.8 文档维护

1. [文档导航](README.md) 的维护约定
2. [任务索引](tasks/README.md) 的分类与状态
3. [日志索引](logs/README.md) 的续写模板
4. 移动/新增文档后跑一次链接校验。

---

## 5. 构建与测试

### 5.1 Rust 门禁

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
cargo build --release --target aarch64-unknown-linux-musl
```

当前基线：240 项测试通过；core 799480 / 800000 字节。

### 5.2 App / Bridge 主机回归

```bash
for f in scripts/test-*.sh; do
  echo "== $f"
  bash "$f" || break
done
```

这些脚本不碰设备；先跑与改动相关的脚本，不必每次都全量。

### 5.3 APK

```bash
./build.sh              # 产物 hotspot-unlock.apk
./build.sh --install
```

注意：`build.sh` 会覆盖 `app/src/main/assets/wifi7core` 和 `binderbridge.dex`，它们是仓库跟踪文件；构建后检查 `git status`，别把无关产物混进提交。

---

## 6. 维护者必须建立的 7 个习惯

1. **先看工作树**：`git status`、`git diff`、`git log`；项目可能有另一个 agent 或未提交改动。
2. **先读最新报告**：同一主题先看最近一份 REPORT 的"限制/未实现"。
3. **区分证据级别**：不要把 L0/L1 写成 L3/L4。
4. **一次只改一个变量**：代码、配置、设备实验都一样。
5. **改完补文档**：报告 + 索引 + 能力矩阵；不要只改代码。
6. **动设备前写恢复方案**：配置/checkpoint/接口/策略；失败也要清理。
7. **不覆盖别人的工作**：不 `git add -A`、不 `reset/clean/stash`、不提交无关文件。

---

## 7. 修改前的 8 个问题

动手前先回答：

1. 改哪一层：UI / domain / orchestrator / vendor / exec / bridge？
2. 期望改变哪一级证据：L0–L4？
3. 这个区域最近一份报告/设计是哪份？
4. 需要跑哪些测试/脚本？
5. 需要更新哪些文档/索引？
6. 有没有另一个 agent 在改同一文件？
7. 失败怎么恢复？设备状态怎么清理？
8. 会不会碰 800000 字节预算或现有兼容边界？

答不上来，先别改。

---

## 8. 第一周行动清单

| 天 | 动作 | 完成标准 |
|---|---|---|
| Day 1 | 走完第 1 节 4 小时路线 | 能画出架构/apply 流程，列出 3 个未实现 |
| Day 2 | 跑 `cargo test` + 3 个相关脚本 + `./build.sh` | 知道构建/测试真实状态 |
| Day 3 | 选一个低风险文档/小修复，写一份 REPORT | 报告含证据级别/限制/恢复 |
| Day 4 | 旁听一个活跃工作流（MLO 或 UI） | 能说出下一步和阻断 |
| Day 5 | 写一份交接摘要 | 下一个维护者能按它继续 |

---

## 9. 常见坑（维护者版）

- **README/REWRITE_ANALYSIS 的旧宣传**：2882 Mbps 是理论值；MLO 未打通；6 GHz 未发射。
- **`enable_sbs=1` 不是 HBS 成功**：只证明配置重载读入。
- **两个 ENABLED 接口不是 MLO**：可能是两个独立 AP，甚至同信道。
- **`ADD/ENABLE OK` 不是链路成功**：要看 native + 内核。
- **`/data/local/tmp` 不是可信 Root 目录**：shell 可替换，迁移未完成。
- **`build.sh` 会覆盖 assets**：构建后检查 diff。
- **文档路径最近重组过**：旧链接/旧路径可能失效，以 `docs/README.md` 为准。
- **另一个 agent 可能在同一仓库工作**：先隔离，再改。

---

## 10. 维护者速查

| 想知道 | 去哪 |
|---|---|
| 当前版本/基线 | [PROJECT-STATUS.md](PROJECT-STATUS.md) 顶部 + 最近 3 节 |
| 能做什么/不能做什么 | [CAPABILITY-MATRIX.md](notes/CAPABILITY-MATRIX.md) |
| 某轮做了什么 | [tasks/README.md](tasks/README.md) |
| 当前 MLO 方案 | [MLO-RF-STARTUP-SOLUTION.md](MLO-RF-STARTUP-SOLUTION.md) |
| 前端设计 | [design/M3-EXPRESSIVE-SPEC.md](design/M3-EXPRESSIVE-SPEC.md) |
| CLI 命令 | [notes/CLI.md](notes/CLI.md) |
| 历史旧结论 | [notes/READ-FIRST.md](notes/READ-FIRST.md) |
| 文档规范 | [README.md](README.md) 的"维护约定" |
| 提交/质量门禁 | [CONTRIBUTING.md](CONTRIBUTING.md) |

---

## 11. 一句话

**先建立地图，再读纵切；先看证据，再看结论；先隔离工作树，再动代码。**
维护者的核心能力不是"读过所有文档"，而是"知道哪份文档现在还算数、哪条证据支持哪个结论、改坏了怎么恢复"。
