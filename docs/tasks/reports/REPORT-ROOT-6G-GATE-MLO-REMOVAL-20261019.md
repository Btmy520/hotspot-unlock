# Root 专用 6 GHz 入口与 2.4+5 GHz MLO 移除报告

日期：2026-10-19。按本轮已确认计划实施，APK 已通过 ADB 安装到连接的 PHY120。

## 结果与范围

- 已删除产品中的 2.4+5 GHz 双频/MLO 配置路径，包括界面、CLI、领域字段、JSON 载荷和 Binder 调用；历史研究文档保留并标明当前范围。
- 6 GHz 入口仅在选择直接 Root 通道、权限 READY 且实际 UID 为 0 时开放。ADB/Shizuku 模式显示禁用，点击该区域弹出“需要 Root”提示。
- Root 失效或切到其他通道时，只将界面草稿退回 5 GHz、带宽最高 160 MHz、自动信道，并刷新提示和候选列表。不会因此重新配置运行中的热点。
- 本轮没有执行 Root 6 GHz apply，没有证明 6 GHz 已解锁或能够广播。

## 技术实现与当前源码位置

以下位置均相对于 `/home/btmy520/RustroverProjects/wifi7hotspot/`；行号指本轮完成时源码。

| 位置 | 实现 |
|---|---|
| `app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java:46` | `canUse6Ghz()` 统一要求 ROOT + READY + UID 0；选择 Shizuku 时即使该服务 UID 0 也不开放产品入口。 |
| `app/src/main/res/layout/activity_main.xml:432` | 可点击父容器 `action_band_6g` 包含真正禁用的 6 GHz 子控件，使禁用样式与帮助弹窗可以同时成立。 |
| `app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java:361` | 选择前检查权限，失败显示 Root 提示；553 行提交前再次检查。 |
| `app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java:627` | 通道切换/权限失效时回退草稿，刷新带宽、信道和提示，丢弃旧查询结果。 |
| `rust/wifi7core/src/orchestrator/apply.rs:72` | 6 GHz 写入前通过目标执行器运行 `id -u`；非 0、失败或无法识别的输出均中止。PC 宿主身份不作为手机 Root 证据。 |
| `rust/wifi7core/src/orchestrator/error.rs:32` | `RootRequired` 类型化错误，错误说明含中英文。 |
| `binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java:104` | 在读取/修改配置前拒绝旧 `bands` JSON；108 行再以 Android 进程实际 UID 阻止非 Root 6 GHz 请求。 |
| `rust/wifi7core/src/orchestrator/apply.rs`、`orchestrator/payload.rs` | 保留单频配置与运行状态核对，6 GHz 必须通过当前设备 SAP 信道能力校验；空列表或查询失败均不能进入配置写入。 |

核心和 Binder 检查执行身份；界面另外限制所选权限通道。没有新增依赖，继续遵循 domain / orchestrator / vendor / exec 分层、公共 API 文档、类型化错误和生产代码禁止 unwrap 的规范。

## 已删除的 MLO 代码原位置

下列行号为本轮修改前快照中的位置，现代码已删除，不能用当前行号寻找旧逻辑。

| 文件 | 原位置和内容 |
|---|---|
| `app/src/main/res/layout/activity_main.xml` | 448 行 `chip_band_mlo`；相关中英文资源同步删除。 |
| `app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java` | 56、227、278、405、442、462 行附近：控件、点击、渲染、提示和命令分支。 |
| `app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java` | 18 行 `BAND_MLO` 及 76 行频宽分支。 |
| `rust/wifi7core/src/main.rs` | 77 行 `--dual`，219 行 `mlo` / `dual` 别名及后续输出分支。 |
| `rust/wifi7core/src/domain/profile.rs` | 52 行 `RadioProfile.dual_band`。 |
| `rust/wifi7core/src/orchestrator/payload.rs` | 46 行 `bands`，83 行 `[1,2]` 载荷及相关测试。 |
| `rust/wifi7core/src/orchestrator/apply.rs` | 79、177、180 行附近双频拓扑/跳过核对分支；现在单频 apply 必须核对运行结果。 |
| `binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java` | 145 行 `setBands` 与桥接省电分支。 |

生产源码中搜索 `mlo|dual_band|setBands|--dual|BAND_MLO|chip_band_mlo` 无匹配。历史研究报告仍可出现 MLO，不属于可执行入口。

## 计划与旧实验脚本核对

当前计划：`docs/tasks/briefs/TASK-6GHZ-UNLOCK.md` 顶部“当前执行计划”。README、ARCHITECTURE、context-summary 同步说明 Root 专用边界。

`TASK-MLO-DUALBAND.md`、`PLAN-DUAL-5G-MLO-SCHEME.md`、`CLOSEOUT-6GHZ-UNLOCK.md`、`ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS.md` 已注明历史性质；旧研究内容不构成本轮设备写操作授权。

发现并移除了产品中的自动 US 国家码覆盖、国家广播伪造及未经验证的 6 GHz 属性/overlay/信道注入。`scripts/test_6g_unlock.sh` 和 App 内同名脚本现仅在 Root 下只读查询国家码及 6 GHz SAP 能力，不启动热点、不修改射频设置。

## 验证

- Rust：90 个单元测试、8 个 doctest 通过；Clippy 全 targets 且 `-D warnings` 通过；全 workspace rustfmt 和 `git diff --check` 通过。
- Java：54 项权限/会话断言、22 项实时卡片断言通过。
- ARM64 release 构建、APK 编译/对齐/签名校验通过；安装后核对 APK 哈希一致。
- 真机 Shell UID 2000：核心 6 GHz apply 与直接 Binder 6 GHz 请求均拒绝；旧 `mlo`、`dual`、`--dual` 和 `bands:[1,2]` 请求拒绝，未改变热点配置。
- 真机界面：ADB/Shizuku 下 6 GHz 子控件禁用，点击帮助区域显示 Root 提示，MLO 控件不存在；Root 显示 `Root · UID 0`，6 GHz 可选；Root→ADB 切换后 6 GHz/320 MHz 禁用，草稿和提示退回 5 GHz。
- 本次手机 Shizuku 服务未运行，因此界面测试覆盖其 unavailable 状态；READY Shizuku UID 2000/0 的策略由本地断言覆盖。不能将其表述为 READY ADB 界面端到端实测。
- Root 失效/失败身份等拒绝路径由本地测试覆盖，未在手机上撤销 KSU 授权。

## 6 GHz 能力查询的实际限制

以 Root 查询 `wifi7core channels --device --json --band 6g --width 80` 时，当前 ROM 的 `WifiServiceImpl.getUsableChannels` 返回 `UnsupportedOperationException`。这表示该调用路径不可用，不能据此说返回了空信道列表，也不能据此判定硬件永久不支持 6 GHz。

由于查询失败，本轮未执行 Root 6 GHz 配置/广播。Root 成功执行及空能力拒绝的编排路径有 MockExecutor 测试；不等同于真实 6 GHz 发射验证。

## 设备与交付状态

最后一次核对：完整 SoftApConfiguration Parcel 与本轮开始时逐字节一致；相关厂商属性、国家码 CN、SELinux Enforcing 不变；运行热点仍为主信道 161 / 80 MHz；USB 功能为 `rndis,adb`。最终 App 留在 Root UID 0、5 GHz 草稿，没有点击 Apply。只清理本轮专用诊断 helper 和设备临时 Parcel/XML，保留正式 core 与 binderbridge。

原有未提交代码未重置、未提交 Git；本轮前快照和增量补丁保存在会话工作目录 `work/mlo-removal-root6g/`，配置备份含敏感信息，不随交付报告分发。

| 构件 | 字节数 | SHA-256 |
|---|---:|---|
| wifi7core | 658616 | `5c7471f692f84d2ab3e5bd4e06fe809f1f3557fad1051a922d17c2e0e6e1f5c0` |
| binderbridge.dex | 7792 | `54056b1ce916964aee2b86eddcdfd86b0b5789052efe8c4e6215d467a7fec830` |
| wifi7hotspot-root6g-mlo-removed-20261019.apk | 570556 | `42a79395940288b12d58096bf33641ab5c8766d89a54e876bd403a481d18636f` |
