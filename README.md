# hotspot unlock

**给 OPPO / 一加高通旗舰机用的热点调优工具：Android App + Rust 原生核心，免刷机、可校验地调整 5 GHz 频宽、信道、加密与 Wi-Fi 7 配置。**

当前版本 **1.10.0 / versionCode 13**（分支 `dev`）。应用显示名 `hotspot unlock`；目录、包名 `com.btmy.wifi7hotspot` 和 CLI `wifi7core` 保持兼容。

> **先看状态，再看宣传。**
> 5 GHz 160 MHz、三安全模式、空闲自动关闭、Root 诊断/检查点已可用；
> **AP MLO / HBS 未实现，6 GHz 在 PHY120 上无法实际发射，电脑握手问题尚未闭环。**
> 详细能力见 [能力矩阵](docs/notes/CAPABILITY-MATRIX.md)，历史差异见 [阅读须知](docs/notes/READ-FIRST.md)。

---

## 当前状态

| 项目 | 状态 |
|---|---|
| 5 GHz 热点 / 160 MHz 请求 | ✅ 可用；实际宽度以连续两次采样核对，不符即失败 |
| 5 GHz 显式主信道 + 160 MHz | ⚠️ Root 下可保持（hostapd CSA）；ADB/Shizuku 可能被固件覆盖 |
| 2.4 GHz | ✅ 可用 |
| WPA2-PSK / WPA2-WPA3 混合 / WPA3-SAE | ✅ 可用（Android security 1 / 2 / 3） |
| Wi-Fi 7（802.11be）请求 | ✅ 可下发；**运行协议/速率需客户端证据** |
| 空闲自动关闭 | ✅ 读取/保存/回读；1 分钟到期关闭已实测 |
| 客户端实时 PHY | ⚠️ 仅 Root；netlink/QCA 采样，不是吞吐 |
| Root 配置检查点 | ✅ 保存/查看/校验/清除；不自动恢复 |
| Root 闲置开关事务 | ✅ keep 全流程；真实写入/恢复仅主机故障注入证据 |
| 6 GHz 实际发射 | ❌ 尚未实际发射（PHY120 SAP 列表为空） |
| AP MLO / HBS | ❌ 未实现（单链路研究有证据，双链路未成功） |
| 原版 1.0.0 共存包 | ✅ 可独立安装对照 |
| 电脑扫描/握手问题 | ❌ 未闭环 |

> “请求了”≠“实际生效了”。本项目把配置意图、Framework 接受、运行快照、驱动/内核、客户端证据分开记录，详见 [项目读本](docs/GUIDE.md#9-能力边界与证据等级)。

---

## 它解决什么问题

ColorOS 默认把热点限制在较保守的频宽/信道组合。这个项目通过 Shizuku（UID 2000）或 Root（UID 0），在**不改系统分区、不刷机**的前提下：

- 请求 5 GHz 160 MHz，并用 Root hostapd CSA 修正被厂商 HAL 覆盖的主信道；
- 完整区分 WPA2-PSK、WPA2/WPA3 混合、WPA3-SAE；
- 请求 Wi-Fi 7 EHT / 4096-QAM 配置位；
- 读取/保存“无人连接自动关闭”策略；
- 以只读方式诊断能力、AP 接口、MLO 前提与客户端 PHY；
- 对 Root 配置做私密检查点和受保护事务。

### 两个容易误解的技术点

1. **160 MHz 与主信道是两件事。** 36/40/44/48 是主信道，同属 36～64 的 160 MHz 块（中心 50）。请求 160 MHz 不代表系统一定给 160 MHz；PHY120 上直接指定信道曾只得到 20 MHz。
2. **“2882 Mbps”是理论峰值。** 2×2 / 160 MHz / 4096-QAM 的物理层计算值，不是本项目测到的吞吐。Wi-Fi 7 配置位也不等于客户端以 802.11be 关联。

---

## 快速开始

### 构建

前置：Linux、JDK 17、Rust + `aarch64-unknown-linux-musl`。AAPT2 / D8 / 签名工具已内置在 `tools/`，不需要 Android Studio。

```bash
cd wifi7hotspot
./build.sh              # 产物：hotspot-unlock.apk
./build.sh --install    # 构建并通过 adb 安装
```

构建会交叉编译 `wifi7core`，**超过 800000 字节直接失败**（当前 799480）。

### 使用

1. 手机安装 Shizuku 并授权，或用 Root；
2. 打开 App，选择频段/频宽/主信道/安全模式；
3. 点 **Apply RF & Start Hotspot**；
4. 看运行状态卡与调试中心，确认实际生效值。

CLI：

```bash
adb shell /data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --be true
adb shell /data/local/tmp/wifi7core status --json
adb shell /data/local/tmp/wifi7core stop
```

完整命令见 [CLI 参考](docs/notes/CLI.md)。

---

## 架构一览

```text
App UI（Java, MD3）
   │ CLI/JSON
wifi7core（Rust 静态 ELF）
   ├─ domain/        频段、频宽、安全、信道表、事务协议
   ├─ orchestrator/  apply/stop/status/诊断/检查点/事务
   ├─ vendor/        OPPO(ColorOS) / 高通通用适配
   └─ exec/          Shell / ADB / Netlink / hostapd
   │ BinderRequest(JSON)
binderbridge.dex（Java）
   └─ 反射 ServiceManager / IWifiManager / ITetheringConnector
   │
Android Framework → 厂商 HAL → 驱动 → 射频
```

- **Rust 核心**：零 ART 启动、单文件部署、可在 PC 上运行同一套逻辑；
- **dex 胶水**：集中处理隐藏 Binder API 与 Parcel 往返；
- **App 表现层**：不保留第二份信道表，避免 UI 与实际提交不一致。

更多设计决策见 [架构映射](docs/ARCHITECTURE.md)。

---

## 仓库结构

```text
wifi7hotspot/
├── app/                  # Android App（Java + MD3，中英各 452 条文案）
├── rust/wifi7core/       # Rust 核心（domain/orchestrator/vendor/exec）
├── binderbridge/         # binderbridge.dex 源码
├── tools/                # 构建工具链 + 研究工具 + 原版共存构建器
├── scripts/              # 18 个主机侧回归脚本（不碰设备）
├── docs/                 # 文档体系（入口：docs/README.md）
├── build.sh              # 一键构建/签名/安装
└── hotspot-unlock.apk    # 构建产物
```

---

## 文档地图

| 想了解 | 读 |
|---|---|
| 项目全貌、概念、上手 | [项目读本](docs/GUIDE.md) |
| 文档总导航与维护约定 | [文档导航](docs/README.md) |
| 当前基线、逐版本状态 | [项目接手说明](docs/PROJECT-STATUS.md) |
| 架构与 ADR | [架构映射](docs/ARCHITECTURE.md) |
| 改代码 / 提 PR | [贡献指南](docs/CONTRIBUTING.md) |
| 能力 × 证据 × 入口 | [能力矩阵](docs/notes/CAPABILITY-MATRIX.md) |
| CLI 全部命令 | [CLI 参考](docs/notes/CLI.md) |
| 旧结论为什么会坑人 | [阅读须知](docs/notes/READ-FIRST.md) |
| 某个版本/实验做了什么 | [任务索引](docs/tasks/README.md) |
| 长期研究日志 | [日志索引](docs/logs/README.md) |
| 术语 | [术语表](docs/notes/GLOSSARY.md) |
| 历史交接材料 | [历史材料](docs/history/README.md) |

---

## 兼容性与边界

- **目标设备**：OPPO Find X7 Ultra（PHY120）、一加 12 / Ace 3 等 ColorOS 14+ 高通旗舰；其他机型未系统验证。
- **系统**：当前实测为 Android 16；minSdk 29 / targetSdk 34。
- **6 GHz**：受监管/区域码与固件限制，国行默认不开放。产品只在“直接 Root + READY + UID 0 + 设备 SAP 可用信道非空”时允许请求，不自动改国家码。
- **MLO/HBS**：仅 Root 研究，无产品开关；研究成功不等于产品支持。
- **Root runtime**：当前部署在 `/data/local/tmp`，shell 可替换，属于已知安全缺陷，迁移尚未完成。
- **性能数字**：README/旧文档中的 2882 Mbps、冷启动 <5ms 等，部分是理论或历史测量；需要独立复测才能作为当前指标。

---

## 开发

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
cargo build --release --target aarch64-unknown-linux-musl
```

当前：**240 项 Rust 测试通过**；App/Bridge 主机回归 18 个脚本。设计红线、提交规范和每轮交接要求见 [贡献指南](docs/CONTRIBUTING.md)。

---

## 历史说明

项目原名 `wifi7hotspot`，早期文档包含大量“MLO 已打通 / 2882 Mbps 实测 / 6 GHz 硬件锁死”等说法，后来已被实机报告纠正。这些原文保留在 [历史材料](docs/history/README.md) 和旧报告中，**引用前请先读 [阅读须知](docs/notes/READ-FIRST.md)**。

---

## 相关链接

- [项目读本](docs/GUIDE.md)
- [文档导航](docs/README.md)
- [任务索引](docs/tasks/README.md)
- [能力矩阵](docs/notes/CAPABILITY-MATRIX.md)
- [时间线](docs/notes/TIMELINE.md)
