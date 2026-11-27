# 多射频（双频并发热点）暂缓与代码禁用说明 · 2026-11-28

设备：`PHY120`（OPPO Find X7 Ultra · Snapdragon 8 Gen 3 · FastConnect 7800 `qca_cld3_kiwi_v2` · Android 16 ColorOS）
分支：`dev`（同步 `feature/6ghz-standalone-hotspot`）

---

## 1. 当前状态概览

多射频并发热点功能（`2.4G + 5G` / `2.4G + 6G` / `5G + 6G`）已**全局关闭并禁用运行时调用路径**，所有单射频功能与界面动态权限隐藏保持完整生效：

- **保留生效的功能**：
  - 单射频热点：`2.4 GHz`、`5 GHz`（最高 `160 MHz`）、独立 `6 GHz`（Root 下最高 `320 MHz`）。
  - 无 Root 权限动态隐藏：未验证 Root（如 Shizuku `UID 2000`）时，配置页频段自动收缩为 **`2.4 GHz / 5 GHz` 两段胶囊**，设置页自动隐藏「6 GHz 监管区解锁」「STA+AP 并发限制绕过」以及代际选择器中的 `Wi-Fi 6E`。
  - 实验性 `STA+AP 并发限制绕过` 开关及开启射频后自动恢复手机 Wi-Fi（`ensure_wifi_on`）。
- **已关闭/禁用的功能**：
  - 配置页「频段并发方案（`单频 / 2.4+5G / 2.4+6G / 5+6G`）」胶囊选择器完全隐藏。
  - 本地 `SharedPreferences` 或 `Saver` 中若残留旧版双频草稿（`2.4g+5g` / `2.4g+6g` / `5g+6g`），加载与启动时自动归一化为 `MultiBandMode.SINGLE`。
  - 启动、停止、重启与状态轮询全部直通原有 `wifi7core` 单射频链路，零额外 Shell 包装开销；直接调用双频启动入口会触发 `IllegalStateException` fail-closed 拦截。

---

## 2. 禁用开关与相关代码位置

| 模块 / 文件 | 关键符号 | 当前禁用方式 |
| --- | --- | --- |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/screens/profiles/RadioDraftPolicy.kt` | `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED = false` | **主控开关**。为 `false` 时 `allowedMultiBandModes()` 恒返回 `[MultiBandMode.SINGLE]`；`fallbackFromSixGhzIfNeeded()` 强制回落到 `SINGLE`；`buildApplyCommand()` 拦截所有双频执行请求 |
| `app/src/main/java/com/btmy/wifi7hotspot/MultiBandHotspotHelper.kt` | `MultiBandHotspotHelper.ENABLED = false` | **执行器门禁**。`buildStartCommand()` 默认拒绝生成脚本；`wrapStopCommand()` 与 `buildStatusCommand()` 直接透传原命令 |
| `app/src/main/java/com/btmy/wifi7hotspot/HotspotBackendController.kt` | `MultiBandHotspotHelper.ENABLED` 守卫 | 仅在 `ENABLED == true` 时挂载双频停止与双频 JSON 状态回读，当前完全走原有 `wifi7core` 单射频控制流 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/screens/profiles/RadioDraftStore.kt` | `KEY_MULTI_BAND_MODE` | 读取持久化配置时经 `allowedMultiBandModes()` 过滤，自动将历史双频键值回退为 `SINGLE` |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/screens/home/HomeScreen.kt` | `ProfilesScreen` 并发方案 `AnimatedVisibility` | 条件为 `canUse6Ghz && multiBandModes.size > 1`，因 `multiBandModes` 仅含 `SINGLE`，UI 节点不渲染 |
| `app/src/main/java/com/btmy/wifi7hotspot/HotspotRuntimeModels.kt` / `SignalHero.kt` | `multiBandMode` / `secondaryBand` / `companionSummary` | 保持默认 `SINGLE` / `null`，不影响单频状态解析与频谱图展示 |
| `rust/wifi7core/src/orchestrator/standalone_6g.rs` | `dhcp_subnet_octet(iface)` | `swlan0` 仍保持 `192.168.60.1/24` 完全不变；仅预留 `*1` 接口（如 `swlan1`）自动映射 `192.168.61.1/24` 的能力 |

---

## 3. 设计目标与两轮实现记录

### 3.1 规划的三套双射频方案
在 ColorOS 框架层 `SupportedFeatures=3327`（未暴露 AOSP `SOFTAP_FEATURE_BRIDGED_AP`）的前提下，通过 Root 直接驱动双 AP 虚拟接口（`swlan0` + `swlan1`）：

1. **`2.4G + 5G`**：主链 `5 GHz`（最高 `160 MHz`，`2882 Mbps`）+ 副链 `2.4 GHz`（`40 MHz`，`688 Mbps`），合计理论速率 `3570 Mbps`。
2. **`2.4G + 6G`**：主链 `6 GHz`（最高 `320 MHz` · WPA3-SAE，`5764 Mbps`）+ 副链 `2.4 GHz`（`40 MHz` · WPA2/WPA3 兼容），合计理论速率 `6452 Mbps`。
3. **`5G + 6G`（HBS 高频双发）**：主链 `6 GHz`（受 320 MHz 高频总基带池限制，最高 `160 MHz`，`2882 Mbps`）+ 副链 `5 GHz`（信道 `149` · `80 MHz` 非 DFS，`1441 Mbps`），合计理论速率 `4323 Mbps`。

### 3.2 已排查并修正的问题
1. **第一轮（L2 网桥 `hu_br0` 路径）**：
   - 在 `hostapd` `ADD/enable` 前或配置内使用 `bridge=hu_br0`，会导致原厂 `/vendor/bin/hw/hostapd` 初始化中途将 `swlan0` 加入网桥并置 `UP` 后失败退出；后续重试因内核 `cfg80211_change_iface` 检查 `netdev_is_rx_handler_busy(dev)` 返回 `-EBUSY`，且高通驱动拒绝在接口 `UP` 状态修改 vdev MAC，致使三套方案均在第一条链路（`swlan0`）报启动失败。
   - 量产版 `/vendor/bin/hw/hostapd` 不支持测试编译项 `noscan=1`，且 `hostapd_config_check_bss` 拒绝 `ieee80211be=1` 与 `WPA-PSK` 同时开启。
2. **第二轮（已保存在休眠代码中的改进）**：
   - 改为无二层网桥的**三层双子网路由并发架构**（`swlan0` `192.168.60.1/24` + `swlan1` `192.168.61.1/24`，共用 `192.168.60.0/23` 路由与跨子网 `FORWARD` 规则），移除 `bridge=` 与 `noscan=1`，修正 `11be` 与 `WPA-PSK` 互斥逻辑，并将 `WCNSS_qcom_cfg.ini` 绑定挂载保持到 `ensure_wifi_on` 完成 `WifiHal` 固件初始化之后再卸载。

---

## 4. 后续恢复开启前的验证清单

后续准备重新启用多射频功能时，建议按以下顺序推进，无需盲改 App UI：

1. **在真机独立验证双 vdev 原生启动**：
   - 通过有线 ADB（避免无线调试因 Wi-Fi 重载中断）在 Root 下单独测试 `/data/vendor/wifi/hostapd/hu_mb` 会话同时 `ADD` + `enable` `swlan0` 与 `swlan1`（涵盖 `2.4G+5G`、`2.4G+6G`、`5G+6G`），采集 `logcat -d --pid=<hostapd_pid>` 与 `dmesg | grep -iE 'policy_mgr|sap_|mlo'`，确认两条链路稳定保持 `state=ENABLED` 且内核频率无同频改写。
2. **验证跨频段客户端四次握手与漫游 DHCP**：
   - 分别用终端连接主链（`192.168.60.x`）与副链（`192.168.61.x`），验证 EAPOL 四次握手、`DHCPNAK` 漫游切频段刷新及外网转发吞吐。
3. **打开总开关**：
   - 将 `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED` 设为 `true`（`MultiBandHotspotHelper.ENABLED` 自动联动开启），运行 `./gradlew :app:testDebugUnitTest :app:assembleRelease` 即可恢复完整 UI 与后端联动。
