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

## 4. 下一步（按优先级）

1. 增强内核读取器，输出 link MAC/MLD 地址，比较 A link1 与 B link1 是否同一
   link；
2. 用 Wi-Fi 7 客户端连接该 SSID，查 `hostapd_cli all_sta`/`iw station dump`
   是否看到两个 link；
3. 若客户端只看到一个 link，说明 A/B 是两个 MLD 上下文，需要把 B 的
   `ADD_LINK` 改成“在 A 的 MLD 上 attach”，而不是在 B 上新建；
4. 最后才考虑 QCA `add_link` 内核补丁。

## 5. 清理

- AP 停止，stage 删除；
- SCC=3 / SBS=0（policy reader 复核）；
- 无 hostapd、无 AP、无 bind、无 kprobe；
- Wi-Fi enabled，SELinux Enforcing。
