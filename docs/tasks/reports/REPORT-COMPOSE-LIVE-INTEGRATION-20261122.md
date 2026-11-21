# REPORT: Compose Material 3 Expressive 新版 UI 真实功能接入与真机推送

- **日期**：2026-11-22（Asia/Shanghai）
- **分支 / 工作区**：`codex/compose-current-integration`（`/home/btmy520/.codex/worktrees/compose-current-integration/wifi7hotspot`）
- **版本**：`1.10.0`（`versionCode 13`）
- **验证设备**：PHY120（OPPO Find X7 Ultra，Android 16，SM8650 / 基带 `Q_V1_P14`，ADB `192.168.1.2:5555`）
- **权限范围**：正式包 `com.btmy.wifi7hotspot` 保留原有 `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE` / `INTERNET` / `Shizuku` 声明及原有签名（`uber-apk-signer` v3）；预览包 `com.btmy.wifi7hotspot.uipreview` 继续零权限隔离。
- **状态**：⚠️ **有条件**（双变体离线构建、36 项主机单元测试、双变体 Lint、原签名覆盖安装与 `ComposeMainActivity` 冷启动已实机验证通过；真机上 Root/Shizuku 实际启停 5 GHz / 6 GHz 热点、多客户端 PHY 实测与隐藏 SSID 广播仍需按当次操作在手机端交互验证）。

---

## 1. 交付摘要

本轮将前期完成的 Jetpack Compose + Material 3 Expressive（`material3:1.5.0-beta02`）三页 UI 正式接入既有 `ShellUtils` / `ControlOperationState` / `HotspotCardState` / `LanguageSettings` / `wifi7core` 后端体系，成为 Gradle 正式构建包 `com.btmy.wifi7hotspot` 的默认启动入口 `ComposeMainActivity`；同时保留旧版 `MainActivity.java` 与 `app/src/main/AndroidManifest.xml` 不变以兼容既有 `build.sh`，预览包 `com.btmy.wifi7hotspot.uipreview` 仍保持零权限独立运行。

### 1.1 真实功能接入清单

| 模块 | 页面 / 入口 | 已接入真实能力 | 核心实现位置 |
|---|---|---|---|
| **正式 Compose 入口** | `ComposeMainActivity` | `ComponentActivity` + `enableEdgeToEdge()` + `LanguageSettings.wrap` + 亮暗动态色主题 + `HotspotBackendController` 完整生命周期绑定 | `app/src/main/java/com/btmy/wifi7hotspot/ComposeMainActivity.kt` |
| **权限通道与授权** | Settings → 权限管理 | 接入 `ShellUtils.selectBackend` / `refreshPrivilege`、Shizuku Binder 监听（sticky received / dead / permission result）与 Root `su` UID 0 实探；实时展示 `READY (UID 0 / UID 2000)` / `CHECKING` / `NEEDS_PERMISSION` / `DENIED` / `UNAVAILABLE` / `DISCONNECTED` 等状态 | `HotspotBackendController.kt`、`PrivilegeChannelSelector.kt`、`HomeScreen.kt` |
| **热点启动与停止控制** | Dashboard 悬浮操作按钮 | 接入 `ControlOperationState` 互斥锁 + `ShellUtils.ensureAssets`（含 Shizuku UID 2000 `shizuku_watchdog.sh`）+ `wifi7core apply --band ... --width ... --channel ... --sec ... --be ... --lang ... --hidden-ssid ...`（210 s 超时）与 `wifi7core stop`（30 s 超时），结束后以独立 `status --json` 回读确认，不以退出码冒充运行态 | `HotspotBackendController.kt`、`RadioDraftPolicy.kt`、`HotspotActionFab.kt` |
| **实时状态与频谱观测** | Dashboard Signal Atlas 英雄卡 + 2×2 指标卡 | 前台自动轮询 `wifi7core status --json`（15 s + 启动/恢复/控制后立即回读），首次遇到未部署资产（exit 127）自动部署一次并重试；真实展示运行状态、SSID（含隐藏标注）、频段/频率、主信道、频宽、IEEE 802.11 频谱占用尺、协议标准与安全模式；退后台立即停轮询并失效快照 | `HotspotRuntimeModels.kt`、`HotspotBackendController.kt`、`SignalHero.kt` |
| **客户端实测 PHY 速率** | Dashboard 主速率区 & 协议卡片 | 仅在 Root（UID 0）前台空闲时 1 s 节流轮询 `wifi7core clients --json`，沿用 `HotspotCardState` 3 s 时效淘汰规则；有真实关联客户端时显示实测客户端 PHY 速率并标注接口名，无客户端时如实标注 `理论协商速率（2×2 估算）` | `HotspotRuntimeModels.kt`、`HotspotBackendController.kt`、`SignalHero.kt` |
| **设备信道动态过滤** | Profiles → 主信道 | 权限就绪后按 `(band, width)` 异步查询 `wifi7core channels --device --json`，动态更新 MD3E `ChannelSelector` 下拉列表；6 GHz 查询失败或空集按 `MainActivity` 既有规则回退标准表 | `HotspotBackendController.kt`、`ChannelSelector.kt` |
| **6 GHz Direct Root 护栏** | Profiles → 频段 / Dashboard 启动 | 对齐 `PrivilegeState.canUse6Ghz()`：非 Direct Root（UID 0）时点击 6 GHz 弹出 M3 `AlertDialog` 说明并拦截；失去 Direct Root 时自动将草稿回退到 5 GHz（≤160 MHz、ACS） | `HotspotApp.kt`、`RadioDraftPolicy.kt` |
| **Wi-Fi 制式与 SSID 广播** | Settings → 射频设置 | Wi-Fi 5/6/6E/7 联动频段与频宽上限，Wi-Fi 7 映射到 `--be true`，其余映射 `--be false`；SSID 广播开关纳入 `RadioDraftState` 与 `Saver` 持久化，映射到 `--hidden-ssid` | `RadioDraftPolicy.kt`、`WifiGenerationSelector.kt`、`HomeScreen.kt` |
| **应用内语言切换** | Settings → 语言 | MD3E `LanguageSelector` 写入 `LanguageSettings.save` 并重建 Activity；操作忙碌或权限检查期间禁用切换 | `LanguageSelector.kt`、`HomeScreen.kt` |
| **设备标题 5 连击彩蛋** | Dashboard 顶部设备卡片 | 默认显示设备名与型号胶囊；连续点击 5 次（2.5 s 窗口）平滑切换为真实基带型号（`Build.getRadioVersion()` 双卡去重）与射频硬件信息（无 Root 时如实展示 SoC/平台 `Build.SOC_MANUFACTURER / SOC_MODEL / BOARD / SKU`；Root UID 0 就绪后附加一次只读 `/sys/class/net/wlan*/device/uevent` 探测，自动升级显示内核 PCI/驱动标识） | `HomeScreen.kt`、`HotspotBackendController.kt`、`HotspotRuntimeModels.kt` |

### 1.2 UI 与动效打磨同步汇总（自 `HANDOFF-COMPOSE-UI-20261120` 以来）

- **全胶囊自适应底部 Dock 与变形启停 FAB**：`FloatingDock` 采用 68 dp 胶囊外形与 `Modifier.drawBehind` 0 重组共享滑动指示块；`HotspotApp` 通过单弹簧自定义 `Layout` 仅在 Dashboard 显示 `HotspotActionFab`（切换至 Profiles / Settings 时 FAB 退场并平滑拉伸 Dock 至 100% 宽度）；`HotspotActionFab` 在 Draw 阶段复用 `Path`/`Matrix` 完成 `Circle` ↔ 旋转 `Cookie12Sided` 变形，配合后台线程预热 `Morph` 与独立凸形阴影圆盘，避免首次启动掉帧与 Android 16 Skia 凹形阴影 ANR。
- **Signal Atlas 英雄卡与频谱退出动效**：三枚官方 `MaterialShapes` 齿轮合并为单 Canvas + 单帧时钟驱动；展开/收起采用 MD3E `defaultSpatialSpec`；频谱占用块沿主信道坐标平滑展开与缩回，频段胶囊同步缩放收回；去除多余频宽扫光动效。
- **MD3E 统一选择器**：语言、权限通道、Wi-Fi 制式、主信道全部升级为 `SplitButtonLayout` + `DropdownMenuPopup` + `DropdownMenuGroup` + `SelectableDropdownMenuItem`（主信道支持 360 dp 限高滚动）；`ConnectedOptionGroup` 优化宽度分配以完整显示 `WPA2/WPA3`。
- **全界面卡片触感点击动效**：新增 `TactileCard.kt`（`rememberTactileCardState` + `Modifier.tactileCardMotion` + `flatCardElevation`），覆盖 Dashboard、Profiles、Settings 及预览菜单全部卡片；在 `graphicsLayer` 阶段按卡片尺寸归一化按压缩进（`0.958f`–`0.982f`），保证滚动容器内轻点、长按、滑动不误触，0 重组并遵守 `AppTheme.reducedMotion`。

---

## 2. 架构与安全边界

- **未修改既有 Java 核心类与 `build.sh`**：`HotspotBackendController.kt`、`HotspotRuntimeModels.kt`、`ComposeMainActivity.kt` 位于 `package com.btmy.wifi7hotspot`，可直接复用包级私有的 `HotspotCardState` 与 `ShellUtils` 超时常量；`app/build.gradle` 的 `prepareGradleManifest` 仅在生成 Gradle 清单时将默认入口切换为 `.ComposeMainActivity` 并启用亮暗自适应窗口主题 `Theme.Wifi7Hotspot.Compose`，原始 `app/src/main/AndroidManifest.xml` 与 `MainActivity.java` 保持原样。
- **严格区分观测事实与草稿意图**：不因 `apply` 退出码为 0 或请求了 Wi-Fi 7 就宣称热点已发现/已协商 Wi-Fi 7；Dashboard 始终只渲染独立 `status --json` 与 `clients --json` 回读结果。
- **无额外依赖升级**：仅将已在离线缓存中的 `androidx.activity:activity-compose:1.13.0` 从 `uiPreviewImplementation` 提升为 `implementation`，其余依赖与版本锁（AGP 9.2.1 / Compose UI 1.12.0 / Material3 `1.5.0-beta02` / compileSdk 37 / minSdk 33 / JDK 21）保持不变。

---

## 3. 验证与真机部署记录

### 3.1 构建、测试与静态检查

离线构建命令：

```bash
export JAVA_HOME=/opt/openjdk/jdk-21.0.2
export GRADLE_USER_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/gradle-home
export ANDROID_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/android-sdk
export ANDROID_USER_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/android-user
./gradlew :app:assembleDebug :app:assembleUiPreview :app:testDebugUnitTest :app:lintDebug :app:lintUiPreview \
  -Pkotlin.compiler.execution.strategy=in-process --offline --console plain
```

实测结果：

- `:app:compileDebugKotlin` / `:app:compileUiPreviewKotlin`：通过，**0 warning**。
- `:app:assembleDebug` / `:app:assembleUiPreview`：均通过。
- `:app:testDebugUnitTest`：**36 / 36 通过**（0 失败、0 错误、0 跳过）：
  - `HotspotRuntimeModelsTest`：7 项（`status --json` / `clients --json` / `channels --device --json` / `uevent` 解析、`buildApplyCommand`、6 GHz 回退、协议优先级）
  - `RadioDraftPolicyTest`：15 项（Wi-Fi 5–7 频段/频宽/PHY 速率、IEEE 频谱块、设备标题、双卡基带去重、5 连击时间窗口）
  - `ThemeTokensTest`：9 项（色板对比度、连续曲率形状、动效策略、卡片尺寸归一化按压曲线）
  - `ContinuousCornerShapeTest`：5 项
- `:app:lintDebug` / `:app:lintUiPreview`：均通过（0 Error）。
- `git diff --check`：通过。

### 3.2 签名对齐与真机推送（PHY120）

为保留手机上已安装 `com.btmy.wifi7hotspot` 的既有 `v3` 调试签名（`520f898a`）以及用户已授予的 Root/Shizuku 权限，使用仓库自带 `tools/uber-apk-signer.jar --allowResign` 对 `app-debug.apk` 重新对齐并签名后执行原地覆盖安装：

- 正式版 APK：`app/build/outputs/apk/debug-uber-signed/app-debug-aligned-debugSigned.apk`
  - SHA-256：`a7c420f654424d40f0b82e40be2234046a88783d185eae287b3a175fc71c8285`
  - 原地安装至 PHY120（`192.168.1.2:5555`）：`Success`
  - 冷启动 `com.btmy.wifi7hotspot/.ComposeMainActivity`：`Status: ok`，`LaunchState: COLD`，`TotalTime: 1093 ms`，运行中 `PID = 4619`，`logcat AndroidRuntime:E` 无任何异常。
- 预览版 APK：`app/build/outputs/apk/uiPreview/app-uiPreview.apk`
  - SHA-256：`c6f6b1a2eb8d24792602f69f693376e62bbc4bd613e9863c2c38569f5ba91ef6`
  - 同步覆盖安装至 PHY120：`Success`

---

## 4. 当前限制与后续事项

1. **未迁移的高级研究面板**：原 Java `MainActivity` 中的只读能力导出、闲置自动关闭事务、MLO 诊断/实验/单链路激活以及底部控制台日志尚未迁入三页 Compose UI（保留原有 Java 类和后端模块，后续按需在 Settings 扩展子页）。
2. **真机交互验收项**：本轮自动化验证覆盖到应用安装、冷启动无崩溃与主机侧全部解析/状态机单测；在手机上点选 Root/Shizuku 授权、点击 Dashboard 启停按钮实际拉起/停止 5 GHz 或 6 GHz 热点、检查真机客户端实测 PHY 与 5 连击 Root 射频硬件 ID，需由用户在真机上直接操作确认。
