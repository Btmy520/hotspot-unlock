<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="112" height="112" alt="Hotspot-unlock logo" />

# Hotspot-unlock

**面向高通旗舰机的 Wi-Fi 热点高级工具**

Kotlin + Jetpack Compose (Material 3 Expressive) Android App + Rust 原生核心
<br/>
不修改持久分区 · 重启即还原 · 可校验控制 2.4 / 5 / 6 GHz 频宽、信道、加密与并发策略

<p>
  <a href="docs/notes/TIMELINE.md"><img src="https://img.shields.io/badge/version-1.10.0_(code_13)-2E7D32?style=flat" alt="Version" /></a>
  <a href="app/build.gradle"><img src="https://img.shields.io/badge/Android-13%2B_(API_33%2B)-3DDC84?style=flat&logo=android&logoColor=white" alt="Android" /></a>
  <a href="app/build.gradle"><img src="https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat&logo=kotlin&logoColor=white" alt="Kotlin" /></a>
  <a href="docs/design/M3-EXPRESSIVE-SPEC.md"><img src="https://img.shields.io/badge/Material_3_Expressive-1.5.0-4285F4?style=flat&logo=jetpackcompose&logoColor=white" alt="Compose MD3E" /></a>
  <a href="rust/wifi7core/Cargo.toml"><img src="https://img.shields.io/badge/Rust-Edition_2024-000000?style=flat&logo=rust&logoColor=white" alt="Rust" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue?style=flat" alt="License" /></a>
  <br/>
  <a href="https://github.com/Btmy520/hotspot-unlock"><img src="https://img.shields.io/badge/GitHub-hotspot--unlock-181717?style=flat&logo=github&logoColor=white" alt="GitHub Repo" /></a>
  <a href="https://github.com/Btmy520"><img src="https://img.shields.io/badge/Author-Btmy520-24292F?style=flat&logo=github&logoColor=white" alt="Author" /></a>
  <a href="https://space.bilibili.com/294941145"><img src="https://img.shields.io/badge/Bilibili-Space-FB7299?style=flat&logo=bilibili&logoColor=white" alt="Bilibili" /></a>
</p>

[快速上手](#quick-start) ·
[能力边界](#features) ·
[系统架构](#architecture) ·
[兼容性](#compatibility) ·
[合规声明](#compliance)

</div>

---

<a id="toc"></a>
## 目录

| 章节 | 概要 |
| --- | --- |
| 1. [实现背景](#background) | 项目初衷、技术选型演进与质量承诺 |
| 2. [界面预览](#screenshots) | Compose MD3E 实机界面展示位 |
| 3. [核心能力与真实边界](#features) | 各模块权限要求、当前状态与诚实边界 |
| 4. [技术栈](#tech-stack) | UI / Android / Rust / Binder / 射频网络与构建门禁 |
| 5. [系统架构与关键实现](#architecture) | 五层数据流图与三项核心工程设计 |
| 6. [兼容性与权限要求](#compatibility) | 已验证设备、芯片演进路线及 Shizuku / Root 对照 |
| 7. [快速上手](#quick-start) | Rust 核心、Gradle 构建与 CLI 调用 |
| 8. [仓库结构与文档导航](#structure) | 工程目录树与核心文档入口 |
| 9. [常见问题](#faq) | 分区安全、权限收缩、MLO / 双频现状说明 |
| 10. [合规声明、开源协议与商标免责声明](#compliance) | 无线电法规提示、MIT 协议与免责声明 |

---

<a id="background"></a>
## 实现背景

本人是一名软件技术专业学生。在日常使用中，手机原厂热点在信道与频段上的固定策略容易造成较严重的同频干扰，因此开发了这款工具，希望提供更全面、可控的热点射频参数调节能力，突破原厂设置的局限。

项目最初采用 Java + XML 构建；在了解到 Rust 的原生性能与零运行时优势后，我系统学习了 Rust 并在 AI Agent 工具辅助下完成了核心引擎迁移与架构重构。尽管过程中借助了 Agent 辅助开发，但所有改动均经过多轮人工审查、真机实测与严格自动化测试门禁，确保代码质量与运行安全。

---

<a id="screenshots"></a>
## 界面预览

<div align="center">

| Dashboard · 运行态与 Arc 轨道导航 | Dashboard · 待机态与经典胶囊导航 | Profiles · 射频参数与加密配置 |
| :---: | :---: | :---: |
| <img src="docs/assets/screenshots/dashboard-running-arc.jpg" width="240" alt="Dashboard running with Arc Dock" /> | <img src="docs/assets/screenshots/dashboard-idle-classic.jpg" width="240" alt="Dashboard idle with Classic Capsule Dock" /> | <img src="docs/assets/screenshots/profiles.jpg" width="240" alt="Profiles radio parameters" /> |

</div>

<sub>实机截图采集自 OPPO Find X7 Ultra Satellite Edition（`PHY120` · Android 16 / ColorOS · Material 3 Expressive 深色主题）</sub>

---

<a id="features"></a>
## 核心能力与真实边界

> [!IMPORTANT]
> **先看能力边界，再看功能列表。**
> 2.4 / 5 GHz（最高 160 MHz）、三安全模式、Root 独立 6 GHz（最高 320 MHz + 内置单播 DHCP）、Root STA+AP 并发绕过、无 Root 动态界面收缩与 Root 运行时安全隔离均已在 `PHY120` 实机落地；
> **多射频双频并发（2.4+5 / 2.4+6 / 5+6 GHz）当前处于禁用（disabled）状态，AP MLO / HBS 双链路聚合尚未实现。**
> 完整证据分级见 [能力矩阵](docs/notes/CAPABILITY-MATRIX.md)，历史结论校正见 [阅读须知](docs/notes/READ-FIRST.md)。

<table>
  <thead>
    <tr>
      <th width="20%" align="left">模块 / 能力</th>
      <th width="16%" align="center">权限要求</th>
      <th width="18%" align="center">&nbsp;&nbsp;&nbsp;&nbsp;当&#8288;前&#8288;状&#8288;态&nbsp;&nbsp;&nbsp;&nbsp;</th>
      <th width="46%" align="left">说明</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Jetpack Compose MD3E 界面</strong></td>
      <td align="center">任意</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>Material 3 Expressive <code>1.5.0</code> 三页布局（Dashboard / Profiles / Settings）、严格对齐 <code>FloatingToolbarDefaults</code> 的 Classic / Arc 双胶囊导航（27 精选图形 + Shoelace 2D 面积质心旋动）、大屏 Rail、中英双语（683/683 键）</td>
    </tr>
    <tr>
      <td><strong>动态 Root 权限界面收缩</strong></td>
      <td align="center">无 Root / Shizuku</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>无已验证 Root 时，频段胶囊自动收缩为 <strong><code>2.4 / 5 GHz</code></strong>，自动隐藏 6 GHz 监管区解锁、STA+AP 并发绕过与 Wi-Fi 6E 选项，并自动安全回落残留草稿</td>
    </tr>
    <tr>
      <td><strong>2.4 / 5 GHz 热点与 160 MHz</strong></td>
      <td align="center">Shizuku / Root</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>经 <code>binderbridge.dex</code> 提交，启动后连续两次独立采样核对真实频段与频宽，不符即报失败</td>
    </tr>
    <tr>
      <td><strong>5 GHz 显式主信道 + 160 MHz</strong></td>
      <td align="center">Root（推荐）</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>Root 下经 <code>hostapd</code> CSA 修正可保持 160 MHz（36/40/48 已实测）；Shizuku UID 2000 可能被厂商 HAL 覆盖</td>
    </tr>
    <tr>
      <td><strong>独立 6 GHz 热点（最高 320 MHz）</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>内存 <code>tmpfs</code> 覆盖 <code>WCNSS_qcom_cfg.ini</code> + 原厂 <code>hostapd</code> 直接发射 + 内置原生单播 DHCP（<code>192.168.60.1/24</code>）+ NAT 转发，免刷机重启即还原</td>
    </tr>
    <tr>
      <td><strong>6 GHz 连接端监管区解锁</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>内存中解锁 Band 4 6 GHz 扫描与连接，支持启动时自动应用与一键恢复默认</td>
    </tr>
    <tr>
      <td><strong>STA+AP 并发限制绕过</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;实&#8288;验&#8288;可&#8288;用&nbsp;</code></td>
      <td>内存注入 <code>gWlanMccToSccSwitchMode=0</code>、<code>enable_sbs=1</code>、<code>g11dSupportEnabled=0</code>，在 <code>PHY120</code> 上已实测 <code>wlan0</code> + <code>swlan0</code>（6 GHz 320 MHz）并发</td>
    </tr>
    <tr>
      <td><strong>WPA2-PSK / WPA2-WPA3 / WPA3-SAE</strong></td>
      <td align="center">Shizuku / Root</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>严格区分 Android security <code>1 / 2 / 3</code>，6 GHz 强制纯 WPA3-SAE + PMF（<code>ieee80211w=2</code>）</td>
    </tr>
    <tr>
      <td><strong>客户端实时 PHY 采样</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>经 netlink / QCA 采集客户端实际最近帧速率（非吞吐量）；无客户端时明确显示 2×2 理论估算</td>
    </tr>
    <tr>
      <td><strong>Root 运行时安全隔离</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>6 GHz 守护脚本与配置隔离至 <code>0700 root:root /dev/hu6g_rt</code>（<code>umask 0077</code>），<code>.ko</code> / <code>.ini</code> 路径实施 <code>dm-verity</code> 白名单校验</td>
    </tr>
    <tr>
      <td><strong>多射频双频并发（双 AP）</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;禁&#8288;用&nbsp;</code></td>
      <td>代码保留在 <code>MULTI_RADIO_FEATURE_ENABLED = false</code> 门禁之后，详见 <a href="docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md">禁用说明</a></td>
    </tr>
    <tr>
      <td><strong>AP MLO / HBS（同 MLD 双链路）</strong></td>
      <td align="center">Direct Root (<code>UID 0</code>)</td>
      <td align="center"><code>&nbsp;实&#8288;验&#8288;未&#8288;实&#8288;现&nbsp;</code></td>
      <td>单链路 MLD 有研究证据，但高通驱动 <code>wlan_hdd_cfg80211_add_intf_link</code> 为空实现阻断第二条链路</td>
    </tr>
  </tbody>
</table>

---

<a id="tech-stack"></a>
## 技术栈

| 层级 | 核心技术与版本 | 职责与特性 |
| --- | --- | --- |
| **前端 UI** | Kotlin `2.4.21` · Jetpack Compose `1.13.0` · Material 3 Expressive `1.5.0` | `ComposeMainActivity` 三页架构、G2 连续曲率圆角与动态色、严格对齐 `FloatingToolbarDefaults` 的双模悬浮胶囊、27 精选 MD3E 图形 + 2D 质心旋动 |
| **Android 控制与兼容层** | OpenJDK `25.0.5`（`JVM_25` + D8/R8 脱糖至 `minSdk 33`） · Shizuku `13.1.5` | `HotspotBackendController` 单向状态流、Shizuku / Root 双通道特权会话、`lint { error 'NewApi' }` 硬门禁；保留 `MainActivity.java` 兼容层 |
| **原生核心引擎** | Rust Edition `2024` · `aarch64-unknown-linux-musl` 全静态 ELF（`rust-lld`） | 零 NDK / 零 bionic 依赖，单文件 **`879,704 / 880,000` B**，无 `tokio`、`clippy -D warnings` + 生产路径禁 `unwrap()` |
| **隐藏 API 反射桥** | Java（JDK 25 `--release 17`）→ `binderbridge.dex`（`81,148` B） | 经 `app_process` 调用 `IWifiManager` / `ITetheringConnector` 及完整 Parcel 往返的检查点与事务后端 |
| **底层射频与网络** | Linux `nl80211` / QCA vendor · `tmpfs` bind-mount · 原厂 `hostapd` · 自研单播 DHCP & `iptables` NAT | 全程内存生效不改持久分区；自研单播 DHCP 解决 6 GHz L2 广播丢包；Root 守护隔离至 `0700 /dev/hu6g_rt` |
| **构建与质量门禁** | Gradle `9.9.3` · AGP `9.5.3` · `compileSdk 37.1` · R8 混淆压缩 | 235 Rust 单测 + 8 CLI + 11 集成 + 8 doctest、64 项 Gradle 单测、19 个主机回归脚本、68 项 Python 单测、142 源码文件 100% 中英双语 API 文档 |

---

<a id="architecture"></a>
## 系统架构与关键实现

```text
ComposeMainActivity (Jetpack Compose 1.13.0 · Material 3 Expressive 1.5.0)
   ├─ Dashboard (SignalHero 频谱尺) · Profiles (RadioDraftPolicy) · Settings
   └─ HotspotBackendController ──▶ ShellUtils / ShellSession (Shizuku UID 2000 | Root UID 0)
                                 └─ RegulatoryUnlockHelper (Root 内存 tmpfs bind-mount)
          │ CLI / JSON
wifi7core (Rust Edition 2024 · aarch64-unknown-linux-musl 静态 ELF · 879,704 / 880,000 B)
   ├─ domain/        Band · Bandwidth · Security · Channel · Profile · 事务协议（零平台依赖）
   ├─ orchestrator/  apply · verify · stop · channels · clients · standalone_6g (单播 DHCP) · 诊断/事务
   ├─ vendor/        OplusAdapter (ColorOS CSA) · qca_station · GenericQualcommAdapter
   └─ exec/          ShellExecutor · AdbExecutor · Netlink · hostapd_control · Wiphy
          │
          ├─ [2.4 / 5 GHz] ──▶ binderbridge.dex (app_process) ──▶ Android Framework / HAL
          └─ [6 GHz Root]  ──▶ /vendor/bin/hw/hostapd + 0700 /dev/hu6g_rt + 内置单播 DHCP & NAT
```

### 关键工程设计

1. **纯内存挂载、不改持久分区的独立 6 GHz（320 MHz）通路**
   动态发现高通无线模块（`qca_cld3_*` / `wlan`）与 `WCNSS_qcom_cfg.ini`，在内存中通过只读 `tmpfs` bind-mount 临时注入配置并无参数重载驱动，直接拉起原厂 `hostapd` 发射 `op_class 137` 320 MHz 热点；重启设备后自动恢复原厂状态。
2. **原生单播 DHCP 解决 6 GHz 广播丢包**
   内置 `wifi7core dhcp-server`（`192.168.60.1/24`）强制以单播向客户端 MAC/IP 响应 `DHCPOFFER` / `DHCPACK`，绕过 6 GHz 独立 `hostapd` 下 L2 广播帧丢弃问题，客户端无需手配静态 IP 即可直连上网。
3. **Root 安全隔离与独立状态核对**
   6 GHz 运行时脚本、配置与 PID 全部隔离在 `0700 root:root /dev/hu6g_rt`（`umask 0077`），`.ko` / `.ini` 路径强制通过 `dm-verity` 白名单正则；所有启停结果必须经过独立状态回读核验，不会以命令退出码 `0` 冒充生效。

> 完整的五层架构图、数据流、安全模型、跨芯片（高通 / 联发科 / 博通）适配模型及 ADR 决策记录，请参阅 [**系统架构文档（docs/ARCHITECTURE.md）**](docs/ARCHITECTURE.md)。

---

<a id="compatibility"></a>
## 兼容性与权限要求

- **已真机验证设备**：OPPO Find X7 Ultra Satellite Edition（`PHY120`，Snapdragon 8 Gen 3 / FastConnect 7800 `kiwi_v2`，Android 16 / ColorOS）。
- **同系列高通芯片与后续路线**：`qcacld-3.0` 驱动与 INI 动态发现逻辑兼容 FastConnect 7900（`peach_v2`）等同家族芯片，但不同 OEM 固件策略存在差异，其他 SoC 仍需实机验证；后续计划推进 FastConnect 8800 及联发科（MTK）平台适配。
- **硬件前提（不可软件绕过）**：手机主板必须物理具备 **6 GHz 射频前端（FEM / PA / 滤波器）与天线通路**；若硬件本身阉割了 6 GHz 射频链路，任何软件解锁均无法发射 6 GHz。

| 能力范围 | Shizuku（`UID 2000`） | Direct Root（`UID 0`） |
| --- | :---: | :---: |
| 2.4 GHz / 5 GHz 热点启停、160 MHz 请求、三安全模式、SSID 隐藏 | ✅ | ✅ |
| 5 GHz 显式主信道 `hostapd` CSA 纠偏 | ⚠️ | ✅ |
| 独立 6 GHz 热点（最高 320 MHz + 单播 DHCP + NAT） | ❌ | ✅ |
| 2.4 GHz / 5 GHz / 6 GHz 连接端监管区解锁 / STA+AP 并发绕过 / 客户端实时 PHY | ❌ | ✅ |

<sub>图例：✅ 支持 · ⚠️ 有条件（受厂商 HAL 策略影响） · ❌ 不支持（UI 自动隐藏且后端拒绝）</sub>

---

<a id="quick-start"></a>
## 快速上手

### 1. 编译 Rust 核心与运行质量门禁

前置条件：Linux、Rust Edition `2024` 工具链 + `aarch64-unknown-linux-musl` target。

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl

# 校验体积门禁（必须 <= 880,000 字节）并更新 App 资产
wc -c target/aarch64-unknown-linux-musl/release/wifi7core
cp target/aarch64-unknown-linux-musl/release/wifi7core ../app/src/main/assets/wifi7core
```

### 2. 构建 Android App（Compose MD3E Release）

前置条件：**JDK 25**、Android SDK（设置 `ANDROID_HOME` 或在 `local.properties` 配置 `sdk.dir`）。仓库不随源码再分发 `android.jar` / `aapt2` / `r8.jar` 等第三方二进制，Gradle 与主机脚本均自动解析本地 SDK。

```bash
# 运行全部主机侧单元测试、NewApi Lint 并构建 R8 Release APK
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

# 通过 ADB 安装到手机
adb install -r app/build/outputs/apk/release/app-release.apk
```

> [!TIP]
> 运行 19 个主机侧 Java / Bridge 回归脚本可执行 `for s in scripts/test-*.sh; do bash "$s"; done`；如需构建旧版 Java `MainActivity` 兼容包或一键重编 `wifi7core` + `binderbridge.dex`，可执行 `./build.sh`（自动从本地 `ANDROID_HOME` 与 Gradle 缓存解析全部依赖）。

<details>
<summary><b>展开查看：<code>wifi7core</code> CLI 直接调用示例</b></summary>

```bash
# 5 GHz 160 MHz + WPA3 + Wi-Fi 7（Shizuku / ADB UID 2000 或 Root 均可）
adb shell /data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --be true

# 独立 6 GHz 320 MHz 热点（仅限 Direct Root UID 0 + 支持 6 GHz 射频硬件）
adb shell su -c '/data/local/tmp/wifi7core apply --band 6g --width 320 --channel 37 --sec wpa3 --be true'

# 查询实时运行状态 JSON / 停止热点
adb shell /data/local/tmp/wifi7core status --json
adb shell /data/local/tmp/wifi7core stop
```

完整命令与退出码定义见 [CLI 参考](docs/notes/CLI.md)。

</details>

---

<a id="structure"></a>
## 仓库结构与文档导航

### 仓库结构

```text
wifi7hotspot/
├── app/                          # Android App（Kotlin Compose MD3E + Java 特权/历史兼容层）
│   ├── src/main/java/.../ui/     # Compose 主题、FloatingDock、SignalHero、三页界面
│   ├── src/main/assets/          # wifi7core、binderbridge.dex、兼容脚本
│   ├── src/main/res/             # 中英对称资源（683/683 键）、ColorOS ART+ 自适应图标
│   └── src/test/java/            # 7 Kotlin + 20 Java 单元测试
├── rust/wifi7core/               # Rust Edition 2024 静态原生核心
├── binderbridge/                 # binderbridge.dex 源码与单元测试
├── scripts/                      # 19 个主机侧回归脚本 + Android SDK 自动解析器
├── tools/                        # 图标生成脚本、原版 1.0.0 共存构建器 & phy120-mlo 工具
├── docs/                         # 完整文档体系
├── LICENSE                       # MIT 开源协议
└── build.sh                      # 旧版 Java UI 兼容 / 核心重编译脚本（复用本地 ANDROID_HOME）
```

### 核心文档导航

| 主题 | 文档入口 |
| --- | --- |
| 系统架构、数据流、安全模型与 ADR | [系统架构文档](docs/ARCHITECTURE.md) |
| 全栈升级、MD3E 27 图形与开源合规里程碑（2026-11-29） | [2026-11-29 里程碑报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261129.md) |
| 6 GHz 稳定性、安全加固与射频技术纪要（2026-11-28） | [2026-11-28 会话成果报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) |
| 多射频双频并发暂缓与门禁说明 | [多射频禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| 项目全貌与新手读本 | [项目读本](docs/GUIDE.md) |
| 当前能力 × 权限 × 证据分级 | [能力矩阵](docs/notes/CAPABILITY-MATRIX.md) |
| 版本演进与接手基线 | [项目接手说明](docs/PROJECT-STATUS.md) · [时间线](docs/notes/TIMELINE.md) |
| CLI 全部子命令与参数 | [CLI 参考](docs/notes/CLI.md) |
| 历史旧结论排雷与证据原则 | [阅读须知](docs/notes/READ-FIRST.md) |
| 代码规范、双语注释标准与安全红线（S1–S10） | [代码规范与安全红线](docs/CODING-STANDARDS-AND-SECURITY.md) |
| 参与开发与提交流程 | [贡献指南](docs/CONTRIBUTING.md) |
| 全仓文档总索引 | [文档导航](docs/README.md) · [任务文档索引](docs/tasks/README.md) |

---

<a id="faq"></a>
## 常见问题

<details>
<summary><b>1. 使用本工具会修改系统分区或影响手机 OTA 吗？</b></summary>

不会。所有驱动参数注入与 `WCNSS_qcom_cfg.ini` 覆盖均在内存中通过 `tmpfs` bind-mount 完成，**不改写 `/vendor`、`/odm` 或 `/persist` 等任何持久分区**；停止热点或重启手机后均恢复原厂状态。

</details>

<details>
<summary><b>2. 为什么没有 Root 权限（仅 Shizuku / UID 2000）时界面看不到 6 GHz 或 STA+AP 并发选项？</b></summary>

鉴于不同国家/地区的无线电法规及系统权限审查机制，独立 6 GHz 热点、连接端监管区解锁与 STA+AP 并发绕过均强依赖内核驱动重载与 Root 私有运行目录（`UID 0`）。为避免 Shizuku（`UID 2000`）或 6 GHz 监管区受限用户误触不可用开关，应用会在未检测到有效 Root 时自动收缩界面，仅展示当前权限通道真实可执行的 `2.4 / 5 GHz` 选项。

</details>

<details>
<summary><b>3. 为什么双频并发热点与 AP MLO 目前不可用？</b></summary>

- **AP MLO（同 MLD 双链路）**：已在 `PHY120` 上经实测定位，高通驱动 `wlan_hdd_cfg80211_add_intf_link` 为空实现，阻断第二条链路加入同一 MLD。
- **多射频双 AP 并发**：已完成无网桥 L3 双子网原型，但在客户端稳定握手闭环前暂以编译期开关 `MULTI_RADIO_FEATURE_ENABLED = false` 关闭，详情见 [多射频禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md)。

</details>

---

<a id="compliance"></a>
## 合规声明、开源协议与商标免责声明

> [!WARNING]
> **无线电监管合规声明（Radio Regulatory Notice）**：6 GHz 频段（5925–7125 MHz）及部分 5 GHz DFS 信道在不同国家/地区受无线电管理法规约束；本应用内置合规风险提示与显式确认弹窗，不会静默篡改设备监管配置。**本项目仅供有合法授权地区及个人技术研究使用，使用者自行遵守当地无线电法规。**（*For personal technical research and lawfully authorized jurisdictions only. Users are solely responsible for complying with local radio spectrum regulations.*）

- **无持久分区修改**：本项目所有射频/驱动调优均在内存中运行，**不修改系统或 vendor 持久分区**，重启设备后全部恢复默认状态。
- **开源协议与第三方依赖声明**：本项目源码基于 [**MIT License**](LICENSE) 开源；本仓库不随源码再分发 Google Android SDK 二进制（如 `android.jar`、`aapt2`、`d8`），相关工具由开发者本机 Android SDK 自动提供。应用图标基于 Android 机器人形象改编，遵循 [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) 署名要求。
- **商标免责声明（Trademark Disclaimer）**：**本项目为独立开源项目，与 OPPO、一加、高通（Qualcomm）及 Wi-Fi Alliance 无官方关联。**文中提及的厂商、产品与标准名称仅用于兼容性说明，其商标权归各自权利人所有。

---

<div align="center">
  <sub><a href="#toc">回到目录</a></sub>
</div>
