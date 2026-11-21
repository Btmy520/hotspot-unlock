# Compose / Material 3 Expressive UI 交接

日期：2026-11-20（Asia/Shanghai）。本文记录当前工作树的实际交付状态，供后续开发接手。

## 1. 工作区与基线

- 工作区：`/home/btmy520/.codex/worktrees/compose-current-integration/wifi7hotspot`
- 分支：`codex/compose-current-integration`
- 当前 HEAD：`abd4bb0`（连续曲率卡片实现）。后续中文化、Dock、三页布局及统一样式变更仍在工作树中，尚未提交；交接时必须连同未跟踪的新文件一起保留。
- 此分支以当前功能基线 `949383f` 接入已有 Compose 成果，已有 6 GHz 与隐藏 SSID 功能基线。当前预览不代表这些功能已在 Compose 中接入。
- 原 Java 正式入口、Rust/Binder/热点业务没有在本轮 UI 排布中迁移。原仓库和旧 `ui/compose-m3` 工作树有独立工作，不要覆盖或重置。
- 旧 UI 任务书中的导航结构和单页排布，已被用户在本轮明确指定的三页布局取代。后续布局以本文及当前代码为准。

## 2. 当前三页内容

| 页面 | 从上到下的内容 |
| --- | --- |
| Dashboard | 页面标题；热点控制卡片中的单按钮；热点状态、SSID、2×2 指标卡片及观测说明 |
| Profiles | 页面标题；射频参数（频段 → 主信道 → 频宽）；独立安全卡片（WPA2、WPA2/WPA3、WPA3）；最底部“最近一次控制操作” |
| Settings | 页面标题；语言卡片；权限管理；射频表单剩余项（Wi-Fi 7、SSID 广播）；最底部“热点闲置自动关闭” |

已去掉软件名称标题和调试诊断区。页面标题 Dashboard、Profiles、Settings 保留。其余界面文案默认中文。

热点控制只有一个按钮，由样本状态决定文案：已停止→启动热点，运行中→停止热点，启动/停止中→对应状态，未知→读取状态，失败→读取状态后重试。按钮在预览中禁用，不能推断设备真实状态或执行控制。

## 3. Dock 与视觉约定

- 底部悬浮 Dock 顺序固定为 **Dashboard / Profiles / Settings**，不采用此前的中文入口名称。
- Dock 作为 `Box` 叠加层覆盖页面，外围透明，不占据固定底栏空间。页面可以从背后滚过；仅在滚动内容尾部加入实测 Dock 高度的留白，确保最后一项可以滚到 Dock 上方。
- 横向外边距 16dp、纵向外边距 12dp、最大宽度 480dp；外壳内边距 8dp，按钮间距 4dp，按钮最小高度 72dp。
- 选中背景是**唯一一个共享滑动块**，包住图标和名称。按钮本身没有独立选中背景。
- 本次修正：`selectable` 显式指定 `indication = null`，去掉默认按压 ripple/状态层，避免点击高亮与滑动块叠成两层。保留 `Role.Tab`、可点击性、选中语义和 `selectableGroup`。
- 共享滑动块以 `animateFloatAsState` 和主题 `defaultSpatialSpec` 平移；图标/名称颜色用 `fastEffectsSpec` 过渡。连续点击会从当前动画位置重新定向。
- 页面用 `AnimatedContent` 左右切换，向右侧入口切换时页面向左滑，反向则向右滑。Dock 外壳固定不动。每页通过 `SaveableStateHolder` 保存滚动位置。
- “减少动效”或系统禁用动画时，沿用主题策略去掉平移。不要新增绕过该策略的固定时长动画。
- 三页共用页面标题、`SectionCard`、文字层级和间距；主卡片使用主题 `surfaceContainer/onSurface`，内部指标使用 `surfaceContainerHigh`。此前 Dashboard 较亮的 `primaryContainer` 整卡底色已移除。
- 主卡片统一 24dp 连续曲率外形，Dock 外壳 28dp，指标卡片 12dp。`ContinuousCornerShape` 是独立的 G2 连续曲线近似，不是苹果官方轮廓，也不是精确超椭圆公式。
- 页面左右边距 16dp，卡片内边距 16dp，卡片间距 12dp；次要说明用 `onSurfaceVariant`。非主要操作按钮整行宽度、最小触控高度 48dp。字体保持 M3 默认层级并支持系统字体缩放；指标在字体倍数 ≥1.5 时改为单列。

## 4. 实现入口

以下路径均相对仓库根目录：

| 文件 | 职责 |
| --- | --- |
| `app/src/uiPreview/java/com/btmy/wifi7hotspot/ui/preview/ThemePreviewActivity.kt` | 预览入口、应用语言上下文、安全区、折叠预览工具（外观、动态取色、字体、减少动效、样本状态） |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/navigation/HotspotApp.kt` | 三页路由、页面平移、状态保存、Dock 覆盖及尾部滚动余量；私有旧导航样本不用于默认入口 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/navigation/FloatingDock.kt` | Dock 外壳、图标与标签、共享滑动选中背景、本次去掉按压叠层的修正 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/screens/home/HomeScreen.kt` | 目前集中定义 `HomeScreen`、`ProfilesScreen`、`SettingsScreen` 及样本状态；后续可再拆文件 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/components/SectionCard.kt` | 三页共享卡片、标题和说明样式；新文件尚未提交 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/components/SignalHero.kt` | Dashboard 状态、SSID、指标组合 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/components/MetricTile.kt` | 指标显示、缺失数据说明 |
| `app/src/main/java/com/btmy/wifi7hotspot/ui/theme/` | MaterialExpressiveTheme、颜色、间距、字体、连续曲率、动效和无障碍策略 |
| `app/src/main/java/com/btmy/wifi7hotspot/LanguageSettings.java` | 未设置语言时默认中文；已有用户选择仍受尊重；Java 与预览入口共用上下文包装 |
| `app/src/main/res/values{,-zh}/ui_*.xml` | 导航、状态、布局文案；部分旧文案仍保留但不在当前页面显示 |

`ui_dock_console/configuration/advanced` 是历史资源名，当前显示分别为 Dashboard、Profiles、Settings。不要根据资源名误改入口文字。

## 5. 功能边界与待办

**这是 UI 预览，不是已完成的 Java→Kotlin 全栈迁移。**

已可用：三页导航、共享选中框、页面平移、滚动位置保存、预览工具、主题/字体/动效样本及默认中文。

尚未接入：真实热点状态、Root/Shizuku 权限查询和授权、启动/停止、配置草稿与保存、频段/信道/频宽/安全选择、Wi-Fi 7 和广播开关、闲置关闭读写、操作报告、Compose 内语言切换。相关控件保持禁用或显示“尚未接入”，不要以静态样本伪造业务成功。

预览包移除了网络/热点/Shizuku 权限、provider 及 Java MainActivity 注册，与正式应用共存。后续接业务前应设计 ViewModel/状态流/仓库适配并复用已有业务，保持“请求已接受”和“运行回读已确认”的区别。

建议下一步：

1. 用户验收单一滑动选中背景、三页布局；补测快速连续点击、深浅主题、200% 字体、减少动效、旋转及平板宽度。
2. 先接真实只读状态和权限状态，再接 Profiles 草稿与校验；最后接单按钮控制及结果回读。
3. 在保持当前功能分布的前提下拆分三页文件；不需要恢复旧单页或旧底部导航。
4. 保留当前未提交工作并完成清点后，再按项目约定提交。不要把其他工作树的变更混入。

## 6. 构建与安装

锁定工具链：AGP 9.2.1、Compose 编译插件 2.2.10、Gradle 9.4.1、Compose UI 1.12.0、Material3 **strictly 1.5.0-beta02**、Activity Compose 1.13.0、JDK 21、compileSdk 37、minSdk 33。不要在接手时无条件升级依赖；英文官方发布说明已核实 beta02，中文页曾滞后。

在此工作区执行：

```bash
export JAVA_HOME=/opt/openjdk/jdk-21.0.2
export GRADLE_USER_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/gradle-home
export ANDROID_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/android-sdk
export ANDROID_USER_HOME=/home/btmy520/Documents/Codex/2026-10-26/ui-00/work/android-user
./gradlew :app:assembleUiPreview :app:testDebugUnitTest :app:lintUiPreview \
  -Pkotlin.compiler.execution.strategy=in-process --offline --console plain
```

上述 SDK/缓存位于工作区外，受限执行环境下需要相应权限。保留旧 `build.sh` 和 tracked `R.java` 的既有构建方式；Gradle 会排除旧 `R.java` 并生成自己的资源类。

- 最新 APK：`app/build/outputs/apk/uiPreview/app-uiPreview.apk`。当前产物在这里，早期 `build/ui-artifacts/UI-03-*` 是历史快照，不能拿来覆盖新版。
- 包名：`com.btmy.wifi7hotspot.uipreview`
- Activity：`com.btmy.wifi7hotspot.ui.preview.ThemePreviewActivity`
- 安装名：`hotspot unlock · UI预览`。应用安装名称未改，去掉的是 Dashboard 内的软件标题。
- versionName 后缀仍是历史 `-ui03-rounded-preview`，不能用它判断本轮布局内容，需核对 APK 时间/哈希和源码。

本轮手机型号 PHY120。当前固定 ADB TCP 地址为 `192.168.1.4:5555`，该地址随设备/网络状态可能变化。用户已授权无线安装预览，并已配对。固定 TCP 模式通常重启后失效；IP 要固定需路由器地址保留，不要写入永久调试服务或修改系统启动项。

```bash
ADB="$ANDROID_HOME/platform-tools/adb"
"$ADB" connect 192.168.1.4:5555
"$ADB" -s 192.168.1.4:5555 install --no-streaming -r app/build/outputs/apk/uiPreview/app-uiPreview.apk
"$ADB" -s 192.168.1.4:5555 shell am start -S -n \
  com.btmy.wifi7hotspot.uipreview/com.btmy.wifi7hotspot.ui.preview.ThemePreviewActivity
```

若连不上，先查 `adb devices -l` 和 `adb mdns services`。Android 原生无线调试的 TLS 连接端口会动态变化；需要配对时读取手机当前配对弹窗，不复用旧端口或旧配对码。请只在可信 Wi-Fi 使用传统 TCP 调试。手机正被用户使用时，不要把其他应用截图当作预览验收证据。

## 7. 本次验证记录

- `:app:assembleUiPreview`：通过。
- `:app:testDebugUnitTest`：11 项通过，0 失败、0 错误、0 跳过；这些是既有主题/形状等测试，不覆盖 Dock 动画全程。
- `:app:lintUiPreview`：通过，0 Error、159 Warning。构建仍提示连续曲率形状的参数命名与基类不一致等警告，本次未宣称零警告。
- `git diff --check`：通过。
- 最新 APK 已通过 `adb install --no-streaming -r` 安装成功。
- APK SHA-256：`a911d1d4e9a46191550a797c7de1218d86f524ce4ce5083c79879c75c2ec2f82`。
- 源码已明确关闭 Dock 的默认按压 indication，仅保留共享选中背景；此前三页路由及内容归属已做过实机检查。本次没有完成全帧动画录制或截图对比，不把构建成功等同于视觉验收。
- 手动验收：点击/长按各入口不再出现独立按压背景；共享块覆盖图标和标签；快速跨页点击保持单一滑动块；重复点击当前页不产生新背景；减少动效时无平移。

测试结果目录：`app/build/test-results/testDebugUnitTest/`。Lint 报告：`app/build/reports/lint-results-uiPreview.html`。

## 8. 官方参考

- [Compose Material 3 指南](https://developer.android.com/develop/ui/compose/designsystems/material3?hl=zh-cn)
- [MaterialExpressiveTheme](https://developer.android.com/reference/kotlin/androidx/compose/material3/MaterialExpressiveTheme.composable)
- [MotionScheme](https://developer.android.com/reference/kotlin/androidx/compose/material3/MotionScheme)
- [M3 动效规范](https://m3.material.io/styles/motion/overview)
- [M3 形状规范](https://m3.material.io/styles/shape/overview-principles)
- [英文 Material3 发布记录](https://developer.android.com/jetpack/androidx/releases/compose-material3?hl=en)
