# Root-only MLO AP 控制与双链路定位 · 2026-10-24

设备 PHY120 / Android 16 / API 36；分支 `dev`，起点 `bd993c8`；实际执行 UID 0，
`u:r:magisk:s0`，SELinux Enforcing。产品版本从 1.9.0/code12 升到
**1.10.0/code13**，`wifi7core` 799480/800000 字节不变。

## 1. 本轮结论

| 项目 | 结果 | 级别 |
| --- | --- | --- |
| 两个 netdev + 同一 hostapd + 同一 `mld_id` | hostapd native 进入同一 MLD（`mld_addr` 相同、`mld_link_id=1`），但第二链路不启动 | L3 |
| 第二链路 80 MHz | 停 `HT_SCAN`；扫描事件被派发到第一个 netdev | L3 |
| 第二链路 20 MHz | 绕过扫描后 `Beacon set failed: -114` | L3 |
| 显式共同 `mld_addr` | 仍复用第一个 netdev 的 ifindex；QCA 记录 MLD context 冲突 | L3 |
| App root-only 单链路 MLO AP | 启动/读取/停止通过；native `enabled`，内核 link0 5180/80 | L3 |
| 双链路 MLO / HBS / 客户端 MLO | 未实现 | — |

**单链路 MLO AP 已由 App 的直接 Root 通道接入；双链路仍未成功，不能写成 MLO/HBS 已开启。**

## 2. 双链路研究：V1 与 V3

工具：`tools/research/phy120-mlo/mld-pair/`（新增，含 6 项主机测试）。

### V1：自动 MLD 地址，36/80 + 149/80

- native A：`state=ENABLED`、`freq=5180`、`mld_id[0]=17`、`mld_link_id[0]=0`。
- native B：`state=HT_SCAN`、`freq=5745`、`mld_addr[0]` 与 A 相同、`mld_link_id[0]=1`。
- 内核 A：`MLO_LINKS` 有 link0，5180/80，center 5210。
- 内核 B：没有 `MLO_LINKS`，没有频率。
- hostapd 日志：B 的扫描请求打印在 `hu_mla...`（A）上；`SCAN_RESULTS` 也回到 A，B 未收到完成回调。
- 结论：hostapd 已把 B 纳入同一 MLD，但所有 link 操作仍走第一个 netdev；B 的独立 netdev 被忽略。

### V3：显式共同 `mld_addr`

- 两个配置写入相同的随机本地管理地址 `02:...`，仍保持 `mld_id=17`、两个不同 netdev。
- B=20 MHz：`enable` 返回 `FAIL`，日志为 `Beacon set failed: -114 (Operation already in progress)`。
- B=80 MHz：仍 `HT_SCAN`，无内核 link1。
- 关键日志：`nl80211: ifindex=115`（A 的 ifindex）出现在 B 的 `START_AP`；B 自己的 ifindex 只出现在 key 清理。
- 内核日志：`wlan_vdev_get_bss_peer_mld_mac: not able to find bss peer for vdev 2`、
  `mlo_mgr_ml_peer_exist_on_diff_ml_ctx: MLD ID 0 exists with mac 02:...`、
  `vdev_start_add_mlo_params: mlo_flags 0x1`。
- 结论：QCA 已进入 MLO start 参数路径，但第二链路被当作不同 ML context 的重复 MLD；没有可用的
  per-link vdev 创建/attach 用户态入口。

### 驱动侧静态依据

- `qca_cld3_kiwi_v2.ko` SHA-256 与文档一致；`wlan_hdd_cfg80211_add_intf_link`
  （`.text+0x2008f8`，8 字节）是 `mov w0, wzr; ret`，即 nl80211 `add_link` 空实现。
- `mlo_ap_vdev_attach`（`.text+0x4ecfa4`）只把传入 vdev 标记为 MLO 并写 link ID；
  不创建 vdev。
- `wlan_hdd_start_sap`（`.text+0x24a7e8`）只有 `wlan_hdd_mlo_update` 已填充
  `[adapter+0x85e]` 时才调用 attach；该字段来自 beacon Multi-Link IE 解析。
- `wlan_hdd_mlo_update`（`.text+0x21c2b8`）从 beacon 的 ext IE 0x6b 读取 link ID。
- hostapd `hostapd_driver_init` 按 `mld_id` 找到第一个 MLD 接口后复用其 driver private，
  因此第二接口的 `START_AP` 仍以 A 的 ifindex 下发。

## 3. App 改动

### 3.1 入口与门禁

- `PrivilegeState.canUseMloActivation()`：只允许 `Backend.ROOT && isReady() && uid == 0`。
  UID 0 的 Shizuku 仍不能启动/停止；UID 2000 更不能。
- 新卡片位于“调试与诊断”内、MLO 实验卡之后：
  `MLO AP 控制（仅 Root）`，包含启动、停止、读取状态、复制脱敏报告四个操作。
- 未选择直接 Root 时按钮禁用，状态显示“MLO 控制需要直接 Root（UID 0）”。

### 3.2 Root 私有资产

- `ShellUtils.ensureMloAssets()` 只允许直接 Root，创建 `/data/adb/hu-mlo`（0700，root），
  通过 base64 heredoc 部署：
  - `mlo-control.sh`（0700）
  - `hu-mlo-kernel-read`（0700，aarch64 static）
- 新资产不再放入 shell 可写的 `/data/local/tmp`；现有 `wifi7core` 等资产迁移仍未完成，
  不在本轮范围。

### 3.3 控制脚本

`app/src/main/assets/mlo-control.sh`：

- `start`：校验 UID 0、无系统热点、无 hostapd、无同名接口；发现 `wlan0` 的 phy；
  创建专属 netdev；在 `/data/vendor/wifi/hostapd/hu-mlo-<uuid>/` 写入 36/80、`mld_ap=1`、
  `mld_id=17` 的随机 SSID/口令配置；用 `setsid` 启动原厂 hostapd；ADD/ENABLE；
  等待 native `ENABLED`；用 `hu-mlo-kernel-read` 验证内核 link0；写 `/data/adb/hu-mlo/state/state.env`。
- `status`：校验 PID + starttime + exe + socket + ifindex/phy，返回 native 与内核字段。
- `stop`：精确 TERM、等待退出、删除专属 netdev、删除会话目录与 state，验证无 hostapd/AP。
- 失败路径安装 `cleanup_failed_start` trap，清理已创建的进程/接口/配置。
- 不写保存热点配置、checkpoint、厂商 INI、国家码或 SELinux。

### 3.4 图标

- 用户明确要求**只缩放源图，不补全小人**；之前合成的完整身体版本已废弃。
- 最终直接把提供的原图整体缩放：自适应前景 680/1080，legacy 980/1080，
  round 900/1080；边缘羽化到 `#050505`，避免出现方形图片边界。
- 源图本身是头部/上身特写，底部身体由原图裁切；不再合成下半身。
- 资源位置：`app/src/main/res/mipmap-*/ic_launcher*.png`；自适应背景
  `#050505`。

### 3.5 双链路的 UI 说明

面板明确显示：当前 QCA 构建的 `cfg80211 add_link` 为空实现，hostapd 会把第二条
`START_AP` 发到第一个 netdev，因此双链路不可用。App 不提供伪造的“双链路开启”。

## 4. 验证

### 主机

- `bash scripts/test-mlo-activation.sh`：通过（请求固定命令、直接 Root 门禁、
  Shizuku UID 0/2000 拒绝、JSON 解析/拒绝、导出脱敏、生命周期）。
- `for f in scripts/test-*.sh; do bash "$f" || break; done`：全部 19 个脚本通过。
- `cd tools/research/phy120-mlo/mld-pair && python3 -m unittest -v test_mld_pair`：6 项通过。
- `./build.sh`：成功；`wifi7core 799480/800000`；APK 1.10.0/code13。

### 真机

- 后端自检（ADB Root，用户批准）：
  - `start` → `status:"started"`、`iface=hmloee1c028e`、`ifindex=119`、
    `ssid=hotspot-unlock-mlo-9bccd6`、`mld_id=17`、`mld_link_id=0`、`native_state=enabled`、
    `kernel_link_present=true`、`kernel_frequency_mhz=5180`、`kernel_width_enum=3`、`kernel_center1_mhz=5210`。
  - `status` → 同上，`status:"running"`。
  - `stop` → `status:"stopped"`、`baseline_restored:true`。
  - 之后 `pidof hostapd` 空、`links --json` 为 `no_ap`、无 `hmlo*` 接口。
- APK 安装成功，`dumpsys package` 为 versionCode 13 / versionName 1.10.0。
- 启动 MainActivity：新卡片可见；未选 Root 时按钮禁用并显示 Root 要求。
- **App 内按钮的端到端点击由用户自行验收**；本轮未替用户操作。

### 未验证

- 双链路 AP MLD、HBS、客户端 MLO 关联/逐 link 流量。
- App 启动后跨 Activity/进程重启的 AP 状态恢复（脚本按 PID/starttime 校验，未做 UI 重启回归）。
- 系统热点与专属 MLO AP 同时工作的场景（脚本会拒绝启动）。

## 5. 技术难点

1. **QCA `add_link` 空实现**：`wlan_hdd_cfg80211_add_intf_link` 只返回 0，不创建 link vdev；
   nl80211 `ADD_LINK` 无法补齐。
2. **hostapd 复用第一个 netdev**：同一 MLD 的第二接口 `START_AP` 仍用第一个 ifindex，
   QCA 看到已有 beacon 即 `-114`；第二 netdev 的 vdev 没有被 attach。
3. **MLD context 冲突**：显式 `mld_addr` 让 QCA 进入 `vdev_start_add_mlo_params`，
   但 `mlo_mgr_ml_peer_exist_on_diff_ml_ctx` 判定第二个 vdev 在另一 ML context。
4. **没有可恢复的厂商命令**：`mlo_ap_vdev_attach` 只标记已有 vdev，且现有入口只接受
   beacon 中的 ML IE；未找到 Root 可用的 per-link vdev 创建命令。
5. **体积与运行时**：产品 core 仅余 520 字节，本功能放在 App 资产和 Java 控制层，
   未增加 core；现有 Root 运行时仍在 `/data/local/tmp`，迁移未完成。

## 6. 下一轮唯一目标

聚合规格与强制调用的设计见
[DESIGN-MLO-AGGREGATION-20261024](../designs/DESIGN-MLO-AGGREGATION-20261024.md)：
当前主攻 5.2 + 5.8，预留 2.4 + 5、160 MHz 和三链路；双链路先试自写 netlink
强制调用，而不是继续改 hostapd 配置。

### 6.1 原始计划

先做**客户端 L4 验收**：用支持 Wi-Fi 7 MLO 的客户端连接 App 启动的单链路 AP，记录关联、
MLD/MLO 声明、频段/信道/速率与 `iperf3` 吞吐。单链路只有一条 link，不能宣称多链路 MLO，
但能验证当前 AP MLD 的可用性。

若目标是双链路，下一步必须先解决驱动入口，而不是继续改 hostapd 配置：

- 用 REA/静态分析确认是否存在 QCA vendor subcmd 或 debugfs 可在已有 vdev 上完成
  `mlo_ap_vdev_attach`，并给出可恢复的创建/销毁顺序；
- 若没有，记录为驱动阻断，转向驱动补丁/刷机方案，不在 App 内伪造开关；
- 任何新入口都必须保留 PID/starttime/socket/ifindex 所有权校验和失败恢复。

## 7. 修改文件

研究与工具：

- `tools/research/phy120-mlo/mld-pair/mld_pair.sh.in`
- `tools/research/phy120-mlo/mld-pair/prepare_mld_pair.py`
- `tools/research/phy120-mlo/mld-pair/run_mld_pair.py`
- `tools/research/phy120-mlo/mld-pair/test_mld_pair.py`
- `tools/research/phy120-mlo/mld-pair/README.md`
- `tools/research/phy120-mlo/mld-pair/.gitignore`

App：

- `app/src/main/assets/mlo-control.sh`
- `app/src/main/assets/hu-mlo-kernel-read`
- `app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java`
- `app/src/main/java/com/btmy/wifi7hotspot/ShellUtils.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MloActivationRequest.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MloActivationReport.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MloActivationState.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MloActivationJson.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MloActivationPanel.java`
- `app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-zh/strings.xml`
- `app/src/main/res/values/colors.xml`
- `app/src/main/res/mipmap-*/ic_launcher.png`
- `app/src/main/res/mipmap-*/ic_launcher_round.png`
- `app/src/main/res/mipmap-*/ic_launcher_foreground.png`
- `app/src/test/java/com/btmy/wifi7hotspot/MloActivationTest.java`
- `scripts/test-mlo-activation.sh`

发布：

- `build.sh`（versionCode 13 / 1.10.0）
- `app/build.gradle`（同上）
- `app/src/main/assets/wifi7core`（构建产物，未变）
- `app/src/main/assets/binderbridge.dex`（构建产物，未变）
- `hotspot-unlock.apk`（本地构建产物，是否提交按仓库惯例）

文档：

- `docs/tasks/reports/REPORT-MLO-APP-CONTROL-20261024.md`（本文）
- `docs/tasks/designs/DESIGN-MLO-AGGREGATION-20261024.md`（下一轮聚合/强制调用设计）
- `docs/PROJECT-STATUS.md`
- `docs/notes/CAPABILITY-MATRIX.md`
- `README.md`

## 8. 证据与清理

- 研究运行目录：`tools/research/phy120-mlo/mld-pair/checks/runs/<UUID>/`（本地，已 gitignore）。
- 原始 hostapd logcat、dmesg、SSID、MAC、口令、checkpoint 不进入 Git。
- 最终设备状态：无 hostapd、无 AP、`links --json` 为 `no_ap`；保存配置/checkpoint 未改动；
  国家码 CN、SELinux Enforcing 保持；`/data/adb/hu-mlo` 仅保留控制脚本、reader、state 目录
  （state 为空）。
