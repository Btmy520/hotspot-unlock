# 任务文档索引

本目录保存"一轮工作"的完整记录：任务书、设计、计划、报告和脱敏证据。共 **73 份 Markdown（含索引与交接）+ 8 份 JSON 证据**。

> 读之前先记住：**报告里的"完成"是当时那一轮的范围，不等于今天的 App 能力。**
> 当前产品状态以 [项目读本](../GUIDE.md) 和 [项目接手说明](../PROJECT-STATUS.md) 末尾几轮为准。

---

## 状态图例

| 标记 | 含义 |
|---|---|
| ✅ | 有与结论匹配的真机证据，且已进入产品/稳定流程 |
| ⚠️ | 已实现或部分验证，但受权限/固件/参数限制，或只完成部分验收 |
| 🕓 | 历史/研究记录：保留证据链，结论可能被后续报告取代 |
| ❌ | 明确未实现；研究结果不等于产品功能 |

---

## 跨轮方案

| 文档 | 用途 |
|---|---|
| [MLO 射频启动方案（Agent 执行版）](../MLO-RF-STARTUP-SOLUTION.md) | 把单链路证据推进到双链路/HBS 的分阶段执行方案；给其他 agent 的交接材料 |

## 先读这几份（如果时间有限）

| 文档 | 为什么读 |
|---|---|
| [2026-11-29 全栈升级、MD3E 27 图形与开源合规里程碑](reports/REPORT-SESSION-SUMMARY-20261129.md) | 最新完整里程碑：Gradle 9.9.3 / AGP 9.5.3 / compileSdk 37.1 / JDK 25 / Kotlin 2.4.21 / Compose 1.13.0 / Material 3 1.5.0 / Rust 2024、MD3E 胶囊对齐与 27 图形质心旋动、全仓双语 API 文档及开源历史脱壳 |
| [2026-11-28 会话成果与射频技术纪要](reports/REPORT-SESSION-SUMMARY-20261128.md) | 6 GHz 稳定性、STA+AP 并发绕过、`0700 /dev/hu6g_rt` 加固、无 Root UI 隐藏、HBS/MLO 与跨芯片技术纪要 |
| [多射频双频并发禁用说明](reports/REPORT-MULTIBAND-DISABLED-20261128.md) | 双 AP 并发暂缓关闭的门禁位置、故障排查记录与后续复启清单 |
| [Compose MD3E 正式接入报告](reports/REPORT-COMPOSE-LIVE-INTEGRATION-20261122.md) | Jetpack Compose 三页正式入口与底层引擎接入架构 |
| [SBS 单键加载与恢复](reports/REPORT-SBS-SWITCH-20261024.md) | `enable_sbs` 0→1 重载读回方法与 HBS 边界 |
| [MLO 运行时定位](reports/REPORT-MLO-RUNTIME-20261024.md) | 第二条链路 `-114` 的驱动内证据与双 AP 对照 |
| [1.8.0 配置事务](reports/REPORT-APP-CONFIG-TRANSACTION-20261024.md) | 最复杂的保存配置写入路径：keep-only、读回、恢复与失败语义 |

---

## 一、App 版本线

### 1.1.0 — 能力诊断

| 文档 | 状态 | 一句话 |
|---|---|---|
| [PLAN-APP-CAPABILITIES-20261022](designs/PLAN-APP-CAPABILITIES-20261022.md) | 🕓 | App 渐进开发的第一步：先做能力诊断，不碰射频 |
| [REPORT-APP-CAPABILITIES-20261022](reports/REPORT-APP-CAPABILITIES-20261022.md) | ✅ | 1.1.0 安装成功；core 诊断与 37 条 Android JSON 断言通过 |

### 1.2.x — 链路观测与控制反馈

| 文档 | 状态 | 一句话 |
|---|---|---|
| [PLAN-APP-LINKS-20261023](designs/PLAN-APP-LINKS-20261023.md) | 🕓 | 第二阶段：AP 接口快照、草稿/运行值分离 |
| [REPORT-APP-LINKS-20261023](reports/REPORT-APP-LINKS-20261023.md) | ⚠️ | 1.2.0 只读快照可用；接口计数不作为 MLO/并发证据 |
| [PLAN-APP-CONTROL-STATUS-20261023](designs/PLAN-APP-CONTROL-STATUS-20261023.md) | 🕓 | 1.2.1 控制操作状态与忙碌互斥 |
| [REPORT-APP-CONTROL-STATUS-20261023](reports/REPORT-APP-CONTROL-STATUS-20261023.md) | ✅ | 控制结果与系统快照分离，页面重建不重复提交 |

### 1.3.0 — 闲置自动关闭

| 文档 | 状态 | 一句话 |
|---|---|---|
| [PLAN-APP-IDLE-TIMEOUT-20261023](designs/PLAN-APP-IDLE-TIMEOUT-20261023.md) | 🕓 | 手动读取、待保存、明确保存、独立回读 |
| [REPORT-APP-IDLE-TIMEOUT-20261023](reports/REPORT-APP-IDLE-TIMEOUT-20261023.md) | ⚠️ | 开关与回读真机通过；无人连接到期关闭当时未验收 |

### 1.4.0 — 时长与语言

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-APP-IDLE-DURATION-LANGUAGE-20261023](reports/REPORT-APP-IDLE-DURATION-LANGUAGE-20261023.md) | ✅ | 时长选择、schema 2 双字段回读、1 分钟到期关闭实测；语言按钮 |

### 1.5.0 — MLO / 链路诊断

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-APP-MLO-DIAGNOSTICS-20261023](reports/REPORT-APP-MLO-DIAGNOSTICS-20261023.md) | ⚠️ | 只读三层诊断；PHY120 专用热点声明未报告 MLO，IWifi/IHostapd 均 v1 |

### 1.6.0 — 实验计划与调试中心

| 文档 | 状态 | 一句话 |
|---|---|---|
| [DESIGN-APP-MLO-EXPERIMENT-20261024](designs/DESIGN-APP-MLO-EXPERIMENT-20261024.md) | 🕓 | 双链路几何建模、拒绝频谱重叠；不执行创建 |
| [REPORT-APP-MLO-EXPERIMENT-20261024](reports/REPORT-APP-MLO-EXPERIMENT-20261024.md) | ⚠️ | 只读预检通过；SAP 列表与能力属性已采集，人工交互待验收 |

### 1.7.0 — 检查点与原生控制基础

| 文档 | 状态 | 一句话 |
|---|---|---|
| [DESIGN-APP-MLO-CHECKPOINT-20261024](designs/DESIGN-APP-MLO-CHECKPOINT-20261024.md) | 🕓 | Root 私有完整配置检查点；create/status/check/discard |
| [REPORT-APP-MLO-CHECKPOINT-20261024](reports/REPORT-APP-MLO-CHECKPOINT-20261024.md) | ✅ | 284 字节配置保存、拒绝覆盖、逐字节校验、清除均通过；不自动恢复 |

### 1.8.0 — 保存闲置设置事务

| 文档 | 状态 | 一句话 |
|---|---|---|
| [DESIGN-APP-CONFIG-TRANSACTION-20261024](designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md) | 🕓 | 完整原配置 + 候选、单次 setter、完整读回、受保护恢复 |
| [REPORT-APP-CONFIG-TRANSACTION-20261024](reports/REPORT-APP-CONFIG-TRANSACTION-20261024.md) | ⚠️ | keep 全流程 14 步真机通过；真实开关/恢复只有主机故障注入证据 |

### 1.8.1 — 安全类型修复与后端对照

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-LEGACY-COMPARE-20261024](reports/REPORT-LEGACY-COMPARE-20261024.md) | ⚠️ | 修复 WPA2→security=1；五组对照电脑仍未发现 SSID，不能说握手已修复 |

### 1.9.0 — 三安全模式与 MLO 策略

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-SECURITY-MLO-20261024](reports/REPORT-SECURITY-MLO-20261024.md) | ✅ | 三模式写入/读回真机通过；定位 `sap_validate_chan+0x358` 的 149→36 改频 |

### 1.10.0 — Compose M3 Expressive UI、独立 6 GHz 与安全加固

| 文档 | 状态 | 一句话 |
|---|---|---|
| [HANDOFF-COMPOSE-UI-20261120](reports/HANDOFF-COMPOSE-UI-20261120.md) | 🕓 | 三页 Compose / Material 3 Expressive UI 预览阶段交接记录 |
| [REPORT-COMPOSE-LIVE-INTEGRATION-20261122](reports/REPORT-COMPOSE-LIVE-INTEGRATION-20261122.md) | ✅ | 正式 Compose 入口 `ComposeMainActivity` 接入 Root/Shizuku、启停控制、实时状态、客户端 PHY 与动态信道，已原签名推送至 PHY120 |
| [REPORT-MULTIBAND-DISABLED-20261128](reports/REPORT-MULTIBAND-DISABLED-20261128.md) | ✅ | 多射频双频并发（2.4+5 / 2.4+6 / 5+6 GHz）两轮排查记录与休眠门禁（`MULTI_RADIO_FEATURE_ENABLED = false`）禁用说明 |
| [REPORT-SESSION-SUMMARY-20261128](reports/REPORT-SESSION-SUMMARY-20261128.md) | ✅ | 6 GHz 守护崩溃修复、STA+AP 并发绕过、`0700 /dev/hu6g_rt` 安全隔离、无 Root 动态隐藏特权 UI、射频技术纪要与架构文档同步 |
| [REPORT-SESSION-SUMMARY-20261129](reports/REPORT-SESSION-SUMMARY-20261129.md) | ✅ | 全栈工具链升级（JDK 25 / Kotlin 2.4.21 / Rust 2024 / Material 3 1.5.0）、MD3E 27 图形质心旋动、全仓 100% 双语 API 文档、MIT `LICENSE` 与 `dev` 历史第三方 SDK 二进制脱壳 |

### 原版共存 / 可行性

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-LEGACY-COEXIST-20261024](reports/REPORT-LEGACY-COEXIST-20261024.md) | ✅ | 原版 1.0.0 独立包安装成功，可与当前版共存；来源哈希固定 |
| [REPORT-HBS-MAGISK-FEASIBILITY-20261022](reports/REPORT-HBS-MAGISK-FEASIBILITY-20261022.md) | 🕓 | HBS/Magisk 系统集成可行性；结论是暂不走系统模块路线 |

---

## 二、射频、信道与状态（2026-10-19 前后）

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-CHANNEL-SELECTION-20261019](reports/REPORT-CHANNEL-SELECTION-20261019.md) | ⚠️ | 引入 `Acs160MPrimary`，明确主信道不再被自动策略吞掉 |
| [REPORT-CHANNEL-CORRECTION-20261019](reports/REPORT-CHANNEL-CORRECTION-20261019.md) | ⚠️ | Root 下 hostapd CSA 修正：36/40/48 保持 160 MHz；ADB 仍可能被覆盖 |
| [REPORT-LIVE-CLIENT-PHY-20261019](reports/REPORT-LIVE-CLIENT-PHY-20261019.md) | ⚠️ | Root netlink/QCA 客户端采样；不是吞吐量，也不代表理论峰值 |
| [REPORT-6GHZ-CHANNELS-STARTUP-20261019](reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md) | ❌ | 6 GHz 信道表补全；设备 SAP 列表为空，20 MHz 请求写入前拒绝 |
| [REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019](reports/REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md) | ✅ | Root 专用 6 GHz 门禁；移除 2.4+5 GHz 双频/MLO 产品入口 |

---

## 三、6 GHz 专题

| 文档 | 状态 | 一句话 |
|---|---|---|
| [TASK-6GHZ-UNLOCK](briefs/TASK-6GHZ-UNLOCK.md) | 🕓 | 历史任务书；顶部保留当前 Root 专用计划与授权边界 |
| [ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS](briefs/ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS.md) | 🕓 | ColorOS 云控 / RomUpdateHelper 逆向分析；BDF 归因未证实 |
| [CLOSEOUT-6GHZ-UNLOCK](briefs/CLOSEOUT-6GHZ-UNLOCK.md) | 🕓 | 6 GHz 研究暂停、补丁导出与证据归档；不恢复设备实验 |
| [LOG-6GHZ-UNLOCK](../logs/LOG-6GHZ-UNLOCK.md) | 🕓 | 6 GHz 五轮长程日志（在 `logs/`，不在本目录） |

> 现状更新（2026-11-28）：Android Framework SAP 路径上的国行 `forbidden_6GHz` 限制依然存在；但 Direct Root (`UID 0`) 下的**独立 6 GHz 热点链路**（内存 `tmpfs` 覆盖 `WCNSS_qcom_cfg.ini` + 原厂 `hostapd` + 内置单播 DHCP + NAT）已在 `PHY120` 实测支持最高 `320 MHz` 发射与客户端零配置直连。详见 [架构文档](../ARCHITECTURE.md#42-通路-b6-ghz-独立热点root-direct-hostapd--原生单播-dhcp--nat)。

---

## 四、MLO / HBS 专题

### 4.1 任务、方案与草案

| 文档 | 状态 | 一句话 |
|---|---|---|
| [TASK-MLO-DUALBAND](briefs/TASK-MLO-DUALBAND.md) | 🕓 | 历史双频/MLO 任务书；产品入口已移除 |
| [PLAN-DUAL-5G-MLO-SCHEME](designs/PLAN-DUAL-5G-MLO-SCHEME.md) | 🕓 | 低 5 GHz + 高 5 GHz 同 MLD 目标；未执行 |
| [PROPOSAL-MLO-CAPABILITY-REQUERY](briefs/PROPOSAL-MLO-CAPABILITY-REQUERY.md) | 🕓 | 第三轮修订后的取证边界；旧七命令规则仅历史 |
| [PROPOSAL-MLO-ROUND5-EXPERIMENT](briefs/PROPOSAL-MLO-ROUND5-EXPERIMENT.md) | 🕓 | 第五轮双实例 ACS PoC 方案；主机准备完成，未部署 |
| [DESIGN-MLO-TOPOLOGY-DRAFT](designs/DESIGN-MLO-TOPOLOGY-DRAFT.md) | 🕓 | 拓扑/请求/状态模型草案；字段未成为生产接口 |

### 4.2 早期调查（2026-10-11）

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-MLO-PHASE1](reports/REPORT-MLO-PHASE1.md) | 🕓 | 离线可行性：能力、控制链、版本、未决路径 |
| [REPORT-MLO-ROUND3](reports/REPORT-MLO-ROUND3.md) | 🕓 | 扩大只读授权后的能力报告与 native 参数边界 |
| [REPORT-MLO-ROUND4](reports/REPORT-MLO-ROUND4.md) | 🕓 | OEM 通用命令与运行消费者缺口 |
| [REPORT-MLO-ROUND5](reports/REPORT-MLO-ROUND5.md) | 🕓 | 主动材料检索 + 独立 PoC 准备；未执行设备命令 |
| [REPORT-MLO-NATIVE-GAP](reports/REPORT-MLO-NATIVE-GAP.md) | 🕓 | 当时的 native 材料缺口；2026-10-23 已更新 |
| [REPORT-MLO-ADB-CONNECTION-20261012](reports/REPORT-MLO-ADB-CONNECTION-20261012.md) | 🕓 | 关键校正：系统未报告 bridged AP/MLO；2882 是理论值 |
| [REPORT-DUAL-5G-MLO-IMPLEMENTATION](reports/REPORT-DUAL-5G-MLO-IMPLEMENTATION.md) | 🕓 | 历史双频实现报告；结论已被 10-12 校正 |

### 4.3 后端定位与真机激活（2026-10-23 ~ 10-24）

| 文档 | 状态 | 一句话 |
|---|---|---|
| [REPORT-AP-MLO-BACKEND-20261023](reports/REPORT-AP-MLO-BACKEND-20261023.md) | 🕓 | 五个 native 文件哈希匹配；hostapd MLD/link-add 路径定位 |
| [REPORT-NATIVE-CONTROL-20261024](reports/REPORT-NATIVE-CONTROL-20261024.md) | 🕓 | hostapd 原生控制与恢复边界；纯离线静态分析 |
| [REPORT-MLO-ACTIVATION-20261024](reports/REPORT-MLO-ACTIVATION-20261024.md) | 🕓 | 单条 36/80 MLD 实际运行；第二条 link1 仍 HT_SCAN/-114 |
| [REPORT-MLO-RUNTIME-20261024](reports/REPORT-MLO-RUNTIME-20261024.md) | 🕓 | kprobe 定位：第二 START_AP 复用 vdev2，命中已有 beacon 分支；双 AP 同落 36 |
| [REPORT-ROOT-POLICY-CONTROL-20261024](reports/REPORT-ROOT-POLICY-CONTROL-20261024.md) | 🕓 | 读出 `gWlanMccToSccSwitchMode=3`、`enable_sbs=0`；挂载只读、未重载 |
| [REPORT-SBS-SWITCH-20261024](reports/REPORT-SBS-SWITCH-20261024.md) | 🕓 | 整模块重载可读回 `enable_sbs 0→1→0`；有效固件位/并发未验证 |
| [REPORT-MLO-APP-CONTROL-20261024](reports/REPORT-MLO-APP-CONTROL-20261024.md) | ✅/⚠️ | App 直接 Root 单链路 MLO AP 启停与内核证据；双链路被 add_link 空实现阻断；1.10.0 图标替换 |

### 4.4 当前结论（截至 2026-10-24）

- 单链路 MLD：**有原生运行证据**，并已由 App 的直接 Root 控制接入（1.10.0）。
- 双链路 / HBS / 客户端 MLO：**未成功**。
- 第二链路阻断：QCA `add_link` 为空实现；hostapd 把第二 `START_AP` 发到第一个 netdev；
  同 netdev 复用 vdev + 已有 beacon 检查（-114）。
- 双 AP 对照：vdev 不同，但 149 请求被改到 36。
- SBS：配置文件可改、可重载读回；固件 bit26 与物理并发未验证。
- App：**没有 MLO/HBS 开关**，只有只读诊断/实验计划/检查点。

---

## 五、脱敏证据

| 目录 | 内容 |
|---|---|
| [evidence/mlo-activation-20261024](evidence/mlo-activation-20261024/) | 激活实验的评估摘要与最终设备状态 |
| [evidence/sbs-switch-20261024](evidence/sbs-switch-20261024/) | SBS 试验：浅试、重载、失败路径、最终状态 |

证据规则：

- 只提交结构化、脱敏后的 JSON；真实 SSID/MAC/口令/完整 Parcel 不进仓库；
- `absent` 不等于"没发生"，可能是采集失败；
- 文件缺失不得用上一轮数据补齐；
- 外部完整证据在仓库外持久目录，由报告索引。

---

## 六、新增任务文档的流程

1. 先写 `briefs/` 或 `designs/` 文档，明确范围、权限、恢复方案、验收条件；
2. 执行后写 `reports/REPORT-<主题>-<YYYYMMDD>.md`；
3. 报告必须包含：日期/设备/版本/权限、已完成、实际证据级别、未实现、限制、下一轮；
4. 更新本索引和 [文档导航](../README.md)；
5. 跑一次链接校验（见 [维护约定](../README.md#维护约定)）；
6. 设备实验结束要写清清理/恢复结果，不能只写成功项。
