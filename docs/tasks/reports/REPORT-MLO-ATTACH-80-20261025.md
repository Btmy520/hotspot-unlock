# 独立 B + add-link 双 80 实验 · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`。
目标：绕开 hostapd B 的 enable 阻塞，先让 B 作为独立 AP 起来，再用
`hu-mlo-nl add-link` 把 A/B 挂到同一个 MLD。

## 1. 方法

- SCC=0 保持会话；
- A：共同 MLD link0，36/80，`mld_ap=1`、`mld_id=17`；
- B：独立 AP，149/80，`mld_ap=0`；
- 两边 native ENABLED 后：
  - 对 A `add-link`：`ifindex=A`、`link_id=1`、`mld_addr=A`、`mac=B`、
    5745/80/center 5775；
  - 对 B 也 `add-link`：`ifindex=B`、`link_id=1`、`mld_addr=A`、`mac=B`、
    5745/80/center 5775。

## 2. 结果

| 对象 | native | 内核 |
|---|---|---|
| A | `ENABLED`，`mld_addr=fa:c4:fa:be:cf:5f`，link0 | link0 **5180/80/center 5210**；link1 **无频率** |
| B | `ENABLED`，独立 AP | link1 **5745/80/center 5775**，`mlo_links` 存在 |

- A/B 两次 `add-link` 均 `status=ok`；
- B 的 link1 频率是第一次在 B 侧内核出现；
- `trial_exit=0`，`cleanup_state=restored`，SCC 恢复 3；
- `stage_removed=false`，仅 stage 清理失败，不影响设备状态。

## 3. 解释

- A 侧 `ADD_LINK` 创建了 link1 槽位，但没有频率；
- B 侧 `ADD_LINK` 让 B 的 vdev 以 link1 **5745/80** 出现；
- A 的 link0 + B 的 link1 已经是“两条 80 MHz link”，但：
  - A 的 link1 是空槽；
  - B 的 hostapd 仍没有 `mld_addr`/`mld_link_id`；
  - 内核 dump 的 `mld_addr_present=false`；
- 因此还不能证明 A/B 属于**同一个 MLD**，也还没有客户端 MLO 证据。

## 3.1 link MAC 验证（结构性突破）

保持 AP 时用本地只读 reader 读取 link MAC：

| link | MAC | 频率/带宽 |
|---|---|---|
| A link0 | `fa:c4:fa:1f:bd:67` | 5180 / 80 |
| A link1 | `fa:c4:fa:bf:cf:5f` | null |
| B link1 | **`fa:c4:fa:bf:cf:5f`** | **5745 / 80** |

- A 的 link1 与 B 的 link1 **link MAC 完全相同**；
- B 的接口 MAC 也是 `fa:c4:fa:bf:cf:5f`；
- 因此 B 的 vdev 已经作为 A 的 MLD **link1** 挂上，A 的 link1 空频率是
  重复/占位项；
- 双 80 AP MLD 的 **内核拓扑**已经成立：link0 5180/80 + link1 5745/80。

仍未完成：客户端端到端 MLO。主机 WCN785x（`wlp4s0`，EHT）的验证尝试：

- `nmcli` 扫描只返回 2.4 GHz，5 GHz 目标 SSID 不出现；
- 非 root `iw dev wlp4s0 scan` 返回 `Operation not permitted`；
- 用 `band a` + 定向 BSSID 的 NM profile 仍然报
  `The Wi-Fi network could not be found`。

因此没有客户端协商两条 link 的证据。这是主机 Wi-Fi 扫描/权限限制，不是
AP 侧失败；结构性 link MAC 验证不受影响。

## 4. 下一步（按优先级）

1. 用可用的 Wi-Fi 7 客户端连接该 SSID，查客户端是否协商两条 link / 一个
   MLD；主机 WCN785x 当前扫描不到 5 GHz，需要先修主机扫描或换客户端；
2. 客户端通过后，清理 A 的空 link1 占位项，做逐 link 流量/吞吐验证；
3. QCA `add_link` 内核补丁不再需要，除非客户端只看到一条 link。

## 5. 清理

- AP 停止，stage 删除；
- SCC=3 / SBS=0（policy reader 复核）；
- 无 hostapd、无 AP、无 bind、无 kprobe；
- Wi-Fi enabled，SELinux Enforcing。
