<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="112" height="112" alt="Hotspot-unlock logo" />

# Hotspot-unlock

**面向高通旗舰机的 Wi-Fi 热点高级工具**

Kotlin + Jetpack Compose (Material 3 Expressive) Android App + Rust 核心
<br/>
不改系统分区 · 重启即还原 · 支持 2.4 / 5 / 6 GHz 频宽、信道、加密与并发调节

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
[能力与限制](#features) ·
[架构说明](#architecture) ·
[兼容性](#compatibility) ·
[合规声明](#compliance)

</div>

---

<a id="toc"></a>
## 目录

| 章节 | 说明 |
| --- | --- |
| 1. [实现背景](#background) | 开发初衷与技术栈变化 |
| 2. [界面预览](#screenshots) | 真机运行截图 |
| 3. [核心能力与限制](#features) | 支持的功能、权限要求与当前限制 |
| 4. [技术栈](#tech-stack) | UI、核心引擎、桥接与构建工具 |
| 5. [架构与实现思路](#architecture) | 整体调用链与几个关键实现 |
| 6. [兼容性与权限要求](#compatibility) | 已测机型、后续适配计划及 Shizuku / Root 对照 |
| 7. [快速上手](#quick-start) | 编译 Rust 核心、构建 APK 与 CLI 用法 |
| 8. [仓库结构与文档导航](#structure) | 目录说明与相关文档入口 |
| 9. [常见问题](#faq) | 分区安全、权限差异与双频 / MLO 现状 |
| 10. [合规声明、开源协议与商标免责声明](#compliance) | 无线电法规说明、MIT 协议与免责声明 |

---

<a id="background"></a>
## 实现背景

本人是一名软件技术专业学生。平时用手机开热点时，原厂固定的信道和频段经常碰到很严重的同频干扰，所以写了这个工具，希望能更全面地控制手机热点参数，突破系统原本的限制。

最早的版本是用 Java + XML 写的；后来看到 Rust 在底层和网络栈上的性能表现，学了一段时间，并借助 Agent 工具把核心逻辑迁移重写，前端也换成了 Jetpack Compose。虽然开发过程用到了 Agent 辅助，但代码改动都经过了多轮人工核对、测试与真机实测，会认真把好代码质量关。

---

<a id="screenshots"></a>
## 界面预览

<div align="center">

| Dashboard · 运行态 & Arc 导航 | Dashboard · 待机态 & 胶囊导航 | Profiles · 射频参数与加密配置 |
| :---: | :---: | :---: |
| <img src="docs/assets/screenshots/dashboard-running-arc.jpg" width="240" alt="Dashboard running with Arc Dock" /> | <img src="docs/assets/screenshots/dashboard-idle-classic.jpg" width="240" alt="Dashboard idle with Classic Capsule Dock" /> | <img src="docs/assets/screenshots/profiles.jpg" width="240" alt="Profiles radio parameters" /> |

</div>

<sub>截图来自 OPPO Find X7 Ultra Satellite Edition（`PHY120` · Android 16 / ColorOS · 深色主题）</sub>

---

<a id="features"></a>
## 核心能力与限制

> [!IMPORTANT]
> **能力 & 限制说明**
> 2.4 / 5 GHz（最高 160 MHz）、三种加密模式、Root 独立 6 GHz（最高 320 MHz + 内置单播 DHCP）、Root STA+AP 并发绕过、无 Root 自动收起界面及 Root 运行目录隔离，都已在 `PHY120` 上实测可用；
> **多射频双频并发（2.4+5 / 2.4+6 / 5+6 GHz）目前处于禁用（disabled）状态，AP MLO / HBS 双链路聚合未实现。**
> 详细测试记录见 [能力矩阵](docs/notes/CAPABILITY-MATRIX.md)，早期文档勘误见 [阅读须知](docs/notes/READ-FIRST.md)。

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
      <td>Material 3 Expressive <code>1.5.0</code> 三页布局（Dashboard / Profiles / Settings），支持 Classic / Arc 双风格底部导航、大屏 Rail 与中英双语</td>
    </tr>
    <tr>
      <td><strong>动态权限界面收缩</strong></td>
      <td align="center">无 Root / Shizuku</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>无 Root 权限时，频段切换自动收缩为 <strong><code>2.4 / 5 GHz</code></strong>，隐藏 6 GHz 监管区解锁、STA+AP 并发绕过与 Wi-Fi 6E 选项，并回落残留的未应用设置</td>
    </tr>
    <tr>
      <td><strong>2.4 / 5 GHz 热点 & 160 MHz</strong></td>
      <td align="center">Shizuku / Root</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>经 <code>binderbridge.dex</code> 提交，启动后连续两次回读实际频段与频宽，对不上直接报错</td>
    </tr>
    <tr>
      <td><strong>5 GHz 显式主信道 + 160 MHz</strong></td>
      <td align="center">Root / Shizuku</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>Root 下经 <code>hostapd</code> CSA 修正可保持 160 MHz，手机同时连接 5 GHz Wi-Fi 时射频会协商降到 5 GHz / 80 MHz</td>
    </tr>
    <tr>
      <td><strong>6 GHz 射频 - 320M 频宽</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>内存 <code>tmpfs</code> 覆盖 <code>WCNSS_qcom_cfg.ini</code>，直接拉起原厂 <code>hostapd</code> + 内置单播 DHCP（<code>192.168.60.1/24</code>）和 NAT 转发，免刷机、重启即还原</td>
    </tr>
    <tr>
      <td><strong>6 GHz 连接端监管区解锁</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>内存中解锁 Band 4 / 6 GHz 扫描与连接，支持启动时自动应用与一键恢复默认</td>
    </tr>
    <tr>
      <td><strong>STA+AP 并发限制绕过</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;实&#8288;验&#8288;可&#8288;用&nbsp;</code></td>
      <td>内存注入 <code>gWlanMccToSccSwitchMode=0</code>、<code>enable_sbs=1</code>、<code>g11dSupportEnabled=0</code>，已在 <code>PHY120</code> 上跑通 <code>wlan0</code> + <code>swlan0</code>（6 GHz 320 MHz）并发</td>
    </tr>
    <tr>
      <td><strong>WPA2-PSK / WPA2-WPA3 / WPA3-SAE</strong></td>
      <td align="center">Shizuku / Root</td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>对应 Android security <code>1 / 2 / 3</code>，6 GHz 强制 WPA3-SAE + PMF（<code>ieee80211w=2</code>）</td>
    </tr>
    <tr>
      <td><strong>客户端实时 PHY 采样</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>经 netlink / QCA 读取客户端实际最近帧速率（非吞吐网速）；无设备连接时显示 2×2 理论值</td>
    </tr>
    <tr>
      <td><strong>Root 运行目录隔离</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;可&#8288;用&nbsp;</code></td>
      <td>6 GHz 守护脚本与配置放在 <code>0700 root:root /dev/hu6g_rt</code> 下，<code>.ko</code> / <code>.ini</code> 路径做白名单校验</td>
    </tr>
    <tr>
      <td><strong>多射频双频并发（双 AP）</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;禁&#8288;用&nbsp;</code></td>
      <td>代码保留在 <code>MULTI_RADIO_FEATURE_ENABLED = false</code> 开关之后，详见 <a href="docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md">禁用说明</a></td>
    </tr>
    <tr>
      <td><strong>AP MLO / HBS（同 MLD 双链路）</strong></td>
      <td align="center">Direct Root <code>UID 0</code></td>
      <td align="center"><code>&nbsp;实&#8288;验&#8288;未&#8288;实&#8288;现&nbsp;</code></td>
      <td>单链路 MLD 已跑通，但高通驱动 <code>wlan_hdd_cfg80211_add_intf_link</code> 是空实现，第二条链路拉不起来</td>
    </tr>
  </tbody>
</table>

---

<a id="tech-stack"></a>
## 技术栈

| 部分 | 主要技术 | 说明 |
| --- | --- | --- |
| **前端 UI** | Kotlin `2.4.21` · Jetpack Compose `1.13.0` · Material 3 Expressive `1.5.0` | `ComposeMainActivity` 三页界面、Classic / Arc 双风格导航栏、大屏自适应 Rail |
| **Android 控制 & 兼容层** | OpenJDK `25.0.5`（D8/R8 脱糖至 `minSdk 33`） · Shizuku `13.1.5` | `HotspotBackendController`、Shizuku / Root 会话管理、`NewApi` Lint 检查；保留旧版 `MainActivity.java` 兼容 |
| **原生核心** | Rust Edition `2024` · `aarch64-unknown-linux-musl` 静态 ELF（`rust-lld`） | 免 NDK、零 bionic 依赖，单文件约 `880 KB`（当前 `879,704 B`），不引入 `tokio` |
| **系统 API 桥接** | Java（JDK 25 `--release 17`）→ `binderbridge.dex`（`81,148 B`） | 通过 `app_process` 反射调用 `IWifiManager` / `ITetheringConnector` 及配置事务接口 |
| **底层射频与网络** | `nl80211` / QCA vendor · `tmpfs` bind-mount · 原厂 `hostapd` · 自写单播 DHCP & `iptables` NAT | 全程内存生效不改分区；单播 DHCP 绕过 6 GHz 广播丢包；Root 文件隔离在 `/dev/hu6g_rt` |
| **构建与测试** | Gradle `9.9.3` · AGP `9.5.3` · `compileSdk 37.1` · R8 | Rust 单测/集成测试 + Gradle 单测 + 19 个宿主机回归脚本 + Python 工具测试 |

---

<a id="architecture"></a>
## 架构与实现思路

```text
ComposeMainActivity (Jetpack Compose 1.13.0 · Material 3 Expressive 1.5.0)
   ├─ Dashboard (SignalHero 频谱尺) · Profiles (RadioDraftPolicy) · Settings
   └─ HotspotBackendController ──▶ ShellUtils / ShellSession (Shizuku UID 2000 | Root UID 0)
                                 └─ RegulatoryUnlockHelper (Root 内存 tmpfs bind-mount)
          │ CLI / JSON
wifi7core (Rust Edition 2024 · aarch64-unknown-linux-musl 静态 ELF · 879,704 / 880,000 B)
   ├─ domain/        Band · Bandwidth · Security · Channel · Profile · 事务协议
   ├─ orchestrator/  apply · verify · stop · channels · clients · standalone_6g (单播 DHCP)
   ├─ vendor/        OplusAdapter (ColorOS CSA) · qca_station · GenericQualcommAdapter
   └─ exec/          ShellExecutor · AdbExecutor · Netlink · hostapd_control · Wiphy
          │
          ├─ [2.4 / 5 GHz] ──▶ binderbridge.dex (app_process) ──▶ Android Framework / HAL
          └─ [6 GHz Root]  ──▶ /vendor/bin/hw/hostapd + 0700 /dev/hu6g_rt + 内置单播 DHCP & NAT
```

### 核心实现点

1. **内存挂载的独立 6 GHz（320 MHz）热点**
   运行时自动找当前加载的高通无线模块（`qca_cld3_*` / `wlan`）和 `WCNSS_qcom_cfg.ini`，在内存中用只读 `tmpfs` bind-mount 临时覆盖配置并无参数重载驱动，再直接拉起原厂 `hostapd` 发射 `op_class 137` 320 MHz 热点。不碰系统分区，重启手机就还原。
2. **用自写单播 DHCP 解决 6 GHz 广播丢包**
   独立拉起 6 GHz `hostapd` 时，客户端收不到 L2 广播的 DHCP 回包。核心里直接内置了 `wifi7core dhcp-server`（`192.168.60.1/24`），改用单播回复 `DHCPOFFER` / `DHCPACK`，连上就能直接分配 IP 上网，不用手动配静态地址。
3. **Root 运行目录隔离与启动结果核对**
   6 GHz 的守护脚本、配置文件和 PID 都放在 `0700 root:root /dev/hu6g_rt` 里，加载的 `.ko` / `.ini` 路径也做了白名单限制；热点启停后会独立回读实际状态，不会只看命令返回 `0` 就当成开启成功。

> 更详细的架构分层、状态流转与跨芯片适配说明见 [系统架构文档（docs/ARCHITECTURE.md）](docs/ARCHITECTURE.md)。

---

<a id="compatibility"></a>
## 兼容性与权限要求

- **已实测设备**：
  - OPPO Find X7 Ultra Satellite Edition
  - OnePlus Ace 6T
  - Realme GT6 Pro
- **其他高通芯片与后续计划**：`qcacld-3.0` 模块和 INI 的动态查找逻辑兼容 FastConnect 7900（`peach_v2`）等同系列芯片，但各家固件策略不同，其他 SoC 仍需实机验证；后续计划推进 FastConnect 8800 及联发科（MTK）平台适配。
- **硬件前提**：主板必须本身带有 **6 GHz 射频前端（FEM / PA / 滤波器）与天线通路**；如果硬件上没有 6 GHz 通路，软件也没法开启发射。

| 能力范围 | Shizuku `UID 2000` | Direct Root `UID 0` |
| --- | :---: | :---: |
| 2.4 GHz / 5 GHz 热点启停、160 MHz 请求、三安全模式、SSID 隐藏 | ✅ | ✅ |
| 5 GHz 显式主信道 `hostapd` CSA 纠偏 | ⚠️ | ✅ |
| 独立 6 GHz 热点（最高 320 MHz + 单播 DHCP + NAT） | ❌ | ✅ |
| 2.4 GHz / 5 GHz / 6 GHz 连接端监管区解锁 / STA+AP 并发绕过 / 客户端实时 PHY | ❌ | ✅ |

<sub>图例：✅ 支持 · ⚠️ 受厂商 HAL 策略影响有条件开启 · ❌ 不支持</sub>

---

<a id="quick-start"></a>
## 快速上手

### 环境版本兼容范围

| 工具链 | 兼容范围 | 实测版本 / 说明 |
| --- | --- | --- |
| **Rust** | `1.85+`（Edition `2024`） | 实测 `1.99.0`，需安装 `aarch64-unknown-linux-musl` target |
| **Java（Gradle 主线构建）** | `JDK 25` | 实测 OpenJDK `25.0.5`（`app/build.gradle` 要求 `VERSION_25` / `jvmToolchain(25)`） |
| **Java（`./build.sh` & 主机回归脚本）** | `JDK 17 ~ 25` | 统一通过 `javac --release 17` 编译旧版 Java UI、`binderbridge.dex` 与 19 个回归脚本 |
| **Android SDK** | `compileSdk 37.1` / `build-tools 36.0.0+` | 需配置 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir`（产物支持 Android 13+ / `minSdk 33`） |

### 1. 编译 Rust 核心

需要 Linux、Rust `1.85+` 与 `aarch64-unknown-linux-musl` target（`rustup target add aarch64-unknown-linux-musl`）：

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl

# 检查体积并同步到 App 资产目录
wc -c target/aarch64-unknown-linux-musl/release/wifi7core
cp target/aarch64-unknown-linux-musl/release/wifi7core ../app/src/main/assets/wifi7core
```

### 2. 构建 Android App

主线构建需要 **JDK 25** 与本地 Android SDK（配置 `ANDROID_HOME` 或在 `local.properties` 写明 `sdk.dir`）。仓库不自带 `android.jar` / `aapt2` / `r8.jar` 等 SDK 文件，构建脚本会自动从本地 SDK 查找：

```bash
# 跑主机单测、Lint 并打 Release 包
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

# 安装到手机
adb install -r app/build/outputs/apk/release/app-release.apk
```

> [!TIP]
> 跑 19 个主机侧回归脚本：`for s in scripts/test-*.sh; do bash "$s"; done`。
> 如需构建旧版 Java `MainActivity` 兼容包或一键重编 `wifi7core` + `binderbridge.dex`，直接跑 `./build.sh` 即可（会自动复用本地 `ANDROID_HOME` 和 Gradle 缓存）。

<details>
<summary><b>展开查看：<code>wifi7core</code> CLI 直接调用示例</b></summary>

```bash
# 5 GHz 160 MHz + WPA3 + Wi-Fi 7（Shizuku / ADB UID 2000 或 Root 均可）
adb shell /data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --be true

# 独立 6 GHz 320 MHz 热点（仅限 Direct Root UID 0 + 支持 6 GHz 硬件）
adb shell su -c '/data/local/tmp/wifi7core apply --band 6g --width 320 --channel 37 --sec wpa3 --be true'

# 查看实时状态 JSON / 停止热点
adb shell /data/local/tmp/wifi7core status --json
adb shell /data/local/tmp/wifi7core stop
```

完整子命令与退出码见 [CLI 参考](docs/notes/CLI.md)。

</details>

---

<a id="structure"></a>
## 仓库结构与文档导航

### 仓库结构

```text
wifi7hotspot/
├── app/                          # Android App（Kotlin Compose + Java 兼容层）
│   ├── src/main/java/.../ui/     # Compose 主题、FloatingDock、SignalHero、三页界面
│   ├── src/main/assets/          # wifi7core、binderbridge.dex、兼容脚本
│   ├── src/main/res/             # 中英资源、ColorOS ART+ 自适应图标
│   └── src/test/java/            # Kotlin / Java 单元测试
├── rust/wifi7core/               # Rust 原生核心
├── binderbridge/                 # binderbridge.dex 源码与测试
├── scripts/                      # 19 个主机回归脚本 + Android SDK 查找脚本
├── tools/                        # 图标生成脚本、原版 1.0.0 共存工具与 phy120-mlo 研究工具
├── docs/                         # 文档与实验记录
├── LICENSE                       # MIT 开源协议
└── build.sh                      # 旧版 Java UI / 核心重编译脚本
```

### 相关文档

| 主题 | 文档入口 |
| --- | --- |
| 系统架构、数据流与跨芯片适配 | [系统架构文档](docs/ARCHITECTURE.md) |
| 2026-11-29 工具链升级与合规整理记录 | [2026-11-29 阶段报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261129.md) |
| 2026-11-28 6 GHz 修复与安全隔离记录 | [2026-11-28 阶段报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) |
| 多射频双频并发禁用原因 | [多射频禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| 从零看懂本项目 | [项目读本](docs/GUIDE.md) |
| 各功能实测状态对照 | [能力矩阵](docs/notes/CAPABILITY-MATRIX.md) |
| 版本记录与接手说明 | [项目接手说明](docs/PROJECT-STATUS.md) · [时间线](docs/notes/TIMELINE.md) |
| `wifi7core` 命令行参数 | [CLI 参考](docs/notes/CLI.md) |
| 早期旧文档勘误 | [阅读须知](docs/notes/READ-FIRST.md) |
| 代码规范与安全约束 | [代码规范与安全红线](docs/CODING-STANDARDS-AND-SECURITY.md) |
| 开发与提交说明 | [贡献指南](docs/CONTRIBUTING.md) |
| 全部文档索引 | [文档导航](docs/README.md) · [任务文档索引](docs/tasks/README.md) |

---

<a id="faq"></a>
## 常见问题

<details>
<summary><b>1. 会修改系统分区或影响手机 OTA 吗？</b></summary>

不会。驱动参数和 `WCNSS_qcom_cfg.ini` 覆盖都在内存中用 `tmpfs` bind-mount 完成，**不改动 `/vendor`、`/odm`、`/persist` 等持久分区**；关掉热点或重启手机就恢复原厂状态。

</details>

<details>
<summary><b>2. 为什么没有 Root（仅 Shizuku / UID 2000）时看不到 6 GHz 或 STA+AP 并发选项？</b></summary>

考虑到不同国家/地区的无线电法规以及系统权限限制，独立 6 GHz 热点、连接端监管区解锁和 STA+AP 并发绕过都需要重载内核驱动和访问 Root 私有目录（`UID 0`）。为避免 Shizuku（`UID 2000`）或 6 GHz 监管区用户误点无效开关，没检测到 Root 时界面会自动隐藏这些选项，只保留当前能用的 `2.4 / 5 GHz`。

</details>

<details>
<summary><b>3. 为什么双频并发热点和 AP MLO 目前不能用？</b></summary>

- **AP MLO（同 MLD 双链路）**：在 `PHY120` 上实测发现高通驱动里的 `wlan_hdd_cfg80211_add_intf_link` 是空实现，第二条链路无法加入同一个 MLD。
- **多射频双 AP 并发**：虽然已经做了无网桥 L3 双子网原型，但在客户端稳定握手之前先用开关 `MULTI_RADIO_FEATURE_ENABLED = false` 关掉了，具体见 [多射频禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md)。

</details>

---

<a id="compliance"></a>
## 合规声明、开源协议与商标免责声明

> [!WARNING]
> **无线电监管合规声明（Radio Regulatory Notice）**：6 GHz 频段（5925–7125 MHz）及部分 5 GHz DFS 信道在不同国家/地区受无线电管理法规约束；本应用内置合规风险提示与显式确认弹窗，不会静默篡改设备监管配置。**本项目仅供有合法授权地区及个人技术研究使用，使用者自行遵守当地无线电法规。**（*For personal technical research and lawfully authorized jurisdictions only. Users are solely responsible for complying with local radio spectrum regulations.*）

- **不改持久分区**：所有射频与驱动调优均在内存中生效，**不修改系统或 vendor 持久分区**，重启设备后恢复默认状态。
- **开源协议与第三方依赖**：本项目源码基于 [**MIT License**](LICENSE) 开源；仓库不随源码再分发 Google Android SDK 二进制（如 `android.jar`、`aapt2`、`d8`），相关工具由本机 Android SDK 自动提供。应用图标基于 Android 机器人形象改编，遵循 [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) 署名要求。
- **商标免责声明（Trademark Disclaimer）**：**本项目为独立开源项目，与 OPPO、一加、高通（Qualcomm）及 Wi-Fi Alliance 无官方关联。**文中提及的厂商、产品与标准名称仅用于兼容性说明，其商标权归各自权利人所有。

---

<div align="center">
  <sub><a href="#toc">回到目录</a></sub>
</div>
