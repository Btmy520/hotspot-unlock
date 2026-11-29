# 文档导航

这里是 `hotspot unlock` 的文档总入口。根目录 [README](../README.md) 是项目门面；本文负责回答"**我想了解 X，该读哪一篇**"。

> 文档会随设备实验快速变化。**代码与最新报告优先于旧文档、宣传页和任务书。**
> 第一次来，先读 [项目读本](GUIDE.md)；要碰设备，先读 [阅读须知](notes/READ-FIRST.md)。

---

## 最近整理（2026-11-29）

- 完成全栈工具链升级（Gradle 9.9.3 / AGP 9.5.3 / compileSdk 37.1 / JDK 25 / Kotlin 2.4.21 / Compose 1.13.0 / Material 3 1.5.0 / Rust Edition 2024）、MD3E `FloatingToolbarDefaults` 对齐与 27 精选图形质心旋动、全仓 142 源文件 100% 中英双语 API 文档及 GitHub 开源合规脱壳（MIT [LICENSE](../LICENSE) + 0 第三方 SDK 二进制）；
- 新增 [2026-11-29 里程碑报告](tasks/reports/REPORT-SESSION-SUMMARY-20261129.md)，并同步 [README](../README.md)、[ARCHITECTURE.md](ARCHITECTURE.md)、[CODING-STANDARDS-AND-SECURITY.md](CODING-STANDARDS-AND-SECURITY.md)、[GUIDE.md](GUIDE.md)、[CONTRIBUTING.md](CONTRIBUTING.md)、[PROJECT-STATUS.md](PROJECT-STATUS.md)、[CAPABILITY-MATRIX.md](notes/CAPABILITY-MATRIX.md)、[TIMELINE.md](notes/TIMELINE.md) 与 [任务索引](tasks/README.md)。

### 此前整理（2026-11-28）

- 全面整理并重写五层系统架构文档 [ARCHITECTURE.md](ARCHITECTURE.md) 与项目入口 [README.md](../README.md)，对齐 Compose MD3E + 独立 6 GHz 320 MHz + Root `0700 /dev/hu6g_rt` 安全隔离 + 动态 Root 权限 UI 收缩；
- 新增 [2026-11-28 会话成果与射频技术纪要](tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) 与 [多射频暂缓禁用说明](tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md)。

### 早期整理归档（2026-10-24）

- `docs/tasks/` 的早期任务文档按 `briefs/`、`designs/`、`reports/` 分类归档，长程日志移入 `docs/logs/`，旧交接摘要移入 `docs/history/`；
- 建立 [项目读本](GUIDE.md)、[阅读须知](notes/READ-FIRST.md)、[术语表](notes/GLOSSARY.md)、[能力矩阵](notes/CAPABILITY-MATRIX.md)、[CLI 参考](notes/CLI.md)、[时间线](notes/TIMELINE.md) 等核心导航体系。

---

## 30 秒路径

| 你的目的 | 从这里开始 |
|---|---|
| 搞懂项目是什么、能做什么 | [项目读本](GUIDE.md) |
| 接手项目、查当前基线 | [项目接手说明](PROJECT-STATUS.md) |
| 作为维护者系统阅读 | [维护开发者阅读路线](MAINTAINER-GUIDE.md) |
| 刚开始学 Rust / 读 core | [Rust 阅读路线](RUST-READING-GUIDE.md) |
| 查代码规范、风格体检与安全红线（S1–S10） | [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md) |
| 改代码 / 提 PR | [贡献指南](CONTRIBUTING.md) → [架构映射](ARCHITECTURE.md) |
| 跑 CLI / 看命令 | [CLI 参考](notes/CLI.md) |
| 分辨旧文档里的坑 | [阅读须知](notes/READ-FIRST.md) → [常见误解](GUIDE.md#11-常见误解读旧文档前先看) |
| 启动/研究 MLO 射频 | [MLO 射频启动方案](MLO-RF-STARTUP-SOLUTION.md) |
| 查最新成果、工具链升级、安全加固与开源合规 | [2026-11-29 里程碑报告](tasks/reports/REPORT-SESSION-SUMMARY-20261129.md) · [2026-11-28 会话成果报告](tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) · [多射频禁用说明](tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| 接手当前三页 Compose UI | [UI 真实功能接入报告（2026-11-22）](tasks/reports/REPORT-COMPOSE-LIVE-INTEGRATION-20261122.md) · [前期 UI 交接（2026-11-20）](tasks/reports/HANDOFF-COMPOSE-UI-20261120.md) |
| 做前端 / 设计系统 | [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md) |
| 改桌面图标 / 适配 OPPO 四格双格 | [桌面图标适配](design/LAUNCHER-ICON.md) |
| 交给 agent 做 UI 重构 | [UI Agent 提示词](agents/UI-COMPOSE-AGENT-PROMPT.md) |
| 查某一轮做了什么 | [任务索引](tasks/README.md) |
| 查长期研究过程 | [日志索引](logs/README.md) → [时间线](notes/TIMELINE.md) |
| 查术语 | [术语表](notes/GLOSSARY.md) |
| 查历史交接材料 | [历史材料](history/README.md) |

---

## 目录地图

```text
docs/
├── README.md              ← 本文：导航 + 维护约定
├── GUIDE.md               ← 人类读本：概念、状态、架构、上手、FAQ
├── MAINTAINER-GUIDE.md    ← 维护开发者 4 小时/1 周阅读路线
├── RUST-READING-GUIDE.md  ← Rust 新手 5 天读 core 路线
├── MLO-RF-STARTUP-SOLUTION.md ← MLO 射频启动方案（给其他 agent 的执行版）
├── design/
│   ├── M3-EXPRESSIVE-SPEC.md ← M3 Expressive 设计规范（原创、Compose）
│   └── LAUNCHER-ICON.md   ← 桌面图标：自适应图标几何 + ColorOS 四格/双格（ART+）适配
├── agents/
│   └── UI-COMPOSE-AGENT-PROMPT.md ← 给 UI 重构 agent 的合同式提示词
├── ARCHITECTURE.md        ← 五层架构落地映射、数据流、安全模型、ADR、性能基线
├── CODING-STANDARDS-AND-SECURITY.md ← 跨语言代码规范、现状体检与 S1–S10 安全红线
├── CONTRIBUTING.md        ← 质量门禁、扩展点、提交规范
├── PROJECT-STATUS.md      ← 接手时的可信基线 + 各版本状态流水
├── REWRITE_ANALYSIS.md    ← 2026-10 的三语言重写选型分析（历史，含已过时结论）
├── notes/
│   ├── READ-FIRST.md      ← 阅读须知：证据分级、已失效结论、安全边界
│   ├── GLOSSARY.md        ← 术语表
│   ├── CAPABILITY-MATRIX.md ← 功能 × 状态 × 证据 × 位置
│   ├── CLI.md             ← wifi7core 命令参考
│   └── TIMELINE.md        ← 版本/研究/分支时间线
├── logs/
│   ├── README.md          ← 日志索引与续写模板
│   ├── LOG-6GHZ-UNLOCK.md ← 6 GHz 长程研究日志
│   └── LOG-MLO-DUALBAND.md ← MLO/双频长程研究日志
├── tasks/
│   ├── README.md          ← 任务文档分类索引
│   ├── briefs/            ← 任务书、收束、分析、提案（6）
│   ├── designs/           ← 设计与计划（11）
│   ├── reports/           ← 逐轮实现/实验报告（53）
│   └── evidence/          ← 脱敏机器证据 JSON（8）
└── history/
    ├── README.md
    └── 2026-10-12-context-summary.md ← 已过时的会话交接摘要（保留原文）
```

---

## 按角色推荐阅读顺序

### 新接手的人

1. [项目读本](GUIDE.md)（30 分钟）
2. [项目接手说明](PROJECT-STATUS.md)（当前基线，重点看"可信开发基线"和末尾几轮）
3. [阅读须知](notes/READ-FIRST.md)（避免被旧结论带偏）
4. [架构映射](ARCHITECTURE.md)（四层结构）
5. [任务索引](tasks/README.md) 里最近 3～5 份报告
6. [时间线](notes/TIMELINE.md)（把版本和实验串起来）

### 要做前端的人

1. [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md)（token、组件、页面、验收）
2. [项目读本](GUIDE.md) 的架构与能力边界
3. [贡献指南](CONTRIBUTING.md)（构建与提交）

### 要改代码的人

1. [贡献指南](CONTRIBUTING.md)（门禁与红线）
2. [架构映射](ARCHITECTURE.md)（模块职责）
3. `rust/wifi7core/src/` 与 `binderbridge/src/`
4. 对应功能的 `tasks/designs/` + `tasks/reports/`
5. 跑 [验证与测试](GUIDE.md#8-验证与测试)

### 要上真机做实验的人

1. [阅读须知](notes/READ-FIRST.md)（证据分级 + 安全边界）
2. [MLO 射频启动方案](MLO-RF-STARTUP-SOLUTION.md)（如果目标是 MLO）
2. [能力矩阵](notes/CAPABILITY-MATRIX.md)（哪些已经验过）
3. 最近一份同主题报告（尤其是"未实现/限制"章节）
4. [日志索引](logs/README.md)（历史失败路径）
5. 确认当次授权、恢复方案、证据目录后再动手

### 只想用 App / CLI 的人

1. [构建与安装](GUIDE.md#6-构建与安装)
2. [怎么用](GUIDE.md#7-怎么用)
3. [CLI 参考](notes/CLI.md)

---

## 文档分类与命名

| 前缀 | 目录 | 用途 | 命名示例 |
|---|---|---|---|
| `TASK-` | `tasks/briefs/` | 给执行者的任务书/授权边界 | `TASK-6GHZ-UNLOCK.md` |
| `PLAN-` | `tasks/designs/` | 一轮开发的计划与验收 | `PLAN-APP-IDLE-TIMEOUT-20261023.md` |
| `DESIGN-` | `tasks/designs/` | 接口/协议/状态机设计 | `DESIGN-APP-CONFIG-TRANSACTION-20261024.md` |
| `PROPOSAL-` | `tasks/briefs/` | 待批准的实验方案 | `PROPOSAL-MLO-ROUND5-EXPERIMENT.md` |
| `ANALYSIS-` | `tasks/briefs/` | 离线逆向/可行性分析 | `ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS.md` |
| `CLOSEOUT-` | `tasks/briefs/` | 阶段收束与交接 | `CLOSEOUT-6GHZ-UNLOCK.md` |
| `REPORT-` | `tasks/reports/` | 已执行工作的结果与证据 | `REPORT-SBS-SWITCH-20261024.md` |
| `LOG-` | `logs/` | 跨多轮追加的研究日志 | `LOG-6GHZ-UNLOCK.md` |

约定：

- 带日期的文件名用 `YYYYMMDD`，如 `-20261024`；
- 不带日期的文件名通常表示"主题文档"或历史一次性文档；
- 报告标题下先写日期、设备、版本、权限、范围，再写结论；
- 一轮工作 = 一份 `REPORT`；不要把多轮结果续写进同一份报告（长程观察除外，放 `logs/`）。

---

## 状态标记

本文档体系使用四种状态：

- ✅ **已验证**：有真机运行证据，且证据级别与结论匹配；
- ⚠️ **有条件**：已实现，但只在特定权限/固件/参数下通过，或只完成部分验收；
- 🕓 **历史/已取代**：保留原文供追溯，结论可能已被后续报告纠正；
- ❌ **未实现**：没有产品能力，研究结果不等于可用功能。

> 注意：报告标题里有"完成/成功"字样，不等于产品能力。以报告内"实际观察/限制/未实现"章节为准。

---

## 维护约定

1. **先改索引，再改内容**：新增、移动、废弃文档后，同步更新 [任务索引](tasks/README.md) 或 [日志索引](logs/README.md)，以及本文的目录地图。
2. **移动文件必须修链**：本仓库大量文档互相引用。移动后跑一次链接校验（见下），确保相对链接全部可解析。
3. **不要删旧结论**：被推翻的结论保留原文，在顶部加"已被 X 报告取代"的横幅；证据链比整洁更重要。
4. **区分事实与推断**：写"观察到 / 返回 / 读回"而不是"支持 / 解锁 / 成功"；不确定就写未知。
5. **同步中英文**：改 App 文案时，中英资源键（当前各 683 条：`strings` 482 + `ui_home` 127 + `ui_legacy` 59 + `ui_nav` 15）必须保持完全一致；改 CLI 文案时同步 `i18n.rs`。
6. **报告结束前复读**：开发记录、测试结果、交接文档、Git 状态，四项都过一遍再收尾。

### 链接校验

仓库根目录执行：

```bash
python3 - <<'PY'
import os, re
from posixpath import normpath, join, dirname
ROOT = os.getcwd()
LINK = re.compile(r'!?\[[^\]]*\]\(([^()\s]+)\)')
broken = []
for dp, dns, fns in os.walk(ROOT):
    dns[:] = [d for d in dns if d not in ('.git','build','target','scratch','__pycache__')]
    for fn in fns:
        if not fn.endswith('.md'): continue
        p = os.path.join(dp, fn); rel = os.path.relpath(p, ROOT)
        for i, line in enumerate(open(p, encoding='utf-8'), 1):
            for t in LINK.findall(line):
                if t.startswith(('http','#','mailto:','file:')): continue
                t = t.split('#')[0]
                if not t: continue
                if os.path.isabs(t) and not t.startswith(ROOT + '/'):
                    continue  # 仓库外证据 / 历史 /tmp 路径，按设计不校验
                target = normpath(join(ROOT, dirname(rel), t))
                if not os.path.exists(target):
                    broken.append((rel, i, t))
print(len(broken), 'broken link(s)')
for b in broken: print(b)
PY
```

---

## 相关入口

- [项目门面 README](../README.md)
- [项目读本 GUIDE](GUIDE.md)
- [任务索引](tasks/README.md)
- [日志索引](logs/README.md)
- [历史材料](history/README.md)
