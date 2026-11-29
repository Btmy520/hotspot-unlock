# 项目读本：从零理解 hotspot unlock

> 这是一份**写给人看的**项目读本，不是任务书，也不是验收报告。
> 它回答五个问题：这是什么、现在能做什么、为什么这样设计、怎么跑起来、接下来该看哪份文档。
> 代码或设备状态变化时，请直接修改本文；修改前先读 [文档导航](README.md) 的维护约定。

- 最后校对：**2026-11-28**，对应 App **`1.10.0`** / versionCode `13`，分支 `dev`（Compose MD3E 正式入口）
- 当前测试设备：OPPO Find X7 Ultra（PHY120），Android 16 / ColorOS
- 系统架构全景：[架构文档](ARCHITECTURE.md)；本轮成果：[2026-11-28 会话报告](tasks/reports/REPORT-SESSION-SUMMARY-20261128.md)；逐轮证据：[任务索引](tasks/README.md)

---

## 1. 一分钟认识这个项目

`hotspot unlock` 是一个给 OPPO / 一加等高通旗舰机用的**Wi-Fi 7 热点调优与 6 GHz 解锁工具**。它由两部分核心组成：

1. **Android App**（`app/`）：Kotlin Jetpack Compose + Material 3 Expressive 现代三页界面（保留旧版 Java `MainActivity` 兼容 `build.sh`），负责频段/频宽/信道/加密配置、启停热点、频谱可视化与权限管理。
2. **`wifi7core`**（`rust/`）：约 880 KB（实测 879,912 B）的 Rust 静态 ARM64 二进制，负责全部射频参数校验、编排、厂商适配、状态解析，以及 6 GHz 独立热点所需的原生单播 DHCP 服务端。它既能被 App 调用，也能在 `adb shell` 里单独跑。

App 本身没有系统权限。真正的特权操作通过两条通道之一执行：

- **Shizuku / ADB（UID 2000）**：免 Root，支持 2.4 / 5 GHz 热点控制与自动 ACS；无 Root 时 App 自动隐藏 6 GHz 与所有 Root 专属选项。
- **Direct Root（UID 0）**：额外解锁 5 GHz 显式信道 CSA 修正、独立 6 GHz（最高 320 MHz + 内置单播 DHCP）、连接端 6 GHz 监管区解锁、实验性 STA+AP 并发绕过及客户端实测 PHY。

一句话：**它在不刷机、不改系统分区的前提下，把厂商藏在 Framework / 驱动背后的射频能力以可校验、内存覆盖、重启即还原的方式安全释放出来。**

---

## 2. 当前到底能做什么（先看这张表）

| 能力 | 状态 | 说明 |
|---|---|---|
| 2.4 / 5 GHz 热点启停与 160 MHz | ✅ 可用 | 经 `binderbridge.dex` 提交，启动后连续两次采样核对真实频段与频宽 |
| 5 GHz 显式主信道 + 160 MHz | ⚠️ Root 可用 | PHY120 上 UID 2000 可能被固件覆盖；Root 模式用 `hostapd` CSA 修正（36/40/48 实测保持 160 MHz） |
| 独立 6 GHz 热点（最高 320 MHz） | ✅ Root 可用 | 内存 `tmpfs` 覆盖 `WCNSS_qcom_cfg.ini` + 原厂 `hostapd` + 内置单播 DHCP + NAT，运行时隔离于 `0700 /dev/hu6g_rt` |
| 6 GHz 连接端解锁 / STA+AP 并发绕过 | ✅ / ⚠️ Root | 均在内存中生效，重启自动还原；并发绕过已在 PHY120 实测 `wlan0` + `swlan0` (6G 320MHz) 并发 |
| 无 Root 动态界面收缩 | ✅ 可用 | Shizuku / 无 Root 下频段自动收缩为 `2.4 / 5 GHz` 两段胶囊，自动隐藏 6G / 并发绕过 / Wi-Fi 6E |
| WPA2-PSK / WPA2-WPA3 / WPA3-SAE | ✅ 可用 | 明确区分 Android security `1 / 2 / 3`，6 GHz 强制纯 WPA3-SAE + PMF |
| Wi-Fi 7（802.11be / EHT）请求位 | ✅ 可下发 | 真实协议与速率仍以客户端实测 PHY 为准，不以理论峰值冒充实测吞吐 |
| 客户端实时 PHY 卡片 | ⚠️ 仅 Root | 经 netlink/QCA 读取真实最近帧速率（非吞吐量），无客户端时标注理论估算 |
| 空闲自动关闭 / 检查点 / 闲置事务 | ✅ / ⚠️ | CLI 与旧版调试面板完整可用；检查点与 keep 事务真机通过 |
| 多射频双频并发（双 AP） | ⏸️ 已关闭 | 代码位于 `MULTI_RADIO_FEATURE_ENABLED = false` 休眠门禁后，详见 [禁用说明](tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| AP MLO / HBS（同 MLD 双链路） | ❌ 未实现 | 单链路 MLD 研究已通，第二链路被 QCA `wlan_hdd_cfg80211_add_intf_link` 空实现阻断 |

> 完整分层架构见 [ARCHITECTURE.md](ARCHITECTURE.md)，逐项证据见 [能力矩阵](notes/CAPABILITY-MATRIX.md)。

---

## 3. 为什么会有这个项目

### 3.1 厂商默认策略限制

ColorOS 默认把热点限制在较保守的频宽/信道组合。项目最初的目标是：在**不刷机、不改系统分区**的前提下，请求 5 GHz 160 MHz、Wi-Fi 7 EHT 和更合适的加密方式。

关键点：**"160 MHz" 和 "主信道" 是两个独立要求。**

- 36/40/44/48 是主信道号，同属 36～64 的连续 160 MHz 块，中心信道 50。
- 请求 160 MHz 不代表系统一定给你 160 MHz；PHY120 上直接 `setChannel(40)` 后实测运行宽度曾只有 20 MHz。
- 厂商 HAL 可能把"单候选 ACS"替换成自己的频段范围，所以 Root 模式启动后还要用 hostapd `CHAN_SWITCH` 再修正一次。

### 3.2 Wi-Fi 7 的"请求"不等于"运行"

802.11be、4096-QAM、EHT 都是**能力/配置位**。打开它们只说明配置意图下发了；真实协议、MCS、频宽要由客户端关联后的 PHY 证据确认。README 里出现过的 "2882 Mbps" 是 2×2 / 160 MHz / 4096-QAM 的**理论峰值**，不是本项目测到的吞吐。

### 3.3 MLO / HBS 为什么这么难

AP 侧 MLO（Multi-Link Operation）需要：

1. Framework 允许创建多个 link；
2. hostapd 愿意把两个 link 放进同一个 AP MLD；
3. 厂商驱动为第二个 link 分配**不同的 vdev**，并允许并发；
4. 固件/硬件真的支持双频或同频并发（HBS / SBS）。

PHY120 的现状是：第 1～2 步在原生实验里能走通一条链路，但第二条 `START_AP` 到达 QCA 后仍复用第一个 vdev，被"已有 beacon"检查拒绝（`-114`）；两个独立 AP 的对照又都落在 36 信道。也就是说，**问题不在"App 没做开关"，而在驱动/固件生命周期还没闭合**。详见 [MLO 运行时报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md) 和 [MLO 激活报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md)。

---

## 4. 运行时架构

```text
┌─────────────────────────────────────────────────────────────┐
│ App UI（Java, API 29+, MD3）                                 │
│ MainActivity + 各 Panel/Report/State 类                      │
│ 只做渲染、交互、轮询；参数校验与状态解析在 Rust 侧            │
└───────────────┬─────────────────────────────────────────────┘
                │ 调用 assets/wifi7core（JSON/CLI）
┌───────────────▼─────────────────────────────────────────────┐
│ wifi7core（Rust, aarch64-musl 静态 ELF）                     │
│ domain/        频段、频宽、加密、信道表、策略、事务协议       │
│ orchestrator/  apply/stop/status/channels/clients/诊断/事务   │
│ vendor/        OPPO(ColorOS) / 高通通用适配                   │
│ exec/          Shell / ADB / Netlink / hostapd 控制           │
└───────────────┬─────────────────────────────────────────────┘
                │ 序列化 BridgeRequest(JSON)，拉起 dex
┌───────────────▼─────────────────────────────────────────────┐
│ binderbridge.dex（Java, app_process）                        │
│ 反射 ServiceManager / IWifiManager / ITetheringConnector     │
│ 复制 SoftApConfiguration → 修改 → set → stop/start → 读回    │
└───────────────┬─────────────────────────────────────────────┘
                │ Binder
┌───────────────▼─────────────────────────────────────────────┐
│ Android Framework → 厂商 Wi-Fi HAL → 驱动 → 射频             │
└─────────────────────────────────────────────────────────────┘
```

### 4.1 为什么是 Java + Rust + dex 三层

- **Rust 做核心**：零 ART 启动开销、单文件部署、可在 PC 上跑同一套逻辑；领域规则用类型和表驱动，避免散落的 `if`。
- **dex 做胶水**：Rust 不能直接调 Android Framework 的隐藏 Binder API；手写 Parcel 跨版本极脆弱，所以把反射和 Parcel 往返集中在一个小 dex 里。
- **App 只做表现层**：UI 不保留第二份信道表，避免"界面显示"和"实际提交"不一致。

### 4.2 两条执行通道

| 通道 | 身份 | 能做什么 | 不能做什么 |
|---|---|---|---|
| Shizuku | UID 2000 | 能力查询、自动 ACS、标准 Framework 提交、状态读取 | 访问 hostapd 控制套接字；固件忽略显式信道时无法修正 |
| Root | UID 0 | 上述全部 + hostapd CSA 修正 + 6 GHz 门禁 + 受控诊断/研究入口 | 不自动等于固件/硬件支持 6 GHz、MLO、HBS |

`--adb` 是 PC 侧远程驱动模式；对需要 Root 的命令，核心会明确拒绝，不会"悄悄提权"。

### 4.3 启动后到底谁说了算

`apply` 不是"发一条命令就成功"，而是一条有反馈的流水线：

1. 参数归一化与校验（6 GHz 强制 WPA3 等）；
2. 厂商适配器 `pre_configure`（ColorOS 的 160 MHz 调试开关）；
3. 规划信道 + 与设备 SAP 能力求交；
4. 构造完整配置，桥接层复制旧配置、清空旧 ACS 限制、写入请求；
5. 停止旧热点、启动新热点；
6. Root 模式下等 ACS 起来后发 CSA 修正；
7. **连续两次采样**核对频段、主信道、频宽；不符返回非零并报告实测值。

预算：App 内普通命令 30 秒、apply 210 秒；启动后的射频核对 90 秒。雷达/系统事件之后仍可能合法换频，这不是"永久锁频"。

更完整的模块职责见 [ARCHITECTURE.md](ARCHITECTURE.md)。

---

## 5. 代码地图

```text
wifi7hotspot/
├── app/                         # Android App（Java，无第三方 UI 库）
│   ├── src/main/java/...        # 40 个类：MainActivity + 面板/报告/状态模型
│   ├── src/main/res/            # 布局、MD3 颜色、中英各 452 条字符串
│   ├── src/main/assets/         # wifi7core ELF、binderbridge.dex、兼容 shell
│   └── src/test/java/...        # 18 个主机侧 Java 测试类
├── rust/
│   ├── wifi7core/src/
│   │   ├── domain/              # 纯领域：Band/Bandwidth/Security/Channel/Profile/事务协议
│   │   ├── orchestrator/        # 用例：apply/stop/status/channels/clients/诊断/检查点/事务
│   │   ├── vendor/              # OPPO、QCA、通用高通适配器（有序注册表）
│   │   ├── exec/                # Shell/ADB/Netlink/hostapd 控制执行器
│   │   ├── status.rs            # dumpsys wifi 解析
│   │   └── i18n.rs              # CLI 中英文案
│   └── wifi7core/tests/         # CLI 集成测试 + 真实脱敏 fixture
├── binderbridge/                # dex 源码：Binder/Parcel/配置事务/检查点
├── tools/                       # 免安装构建工具链 + 研究工具 + 原版共存构建器
├── scripts/                     # 18 个主机侧回归脚本（不碰设备）
├── docs/                        # 文档体系（入口见 docs/README.md）
├── build.sh                     # 一键构建/签名/安装
└── hotspot-unlock.apk           # 构建产物（未提交）
```

几个容易混淆的点：

- **主线构建使用 Gradle（`./gradlew :app:assembleRelease`）**，编译 Kotlin Compose MD3E 正式入口 `ComposeMainActivity`（如需复用历史 `uber-apk-signer` 调试签名可另行调用本机 `uber-apk-signer`）；旧版 `./build.sh` 仍保留用于兼容 Java `MainActivity` 及一键重编 `wifi7core` / `binderbridge.dex`，并自动从本机 `ANDROID_HOME` 解析 SDK 工具，不再随仓库分发 `android.jar` 等第三方二进制。
- **`app/src/main/assets/wifi7core` 和 `binderbridge.dex` 是随仓库跟踪的自研原生资产**，体积门禁 `wifi7core ≤ 880,000` 字节（当前 `879,704 B`，Rust Edition `2024`；`binderbridge.dex` `81,148 B`）；修改 Rust/Bridge 源码后需同步重编并提交。
- **`scratch/` 是本地忽略的研究残留**，已加入 `.gitignore`，不进入版本库。
- **`tools/research/phy120-mlo/` 是研究原型**，不是 App 的激活后端；里面的 runner 有严格的操作边界。

---

## 6. 构建与安装

### 6.1 前置条件

- Linux 主机
- **JDK 25**（Gradle 9.9.3 + AGP 9.5.3 + Kotlin 2.4.21 主线构建，同时兼容 `./build.sh` 与 19 个主机回归脚本的 `--release 17` 编译）
- Android SDK（`ANDROID_HOME` 或 `local.properties`）与 Rust Edition `2024` 工具链 + `aarch64-unknown-linux-musl` target
- 已安装 `adb`（仅安装到手机时需要）

### 6.2 构建 Compose Release APK（主线推荐）

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
# 如需使用本机下载的 uber-apk-signer 保持历史调试签名一致：
# java --enable-native-access=ALL-UNNAMED -jar /path/to/uber-apk-signer.jar \
#   --apks app/build/outputs/apk/release/app-release.apk \
#   --out app/build/outputs/apk/release-signed \
#   --allowResign
```

### 6.3 兼容脚本与核心体积门禁

```bash
./build.sh              # 编译旧版 Java UI + 重编 wifi7core & binderbridge.dex
./build.sh --install    # 构建并通过 adb 安装
```

`build.sh` 自动从本机 `ANDROID_HOME` 与 Gradle 缓存解析 `android.jar` / `aapt2` / `d8.jar` / `zipalign` / `apksigner` 及 Shizuku AAR，并交叉编译 `wifi7core`，**超过 880,000 字节直接失败**（当前 **879,704 / 880,000 字节**，余量 296 字节）。改动核心代码前请评估体积预算。

### 6.4 只跑核心

```bash
cd rust
cargo build --release --target aarch64-unknown-linux-musl
# 产物：rust/target/aarch64-unknown-linux-musl/release/wifi7core
```

---

## 7. 怎么用

### 7.1 手机 App

主界面从上到下：

1. **权限卡**：Shizuku 状态 / Root 状态；6 GHz 是否可用。
2. **射频表单**：频段、频宽、主信道、安全模式、Wi-Fi 7 开关；点 "Apply RF & Start Hotspot" 才提交草稿。
3. **运行状态卡**：系统报告的运行状态、当前频段/信道/频宽、客户端 PHY。
4. **调试与诊断**（默认折叠）：能力查询、AP 链路快照、MLO 诊断/实验、配置检查点、闲置事务、日志复制。

界面语言支持"跟随系统 / 中文 / English"，只改 App 自己的语言，不改手机系统语言。

### 7.2 常用 CLI

核心部署后（App 会自动同步，也可手动 `adb push` 到 `/data/local/tmp/`）：

```bash
# 5 GHz 160 MHz + WPA3 + Wi-Fi 7
adb shell /data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --be true

# 指定主信道 36（PHY120 需 Root 才能保持 160 MHz）
adb shell su -c '/data/local/tmp/wifi7core apply --band 5g --width 160 --channel 36 --sec wpa3'

# 停止 / 查询
adb shell /data/local/tmp/wifi7core stop
adb shell /data/local/tmp/wifi7core status --json

# 规划信道（不写配置）
adb shell /data/local/tmp/wifi7core channels --band 5g --width 160 --json

# 空闲策略（读 / 写）
adb shell /data/local/tmp/wifi7core idle-timeout status --json
# 打开并设 10 分钟；省略 --timeout-ms 表示保留当前时长，-1 表示系统默认
adb shell su -c '/data/local/tmp/wifi7core idle-timeout set --enabled true --timeout-ms 600000 --json'

# 只读诊断（Root）
adb shell su -c '/data/local/tmp/wifi7core capabilities --json'
adb shell su -c '/data/local/tmp/wifi7core links --json'
adb shell su -c '/data/local/tmp/wifi7core mlo-diagnostics --json'
```

完整命令与参数见 [CLI 参考](notes/CLI.md)，或直接 `wifi7core --help` / `wifi7core <cmd> --help`。

### 7.3 兼容旧脚本

`assets/wifi7.sh` 是薄壳，兼容 `160m`、`5g`、`6g`、`stop`、`status` 等老参数；它最终仍调用 `wifi7core`。注意：旧 `antisleep` / `watchdog` 命令已弃用，不会改策略。

### 7.4 原版 1.0.0 共存包

`tools/legacy-coexist/` 可以从接手前的原 APK 生成独立包 `com.btmy.wifi7hotspot.legacy`（显示名 "Wi-Fi7 原版 1.0"），用于 A/B 对照。它与当前包资产名、桥接路径独立，不会覆盖当前 App。来源哈希固定，构建器有 12 项回归。详见 [共存报告](tasks/reports/REPORT-LEGACY-COEXIST-20261024.md)。

---

## 8. 验证与测试

### 8.1 Rust 门禁

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
cargo build --release --target aarch64-unknown-linux-musl
```

当前 HEAD 实测：**240 项 Rust 测试通过**（214 项库内测试 + 26 项 CLI 集成测试）。

### 8.2 App / Bridge 主机回归

`scripts/` 下有 18 个脚本，全部是**主机侧**测试，不需要手机、不改射频：

```bash
for f in scripts/test-*.sh; do
  echo "== $f"
  bash "$f" || break
done
```

覆盖：权限状态、状态卡、频道显示、能力/链路/MLO 诊断、闲置策略、检查点、配置事务、语言、安全类型、真实 Parcel 事务与故障注入等。

### 8.3 真机验证不是自动的

- 主机测试通过 ≠ 真机射频通过。
- 每次真机实验都应在报告里写清：设备、构建、权限、前后配置、实际采样、恢复结果。
- 设备实验需要用户当次授权；历史任务书的授权**不会自动恢复**。

### 8.4 证据分级

本项目最容易犯的错，是把"配置请求成功"写成"功能已实现"。读任何报告时先分辨：

| 级别 | 含义 | 例子 |
|---|---|---|
| L0 配置意图 | App/CLI 接受参数 | JSON 里有 `width: 160` |
| L1 Framework 接受 | Binder 调用返回成功 | `setSoftApConfiguration` 返回 0 |
| L2 运行快照 | `dumpsys`/状态查询显示运行值 | 5000 MHz / 160 MHz |
| L3 驱动/内核 | netlink、hostapd、kprobe 观察到真实链路 | `MLO_LINKS` 有 link0 |
| L4 对端证据 | 客户端关联、协商速率、吞吐、互联网 | 电脑显示 2882 Mbps 并能跑流 |

---

## 9. 能力边界与证据等级

### 9.1 已实现且验证较充分

- 5 GHz 自动/指定信道启动，带两次采样核对；
- 三安全模式写入与读回（1.9.0，PHY120 实机 Binder 验证）；
- 空闲自动关闭的读取/保存/回读，1 分钟到期关闭实测；
- Root 配置检查点：保存、拒绝覆盖、查看、逐字节校验、清除；
- 客户端 PHY 采集（Root，netlink/QCA）；
- 诊断三件套：能力、AP 接口快照、MLO 前提；
- 原版 1.0.0 共存包构建与安装。

### 9.2 实现但验证有限

- 5 GHz 显式主信道 + 160 MHz：PHY120 Root 下 36/40/48 通过，149/161 为 80 MHz；ADB 仍可能被覆盖。
- Root 闲置事务：keep 全流程真机通过；真实开/关与恢复只有主机故障注入证据。
- App 前台交互：多数版本发布时只核对安装与资产哈希，未逐项点按验收。

### 9.3 未实现

- 6 GHz 实际发射（PHY120 SAP 列表为空）；
- AP MLO / HBS 双链路、客户端 MLO；
- App 内的 MLO/HBS 激活按钮；
- Root runtime 迁入可信私有目录（当前仍在 `/data/local/tmp`，shell 可替换）；
- 电脑搜索/握手问题的最终修复。

---

## 10. MLO / HBS 与 6 GHz：现在到底走到哪

### 10.1 MLO 研究时间线（简述）

| 时间 | 结论 |
|---|---|
| 2026-10-11 | 离线可行性、native 材料、能力报告；当时未取得完整运行证据 |
| 2026-10-12 | 实机校正：系统未报告 bridged AP / SoftAP MLO，2882 Mbps 是理论值 |
| 2026-10-19 | 产品移除 2.4+5 GHz 双频入口，避免把"单 AP 回退"当 MLO |
| 2026-10-23 | 定位 hostapd MLD/link-add 路径；V1 `usesMlo`、OEM v9 虚拟设备入口被排除 |
| 2026-10-24 | 原生 hostapd 实际创建单条 36/80 MLD 链路；第二条 link1 仍被驱动拒绝（-114）；双 AP 对照落在同信道；SBS 配置 0→1 只能靠整模块重载读回 |

### 10.2 当前阻断点

1. 同一 netdev 的第二次 `START_AP` 到达 QCA 后仍选第一个 vdev/context，被已有 beacon 检查拒绝；
2. 两个独立 AP 能拿到不同 vdev，但第二个请求的 149 信道被策略改回 36；
3. `enable_sbs` 配置文件可以改成 1，但有效固件位/双高频并发未验证；
4. 共同 AP MLD 的 link 生命周期（创建、成对销毁、失败恢复）没有闭合。

这些都不是"UI 没做"能解决的。在证据闭合前，产品不显示"开启成功"。

给其他 agent 的完整执行方案见 [MLO 射频启动方案](MLO-RF-STARTUP-SOLUTION.md)：包含阶段、决策树、工具、验收门和禁止事项。

### 10.3 6 GHz

- 国行固件受监管/区域码限制，默认不开放；
- 产品只在"直接 Root + READY + UID 0 + 设备 SAP 可用信道非空"时允许请求；
- PHY120 在 2026-10-19 的所有频宽 SAP 6 GHz 列表为空，20 MHz 请求在写入前被拒绝；
- 标准信道表补全 ≠ 设备解锁；Root ≠ 射频能力。

详见 [6 GHz 信道与启动报告](tasks/reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md) 与 [6 GHz 任务书](tasks/briefs/TASK-6GHZ-UNLOCK.md)。

---

## 11. 常见误解（读旧文档前先看）

| 说法 | 实际情况 |
|---|---|
| "实测 2882 Mbps" | 理论峰值。项目没有用吞吐测试证明过；客户端 PHY 卡片显示的是协商/最近帧速率，不是吞吐 |
| "MLO 已经成功" | 只有单链路 MLD 的原生运行证据；双链路、HBS、客户端 MLO 均未成功 |
| "6 GHz 已解锁" | 未发射过；PHY120 的 SAP 6 GHz 能力为空 |
| "BDF/OTP 把硬件锁死了" | 这是历史推断，未被运行证据证明；当前只能说不开放 |
| "ADB 也能锁 160 MHz 主信道" | PHY120 上不能保证；显式主信道被固件覆盖时会失败 |
| "Root 了就什么都能开" | Root 只是执行身份；固件/驱动/硬件仍可能拒绝 |
| "dumpsys 显示 160 MHz 就是成功" | 还要看两次连续样本、客户端关联和实际吞吐 |
| "主机测试全绿就能发版" | 主机测试不碰射频；真机验收是另一条线 |

更多历史结论的失效说明见 [阅读须知](notes/READ-FIRST.md)。

---

## 12. 文档体系：以后往哪写

```text
docs/
├── README.md            # 文档总入口 + 维护约定
├── GUIDE.md             # 本文：人读的项目读本
├── ARCHITECTURE.md      # 架构落地映射与 ADR
├── CONTRIBUTING.md      # 贡献/提交/质量门禁
├── PROJECT-STATUS.md    # 接手基线 + 逐版本状态流水
├── REWRITE_ANALYSIS.md  # 历史技术选型分析（含已过时结论）
├── notes/               # 须知、术语、能力矩阵、CLI、时间线
├── design/              # M3 Expressive 设计规范（前端）
├── logs/                # 长期研究日志（追加式）
├── tasks/
│   ├── README.md        # 48 份任务文档的分类索引
│   ├── briefs/          # 任务书、收束、分析、提案
│   ├── designs/         # 设计与计划
│   ├── reports/         # 逐轮实现/实验报告
│   └── evidence/        # 脱敏机器证据（JSON）
└── history/             # 已被取代但保留原文的交接材料
```

写新文档时：

- **一轮开发/实验 = 一份 REPORT**，放 `tasks/reports/`，文件名带日期；
- 动手前的设计放 `tasks/designs/`，任务授权/边界放 `tasks/briefs/`；
- 长期追加的观察放 `logs/`，不要把所有轮次塞进一份报告；
- 新增/移动文档后更新 [任务索引](tasks/README.md) 和 [文档导航](README.md)；
- 旧结论不要删，加"已被 X 报告取代"的横幅，保留证据链。

---

## 13. 下一步（按当前证据排序）

1. **把 Root runtime 迁出 `/data/local/tmp`**：当前 shell 可替换二进制，属于真实安全缺陷。
2. **验证 SBS 有效位**：配置 0→1 已能读回，但固件 bit26 / 双高频并发还没有独立证据。
3. **定位 149→36 的信道重选**：区分厂商并发策略、当前硬件模式和配置约束。
4. **找共同 AP MLD 的正确入口**：不同 vdev 如何加入同一 MLD，以及成对销毁/失败恢复。
5. **再谈 App 接入**：只有链路生命周期、错误恢复和体积预算都解决后，才加控制入口。
6. **电脑握手问题**：需要独立的客户端/驱动侧对照，不能用后端配置成功代替。

---

## 14. 术语速查

| 术语 | 一句话解释 |
|---|---|
| SAP | SoftAP，手机开的热点接口 |
| ACS | 自动选信道 |
| CSA | Channel Switch Announcement，hostapd 通知客户端换信道 |
| DFS | 雷达频段；160 MHz 块会跨 DFS，启动可能等待 CAC |
| MLO | Multi-Link Operation，多链路聚合 |
| MLD | Multi-Link Device，多链路设备（AP MLD / 非 AP MLD） |
| HBS | Hybrid Band Simultaneous，不同频段同时收发 |
| SBS | Simultaneous Band Simultaneous / 子带并发，本项目里指同频段双路并发策略 |
| SCC / MCC | 同信道并发 / 多信道并发 |
| PSOC | 高通平台策略配置对象 |
| vdev | 驱动里的虚拟设备实例 |
| EHT | 802.11be 的极高吞吐能力 |
| PSC | 6 GHz 的首选扫描信道 |
| Shizuku | 用 ADB 权限运行特权代码的桥 |
| Parcel | Android Binder 的序列化容器 |

更完整的术语表：[notes/GLOSSARY.md](notes/GLOSSARY.md)。

---

## 15. 我该从哪读起

- **第一次接触**：本文 → [ARCHITECTURE.md](ARCHITECTURE.md) → [项目接手说明](PROJECT-STATUS.md)
- **作为维护者**：[维护开发者阅读路线](MAINTAINER-GUIDE.md)（4 小时地图 + 1 周上手）
- **要改代码**：[CONTRIBUTING.md](CONTRIBUTING.md) → `rust/wifi7core/src/` → [任务索引](tasks/README.md) 里对应的设计/报告
- **要做前端**：[M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md) → [项目读本](#4-运行时架构)
- **刚学 Rust**：[Rust 阅读路线](RUST-READING-GUIDE.md)（5 天从 domain 到 apply）
- **要碰设备**：[阅读须知](notes/READ-FIRST.md) → 最近一份相关 REPORT → 确认授权与恢复方案
- **要查历史**：[时间线](notes/TIMELINE.md) → [日志索引](logs/README.md) → [历史材料](history/README.md)
- **只想用**：[第 6 节构建](#6-构建与安装) + [第 7 节使用](#7-怎么用)
