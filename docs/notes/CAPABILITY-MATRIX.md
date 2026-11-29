# 能力矩阵

> 一句话：**这张表只写“当前产品/当前证据”，不写“研究里曾经做到过什么”。**
> 研究能力单独列在第二节，避免和 App 产品功能混在一起。
> 最后校对：**2026-11-29**，App **`1.10.0` / `versionCode 13`**（分支 `dev`，Compose MD3E `1.5.0` 正式入口，JDK 25 / Kotlin 2.4.21 / Rust 2024）。

---

## 一、用户可见能力

| # | 能力 | 权限 | 状态 | 证据级别 | 入口 | 依据 |
|---|---|---|---|---|---|---|
| 1 | 2.4 GHz 热点启停 | Shizuku / Root | ✅ | L2 | App / CLI | 标准 Framework 通路 + 连续两次状态核对 |
| 2 | 5 GHz 热点启停 | Shizuku / Root | ✅ | L2 | App / CLI | 同上 |
| 3 | 5 GHz 自动 ACS + 160 MHz 请求 | Shizuku / Root | ⚠️ | L2 | App / CLI | 请求可下发；实际宽度由两次采样核对，STA+AP 并发或厂商策略可能降宽并如实提示 |
| 4 | 5 GHz 显式主信道 + 160 MHz（Root） | Direct Root | ⚠️ | L2 | App / CLI | Root 下 `hostapd` CSA 修正；36/40/48 实测保持 160，149/161 为 80 |
| 5 | 5 GHz 显式主信道（Shizuku/ADB） | Shizuku / ADB | ⚠️ | L1/L2 | App / CLI | 固件可能覆盖；核心会报失败，不静默当成功 |
| 6 | 20 / 40 / 80 MHz | Shizuku / Root | ✅ | L2 | App / CLI | 常规 |
| 7 | 独立 6 GHz 热点（20–320 MHz） | Direct Root | ✅ | L3/L4 | App / CLI | `standalone_6g.rs`：内存 `tmpfs` 覆盖 `WCNSS_qcom_cfg.ini` + 原厂 `hostapd` + 内置单播 DHCP（`192.168.60.1/24`）+ NAT 转发；`PHY120` 实测 320 MHz 发射与客户端零配置直连 |
| 8 | 6 GHz 连接端监管区解锁 | Direct Root | ✅ | L3 | App Settings | 内存中解锁 Band 4 6 GHz 扫描，支持启动自动应用与一键恢复 |
| 9 | STA+AP 并发限制绕过（实验） | Direct Root | ⚠️ | L3 | App Settings | 内存注入 `gWlanMccToSccSwitchMode=0` / `enable_sbs=1` / `g11dSupportEnabled=0`；`PHY120` 实测 `wlan0` (STA) + `swlan0` (6G 320MHz AP) 并发，且启停后 `ensure_wifi_on` 自动恢复手机 Wi-Fi |
| 10 | 无 Root 动态隐藏特权界面 | Shizuku / 无 Root | ✅ | 主机 + 真机 | App UI | 无已验证 Root 时，频段收缩为 `2.4 / 5 GHz` 两段胶囊，隐藏 6G 解锁、并发绕过与 `Wi-Fi 6E`，草稿自动安全回退 |
| 11 | Wi-Fi 5 / 6 / 6E / 7 制式与 802.11be 请求 | Shizuku / Root | ✅ 配置意图 | L1/L3 | App / CLI | 映射 `--ax` / `--be`；5 GHz 修正 AIDL V1 报告 11ax 误判；真实对端速率仍需客户端 PHY 证据 |
| 12 | WPA2-PSK / WPA2-WPA3 混合 / WPA3-SAE | Shizuku / Root | ✅ | L2 | App / CLI | Android security `1 / 2 / 3` 完整区分；6 GHz 强制纯 SAE + PMF (`ieee80211w=2`) |
| 13 | SSID 广播 / 隐藏开关 | Shizuku / Root | ✅ | L2 | App / CLI | `--hidden-ssid` 贯通草稿、持久化、Binder 与 6 GHz `hostapd` |
| 14 | Jetpack Compose MD3E 三页界面与双 Dock | 任意 | ✅ | 主机 + 真机 | App UI | Material 3 Expressive `1.5.0`：Dashboard (`SignalHero`) / Profiles / Settings、严格对齐 `FloatingToolbarDefaults` 的 Classic & Arc 胶囊 Dock（27 精选图形 + 2D 面积质心旋动）、大屏 Rail、ColorOS ART+ 图标 |
| 15 | 配置保存、运行态漂移检测与热重启 | Shizuku / Root | ✅ | 主机 + 真机 | App UI | `RadioDraftStore` 持久化、检测运行态与草稿不一致并支持一键重启热点 |
| 16 | 空闲自动关闭（读取 / 开关 / 时长） | Shizuku / Root | ✅ | L2 | Legacy App / CLI | 保留/系统默认/1/10/30/60 分钟；`PHY120` 实测 1 分钟无人连接约第 66 秒关闭 |
| 17 | 客户端实时 PHY 速率 | Direct Root | ⚠️ | L3 | App / CLI | netlink/QCA 采样最近帧速率（非吞吐量），3 s 时效淘汰 |
| 18 | Root 运行时隔离（`0700 /dev/hu6g_rt`） | Direct Root | ✅ | 主机 + 真机 | Core / App | 6 GHz 守护脚本与配置隔离至 Root 私有目录，`umask 0077`，`.ko`/`.ini` 实施 `dm-verity` 路径白名单 |
| 19 | 语言切换（跟随系统 / 中文 / English） | 任意 | ✅ | 主机 + 真机 | App Settings | 仅切换 App 语言并保留草稿；EN/ZH 各 683 键完全一致 |
| 20 | 能力查询 / AP 接口快照 / MLO 只读诊断 | 能力非 Root；其余 Root | ⚠️ | L1/L2 | Legacy App / CLI | 只读取证，不改射频、不创建链路 |
| 21 | Root 配置检查点 / 闲置开关事务 | Direct Root | ✅ / ⚠️ | L2 / 主机 | Legacy App / CLI | 检查点全流程真机通过；事务 keep 14 步真机通过，真实开关/恢复仅主机故障注入证据 |
| 22 | 多射频双频并发（2.4+5 / 2.4+6 / 5+6 GHz） | Direct Root | ⏸️ 已关闭 | L1（门禁） | 休眠代码 | `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED = false`，UI 隐藏且后端直通单射频，详见 [禁用说明](../tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md) |
| 23 | AP MLO / HBS（同 MLD 双链路聚合） | Direct Root | ❌ 未实现 | L3（已定位阻断） | — | 单链路 MLD 研究已通，第二链路被 QCA `wlan_hdd_cfg80211_add_intf_link` 空实现阻断 |
| 24 | 原版 1.0.0 共存对照包 | 任意 | ✅ | 安装/启动 | 独立 APK | `tools/legacy-coexist/` 构建器 |

---

## 二、未接入产品的底层研究能力

> 以下能力位于 `tools/research/phy120-mlo/` 或休眠分支/门禁中，不作为当前产品可用功能宣传。

| 能力 | 状态 | 证据级别 | 位置 |
|---|---|---|---|
| Root 原生 `hostapd` 单链路 MLD（36/80） | 🕓 已观察到 | L3 | [激活报告](../tasks/reports/REPORT-MLO-ACTIVATION-20261024.md) · [控制报告](../tasks/reports/REPORT-MLO-APP-CONTROL-20261024.md) |
| 同 MLD 第二条链路（80+80 / 80+20） | ❌ 失败 | L3 | QCA `add_intf_link` 空实现、复用 vdev2 返回 `-114` / 停 `HT_SCAN` |
| 独立双 AP（`swlan0` + `swlan1` L3 双子网并发） | ⏸️ 休眠待真机闭环 | L1/L2 | 已切换无网桥 L3 双子网（`192.168.60/61`），暂由 `MULTI_RADIO_FEATURE_ENABLED = false` 关闭 |
| `enable_sbs` 配置 0→1→0 重载读回 | 🕓 已验证 | L3 | 整模块无参数重载读回；见 [SBS 报告](../tasks/reports/REPORT-SBS-SWITCH-20261024.md) |
| 客户端 MLO 关联 / 逐链路聚合吞吐 | ❌ 未测 | — | 前置双链路 AP 生命周期尚未闭合 |

---

## 三、质量与构建基线（2026-11-29）

| 项目 | 当前实测值 | 预算 / 要求 |
|---|---|---|
| App 版本与工具链 | `1.10.0` / `versionCode 13`（Gradle `9.9.3` · AGP `9.5.3` · `compileSdk 37.1` · JDK `25.0.5` · Kotlin `2.4.21` · Compose `1.13.0` · Material 3 `1.5.0`） | `ComposeMainActivity` 默认入口（保留 `MainActivity.java` 兼容） |
| `wifi7core` ELF 体积 | **879,704 字节**（Rust Edition `2024`） | `≤ 880,000` 字节（余量 296 字节） |
| `binderbridge.dex` 体积 | **81,148 字节**（SDK `d8.jar` 编译） | 随源码同步 |
| Rust 测试与静态门禁 | **235 单测 + 8 CLI + 11 集成 + 8 doctest**，`fmt` + `clippy -D warnings` | 全过、零告警 |
| Android Gradle 单元测试与 Lint | **64 / 64** 通过（`:app:testDebugUnitTest`）+ `:app:lintDebug`（0 Error） | `NewApi` 硬门禁，0 告警 |
| 主机侧回归脚本与 Python 测试 | **19 / 19** 脚本（JDK 25 `--release 17`）+ **68** 项 Python 单测 | 纯净克隆态通过 |
| 双语资源与公开 API 文档 | EN / ZH 各 **683 条**键一致；全仓 142 源码文件公开 API **100%** 中英双语文档 | 同步维护 |
| 开源合规与构建方式 | MIT `LICENSE`、`dev` 历史 **0** 第三方 SDK/JAR 二进制（推送包 ~9.8 MB）；`./gradlew :app:assembleRelease`（兼容 `./build.sh` 自动解析本机 SDK） | 公开开源合规 |
| 真机安装验收 | `PHY120` 原签名覆盖安装 + `ComposeMainActivity` 冷启动 + `binderbridge.dex` 实测通过 | 逐阶段实机核验 |

---

## 四、状态图例

- **✅**：有真机证据，且证据级别足以支撑当前产品结论；
- **⚠️**：已实现可用，但受权限、固件或实验开关条件约束；
- **⏸️**：代码已实现但按决策由全局开关显式关闭，不向用户开放；
- **❌**：未实现或被底层驱动/硬件阻断；
- **🕓**：历史或阶段研究记录，保留证据链，不代表产品可用。
