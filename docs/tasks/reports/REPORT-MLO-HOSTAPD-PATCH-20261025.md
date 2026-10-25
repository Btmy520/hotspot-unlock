# vendor hostapd 最小补丁实验 · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`。
目标：NOP 掉 B 复用 A driver wrapper 的覆盖，让 B 的 scan/START_AP 走 B 自己。

## 1. 补丁

- 原文件：`/tmp/hu-hostapd`，SHA-256
  `0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`
- 补丁文件：`/tmp/hu-hostapd-mldfix`，SHA-256
  `8d03ea8020d53bd1b8bf49513b421485956c740f0c386c0ecf3111d6e623e059`
- 唯一变化：file offset `0x6676c` 的 4 字节
  - 原：`69 aa 04 f9` = `str x9, [x19, #0x950]`
  - 补：`1f 20 03 d5` = `nop`
- 反汇编确认其余字节不变；`x19` = B iface，`x9` = A 的 `drv_priv`。
- 设备执行需要标签：
  `u:object_r:hal_wifi_hostapd_default_exec:s0`
  （`/data/local/tmp/hostapd`，root:shell 0755）。

## 2. 结果

- A 36/80：native `ENABLED`，内核 link0 **5180/80/center 5210**。
- B 149/80：
  - `ADD` 返回 **OK**（补丁后不再在 ADD 阶段失败）；
  - `enable` 命令 **30 秒超时**；
  - B kernel `mlo_links_attribute_present=false`，无 link1；
  - `b_enabled=0`。
- `trial_exit=1`，`cleanup_state=restored`（runner 视角），但:
  - `stage_removed=false`；
  - `restored.json` 初读仍为 SCC=0；
  - 原因：实验里的 kprobe 未清理，SCC 清理提前中止。

## 3. kprobe 诊断

- 已成功注册：
  - `wlan_hdd_cfg80211_start_ap`（含 `start_ret`）
  - `wlan_hdd_mlo_update`
  - `wlan_hdd_get_mlo_link_id`
  - `mlo_ap_vdev_attach`（含 `attach_ret`）
- 但 trace 中 **没有这些 event**；A 的 START_AP 也没有被记录。
- 已发现并修正一个脚本问题：kprobe group 不能用带连字符的
  `hu_patch_hu-scc-...`，改成 `hu_patch_<hex-token>`。
- 仍缺：kprobe 的 event group enable/private instance 控制；当前使用全局
  trace，且清理时未先 disable group，导致 `-:group/event` 删除失败。

## 4. 恢复过程（重要）

1. 停 hostapd、确认无 AP、无 bind；
2. 关闭 Wi-Fi，`rmmod qca_cld3_kiwi_v2` 成功；
3. 用 SCC 脚本的 `PARAMS` 重新 `insmod` 失败：
   - dmesg：`con_mode_epping`、`con_mode_ftm`、`pcie_gen_speed` 为 invalid；
   - 模块一度未加载，Wi-Fi 关闭。
4. 改用 **无参数 insmod**：
   - `insmod /vendor/lib/modules/qca_cld3_kiwi_v2.ko` → `rc=0`，`initstate=live`；
   - 启用 Wi-Fi → `Wifi is enabled`；
   - reader 读回 **SCC=3、SBS=0**。
5. 删除残留 stage/kprobe；用独立 policy reader 复核 **SCC=3 / SBS=0**；
6. 最终无 AP、无 bind、无 kprobe、无 stage，Wi-Fi enabled，Enforcing。

## 4.1 私有 trace 的决定性结果

修正为私有 trace instance 后，A 单链路先验证了通道：
`start: ... requested_link=0` 正常抓到。

补丁版 A+B 的 trace 只有 **A 的一次 start**：

```text
start: (wlan_hdd_cfg80211_start_ap+0x0/0x102c) requested_link=0
update: (wlan_hdd_mlo_update+0x0/0x180)
getlink: (wlan_hdd_get_mlo_link_id+0x0/0xe8)
attach: (mlo_ap_vdev_attach+0x0/0x90)
attach_ret: ... result=1
start_ret: ... result=0
```

- 这条链是 **A 的 link0**：requested_link=0，attach 返回 1，START_AP 返回 0；
- **没有第二条 `start`（requested_link=1）**；
- 所以 B 的 `enable` 超时发生在 **B 进入 `wlan_hdd_cfg80211_start_ap` 之前**；
- 补丁虽然让 B 的 ADD 成功，但没有让 B 进入 START_AP；
- QCA `mlo_ap_vdev_attach` 不是当前阻塞点。

## 4.2 scan 探针结果：B 没有发起 scan

在私有 trace 里再加入 `wlan_hdd_cfg80211_scan` 探针后，补丁版 A+B 的 trace
仍然只有：

```text
A: start requested_link=0
A: update / getlink / attach result=1 / start_ret=0
```

**没有任何 `scan` event**。因此：

- B 的 `enable` 超时发生在 hostapd 的 B 控制路径，早于 scan 和 START_AP；
- 备选里的“配置禁用 scan”/“NOP 掉 B scan”预计无效；
- 不能再用 scan-skip 作为下一步。

## 5. 结论

- 补丁确实改变了 B 的路径：B 的 `ADD` 已成功，不再在 ADD 阶段被 MAC/配置拒绝；
- 但 B 的 `enable` 仍超时，未产生 link1；
- 当前不能判断是 B scan、START_AP、QCA attach 还是 ctrl 命令阻塞；
- 需要一个**可用的 trace/log 通道**才能继续，而不是继续盲试补丁。

## 6. 下一步

scan-skip 已排除。按用户确认的备选顺序，下一轮优先：

1. **独立 B 先起**：B 以 `mld_ap=0` 启动 149/80（已证明可 ENABLED）；
2. 再对 B 补 `MLO_LINK_ID=1`、`MLD_ADDR` 的 `START_AP`，或走厂商 attach；
   这是绕开 hostapd B enable 阻塞的最直接路径；
3. 若必须留在同一 hostapd，则抓 hostapd B `enable` 的 `/proc/PID/syscall`
   /wchan，定位它等待的 ACK/事件；
4. QCA `add_link` 补丁只作最后手段；
5. 修 SCC 脚本的 insmod 参数：失败时回退到无参数 insmod。

## 7. 代码

- `tools/research/phy120-mlo/scc-switch/mld_patch_5g.sh`
- `tools/research/phy120-mlo/scc-switch/reload.sh`
- `tools/research/phy120-mlo/scc-switch/run_trial.py`

## 8. B enable 崩溃（2026-10-25 14:55）

A 5 GHz link0 起来后，对 B 2.4 执行 `enable`，hostapd 直接退出。tombstone：

```text
signal 11 SIGSEGV, fault addr 0x0
#00 wpa_driver_nl80211_get_capa.cfi+4
#01 hostapd_driver_init.cfi+1116
#02 hostapd_enable_iface+276
#03 hostapd_ctrl_iface_receive_process
#04 hostapd_ctrl_iface_receive
#05 main
```

根因是之前的二进制补丁：

- offset `0x6676c` 原指令 `str x9,[x19,#0x950]`，把 fallback driver
  写入 B iface；
- 补丁 NOP 后，B 的 `iface->drv_priv` 为 null；
- `hostapd_driver_init` 随后调用 `get_capa`，`x0=0`，崩溃。

结论：

1. 这个 **NOP 补丁不安全，不能继续用于 B enable**；
2. 原厂指令虽然不崩，但会把 A 的 driver wrapper 复用到 B，导致 B ADD
   失败/行为不对；
3. 共同 hostapd 的 B 启动问题在 **hostapd driver wrapper 初始化**，不是
   QCA 的 START_AP；需要源码级修改/替换 hostapd，而不是 NOP 单条指令。

当前设备已恢复：无 hostapd、无 AP、SCC=3、无 stage。
