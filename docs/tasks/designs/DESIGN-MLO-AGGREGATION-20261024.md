# MLO 聚合规格与强制调用设计 · 2026-10-24

状态：**下一轮设计，未实现**。当前产品只有直接 Root 的单链路 MLO AP 控制；
双链路在 QCA 驱动层被阻断，见 [控制报告](../reports/REPORT-MLO-APP-CONTROL-20261024.md)。

## 1. 需求

用户明确要求 MLO 至少覆盖两类聚合：

1. **2.4 GHz + 5 GHz**（当前主目标）；
2. **5.2 GHz + 5.8 GHz**（无独立 5 GHz 客户端，已放弃）；
3. **5 GHz + 6 GHz**（预留，6 GHz 暂不启用）。

同时要留出其他规格的扩展位置，例如 5.2 + 6 GHz、5.8 + 6 GHz、三链路等。
当前阶段**主推 2.4 + 5**；5.2 + 5.8 只保留历史实验，5 + 6 预留但 6 GHz
暂不实现，不把信道/频段写死在 UI 或控制脚本的单一路径里。

## 1.1 固定信道约束（2026-10-25 用户指定）

本轮只在固定信道上测试，不做动态/双信道选择：

| 链路 | 频段 | 主信道 | 频宽 | 中心 | 说明 |
|---|---|---:|---:|---:|---|
| 2.4 | 2437 | 6 | 20 | 2437 | 当前主目标；固定 20 MHz |
| 5.2 | 5180 | 36 | 80 | 42（5210） | 当前主目标 |
| 5.8 | 5745 | 149 | 80 | 155（5775） | 5+6 预留，暂不测试 |

- 5.8 可用主信道：149/153/157/161/165；80 MHz 块为 149–161（中心 155），
  165 仅 20 MHz。
- 149 非 DFS、CN 可用，且已在 PHY120 实测 native ENABLED + 内核 5745/80。
- 本轮禁止 153/157/161/165、160 MHz 和动态信道选择；5+6 的 6 GHz 暂不实现。
- 之前的 5.2+5.8 方案已放弃，不再作为验收条件。

## 1.2 5.2 160 + 5.8 80 可行性评估（2026-10-25）

**当前不作为硬条件。** 只读 `mlo-experiment preflight` 结果：

- wiphy 23：`mlo_support=true`，但 `add_link_command=false`、
  `remove_link_command=false`；
- SAP 列表：`[36,40,44,48,149,153,157,161,165]`；
- 36/160 的子信道是 `36..64`，SAP 只列出 `36..48`，`52/56/60/64` 未列出，
  预检为 `partly_listed`；
- 149/80 的 `149/153/157/161` 全部列出。

因此有两层未决：

1. **5.2 160 本身**：需要 36–64 整块，含 DFS 52–64；当前 framework SAP
   不列出 DFS 子信道。Root hostapd 可能通过 DFS/CAC 启动，必须单独实测，
   不能从“160 MHz 请求被接受”推断已发射。
2. **160 + 80 同时工作**：5.2 160 与 5.8 80 是两个不连续 5 GHz 块，需要
   **两套 5 GHz 射频**或等效 HBS/SBS；当前 `enable_sbs=0`，有效 bit26 未读回，
   双高频并发未验证，且共同 MLD link1 尚未打通。单个 5 GHz 射频无法同时
   覆盖 36–64 与 149–161。

**建议**：保留 `dual_5g_low_high` = 36/80 + 149/80 为硬目标；
`dual_5g_low_high_160` = 36/160 + 149/80 仅作为实验 profile，不阻塞 80+80。
验证顺序：

1. 5.2 36/160 单 AP：native ENABLED + 内核 160 MHz；
2. 5.2 36/160 + 5.8 149/80 两个独立 AP：是否同时 ENABLED；
3. 两者都通过后，再做 160+80 共同 MLD；
4. 任一步失败，保留 80+80 结论，不写“硬件不支持”。

## 1.3 回退策略（2026-10-25 用户确认）

- **非 MLO AP 保留为默认能力**：普通 2.4/5 GHz 热点、单链路 AP、系统热点
  配置不受 MLO 实验影响；
- MLO 仅作为实验/可选路径，不自动替换普通 AP；
- MLO 实验失败、客户端不支持或 AP B link1 初始 4-way 不通过时，回落非 MLO
  AP，不阻塞正常使用；
- 当前 2.4+5 的结构验证保留在报告中，客户端 MLO 仍受 AP B link1 DP 限制。

## 2. 规格模型

新增 `MloAggregationProfile`（App 与脚本共用固定键）：

| 键 | 链路 | 频段/主信道/频宽 | 中心 | 说明 |
|---|---|---|---|---|
| `single_5g_low` | 1 | 5.2 GHz / 36 / 80 | 42 | 当前已实现的单链路基线 |
| `dual_5g_low_high` | 2 | 5.2 GHz / 36 / 80 + 5.8 GHz / 149 / 80 | 42 / 155 | **当前主攻**；文档中的 V1/V3 |
| `dual_2g4_5g` | 2 | 2.4 GHz / 6 / 20 + 5.2 GHz / 36 / 80 | 6 / 42 | 第二条规格；2.4 侧 20 MHz |
| `dual_5g_low_high_160` | 2 | 5.2 / 36 / 160 + 5.8 / 149 / 80 | 50 / 155 | 预留，需验证 160 与 SCC |
| `triple_5g` | 3 | 36/80 + 149/80 + 165/20 | 42/155/165 | 预留，不与当前双链路混做 |

约束：

- 每个 profile 只允许固定表内的信道/频宽；UI 不能提交任意整数。
- 两个 link 必须共用同一个 `mld_id` 和 `mld_addr`，link 地址不同。
- 同一 profile 内不允许频谱重叠（5.2/5.8 天然分离；2.4 只做 20 MHz）。
- 2.4 + 5 的 2.4 侧是否支持 EHT/MLD 需要实测；未通过前只作为实验 profile。
- profile 表是唯一事实来源，App、脚本、报告引用同一个键，避免三处漂移。

## 3. 控制接口

`mlo-control.sh` 从当前无参 `start|stop|status` 扩展为：

```text
mlo-control.sh status
mlo-control.sh start <profile>
mlo-control.sh stop
mlo-control.sh attempt <profile>
```

- `start single_5g_low`：保持当前持久单链路 AP。
- `start dual_*`：**默认拒绝**，返回 `profile_requires_forced_link`，不启动半成品。
- `attempt dual_*`：有界实验；按 profile 生成两个 netdev + 一份 hostapd；
  尝试强制 link 调用；成功则保留，失败则精确清理并返回证据。
- `status` 返回 profile、native、内核每条 link、MLD 身份。
- 所有 profile 解析在脚本内用 `case` 固定表；未知键返回 `invalid_profile`。

App 侧：

- `MloAggregationProfile` 枚举/常量与脚本键一一对应；
- 面板增加 profile 选择（默认 `dual_5g_low_high`，当前主攻；可选 `single_5g_low`、
  `dual_2g4_5g`）；
- 双链路按钮只调用 `attempt`，结果明确显示“实验/失败/未实现”，不显示“已开启”；
- 单链路按钮仍只对直接 Root 开放，保持现有持久 start/stop。

## 4. 强制调用（forced call）方案

目标：绕开 `wlan_hdd_cfg80211_add_intf_link` 空实现，让第二个 vdev 真正成为
第一个 netdev 的 link。按风险从低到高依次试：

### 4.1 独立 native helper

新增研究二进制 `tools/research/phy120-mlo/nl-forced/`（Rust，aarch64-musl，
不进入产品 core）：

```text
hu-mlo-nl get <ifindex> <wiphy>
hu-mlo-nl new-ap --ifname <name> --mld-addr <mac> --link-id <n>
hu-mlo-nl add-link --ifindex <n> --link-id <n> --mld-addr <mac> --mac <mac> \
                   --freq <mhz> --width <n> --center <mhz>
hu-mlo-nl del-link --ifindex <n> --link-id <n>
hu-mlo-nl del-iface --ifname <name>
```

只接受固定命令和严格参数；所有写命令先校验 ifindex/phy/接口类型，失败不重试。
先只读，再在专属 netdev 上写；hostapd 只作为第一个 link 的 owner。

### 4.2 尝试顺序

| 顺序 | 调用 | 目的 | 失败含义 |
|---|---|---|---|
| A | `new-ap` 带 `NL80211_ATTR_MLD_ADDR` + `MLO_LINK_ID` | 看驱动是否在创建时接受 MLD 归属 | 标准 nl80211 不支持该组合 |
| B | 在第二个 netdev 上 `add-link`（link1、共同 MLD 地址、5745/80） | 让第二个 vdev 自己 attach | 驱动 add_link 仍是空实现 |
| C | 在第一个 netdev 上 `add-link`，但带完整信道/中心频率 | 看 QCA 是否只在缺信道时拒绝 | 仍复用 vdev2 |
| D | QCA vendor subcmd / debugfs（若 REA/静态分析找到） | 走厂商 MLD attach | 无可用 Root 入口 |

A/B/C 都必须在**两个 vdev 已存在**的前提下做；不能回到“同 netdev 双 link”的
`-114` 路径。成功判据：

- 两个 netdev 都 native `ENABLED`；
- 内核 `MLO_LINKS` 分别有 link0/link1，频率/频宽符合 profile；
- `mld_addr` 相同、link ID 不同；
- 停止后无 hostapd、无 netdev、无 link 残留。

### 4.3 失败处理

- 不删除已有 beacon 检查，不伪造返回码；
- 任一步失败：保留 `dmesg`/hostapd 分类日志，按 PID/starttime/socket/ifindex 清理；
- 不自动重试；不把 `ADD_LINK` 返回 0 当成功；
- 失败报告写 `forced_link_unavailable`，并记录尝试到哪一步。

## 5. 2.4 + 5 的额外风险

- 2.4 GHz 侧 `hw_mode=g`、20 MHz、EHT 能力/MLD 支持未知；
- 2.4 与 5 的共同 MLD 需要同一 `mld_id`，但 hostapd 的 `mld_id` 是按接口分组，
  跨频段是否允许需实测；
- 2.4 侧的 SCC/共存策略与 5.8 不同，不能复用 5.2/5.8 的结论；
- 未通过前 profile 标记为 `experimental`，App 不显示可用。

## 6. 验收顺序

1. `dual_5g_low_high` 的 forced-call A/B/C 矩阵，先只读后写，单变量。
2. 若 A/B/C 均失败，转 D（vendor/驱动入口），并把结论写成“驱动阻断”。
3. `dual_5g_low_high` L3 通过后，再做客户端 L4（关联、MLD、逐 link 吞吐）。
4. 然后才做 `dual_2g4_5g`，复用同一 profile/接口，不复制一套脚本。
5. 最后考虑 160 MHz/三链路预留；不与当前双链路同轮验证。

## 7. 本轮已落地的代码（主机侧）

- `tools/research/phy120-mlo/nl-forced/`：`hu-mlo-nl` 原型，固定
  `get/new-ap/add-link/del-link/del-iface` 命令、严格 MAC/接口名/数值校验、
  `--dry-run` 属性检查、Root 门禁；9 项 Rust 测试、fmt/Clippy 和 aarch64-musl
  构建通过。**尚未在真机执行写命令。**
- `app/src/main/java/com/btmy/wifi7hotspot/MloAggregationProfile.java`：固定
  profile 表（`single_5g_low`、`dual_5g_low_high`、`dual_2g4_5g`、
  `dual_5g_low_high_160`、`triple_5g`），含 2.4/5.2/5.8/160 的链路参数与
  `primary()`；当前未接入 UI。
- 真机 A/B/C 矩阵已执行（见
  [强制 link 报告](../reports/REPORT-MLO-FORCED-LINK-20261024.md)）：
  A `EINVAL`；B（第二 netdev 先 up）与 C 的 `ADD_LINK` 均 ACK `OK`，内核出现
  link1 记录，但 link1 没有频率/频宽，没有 link1 的 `START_AP`。
- 第二 hostapd 进程对照已执行（见
  [报告](../reports/REPORT-MLO-SECOND-HOSTAPD-20261024.md)）：显式共同
  `mld_addr` 在 init 阶段被 QCA 拒绝设置 MAC；去掉后 B 成为另一个 MLD link0，
  且 149/80 beacon 失败。该路径不能产生共同 link1。
- SCC `3→0→3` 已执行（见
  [SCC 报告](../reports/REPORT-MLO-SCC-20261025.md)）：cfg store 三阶段
  3→0→3 成功，SBS 全程 0；恢复阶段一次 enable retry。**有效策略字节尚未观测**。
- SCC=0 保持会话下的 5.8 AP 已通过（见
  [5.8 报告](../reports/REPORT-MLO-SCC-5G8-20261025.md)）：native ENABLED，
  内核 link0 5745/80/center 5775，trial exit 0、cleanup restored。
- SCC=0 下双 80 独立 AP 已通过（见
  [双 80 报告](../reports/REPORT-MLO-DUAL-80-20261025.md)）：A 5180/80、
  B 5745/80 同时 native ENABLED，内核分别确认。
- 同一 hostapd、同一 `mld_id=17`、`mld_ap=1` 的共同 MLD 已试（见
  [共同 MLD 报告](../reports/REPORT-MLO-MLD-DUAL-80-20261025.md)）：A link0
  5180/80 正常，B 仍 HT_SCAN，内核无 link1。SCC=0 不解决该缺口。
- 下一步：先双独立 AP，再用 `hu-mlo-nl` 补 link1 并对 B 发 `START_AP`
  （link_id=1、MLD 地址、5745/80 beacon）或厂商入口；失败则记录驱动阻断。

## 8. 安全与非目标

- 不修改国家码、SELinux、驱动文件、固件、保存热点配置/checkpoint；
- 不把研究 helper 放进产品 core 或 `/data/local/tmp` 的可替换路径；
- 不把单链路/`ADD_LINK` 返回 0 写成双链路成功；
- 不为了“跑通”跳过 beacon 检查或写死返回码；
- 所有真机写入仍需用户当次审核。
