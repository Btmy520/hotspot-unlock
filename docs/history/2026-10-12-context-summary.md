# hotspot unlock (OPPO Find X7 Ultra) 会话核心上下文与交接文档

> **🗓 已归档（2026-10-24 整理）**：本文已移入 `docs/history/`，只保留 2026-10-12 的会话原文和后续校正横幅，不再维护。当前状态请看 [项目读本](../GUIDE.md) 与 [项目接手说明](../PROJECT-STATUS.md)；下文中的 MLO、6 GHz、性能与权限描述均可能过时。

> **2026-10-24 当时的校正（1.7.0 时期）**：独立 App 已有 Root 双链路预检、统一调试面板及私密保存配置检查点；可保存／查看／逐字节校验／清除，不能自动恢复或启动 MLO/HBS。当前 PHY120 实测系统为 Android 16。以 [最新检查点报告](../tasks/reports/REPORT-APP-MLO-CHECKPOINT-20261024.md) 为准，以下旧实验描述不代表当前产品能力。

> **2026-10-22 接手说明**：项目及应用显示名已统一为 `hotspot unlock`，包名和目录不变。当前基线与文档差异见 [PROJECT-STATUS.md](../PROJECT-STATUS.md)。下文旧 MLO、Android 14、2882 Mbps 和 BDF 归因不能作为当前实现或已验证事实。

> **2026-10-19 最新 6 GHz 测试**：完整信道模型与查询兼容已部署；Root 20 MHz 启动请求因当前 SAP 6 GHz 列表为空，在写入前拒绝。5 GHz 161／80 MHz 与 USB 共享保持，实际 6 GHz 发射尚未实现。详见 `docs/tasks/reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md`。

> **2026-10-19 当前产品修订**：2.4+5 GHz 双频/MLO 代码路径已移除；6 GHz 仅对已验证的直接 Root 通道开放。下文双频实现为历史交接，不代表当前可用功能；当前计划见 `docs/tasks/briefs/TASK-6GHZ-UNLOCK.md`。

> **2026-10-12 实机校正**：当前固件未报告 bridged AP / SoftAP MLO，真正 MLO 尚未打通。原文中的 2882 Mbps 为理论估算，不能作为当前连接实测；802.11be 配置意图不等于运行协议。详见 [ADB 连接诊断与修正报告](../tasks/reports/REPORT-MLO-ADB-CONNECTION-20261012.md)。

- 导出时间：2026-10-12
- 当前代码库：`/home/btmy520/RustroverProjects/wifi7hotspot`
- 测试设备：OPPO Find X7 Ultra (`PHY120`)，Android 14 / ColorOS 16，骁龙 8 Gen 3 (Qualcomm FastConnect 7800 WCN7850)
- 宿主机测试环境：Lenovo，Qualcomm WCN785x (FastConnect 7800, `ath12k_wifi7_pci`), Linux 7.2.5 (Fedora 44)
- 权限与网络模式：Shizuku (UID 2000), ADB over TCP/IP 5555 (`10.92.221.13:5555`), USB 共享网络 (`rndis0`)

---

## 一、核心上下文与关键底层发现

### 1. 方案一 (MLO / Bridged SoftAP) 真机执行机制与降级根因
- **实现目标**：在无法开启 6GHz 的国行环境下，通过 2.4GHz + 5GHz 或双 5GHz 频段拓扑聚合实现 Multi-Link Operation (MLO)。
- **Framework 覆盖注入**：
  在 `rust/wifi7core` 的 `apply` 流程中注入了完整的 6 项系统 overlay：
  * `config_wifiBridgedSoftApSupported` = true
  * `config_wifiSoftApSingleLinkMloInBridgedModeSupported` = false
  * `config_wifiSoftapIeee80211beSupported` = true
  * `config_wifiSoftApMaxNumberMLDSupported` = 2
  * `config_wifiStaWithBridgedSoftApConcurrencySupported` = true
  * `config_wifiSoftapAcsIncludeDfs` = true
- **真机运行时日志 (Smoking Gun)**：
  系统在接收到底层 `setBands(new int[]{1, 2})` 后，在 `service-wifi.jar` 中触发：
  ```text
  10-11 23:12:19.340  3209  4338 I SoftApManager[unknown]: Fallback to single AP mode with band 3
  ```
- **技术根因**：
  Android 框架 `ApConfigUtil.isBridgedModeSupported()` 会向高通 Wi-Fi HAL AIDL 发起接口组合查询 `wifiNative.canDeviceSupportCreateTypeCombo({2: 1})`。国行 ColorOS 固件中的芯片并发能力表限定 AP 接口最大并发数为 1（`maxIfaces=1, types=[AP]`，而 `AP_BRIDGED` 类型 2 为 0）。
- **系统自愈表现**：
  系统并未抛出异常或死锁，而是触发原生容错降级机制，回退为单 AP 模式并在掩码 3（2.4G | 5G）中自适应选取最优的 5GHz 160MHz DFS 连续信道（信道 36），以满血 2882 Mbps 物理协商速率、Wi-Fi 7 (802.11be) 协议拉起。

### 2. Shizuku 无线保活与脱离 USB 线
- **本地启动器直接唤醒**：
  通过执行应用内自带的 ELF 启动器 `/data/app/.../lib/arm64/libshizuku.so`，直接在系统后台拉起 `shizuku_server`（PID: 13558，PPID: 1）。
- **看门狗守护进程**：
  `/data/local/tmp/shizuku_watchdog.sh` 以后台循环（每 8 秒轮询）监测 `shizuku_server` 状态，异常时自愈拉起，并将 `service.adb.tcp.port` 固化为 5555。
- **无线连通性**：
  宿主机可通过无线网络直接管理手机：
  ```bash
  adb connect 10.92.221.13:5555
  ```

### 3. PC 端 Wi-Fi 7 (EHT) 握手与连接实测
- **网卡配置**：宿主机搭载同款 Qualcomm WCN785x Wi-Fi 7 网卡，驱动为 `ath12k_wifi7_pci`。
- **连接实测**：
  * 当热点工作在 2.4GHz（信道 6）时，PC 成功建立连接并协商为 **Wi-Fi 7 (802.11be / EHT)**：
    - 下行速率：`286.7 MBit/s` (`EHT-MCS 11`, `EHT-NSS 2`, `EHT-GI 0`)
    - 上行速率：`137.6 MBit/s` (`EHT-MCS 5`, `EHT-NSS 2`, `EHT-GI 0`)
    - 认证方式：`WPA3-SAE`
  * 当热点工作在 5GHz 160MHz 时，由于 Linux 内核监管域 `CN` 对 DFS 频段采用严格被动监听机制，PC NetworkManager 默认只主动扫描 2.4GHz，需特定主动探测配置才能建立连接。

---

## 二、本次会话已完成的代码与架构改动

1. **IPC 桥接层 (`binderbridge/src/.../Main.java`)**：
   - 支持解析 `bands` 数组并调用 `SoftApConfiguration.Builder.setBands(int[])`。
   - 注入 `setBridgedModeOpportunisticShutdownEnabled(false)` 防止桥接链路休眠拆除。
   - 支持 5GHz DFS 信道 ACS 候选列表配置。
   - 构建生成最新的 `binderbridge.dex`。

2. **核心业务与编排引擎 (`rust/wifi7core`)**：
   - 领域层：`domain/profile.rs` 新增 `dual_band: bool` 字段，保持 RF 频段常量物理纯度。
   - 载荷层：`orchestrator/payload.rs` 支持序列化 `bands: Option<Vec<u8>>`。
   - 编排层：`orchestrator/apply.rs` 在 `dual_band` 时自动下发 6 项 Framework MLO 级联 overlay。
   - 命令行：`main.rs` 新增 `--band mlo`、`--band dual`、`--dual` 选项。
   - 测试通过：全部 62 个单元测试与 8 个文档测试通过，Clippy 零警告。

3. **Android 客户端 UI 与交互 (`app/`)**：
   - `RadioConfig.java`：新增 `Band.BAND_MLO("mlo", "MLO Dual")`，配置频宽与专属信道列表。
   - `activity_main.xml`：新增 `chip_band_mlo` 交互 Chip 视图。
   - `strings.xml` / `values-zh/strings.xml`：新增 MLO 标题与自适应信道提示文案。
   - `MainActivity.java`：绑定 `chipBandMlo` 点击、高亮更新及命令组装。

4. **编译与部署**：
   - 执行 `./build.sh` 编译并签名 `wifi7hotspot-oppo.apk`。
   - 已通过 ADB 将 APK 覆盖安装至物理手机，并同步更新 `/data/local/tmp/wifi7core` 与 `binderbridge.dex`。

---

## 三、代码 Diff 汇总

### 1. `rust/wifi7core` 核心差异

```diff
diff --git a/rust/wifi7core/src/domain/profile.rs b/rust/wifi7core/src/domain/profile.rs
--- a/rust/wifi7core/src/domain/profile.rs
+++ b/rust/wifi7core/src/domain/profile.rs
@@ -19,6 +19,7 @@ pub struct RadioProfile {
     pub channel: Option<u8>,
     pub security: Security,
     pub wifi7: bool,
+    pub dual_band: bool,
 }

diff --git a/rust/wifi7core/src/orchestrator/payload.rs b/rust/wifi7core/src/orchestrator/payload.rs
--- a/rust/wifi7core/src/orchestrator/payload.rs
+++ b/rust/wifi7core/src/orchestrator/payload.rs
@@ -35,6 +35,9 @@ pub struct ApplyPayload {
     pub wifi7: bool,
     pub passphrase: Option<String>,
+    #[serde(skip_serializing_if = "Option::is_none")]
+    pub bands: Option<Vec<u8>>,
 }

diff --git a/rust/wifi7core/src/orchestrator/apply.rs b/rust/wifi7core/src/orchestrator/apply.rs
--- a/rust/wifi7core/src/orchestrator/apply.rs
+++ b/rust/wifi7core/src/orchestrator/apply.rs
@@ -94,6 +94,20 @@ impl ApplyRfProfileUseCase {
         executor.exec_quiet(
             "cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true",
         );
+        if normalized.dual_band {
+            executor.exec_quiet(
+                "cmd wifi force-overlay-config-value bool config_wifiBridgedSoftApSupported enabled true",
+            );
+            executor.exec_quiet(
+                "cmd wifi force-overlay-config-value bool config_wifiSoftApSingleLinkMloInBridgedModeSupported enabled false",
+            );
+            executor.exec_quiet(
+                "cmd wifi force-overlay-config-value integer config_wifiSoftApMaxNumberMLDSupported enabled 2",
+            );
+            executor.exec_quiet(
+                "cmd wifi force-overlay-config-value bool config_wifiStaWithBridgedSoftApConcurrencySupported enabled true",
+            );
+        }

diff --git a/rust/wifi7core/src/main.rs b/rust/wifi7core/src/main.rs
--- a/rust/wifi7core/src/main.rs
+++ b/rust/wifi7core/src/main.rs
@@ -46,6 +46,9 @@ struct ApplyArgs {
     #[arg(short, long, default_value = "5g")]
     band: String,
+    #[arg(long, default_value = "false")]
+    dual: bool,
```

### 2. `binderbridge/src/.../Main.java` 核心差异

```diff
diff --git a/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java b/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java
--- a/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java
+++ b/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java
@@ -77,6 +77,15 @@ public class Main {
+        JSONArray bandsJson = json.optJSONArray("bands");
+        int[] bands = null;
+        if (bandsJson != null && bandsJson.length() > 0) {
+            bands = new int[bandsJson.length()];
+            for (int i = 0; i < bandsJson.length(); i++) {
+                bands[i] = bandsJson.getInt(i);
+            }
+        }
@@ -114,6 +123,16 @@ public class Main {
+        if (bands != null && bands.length > 1) {
+            builderClass.getMethod("setBands", int[].class).invoke(builder, (Object) bands);
+            try {
+                builderClass.getMethod("setBridgedModeOpportunisticShutdownEnabled", boolean.class).invoke(builder, false);
+            } catch (Throwable ignored) {}
+            if (allowedChannels != null && allowedChannels.length > 0) {
+                try {
+                    builderClass.getMethod("setAllowedAcsChannels", int.class, int[].class).invoke(builder, 2, allowedChannels);
+                } catch (Throwable ignored) {}
+            }
+        } else if (allowedChannels != null && allowedChannels.length > 0) {
```

### 3. `app/src/main/java` 与 UI 差异

```diff
diff --git a/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java b/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java
--- a/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java
+++ b/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java
@@ -17,6 +17,7 @@ public class RadioConfig {
         BAND_24G("2.4g", "2.4 GHz"),
         BAND_5G("5g", "5 GHz"),
         BAND_6G("6g", "6 GHz"),
+        BAND_MLO("mlo", "MLO Dual");

diff --git a/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java b/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java
--- a/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java
+++ b/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java
@@ -53,6 +53,7 @@ public class MainActivity extends Activity {
     private TextView chipBand24g;
     private TextView chipBand5g;
     private TextView chipBand6g;
+    private TextView chipBandMlo;
@@ -230,6 +231,12 @@ public class MainActivity extends Activity {
+        chipBandMlo.setOnClickListener(new View.OnClickListener() {
+            @Override
+            public void onClick(View v) {
+                selectBand(RadioConfig.Band.BAND_MLO);
+            }
+        });
```

---

## 四、后续待办事项与推进方向 (TODO for Successor Agents)

1. **UI 降级状态提示增强**：
   - 当前在 MLO 模式下，底层因 HAL 限制降级为 5GHz 160MHz 单 AP。
   - 建议在 UI 状态卡片中新增降级指示（例如：状态标签显示为 `RUNNING (Single AP Fallback)`），向用户透明提示当前物理硬件未开启双链路并发。

2. **PC 端 Linux `ath12k` 5GHz 160MHz 扫描打通**：
   - 当前 PC 端在 `alpha2=CN` 监管下对 DFS 频段（信道 36~64，频宽 160MHz）不执行主动广播探测。
   - 探索通过针对性配置 `wpa_supplicant.conf` 的 `freq_list=5180 5200 5220 5240` 或指定 BSSID 直接关联，完成 PC 端 5GHz 160MHz (2882 Mbps) 速率实测。

3. **方案三（ColorOS 6GHz 深度旁路）归档与后续边界明确**：
   - 相关预研已归档于 `docs/tasks/briefs/ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS.md`。
   - 6GHz 在国行机型中属于高通芯片 BDF Calibration 硬件级锁定。如需进一步推进，需明确是否引入 Root 权限以替换 `/odm/firmware/bdwlan.bin`。

4. **端到端网络吞吐基准测试 (iperf3)**：
   - 在 PC 成功接入 Wi-Fi 7 热点后，在手机端运行 `iperf3 -s`，在 PC 端运行 `iperf3 -c 10.92.221.13`，测试实际应用层 TCP/UDP 吞吐量并记录延迟。
