# 主机 NCM865 / ath12k 5 GHz 修复 · 2026-10-25

主机：Fedora 44，kernel `7.2.11-200.fc44.x86_64`，Qualcomm NCM865
（WCN7850 / ath12k_wifi7）。主机外网走 USB 共享，不依赖 Wi-Fi。

## 1. 现象

- `iw phy` 的 Band 2 频率已启用；
- 但 `nmcli` 只扫到 2.4 GHz，没有任何 5 GHz BSS；
- `iw reg get` 为 CN；
- `journalctl -u wpa_supplicant` 显示：
  `CTRL-EVENT-REGDOM-CHANGE init=DRIVER type=COUNTRY alpha2=CN`；
- 启动参数 `cfg80211.ieee80211_regdom=US` 已在 `/proc/cmdline`，但驱动加载后
  仍把监管域设回 CN；
- `board-2.bin` 已是修复版 md5
  `4b0cb2416db49e39c8c7e3302067d22e`。

## 2. 根因

WCN7850 的 ath12k 在 CN 监管域下会把 `ar->freq_range` 收窄到 2.4 GHz，随后
`ath12k_reg_update_chan_list()` 中两处 “Skip Channels that are not in current
radio's range” 把 5 GHz 全部过滤掉。启动参数/`iw reg set` 只能短暂生效，驱动
下一次 `COUNTRY` 更新又回到 CN。

## 3. 修复

- 下载 Fedora `kernel-7.2.11-200.fc44.src.rpm` 和
  `kernel-devel-7.2.11-200.fc44.x86_64.rpm`；
- 解出 `linux-7.2.11` 源码，删除
  `drivers/net/wireless/ath/ath12k/reg.c` 中两段 `freq_range` 过滤；
- 用当前内核的 kernel-devel 编译：
  `ath12k.ko`、`wifi7/ath12k_wifi7.ko`，vermagic 与运行内核一致；
- Secure Boot 已关闭，直接 `insmod` 补丁模块；
- 加载后 `nmcli` 可扫到 **36/52/149** 等 5 GHz 信道，校园 5 GHz 也出现。

模块路径（本机临时，不写入 /lib/modules）：

```text
/tmp/kernel-src/linux-7.2.11/drivers/net/wireless/ath/ath12k/ath12k.ko
/tmp/kernel-src/linux-7.2.11/drivers/net/wireless/ath/ath12k/wifi7/ath12k_wifi7.ko
```

## 4. 客户端验证结果

主机修好后能扫描并关联到 AP：

- B link1（149，BSSID `fa:c4:fa:bf:cf:5f`）：
  - auth/associate 成功；
  - EAPOL-1 TX、EAPOL-2 RX 后，AP 主动
    `Disassoc TX reason 2` / `Deauth reason 2`；
  - AP dmesg：`WLAN_CLIENT_CONNECT_EX event failed`、
    `ucfg_dp_update_dhcp_state_on_disassoc: Peer object not found`；
- A link0（36，BSSID 显示为 MLD 地址 `fa:c4:fa:be:cf:5f`）：
  - 扫描可见，但 NetworkManager 定向连接报 network not found；
  - 该 BSSID 是 MLD 地址，不是 link BSSID，客户端无法直接关联。

结论：**主机驱动修复完成；当前阻塞转移到 AP 的 B link1 MLO/DP 4-way
阶段，不是主机 5 GHz。**

## 4.1 进一步归因（B 独立 → 转 link1）

- B 独立 AP（149/80，`mld_ap=0`）：
  - 主机 `iw dev wlp4s0 link` 显示 **Connected 5745 / 80 MHz EHT**；
  - 4-way 成功，AP station `authorized: yes`；
  - 只是 AP 没有 DHCP，NM 停在 getting IP，不影响链路。
- 在主机已连上 B 后，对 B 发 `add-link` 转回 link1：
  - 主机 **没有掉线**，仍保持 5745/80；
  - B 内核出现 link1 5745/80；
  - A link0 5180/80 与 B link1 同时存在；
  - 但 A 的 station dump 为空，主机只使用 B 一条 link。

结论：

- 主机 NCM865 只有一个 5 GHz 射频，只能选 5.2 或 5.8 其中一条；
- **5.2+5.8 双 5 GHz 客户端 MLO 不能在这块网卡上验证**；
- AP 的结构性双 80 MLD 已成立，但端到端双 5 link 需要双 5 GHz 客户端；
- “先 B 独立连上，再 add-link 转 link1”可以避免初次 4-way 断开，但不是客户端 MLO。

## 4.2 预建 link1 路径（失败）

尝试把 B link1 在 enable 前建好：

- B disable 后 `add-link` → `ENETDOWN`；
- B netdev `ip link set up` 但 AP 未启动时 `add-link` → OK，link1 出现但无频率；
- 随后 hostapd `enable B` 返回 OK，但状态一直 `DISABLED`；
- `REMOVE`/`ADD` B 后 enable 仍是 `DISABLED`。

结论：QCA/hostapd 不允许“先建 link1 再 enable B”的顺序；这条路径不可用。
当前 30 分钟 AP 任务已结束，设备恢复 SCC=3、无 AP、无 bind、无 kprobe。

## 5. 遗留

- 补丁模块只在当前运行内核生效，重启后回原版；
- 若要持久化，需要把模块安装到 `/lib/modules` 或等内核修复；
- AP 侧 B link1 需要补真正的 MLD/DP peer 建立，或改走 A link0 的有效 link
  BSSID；
- 客户端 4-way 失败只发生在“B 先作为 link1 再关联”的顺序；先独立连上再转 link1
  可以保持连接，说明 B link1 的初始 DP peer 建立仍不完整；
- NCM865 单 5 GHz 射频无法做 5.2+5.8 双 5 客户端 MLO，端到端双 5 需要另找
  双 5 GHz 客户端或只做 AP 侧结构验证。

## 7. 持久化安装（2026-10-25）

- 将补丁模块安装到：
  - `/lib/modules/7.2.11-200.fc44.x86_64/updates/ath12k/ath12k.ko`
  - `/lib/modules/7.2.11-200.fc44.x86_64/updates/ath12k/wifi7/ath12k_wifi7.ko`
- `depmod -a 7.2.11-200.fc44.x86_64` 后：
  - `modinfo -n ath12k` → updates 路径
  - `modinfo -n ath12k_wifi7` → updates 路径
- 卸载/重载后 5 GHz 扫描正常：36/52/149 均出现；
- 重启后由 `updates` 优先加载补丁模块，不再回到 CN 过滤版本；
- 保留原厂 `kernel/drivers/.../ath12k.ko.xz`，可随时移除 `updates` 目录恢复。
