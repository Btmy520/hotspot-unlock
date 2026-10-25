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
5. 删除残留 stage/kprobe；最终无 AP、无 bind、SCC=3、SBS=0、Enforcing。

## 5. 结论

- 补丁确实改变了 B 的路径：B 的 `ADD` 已成功，不再在 ADD 阶段被 MAC/配置拒绝；
- 但 B 的 `enable` 仍超时，未产生 link1；
- 当前不能判断是 B scan、START_AP、QCA attach 还是 ctrl 命令阻塞；
- 需要一个**可用的 trace/log 通道**才能继续，而不是继续盲试补丁。

## 6. 下一步

1. 修 kprobe：使用私有 trace instance（参照 `kernel_trace.py`），
   `events/$group/enable=1`、`tracing_on=1`，捕获后先 disable 再删除；
2. 同时用 `-dd` 前台运行 hostapd，把 stdout/stderr 重定向到可写文件
   （vendor hostapd 不支持 `-f`，不要再用 `-f`）；
3. 重新跑补丁版；若 `start_ap` 进入但 `mlo_update`/`attach` 未进入，
   说明 B 的 beacon 没带 0x6b ML IE；若 `attach` 进入但 link1 失败，转
   QCA `wlan_mlo_mgr_mld_vdev_attach`/DP 路径；
4. 修 SCC 脚本的 `insmod` 参数：当前 `PARAMS` 含未定义参数，重载失败时
   应回退到无参数 insmod，或直接用无参数加载。

## 7. 代码

- `tools/research/phy120-mlo/scc-switch/mld_patch_5g.sh`
- `tools/research/phy120-mlo/scc-switch/reload.sh`
- `tools/research/phy120-mlo/scc-switch/run_trial.py`
