# SCC=0 下共同 MLD 36/80 + 149/80 · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮在 SCC=0 保持会话中，用一个 hostapd、同一 `mld_id=17`、两边
`mld_ap=1`，尝试让 A 36/80 为 link0、B 149/80 为 link1。

## 1. 结果

| 对象 | native | 内核 |
|---|---|---|
| A（36/80） | `state=ENABLED`，`mld_id=17`，`mld_link_id=0` | link0：5180/80，center 5210 |
| B（149/80） | `state=HT_SCAN`，`mld_id=17`，`mld_link_id=1` | `mlo_links_attribute_present=false`，无 link1 |

A/B 的 `mld_addr[0]` 相同（`fa:c4:fa:be:cf:5f`），说明 hostapd 已把 B 归入同一
MLD；但 B 没有进入 ENABLED，内核也没有 link1 频率/频宽。

- `trial_exit=1`、`cleanup_state=restored`、`stage_removed=true`；
- 恢复后 SCC=3、SBS=0、无 AP、无 bind、模块 live；
- 失败保留为负结果，不重试。

## 2. 解释

- **SCC=0 不解决** hostapd 第二 link 的 `HT_SCAN`/vdev 问题；此前 SCC=3 的
  V1 失败不是 SCC 单独造成的。
- 双独立 AP 36/80 + 149/80 已能同时 ENABLED，说明 5 GHz 并发不是本轮阻塞点。
- 阻塞点仍是：B 的 START_AP 没有真正落到独立 vdev/link1；内核只有 A 的 link0。
- `hu-mlo-nl` 的 `add-link` 之前能留下 link1 记录但没有频率；需要真正的
  link1 `START_AP`/beacon，或厂商 MLD attach 入口。

## 3. 下一轮

1. 在 SCC=0 保持会话中，先启动 A 36/80 + B 149/80 两个独立 AP；
2. 用 `hu-mlo-nl` 在 B 上补 `add-link` link1，再对 B 发送 `START_AP`
   （带 link_id=1、MLD 地址、5745/80 beacon）或等价厂商命令；
3. 成功判据：B native ENABLED、内核 B 有 link1 5745/80、A link0 不受影响；
4. 失败则记录驱动阻断，不再重复同 hostapd 配置。

## 4. 代码

- `tools/research/phy120-mlo/scc-switch/mld_dual_5g.sh`
- `tools/research/phy120-mlo/scc-switch/reload.sh`
- `tools/research/phy120-mlo/scc-switch/run_trial.py`
