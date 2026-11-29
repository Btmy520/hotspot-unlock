# hotspot unlock

**面向 OPPO / 一加等高通旗舰机的 Wi-Fi 7 热点调优与 6 GHz 解锁工具：Jetpack Compose (Material 3 Expressive) Android App + 零运行时 Rust 原生核心，免刷机、不改系统分区、可校验地控制 2.4 / 5 / 6 GHz 热点频宽、信道、加密与并发策略。**

当前版本：**`1.10.0` / `versionCode 13`**（开发分支：`dev`） · 应用名 `hotspot unlock` · 包名 `com.btmy.wifi7hotspot` · 核心 CLI `wifi7core`。

> **先看真实能力边界，再看功能列表。**
> 2.4 / 5 GHz（最高 160 MHz）、三安全模式、Root 独立 6 GHz（最高 320 MHz + 内置单播 DHCP）、Root STA+AP 并发绕过、无 Root 动态界面收缩与 Root 运行时安全隔离均已在 `PHY120` 落地；
> **多射频双频并发（2.4+5 / 2.4+6 / 5+6 GHz）当前处于门禁关闭状态，AP MLO / HBS 双链路聚合尚未实现。**
> 完整证据分级见 [能力矩阵](docs/notes/CAPABILITY-MATRIX.md)，历史结论校正见 [阅读须知](docs/notes/READ-FIRST.md)。

---

## 当前能力状态

| 模块 / 能力 | 权限要求 | 当前状态 | 说明 |
|---|---|---|---|
| **Jetpack Compose MD3E 界面** | 任意 | ✅ 已上线 | Material 3 Expressive `1.5.0` 三页布局（Dashboard / Profiles / Settings）、严格对齐 `FloatingToolbarDefaults` 的 Classic / Arc 双胶囊导航（27 精选图形 + 2D 面积质心旋动）、大屏 Rail、中英双语（683/683 键） |
| **动态 Root 权限界面收缩** | 无 Root / Shizuku | ✅ 已验证 | 无已验证 Root 时，频段胶囊自动收缩为 **`2.4 / 5 GHz`**，自动隐藏 6 GHz 监管区解锁、STA+AP 并发绕过及 Wi-Fi 6E 选项 |
| **2.4 / 5 GHz 热点与 160 MHz** | Shizuku / Root | ✅ 可用 | 经 `binderbridge.dex` 提交，启动后连续两次采样核对真实频段与频宽，不符即报失败 |
| **5 GHz 显式主信道 + 160 MHz** | Root（推荐） | ⚠️ 有条件 | Root 下经 `hostapd` CSA 修正可保持 160 MHz（36/40/48 已实测）；Shizuku UID 2000 可能被厂商 HAL 覆盖 |
| **独立 6 GHz 热点（最高 320 MHz）** | Direct Root (`UID 0`) | ✅ 已验证 | 内存 `tmpfs` 覆盖 `WCNSS_qcom_cfg.ini` + 原厂 `hostapd` 直接发射 + 内置单播 DHCP（`192.168.60.1/24`）+ NAT 转发，免刷机重启即还原 |
| **6 GHz 连接端监管区解锁** | Direct Root (`UID 0`) | ✅ 可用 | 内存中解锁 Band 4 6 GHz 扫描与连接，支持启动时自动应用与恢复默认 |
| **STA+AP 并发限制绕过（实验）** | Direct Root (`UID 0`) | ⚠️ 实验可用 | 内存注入 `gWlanMccToSccSwitchMode=0`、`enable_sbs=1`、`g11dSupportEnabled=0`，在 `PHY120` 上已实测 `wlan0` + `swlan0` (6G 320MHz) 并发 |
| **WPA2-PSK / WPA2-WPA3 / WPA3-SAE** | Shizuku / Root | ✅ 可用 | 严格区分 Android security `1 / 2 / 3`，6 GHz 强制纯 WPA3-SAE + PMF |
| **客户端实时 PHY 采样** | Direct Root (`UID 0`) | ⚠️ 只读实测 | 经 netlink / QCA 采集客户端实际最近帧速率（非吞吐量）；无客户端时明确显示 2×2 理论估算 |
| **Root 运行时安全隔离** | Direct Root (`UID 0`) | ✅ 已加固 | 6 GHz 守护脚本与配置已迁移至 `0700 root:root /dev/hu6g_rt`，`.ko` / `.ini` 路径实施 `dm-verity` 白名单校验 |
| **多射频双频并发（双 AP）** | Direct Root (`UID 0`) | ⏸️ 已暂缓关闭 | 代码保留在 `MULTI_RADIO_FEATURE_ENABLED = false` 门禁之后，详见 [禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| **AP MLO / HBS（同 MLD 双链路）** | Direct Root (`UID 0`) | ❌ 未实现 | 单链路 MLD 有研究证据，但高通驱动 `wlan_hdd_cfg80211_add_intf_link` 为空实现阻断第二条链路 |

---

## 系统架构一览

```text
ComposeMainActivity (Jetpack Compose · Material 3 Expressive)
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

完整的五层架构图、数据流、安全边界、跨芯片（高通 / 联发科 / 博通）适配模型及 ADR 决策记录，请参阅 [**系统架构文档（docs/ARCHITECTURE.md）**](docs/ARCHITECTURE.md)。

---

## 仓库结构

```text
wifi7hotspot/
├── app/                          # Android App（Kotlin Compose MD3E + Java 特权/历史兼容层）
│   ├── src/main/java/.../ui/     # Compose 主题、组件、FloatingDock、SignalHero、三页界面
│   ├── src/main/assets/          # wifi7core (879 KB)、binderbridge.dex (81 KB)、兼容脚本
│   ├── src/main/res/             # 中英对称资源（各 683 键）、ColorOS ART+ 自适应图标
│   └── src/test/java/            # 7 个 Kotlin + 20 个 Java 主机侧单元测试（64 项 Gradle 单测 + 19 个主机脚本）
├── rust/wifi7core/               # Rust Edition 2024 静态原生核心（domain / orchestrator / vendor / exec，100% 双语 API 文档）
├── binderbridge/                 # binderbridge.dex 源码与单元测试
├── scripts/                      # 19 个无设备主机侧回归脚本 + Android SDK 自动解析器
├── tools/                        # 图标生成脚本、原版 1.0.0 共存构建器与 phy120-mlo 研究工具（不含第三方 SDK 二进制）
├── docs/                         # 完整文档体系（架构、指南、能力矩阵、CLI、全部任务报告）
├── LICENSE                       # MIT 开源协议
├── app/build.gradle              # 主线构建（AGP 9 + Compose + R8 Release）
└── build.sh                      # 兼容旧版 Java UI / 核心重编译的一键脚本（自动复用本地 ANDROID_HOME）
```

---

## 快速开始

### 1. 编译 Rust 核心与运行质量门禁

前置条件：Linux、Rust 工具链 + `aarch64-unknown-linux-musl` target。

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test -- --test-threads=4
cargo build --release --target aarch64-unknown-linux-musl
# 校验体积门禁（必须 <= 880,000 字节）并更新资产：
wc -c target/aarch64-unknown-linux-musl/release/wifi7core
cp target/aarch64-unknown-linux-musl/release/wifi7core ../app/src/main/assets/wifi7core
```

### 2. 构建 Android App（Compose MD3E Release）

前置条件：JDK 25、Android SDK（`ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir`）。仓库不随源码再分发 `android.jar` / `aapt2` / `r8.jar` 等 Google Android SDK 第三方二进制，Gradle 与主机脚本均自动解析本地 SDK。

```bash
# 运行全部主机侧单元测试、NewApi Lint 并打 R8 Release 包（自带调试签名）
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

# 通过 ADB 直接安装
adb install -r app/build/outputs/apk/release/app-release.apk

# （可选）若需与历史 uber-apk-signer 调试签名保持一致以原地覆盖升级，可使用本机下载的 uber-apk-signer：
# java --enable-native-access=ALL-UNNAMED -jar /path/to/uber-apk-signer.jar \
#   --apks app/build/outputs/apk/release/app-release.apk \
#   --out app/build/outputs/apk/release-signed \
#   --allowResign
```

> 如需构建旧版 Java `MainActivity` 兼容包或一键重编 `wifi7core` + `binderbridge.dex`，可执行 `./build.sh`（自动从本地 `ANDROID_HOME` 解析 `android.jar`、`aapt2`、`d8.jar`、`zipalign` 与 `apksigner`）。

### 3. CLI 直接调用示例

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

---

## 文档导航

| 主题 | 文档入口 |
|---|---|
| 系统架构、数据流、安全模型与 ADR | [系统架构文档](docs/ARCHITECTURE.md) |
| 全栈升级、MD3E 27 图形与开源合规里程碑（2026-11-29） | [2026-11-29 里程碑报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261129.md) |
| 6 GHz 稳定性、安全加固与射频技术纪要（2026-11-28） | [2026-11-28 会话成果报告](docs/tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) |
| 多射频双频并发暂缓与门禁说明 | [多射频禁用说明](docs/tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| 项目全貌与新手读本 | [项目读本](docs/GUIDE.md) |
| 当前能力 × 权限 × 证据分级 | [能力矩阵](docs/notes/CAPABILITY-MATRIX.md) |
| 版本演进与接手基线 | [项目接手说明](docs/PROJECT-STATUS.md) · [时间线](docs/notes/TIMELINE.md) |
| CLI 全部子命令与参数 | [CLI 参考](docs/notes/CLI.md) |
| 历史旧结论排雷与证据原则 | [阅读须知](docs/notes/READ-FIRST.md) |
| 文档总索引与维护约定 | [文档导航](docs/README.md) · [任务文档索引](docs/tasks/README.md) |
| 代码规范与安全红线（S1–S10） | [代码规范与安全红线](docs/CODING-STANDARDS-AND-SECURITY.md) |
| 参与开发与提交流程 | [贡献指南](docs/CONTRIBUTING.md) |

---

## 兼容性、合规声明与开源协议

- **目标验证设备**：OPPO Find X7 Ultra（`PHY120`，Snapdragon 8 Gen 3 / FastConnect 7800，Android 16 / ColorOS）。高通 `qcacld-3.0` 驱动动态发现逻辑兼容同家族芯片（如 FastConnect 7900 `peach_v2`），但跨机型仍需实机验证。
- **无线电监管合规声明（Radio Regulatory Notice）**：
  - 6 GHz 频段（5925–7125 MHz）及部分 5 GHz DFS 信道在不同国家/地区受无线电管理法规约束；本应用内置合规风险提示与显式确认弹窗，绝不静默篡改设备监管配置。
  - **本项目仅供有合法授权地区及个人技术研究使用，使用者自行遵守当地无线电法规。**（*For personal technical research and lawfully authorized jurisdictions only. Users are solely responsible for complying with local radio spectrum regulations.*）
- **无持久分区修改**：本项目所有射频/驱动调优均在内存中运行，**不修改系统或 vendor 持久分区**，重启设备后全部恢复原厂默认状态。
- **开源协议与第三方依赖声明**：本项目源码基于 [**MIT License**](LICENSE) 开源；本仓库不随源码再分发 Google Android SDK 二进制（如 `android.jar`、`aapt2`、`d8`），相关工具由开发者本机 Android SDK 自动提供。
- **商标免责声明（Trademark Disclaimer）**：**本项目为独立开源项目，与 OPPO、一加、高通（Qualcomm）及 Wi-Fi Alliance 无官方关联。**文中提及的厂商、产品与标准名称仅用于兼容性说明，其商标权归各自权利人所有。
