# HOTSPOT UNLOCK：MLO 2.4+5 交接

日期：2026-10-25。范围：PHY120 / Android 16 / QCA `kiwi_v2` 的 2.4+5 GHz MLO 研究。
本文按“真机只读核验 + 仓库现有证据”编写；不包含口令、SSID、完整 MAC 或设备序列号。
接手后先重新发现设备并只读核验，不能把本文当成设备当前状态的实时保证。

## 1. 接手定位

```sh
HOTSPOT_REPO="${HOME}/RustroverProjects/wifi7hotspot"
```

- 分支：`dev`；
- 最新提交：`d532d22 research(hostapd): build upstream 2.12 and validate 5GHz AP`；
- 真机：PHY120，Android 16 / API 36，kernel `6.1.141-android14-11`；
- 设备当前只读核验：
  - `/vendor/lib/modules/qca_cld3_kiwi_v2.ko` SHA-256 =
    `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`；
  - SCC=3、SBS=0，Wi-Fi enabled；
  - 无 hostapd、无 AP、无 stage；
  - `/data/adb/hu-mlo`、`/data/adb/hu-mlo-research` 是既有研究资产，不是本轮 stage，不要删除。
- 主机：Fedora 44，kernel `7.2.11-200.fc44.x86_64`，NCM865 / WCN7850；
- 真机 ADB 需要重新发现；文中不硬编码序列号。

**当前没有客户端 2.4+5 MLO。** 已成立的是 2.4+5 的 AP 结构、B 2.4 的 4-way，以及主机 5 GHz 驱动修复。

## 2. 用户决策与固定约束

- **主目标：2.4 GHz + 5 GHz**：
  - 2.4：ch6 / 20 MHz / center 2437；
  - 5.2：ch36 / 80 MHz / center 42（5210）。
- **5.2+5.8 已放弃**：没有独立双 5 GHz 客户端；双 5 只能做 AP 结构，不能做端到端验收。
- **5+6 预留**，6 GHz 暂不启用。
- 不做动态信道选择；固定表在 `MloAggregationProfile`。
- **非 MLO AP 保留为默认/回退**：普通热点、单链路 AP、系统热点不受研究影响。
- Root-only：真实 UID 0；普通 Shizuku UID 2000 不授权。
- **高危操作前必须先向用户确认**：加载内核模块、改 QCA policy/MLD context、覆盖 vendor、持久化系统修改、可能 panic 的驱动补丁。
- 模块化（Magisk/KSU）已评估但**暂不实施**；见
  `docs/tasks/designs/DESIGN-MLO-MODULE-PACKAGING-20261025.md`。

## 3. 已验证可用

### 3.1 2.4+5 AP 结构

仓库脚本：

```text
tools/research/phy120-mlo/dual-band-2g4-5g/dualband_2g4_5g.sh
```

实际映射（脚本头部注释已过时，**以代码为准**）：

- A：5 GHz ch36/80，common MLD `mld_ap=1`，link0；
- B：2.4 GHz ch6/20，先 `mld_ap=0` 独立 AP；
- 需要时对 B 发 `add-link`，B 成 link1 2437/20；
- A/B 使用同一 `mld_id=17`（vendor hostapd 语义）。

已验证结果：

- A link0：5180/80/center 5210；
- B link1：2437/20/center 2437；
- 两边 native ENABLED；
- 主机可连 B 独立 2.4，4-way 成功，EHT 2x2；
- 连接后 add-link，主机不掉线；
- 但 A（5 GHz）station dump 为空，主机只用 2.4 单 link；
- 因此是**结构性 AP MLD**，不是客户端 MLO。

`ADD_LINK_MODE=0` 可让 B 保持独立，供先连后转实验；默认 `1` 会自动 add-link。

### 3.2 主机 5 GHz 驱动

- 补丁：去掉 `ath12k/reg.c` 中把非 CN 5 GHz 信道过滤掉的两段逻辑；
- 模块已安装到：
  - `/lib/modules/7.2.11-200.fc44.x86_64/updates/ath12k/ath12k.ko`
  - `.../updates/ath12k/wifi7/ath12k_wifi7.ko`
- `depmod` 后 `modinfo -n` 解析到 updates；
- 重启后仍生效；原厂模块保留，可删除 updates 目录回退；
- 验证：5 GHz 36/52/149 可扫描；
- 主机 NCM865 只有**一个 5 GHz 射频**，不能做 5.2+5.8 双 5 客户端。

### 3.3 主机 wpa_supplicant 2.12

- `/tmp/wpa_supplicant-2.12/wpa_supplicant/wpa_supplicant`（x86_64，非手机）；
- 含 MLO client/`MLO_STATUS`；
- 临时接管 `wlp4s0` 测试过；系统 `wpa_supplicant 2.11` 已恢复；
- 用于后续客户端 MLO 验证，不是 AP 侧依赖。

## 4. 失败与根因（不要重复踩）

### 4.1 vendor hostapd 的共同 MLD

- 同一 vendor hostapd 里 A 5 能起，B 2.4/5 第二 link 一直 DOWN；
- B `enable` 超时或 disabled；
- 不是 `START_AP` 没发，而是 hostapd B driver wrapper/启动路径被卡。

### 4.2 B enable 的二进制 NOP 补丁（危险，已废弃）

- 曾把 hostapd `0x6676c` 的 `str x9,[x19,#0x950]` NOP；
- 结果 B `iface->drv_priv = NULL`，`enable B` 直接 SIGSEGV：

```text
wpa_driver_nl80211_get_capa
hostapd_driver_init
hostapd_enable_iface
```

- **不要再使用这个 NOP 补丁**；
- 原厂指令不崩，但会把 A 的 driver wrapper 复用到 B，行为不对；
- 共同 hostapd 需要源码级 driver wrapper 初始化，而不是单条 NOP。

### 4.3 注入 ML IE / 自定义 START_AP

- 从 A beacon 提取合法 0x6b ML IE，改 link_id=1，通过 B 的
  `vendor_elements` 注入；
- QCA 已识别：

```text
vdev_start_add_mlo_params: mlo_flags 0x1
mlo_mgr_ml_peer_exist_on_diff_ml_ctx
wlan_hdd_mlo_update: MLO SAP concurrency check fails
```

- 结论：B 在**独立 MLD context**，policy 层拒绝；
- 仅改 beacon/START_AP 不够；给 B 显式 `mld_id` 也不改变。

### 4.4 QCA policy 的真实条件（REA）

目标函数：`policy_mgr_is_mlo_sap_concurrency_allowed`。
REA 证据：

```text
ev_8f2cc84ef25a4387ff44451dad1e2302050699f8a711654ee6e47c80302e7e89
```

观察（Ghidra 伪代码，未执行）：

- 取 `policy_mgr_get_context()`；无效 context 返回 0；
- 遍历 `pm_conc_connection_list` 等连接槽；
- 对每个不同 vdev id，取 vdev 并调用 `wlan_vdev_mlme_is_mlo_vdev()`；
- 一旦发现另一个 MLO vdev，走拒绝分支；
- 这与日志 `MLO SAP concurrency check fails` 一致。

**推断**：只把返回值改成 1 不会创建共享 MLD context，后面仍会在 4-way/DP 失败，甚至触发 firmware assert/panic。必须让 B 加入 A 的 MLD context，而不是只绕过 policy。

### 4.5 上游 hostapd 2.12

已交叉编译静态 aarch64：

```text
/data/local/tmp/hostapd-2.12-static
```

配置/构建要点：

- 交叉 GCC 16.2.1 + Fedora aarch64 sysroot；
- 静态 libnl 3.12（core/genl）；
- 静态 OpenSSL 3.5.9；
- `CONFIG_DRIVER_NL80211=y`、`CONFIG_LIBNL32=y`、
  `CONFIG_IEEE80211AC/AX/BE=y`、`CONFIG_TLS=openssl`；
- 无需 vendor hostapd 的 QCA driver wrapper。

已验证：

- **单 5 GHz ch36/80 AP 成功 `AP-ENABLED`**；
- 80 MHz 必须显式 `ht_capab=[HT40+]`，EHT width=1，
  `eht_oper_centr_freq_seg0_idx=42`。

A/B 共同 MLD 未通：

- 上游 hostapd 不认 vendor 的 `mld_id`；
- 只认 `mld_ap=1`、`mld_addr`；
- 两个 link 配同一个 `mld_addr` 时，hostapd 会把它当接口硬件地址，
  导致 MAC 冲突、`BSSID=00:00:00:00:00:00`、BSS add 失败；
- 下一步需要确认上游 hostapd 2.12 的 MLD 多接口正确语义
  （显式 per-link `bssid`、MLD 地址只由 first link 持有，等）。

### 4.6 客户端 2.4+5 MLO

- wpa_supplicant 2.12 能发起 SAE/关联；
- AP 侧仍是 B link1 初始 4-way/DP 失败：
  `WLAN_CLIENT_CONNECT_EX event failed`、
  `ucfg_dp_update_dhcp_state_on_disassoc: Peer object not found`；
- 主机只能单 2.4 link；
- 不是单纯的 supplicant 版本问题。

## 5. 关键文件与报告

| 内容 | 位置 |
| --- | --- |
| 主 profile（2.4+5 为 primary） | `app/src/main/java/com/btmy/wifi7hotspot/MloAggregationProfile.java` |
| 主 profile 测试 | `app/src/test/java/com/btmy/wifi7hotspot/MloActivationTest.java` |
| 单 link 5 GHz 控制 | `app/src/main/assets/mlo-control.sh` |
| 2.4+5 混合 AP 脚本 | `tools/research/phy120-mlo/dual-band-2g4-5g/dualband_2g4_5g.sh` |
| 2.4+5 报告 | `docs/tasks/reports/REPORT-MLO-2G4-5G-20261025.md` |
| hostapd 二进制补丁/崩溃 | `docs/tasks/reports/REPORT-MLO-HOSTAPD-PATCH-20261025.md` |
| 上游 hostapd 2.12 | `docs/tasks/reports/REPORT-MLO-HOSTAPD-UPSTREAM-20261025.md` |
| 主机 ath12k 5 GHz | `docs/tasks/reports/REPORT-HOST-ATH12K-5GHZ-20261025.md` |
| 2.4+5 设计/固定表 | `docs/tasks/designs/DESIGN-MLO-AGGREGATION-20261024.md` |
| 非 MLO 回退策略 | 同上，§1.3 |
| KSU/Magisk 评估 | `docs/tasks/designs/DESIGN-MLO-MODULE-PACKAGING-20261025.md` |
| 旧 dual-5 历史（勿当当前目标） | `tools/research/phy120-mlo/scc-switch/mld_attach_5g.sh` 等 |
| 旧 SCC 记录 | `docs/tasks/reports/REPORT-MLO-SCC-5G8-20261025.md` |

历史 `mld_attach_5g.sh`、`mld_patch_5g.sh`、`reload.sh` 是 dual-5/SCC 阶段资产，
**不是当前 2.4+5 入口**；其中的 `reload.sh` 还含过无效 insmod 参数，不要直接复用。

## 6. 最短操作路径

### 6.1 只读核验

```sh
adb devices -l
adb shell su -c 'uname -r'
adb shell su -c 'toybox sha256sum /vendor/lib/modules/qca_cld3_kiwi_v2.ko'
adb shell su -c 'pidof hostapd; iw dev | grep -E "type AP"'
adb shell su -c '/data/local/tmp/hu-policy-reader; cmd wifi status | head -1'
```

期望：QCA 哈希与上文一致；SCC=3/SBS=0；无 hostapd/AP。

### 6.2 起 2.4+5 混合 AP

```sh
adb push tools/research/phy120-mlo/dual-band-2g4-5g/dualband_2g4_5g.sh \
  /data/local/tmp/dualband_2g4_5g.sh
adb shell su -c 'chmod 755 /data/local/tmp/dualband_2g4_5g.sh'
adb shell su -c '/data/local/tmp/dualband_2g4_5g.sh \
  /data/adb/hu-dualband-$(date +%s) > /data/local/tmp/hu-dualband.out 2>&1'
```

- 脚本默认 `ADD_LINK_MODE=1`；要 B 先独立，设 `ADD_LINK_MODE=0`；
- 脚本会创建/清理自己的 netdev、hostapd、session；
- 停止：

```sh
adb shell su -c 'touch /data/adb/hu-dualband-*/stop'
```

等数秒后确认无 hostapd、无 AP，再删 stage。

### 6.3 上游 hostapd 单 5 GHz（当前实验资产）

`/data/local/tmp/hostapd-2.12-static` 不在仓库，属于临时构建。
单 5 AP 配置要点：ch36、`ht_capab=[HT40+]`、VHT/HE/EHT 80、
`eht_oper_chwidth=1`、center 42。

A/B 共同 MLD **不要直接套当前 A/B 配置**；先解决 4.5 的 `mld_addr`/`bssid` 语义。

## 7. 下一步优先级

1. **真机只读核验**：模块哈希、kallsyms、live vdev/`pm_conc_connection_list`；
   不做写操作。
2. **上游 hostapd MLD 配置**：确认 per-link `bssid` 与 `mld_addr` 的语义；
   目标是一个 hostapd 进程真正共享 MLD context。
3. **hostapd 源码级修复**：优先上游 2.12；vendor hostapd 的 binary NOP 已废弃。
4. **内核模块（4）**：当前不具备安全构建条件：
   - 缺 `6.1.141` 内核源码/headers/`Module.symvers`；
   - `/proc/kallsyms` 地址为 0；
   - `MODULE_SIG_FORCE` 未开但 `MODULE_SIG_PROTECT` 在；
   - 需要精确 vermagic/符号 CRC；硬编模块 panic 风险高；
   - **加载前必须单独向用户确认模块用途、风险、恢复方式。**
5. **非 MLO AP 回退**：如果 2/3 无进展，保留结构性 AP 结论和普通热点，不阻塞产品。

## 8. 风险与清理

- 高危：内核模块、QCA policy/MLD context、vendor 覆盖、持久化；
- 中危：hostapd AP/第二 link、SCC bind；必须能停 AP/恢复；
- 低危：只读、文件推送、`hostapd -v`；
- 当前设备无 AP；任何实验结束都要：
  - 停 hostapd、删 netdev/session/stage；
  - 确认 SCC=3、SBS=0、Wi-Fi enabled；
  - 不把 AP 口令/设备标识写进报告或 Git。
- 主机补丁模块是 PC 侧，不会导致手机 panic；手机 panic 风险来自手机内核模块/policy 修改，当前未做。

## 9. Git / 工作树

- 最新提交 `d532d22`；
- 相关提交：
  - `393b4b7` 注入 ML IE 后被 policy 拒绝
  - `807e601` KSU/Magisk 评估
  - `3827f24` 非 MLO 回退策略
  - `18af504` wpa_supplicant 2.12 尝试
  - `b550b6f` 2.4+5 AP 结构 + 主机 4-way
  - `414d9cd` primary 改为 2.4+5
  - `8abc0b9` 主机 ath12k 持久化
  - `b5f5a9f` hostapd NOP 崩溃记录
- 工作树有**大量不属于本轮的已暂存文档重排/新增**；不要 `git reset`、不要 `git add -A`、不要把它们混进本轮提交。只按精确路径提交本文件。

## 10. 隐私与权限

- 本文不含 sudo 密码、AP 口令、完整 MAC、设备序列号；
- 新会话需要重新发现 ADB 设备并确认 Root；
- 设备 root、PC sudo 都是用户授予的本地权限，不是文档自动授予；
- 高危操作前先确认；不要用“交接文档”代替用户授权。
