# SCC=0 下双 80 MHz AP 并发 · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮在 SCC=0 保持会话中启动两个**独立** AP：A 36/80，B 149/80。
只验证双 5 GHz 并发，不声称共同 MLD。

## 1. 方法

- 复用 `scc-switch` 的三阶段重载：baseline SCC=3 → 候选 SCC=0；
- 候选阶段保持 bind + SCC=0，执行 `dual_ap_5g.sh`：
  - 一个 vendor hostapd；
  - 两个专属 netdev；
  - A `channel=36`、center 42；B `channel=149`、center 155；
  - 两边 `mld_ap=0`，即两个独立 AP，不是 MLO；
  - 读取 native `state` 与内核顶层信道；
- 结束停 AP、解除 bind、恢复重载 → SCC=3。

## 2. 结果

| 对象 | native | 内核顶层信道 |
|---|---|---|
| A 36/80 | `state=ENABLED` | 5180 MHz / width 3（80）/ center 5210 |
| B 149/80 | `state=ENABLED` | 5745 MHz / width 3（80）/ center 5775 |

- 两个 netdev 同 wiphy（本轮 wiphy 28）；
- `mlo_links_attribute_present=false`、`links=[]`：符合 `mld_ap=0` 的独立 AP；
- `trial_exit=0`、`cleanup_state=restored`、`stage_removed=true`、
  `trial_succeeded=true`；
- 恢复后 SCC=3、SBS=0、无 AP、无 bind、模块 live。

## 3. 证明了什么

- **SCC=0 时，5.2 36/80 与 5.8 149/80 可以同时保持 ENABLED**；
- 内核独立确认两个频率/频宽，不是只看 hostapd native；
- 双 5 GHz 并发的前置条件成立，后续可以尝试把两个 vdev 放进同一个 MLD。

## 4. 没有证明

- 两个 AP 仍各自独立，**不是共同 MLD**，没有 link0/link1 归属；
- 没有客户端 MLO、没有逐 link 流量；
- 没有 160+80；5.2 160 仍需 DFS 52–64 与第二套射频/等效并发验证；
- SCC 有效策略字节仍未直接读回。

## 5. 下一轮

1. 保持 SCC=0，把 A/B 改成同一 hostapd、同一 `mld_id=17`、
   `mld_ap=1`，A 36/80 + B 149/80；
2. 目标是 B 不再是独立 AP，而是同一 MLD 的 link1，内核出现 5745/80；
3. 若仍 HT_SCAN/-114，走 `hu-mlo-nl` 的 add-link/start-ap 或厂商入口；
4. 通过后再做客户端 L4。

## 6. 代码

- `tools/research/phy120-mlo/scc-switch/dual_ap_5g.sh`
- `tools/research/phy120-mlo/scc-switch/reload.sh`（候选阶段调用双 AP）
- `tools/research/phy120-mlo/scc-switch/run_trial.py`（部署/收集双 AP 证据）
