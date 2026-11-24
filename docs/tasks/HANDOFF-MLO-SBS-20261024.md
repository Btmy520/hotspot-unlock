# hotspot unlock：MLO/HBS 研究交接

日期：2026-10-24。范围：接续已完成的 SBS 有效策略验证，准备 SCC 单变量验证。
按用户明确指定的 `handoff` skill 生成；本次仅整理交接、只读核对仓库和已有材料，没有执行 ADB、重载无线、修改产品或新增 Git 提交。

## 1. 接手定位

项目原名 wifi7hotspot，项目及应用显示名称已改为 hotspot unlock；目录和现有包名保留。核心为 Rust，Android UI/Bridge 为 Java。产品基线仍为 1.9.0/code12，研究工具尚未集成成可用的 MLO/HBS 开关。

为省略本机账户信息，下文使用路径别名。新 agent 应先在用户本机解析这些路径；这些是定位说明，不是自动执行实验的命令。

```sh
HOTSPOT_REPO="${HOME}/RustroverProjects/wifi7hotspot"
HOTSPOT_TASK="${HOME}/Documents/Codex/2026-10-22/new-chat"
HOTSPOT_DELIVERY="${HOTSPOT_TASK}/outputs/sbs-effective-20261024"
HOTSPOT_ROUND="${HOTSPOT_TASK}/work/sbs-effective-trial-20261024"
```

最新仓库检查：`dev@bd993c8d4cc9cd0a6f143e0418ffa761dea5d1b7`。三个本轮提交及完整改动已在 `$HOTSPOT_DELIVERY/commits.txt`、`complete.diff`、`patches/`，代码位置见 `CODE-CHANGES.md`，不在本文重复。

仓库有大量其他工作留下的**已暂存文档重排、方案新增与 Windows 脚本删除**，以及未跟踪 `scratch/`。这些不是本轮修改，不得撤销、取消暂存或混入下轮功能提交。当前暂存 patch 与 `$HOTSPOT_ROUND/private/precommit-index.patch` 逐字节一致；更早的 `initial-index.patch` 已因外部编辑过时，不能以它覆盖当前 index。下轮开始应重新留存自己的只读基线，使用精确路径分目的提交。

## 2. 最短阅读入口

不必重做整段研究，按以下顺序进入现有证据：

| 需要了解 | 读取位置 |
| --- | --- |
| 项目约定、证据分级、Root-only、每轮交付 | `$HOTSPOT_REPO/docs/notes/READ-FIRST.md`、`docs/CONTRIBUTING.md` |
| 当前任务最新结论、失败与未实现项 | `$HOTSPOT_REPO/docs/tasks/reports/REPORT-SBS-EFFECTIVE-20261024.md` |
| 本轮实际过程和验收 | `$HOTSPOT_DELIVERY/ROUND-LOG.md`、`checks/closeout.json`、`evidence/` |
| SBS 工具入口与固定构建约束 | `$HOTSPOT_REPO/tools/research/phy120-mlo/sbs-effective/README.md`、`manifest.json`、`FIELD-AUDIT.md` |
| SCC 已完成的字段/语义审计 | `$HOTSPOT_REPO/tools/research/phy120-mlo/policy-reader/audit/scc-control-manifest.json` |
| 配置读回和此前已排除的控制入口 | `$HOTSPOT_REPO/docs/tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md` |
| 首次加载/恢复经验 | `$HOTSPOT_REPO/docs/tasks/reports/REPORT-SBS-SWITCH-20261024.md` |
| 后续双 AP、共同 MLD 问题 | `$HOTSPOT_REPO/docs/tasks/reports/REPORT-SECURITY-MLO-20261024.md`、`REPORT-MLO-RUNTIME-20261024.md`、`tools/research/phy120-mlo/SCC-PROBE-PLAN.md` |

表内同一格的缩写文件名沿用前一个文件的目录。全面项目历史见 `docs/GUIDE.md` 和 `docs/PROJECT-STATUS.md`，无需复制进新报告。已有 `docs/MLO-RF-STARTUP-SOLUTION.md` 是跨轮背景方案，部分状态早于本轮；以最新实测报告及用户当前“从浅入深”顺序为准，不能把旧文档的“有效 SBS 未验证”直接当成现在的结论。

## 3. 当前断点与状态含义

**已完成 SBS 驱动有效性验证；下一轮还没有执行 SCC 写入。** 最新完整试验确认 cfg store、有效 policy、能力查询处的缓存 bit26、驱动 SBS 能力判断均可随单变量配置加载并恢复。数值、三阶段表格、探针身份及逐次样本已在最新报告和 `evidence/attempt-2.json`，不要重复采集只为重现交接。

这不是独立硬件读回，也没有证明双射频并发、两个 AP link 属于同一 MLD、客户端 MLO 或吞吐。`enable_sbs` 与 HBS/MLO 产品能力不得画等号。早期初始化零值不能在统计中删掉，trace 缺失也不能当作关闭。

必须一并保留的失败和恢复事实：

- `attempt-1` 远端退出 1；候选及恢复重载都出现过 Wi-Fi enabled 等待失败，最终清理才完成恢复，恢复 trace 缺失。不能因 cleanup 成功把试验标为成功。
- `attempt-2` 完整成功；前后验证与 56 项主机测试（普通及优化模式）见交付，不需要再为文档重跑。
- 完整 preservation 比较退出 1，因为重载改变接口编号/MAC；其他已比较项目保持。旧 checkpoint 原本 `configuration_match=false`，未覆盖、删除或拿它恢复手机。

**最后一次真机收尾时点**：SBS=0、SCC=3，原模块 live、原参数一致，Wi-Fi enabled/not connected，无 AP/hostapd；自有 bind、探针、trace 实例与 stage 已清理。详见 `evidence/final-state.json` 和 `preservation.json`。本次交接未再次探测手机，以上不能冒充新会话的即时设备状态；接手后先只读核验连接、身份和当前占用。

## 4. 下一轮唯一首要目标

保持 SBS=0，验证 SCC 的 `3→0→3` 加载、有效策略读回与恢复。先做这个最小试验，结果成立后再安排异频双 AP 对照；本轮交接不要求自动启动设备操作。

1. 先读 SCC manifest，确认当前固定构建的 0 含义、初始化归一化和有效 policy 字段。已有 cfg reader 只读 cfg store，**不等于已观察有效 SCC policy**；新增观测需有指令/字段依据，不能照抄 SBS 偏移。
2. 沿用已验证的 Root 私有部署、原文件身份/哈希、单字节候选、临时 bind、原模块重载和恢复设计。新建 SCC 专用试验或明确参数化；现有 SBS runner 的候选校验和恢复谓词写死 SBS，不能直接拿它当 SCC 工具。
3. 先用主机 mock 验证门禁与恢复，再在当前设备条件满足时执行原配置、候选、恢复三个阶段。只改变 SCC 一个变量；不要顺便开启 SBS、改信道或搭建共同 MLD。
4. 验收包含 cfg 与有效策略读回、SBS 始终为 0、原视图/参数恢复、配置/checkpoint 保持、观测质量与精确清理。失败保留原始证据，先恢复，不能盲目重复。
5. 通过后才讨论第二 AP 是否仍被改回同信道。共同 MLD、HBS 射频和客户端验收是后续独立门槛，不能从 SCC 成功推断。

## 5. 实现入口与操作经验

- `$HOTSPOT_REPO/tools/research/phy120-mlo/sbs-switch/run_trial.py`：候选校验、可信私有部署、strict JSON、状态区分和精确清理。SBS 专用条件需为 SCC 明确适配。
- `$HOTSPOT_REPO/tools/research/phy120-mlo/sbs-effective/effective.sh`：三阶段生命周期、独立 trace、有限 enable 重试和不依赖观察成功的恢复；`run_effective.py`/`observe.py` 负责采集编排与数值质量校验。
- `$HOTSPOT_REPO/tools/research/phy120-mlo/policy-reader/collect_policy_config.py` 与 `target/aarch64-unknown-linux-musl/release/hu-root-policy-read`：现成 cfg reader；本次交接确认构建产物仍在。
- 固定模块/INI 身份、四探针及 timeout 详见 SBS manifest；模块、固件或系统变化后不能继续沿用固定字段。
- 重载采用原厂**无参数 insmod**，sysfs 参数仅用于比较；先前把它们重新作为参数传入曾失败。恢复必须能脱离探针成功继续，未知恢复时保留 stage。
- Binder 输出先捕获再写 Root 私有文件，保留真实退出码。只在明确 disabled 且模块 live 时进行至多一次 enable 重试；未知/Binder 失败不当作 disabled。
- 顶层否定/AND 条件不能只靠 `set -e`；使用已经修复的明确失败门禁。不要运行 `$HOTSPOT_ROUND/build_trial.py`：这是落后于最终实现的草稿生成器，可能覆盖修复。

## 6. 用户持续偏好与未完成工作

用户要求从浅入深、节省时间、一次一个变量；Root 真机研究已在本会话获得授权。新会话应核对承接的用户指令与设备状态，不把缺授权的旧任务书当成新授权，也不要在已有明确授权范围内反复确认。所有实际设备操作由单一主代理串行执行，子代理只做主机分析与复核。

MLO/HBS 控制保持真实 UID 0 门禁；普通 Shizuku UID 2000 不可控制。当前范围不包含电脑热点扫描修复、系统热点 UI/Magisk 模块、手机重启、国家码/SELinux 改动。当前开发继续围绕 App 和独立研究工具。

尚待解决的技术难点集中在最新报告的“尚未实现、难点与下一轮”：有效 SCC 与信道改写、共同 AP MLD 的 vdev 归属/生命周期、真实射频与客户端证据。产品 Root 执行资产私有部署迁移仍未完成，core 仅余 520 字节预算；不能把研究工具使用私有目录写成 App 已修复。

每轮结束前复读日志、测试、交接和 Git；报告完成项、未实现项、技术难点、下一轮具体目标，并给出修改位置、关键代码、完整补丁和可读的分目的 dev 提交。常规交付放工作区 `outputs/`；本文件最初按 handoff skill 保存到系统临时目录，随后按用户要求移入项目 `docs/tasks/HANDOFF-MLO-SBS-20261024.md`。

## 7. 原始证据与隐私

可分享材料仅使用 `$HOTSPOT_DELIVERY/` 或仓库报告旁的脱敏 evidence。必要时本地调查可查看 `$HOTSPOT_ROUND/attempt-1/private/`、`attempt-2/private/` 和 `private/`，但不能提交、复制进交接或打包原始 INI、trace、MAC、序列号、网络口令或 checkpoint。设备标识在新会话重新发现，不在本文硬编码。

Git/设备权限不是交接文档授予的系统权限。项目目录若在新会话沙箱写入范围外，使用可用的权限工具请求具体必要范围；不要复制旧授权或尝试绕开沙箱。

## 8. Suggested skills / 建议技能

下一 agent 应按实际子任务调用 Skill 工具加载；若当前环境没有名为 Skill 的入口，使用其技能说明规定的读取机制读取 SKILL.md。

- **reverse-engineer-anything** — 需要核对驱动二进制、SCC 固定字段/指令或厂商控制入口时加载 `$HOME/.agents/skills/reverse-engineer-anything/SKILL.md`。优先复用已有审计，不扩大到全量逆向；此前 REA 运行工具不可用，已有 ELF/Capstone 结果不能标成 REA Evidence。普通源码修改不必强行使用它。
- **handoff** — 用户再次明确要求阶段交接时加载 `$HOME/.agents/skills/handoff/SKILL.md`；保存到系统临时目录，引用既有材料并脱敏。

无需仅为 Markdown 交接文档调用 Word/PDF/可视化技能。
