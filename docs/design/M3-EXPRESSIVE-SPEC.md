# hotspot unlock — M3 Expressive 设计规范

> **决策记录**：Android-only → Kotlin + Jetpack Compose；设计语言 → Material 3 Expressive；品牌与界面 → 原创，不复制 FlClash 的代码、资源、布局、配色或动效。
> 本文是设计与实现的共同基准。任何"看起来像 FlClash"的方案，先回到本文的原创性检查。

- 状态：v0.1（2026-10-24）
- 适用：App 1.9.0+ 的前端重构
- 技术基线：Kotlin 2.x、Jetpack Compose、`material3:1.5.0-beta02`（锁定版本）、minSdk 33
- 相关：[项目读本](../GUIDE.md)、[文档导航](../README.md)

---

## 0. 五条不可动摇的决策

| # | 决策 | 含义 |
|---|---|---|
| D1 | **Android-only，Kotlin + Compose** | 不引入 Flutter/Dart；不保留第二套 UI 运行时 |
| D2 | **Material 3 Expressive** | 以 Google 当前设计语言为准；不是 "Material 4" |
| D3 | **原创界面** | 不复制 FlClash 的源码、shader、图标、文案、布局、配色、页面结构 |
| D4 | **M3 为骨，品牌为皮** | 先满足 M3 的角色/组件/动效/无障碍，再加品牌层 |
| D5 | **性能与兼容优先** | minSdk 33；Baseline Profile；玻璃效果有预算、可降级 |

> D3 是硬约束。FlClash 是 GPL-3.0；即使只复制一段 shader 或一套布局，也可能带来许可证与"换皮"风险。参考它的**高层交互思路**可以，但实现必须独立完成，并记录设计来源。

---

## 1. 设计原则

### 1.1 Signal first（信号优先）

用户打开 App 的第一眼，应该看到：

1. 热点是否在运行；
2. 当前频段/信道/频宽；
3. 客户端速率/协议；
4. 下一步该做什么（启动、停止、修复权限）。

装饰不能压过状态。每个页面只允许一个"英雄区域"（hero），其余信息降级为卡片/列表。

### 1.2 Expressive, not noisy（有表现力，但不吵）

M3 Expressive 的"表现力"用于**强调重要状态**：

- 启动/停止的状态变化；
- 信道切换；
- 权限缺失/错误；
- 首次连接成功。

不要给每个卡片都加弹簧、形变、发光。一个屏幕最多 2–3 个"expressive moment"。

### 1.3 Calm utility（冷静的工具感）

这是射频工具，不是社交 App。文案精确、数字可读、层级清楚；避免营销式大标题和夸张动效。

### 1.4 Original by construction（从结构上原创）

我们的信息架构来自"热点/射频/诊断"，不是代理客户端的"节点/订阅/连接/日志"。视觉母题是**频谱与信号**，不是 FlClash 的代理节点图或液态玻璃面板。

### 1.5 Accessible by default（默认无障碍）

对比度、字体缩放、触摸目标、状态不只靠颜色、减少动效——这些是验收项，不是"以后再说"。

---

## 2. 品牌概念：Signal Atlas（信号图谱）

### 2.1 一句话

> 把手机热点当成一张可读的频谱地图：频段是刻度，信道是坐标，链路是脉冲。

### 2.2 视觉母题

- **Spectrum Ruler**：横向频谱刻度，标出主信道、频宽块、DFS 区间；
- **Pulse Line**：细的脉冲线，用于状态/速率；
- **Channel Blocks**：信道块，不是代理节点；
- **Signal Badge**：频段/协议/安全的小徽标。

### 2.3 明确不用的元素

- 不复制 FlClash 的代理节点卡片、订阅列表、连接列表、日志面板布局；
- 不使用 FlClash 的图标、插画、shader、配色、文案；
- 不使用"液态玻璃"作为主视觉；如保留玻璃质感，见第 8 节的独立品牌层；
- 不使用"代理/节点/订阅"等代理客户端词汇。

### 2.4 语气

- 中文：精确、克制、技术化；避免"满血""秒开""神器"。
- 英文：短句、名词化；避免营销形容词。
- 错误文案：说"发生了什么 + 下一步"，不说"未知错误"。

---

## 3. 设计 Token

> 组件里禁止硬编码 hex、dp 字号、动画时长；一律引用 token / `MaterialTheme`。

### 3.1 颜色

#### 基础策略

- **默认跟随系统动态取色**（Android 12+）：`dynamicLightColorScheme` / `dynamicDarkColorScheme`；
- 无动态取色或用户关闭时，使用品牌 fallback；
- 品牌 seed：`#006A6A`（Deep Current，深海青）；
- 所有组件只用 **color roles**，不直接用 palette tone。

#### 角色映射

| 角色 | 用途 |
|---|---|
| `primary` / `onPrimary` | 主操作、选中态、关键数值 |
| `primaryContainer` / `onPrimaryContainer` | 英雄卡、选中卡片 |
| `secondary` / `secondaryContainer` | 次级操作、筛选 chip |
| `tertiary` / `tertiaryContainer` | 少量强调（协议/频段徽标） |
| `surface` / `onSurface` | 页面底色、正文 |
| `surfaceContainerLow/High/Highest` | 卡片层级、嵌套面板 |
| `outline` / `outlineVariant` | 边框、分隔线 |
| `error` / `errorContainer` | 错误、危险操作 |
| `inverseSurface` / `inverseOnSurface` | Snackbar、临时提示 |

#### 语义状态 token（M3 之外的项目扩展）

M3 没有"成功/警告/未知"的官方角色，用项目内的 `StatusColors`：

| Token | 用途 | 约束 |
|---|---|---|
| `success` / `onSuccess` / `successContainer` | 运行中、已应用、校验通过 | 不单独用绿色表达，必须配图标/文字 |
| `warning` / `onWarning` / `warningContainer` | 权限缺失、降宽、研究功能 | 不用橙色表示错误 |
| `info` / `onInfo` / `infoContainer` | 提示、未知但有解释 | 未知状态用中性色 + "未知"文案 |
| `danger` | 同 `error`，不另造红色 | 破坏性操作才用 |

> 状态色必须在浅色/深色下都满足 4.5:1；不能只靠颜色区分。

#### 数据可视化

- 频谱/信道块：用 `primary` / `tertiary` / `outlineVariant`；
- 不用红绿作为唯一编码；DFS/非 DFS 用纹理/标签区分；
- 速率数字用 `onSurface`，单位用 `onSurfaceVariant`。

### 3.2 字体

- 字体族：系统 Roboto / Roboto Flex；不引入额外字体包（控制 APK 体积）。
- 数字使用 **tabular figures**：`FontFeatureSettings("tnum")`，避免速率跳动。
- 字阶（映射到 M3 Typography）：

| 用途 | Token | 建议 |
|---|---|---|
| 英雄数值（速率/信道） | `displaySmall` | 36sp，必要时 `headlineLarge` |
| 页面标题 | `headlineSmall` / `titleLarge` | 24/22sp |
| 卡片标题 | `titleMedium` | 16sp，medium |
| 正文 | `bodyLarge` / `bodyMedium` | 16/14sp |
| 辅助说明 | `bodySmall` | 12sp |
| 按钮/标签 | `labelLarge` | 14sp，medium |
| 徽标/角标 | `labelSmall` | 11sp |

规则：

- 不用小于 11sp 的正文；
- 支持系统字体缩放 200%，布局不截断；
- 中文不要用全大写英文标签；英文标签可用 `labelSmall`。

### 3.3 形状

以 M3 shape token 为准，项目映射：

| Token | 半径 | 用途 |
|---|---:|---|
| `extraSmall` | 4dp | 小徽标、输入框内部 |
| `small` | 8dp | Chip、紧凑卡片 |
| `medium` | 12dp | 普通卡片、列表项 |
| `large` | 16dp | 大卡片、对话框 |
| `extraLarge` | 28dp | Bottom Sheet、英雄卡 |
| `extraExtraLarge` | 48dp | 全屏面板/特殊容器 |

- 按钮默认用 **full / pill**（M3 Expressive 的按钮形状）；
- `MaterialShapes` 只用于加载指示、状态形变、装饰性头像；不要用在必须可预测边界的点击目标上；
- **连续圆角（squircle）不是 M3 官方组件**。如作为品牌细节，只用于英雄卡/图标底板，并做自定义 `Shape`；不要全局替换 M3 圆角。

### 3.4 间距与布局

- 4dp 基准网格；
- 页面水平 padding：16dp（手机）/ 24dp（宽屏）；
- 卡片内 padding：16dp；卡片间距：12dp；
- 分组间距：24dp；标题与内容：8dp；
- 列表项最小高度：56dp；触摸目标：48×48dp；
- 手机单列；≥600dp 用 NavigationRail + 双栏（列表/详情）。

### 3.5 高度与层级

- 优先用 **tonal surface** 表达层级，不堆阴影；
- 卡片 elevation 0–1；浮层 2–3；
- 玻璃层用模糊/透明度，不叠加高阴影（见第 8 节）。

### 3.6 动效

- 主题：`MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())`；
- 密集列表/表单：`MotionScheme.standard()`，避免过度弹跳；
- 只使用主题的 spatial/effects spec，不硬编码 `tween` 时长；
- 一个屏幕最多 2–3 个 expressive moment；
- 支持"减少动效"：降级为 crossfade/standard。

### 3.7 图标

- 使用 **Material Symbols**，以 Vector Drawable 引入；
- 24dp 常规，20dp 内联；
- 不用 `material-icons` 全量库（构建体积）；
- 每个图标有 contentDescription；纯装饰图标标记 `null`。

---

## 4. 组件清单

### 4.1 M3 组件映射

| 场景 | 优先使用 | 备注 |
|---|---|---|
| 页面骨架 | `Scaffold` | 处理 insets |
| 顶部栏 | `TopAppBar` / `FlexibleTopAppBar` | Expressive 版本在 1.5 beta；先包一层 |
| 底部导航 | `NavigationBar` | 3–5 个目的地；宽屏换 `NavigationRail` |
| 卡片 | `Card`（filled/elevated/outlined） | 默认 filled/tonal |
| 主按钮 | `Button` | pill 形状 |
| 次按钮 | `FilledTonalButton` / `OutlinedButton` | 不用过多描边 |
| 文本按钮 | `TextButton` | 低强调 |
| 分段选择 | `SegmentedButton` / `ButtonGroup` | 频段/频宽/安全 |
| 筛选 | `FilterChip` | 信道/诊断过滤 |
| 开关 | `Switch` | 带说明文字 |
| 进度 | `LinearWavyProgressIndicator` / `LoadingIndicator` | 短等待用 loading；长任务用 determinate |
| 底部面板 | `ModalBottomSheet` | 日志/详情；高度可吸附 |
| 提示 | `Snackbar` | 带操作 |
| 对话框 | `AlertDialog` | 危险操作确认 |
| 列表 | `ListItem` | 诊断项 |
| 输入 | `OutlinedTextField` | 口令等 |

> `FlexibleTopAppBar`、`ButtonGroup`、`FAB menu`、`SplitButton`、`FloatingToolbar`、`LoadingIndicator` 等 Expressive 组件在 `material3:1.5.0-beta02` 中可能仍带实验标记；用项目内 wrapper 隔离，升级时只改 wrapper。

### 4.2 项目专属组件

#### `SignalHero`

- 内容：运行状态、频段/信道/频宽、客户端速率、主操作（启动/停止）；
- 状态：`idle` / `starting` / `running` / `stopping` / `error` / `unknown`；
- 视觉：`primaryContainer` 底、`extraLarge` 形状、可选玻璃层；
- 动效：状态切换用 spring；启动中用 `LoadingIndicator`；
- 禁止：把"请求成功"显示为"运行中"；未知状态必须写"未知"。

#### `MetricTile`

- 内容：标签 + 数值 + 单位 + 状态；
- 数字 tabular；单位弱化；
- 无数据时显示 `--`，不显示 0 冒充。

#### `SpectrumRuler`

- 横向信道刻度；主信道/频宽块/DFS 标记；
- 点击选择；键盘/无障碍可操作；
- 与 `channels --device` 数据同源，不维护第二份信道表；
- 动效：选中块形变/滑移，不重排整页。

#### `BandwidthSelector`

- 20/40/80/160/320；320 在 6 GHz 不可用时禁用并解释；
- 使用 segmented button 或 chip group；
- 禁用状态必须有原因提示。

#### `SecuritySelector`

- WPA2 / WPA2-WPA3 / WPA3；
- 6 GHz 强制 WPA3：选项可禁用 + 说明，不静默改写。

#### `PermissionBanner`

- Shizuku 未安装/未授权/已连接；Root 可用/不可用；
- 一个主操作 + 一个"为什么"链接；
- 不用红色恐吓；用 warning 容器 + 明确下一步。

#### `DraftBadge`

- 区分"草稿"与"运行值"；
- 未应用时显示"待应用"，不要伪装成已生效。

#### `DebugDisclosure`

- 默认折叠；分组：能力、链路、MLO、检查点、事务、日志；
- 每组显示状态摘要；展开后显示详情；
- 复制报告前脱敏。

#### `ConsoleSheet`

- 日志限长（例如 2000 行），暂停/清空/复制；
- 不自动滚动打断用户；
- 敏感信息打码。

#### `RiskNotice`

- 6 GHz / MLO / HBS 的研究状态；
- 文案："当前未实现/未验证"，不显示"已开启"。

---

## 5. 信息架构

### 5.1 主导航

手机：底部 `NavigationBar`，3 个目的地 + 顶部设置入口：

1. **连接（Home）**
2. **射频（Radio）**
3. **诊断（Diagnostics）**
4. 设置：顶部 bar 的 icon → `Settings` 页面

宽屏（≥600dp）：`NavigationRail` + 双栏。

> 这不是 FlClash 的"代理/订阅/连接/日志"结构；我们的结构由热点工具的任务决定。

### 5.2 页面结构

#### 连接（Home）

```text
TopAppBar: "hotspot unlock" + 设置
PermissionBanner（如需要）
SignalHero：状态 + 信道 + 速率 + 启动/停止
MetricTile × 3：频宽 / 协议 / 安全
RiskNotice（6GHz/MLO，如相关）
"查看诊断" 文本按钮
```

#### 射频（Radio）

```text
TopAppBar: "射频配置"
Section: 频段（2.4/5/6；6 禁用时解释）
Section: 频宽（SegmentedButton）
Section: 信道（SpectrumRuler + 当前/自动）
Section: 安全（SegmentedButton）
Switch: Wi-Fi 7 请求
DraftBadge + 主按钮 "应用并启动"
```

#### 诊断（Diagnostics）

```text
TopAppBar: "诊断"
摘要卡：权限 / 版本 / 最近检查
DebugDisclosure:
  - 能力
  - AP 链路
  - MLO 诊断 / 实验
  - 配置检查点
  - 闲置事务
  - 日志（打开 ConsoleSheet）
复制脱敏报告
```

#### 设置（Settings）

```text
外观：跟随系统 / 浅色 / 深色；动态取色开关
语言：跟随系统 / 中文 / English
闲置自动关闭：读取/保存
关于：版本、构建、开源许可、风险说明
```

### 5.3 关键流程

```text
打开 App
  → 权限检查
  → 无权限：PermissionBanner（去授权）
  → 有权限：Home 显示当前状态
  → 改配置：Radio（草稿）
  → Apply：确认 → 启动 → 状态核对
  → 失败：显示实测值 + 下一步（刷新/诊断）
  → 成功：Hero 状态更新，不弹庆祝弹窗
```

---

## 6. Expressive moments（只做这几处）

| 场景 | 表现 | 约束 |
|---|---|---|
| 启动/停止 | Hero 容器形状/颜色 spring 过渡；进度指示 | 状态文案必须同步；不伪造成功 |
| 信道切换 | SpectrumRuler 选中块滑移/形变 | 不重排整页；可中断 |
| 首次成功 | 轻微 scale/色阶变化 + 文案 | 不撒花、不震动过度 |
| 错误 | 内联卡片 + 图标 + 下一步 | 不抖动屏幕；不只靠红色 |
| 权限恢复 | Banner 收起 + Hero 恢复 | 不重复弹窗 |

> "Expressive"不是"每个组件都弹"。强调必须映射重要性。

---

## 7. 无障碍

必须通过：

- 触摸目标 ≥ 48×48dp；
- 正文对比度 ≥ 4.5:1；大字号 ≥ 3:1；
- 状态不只靠颜色：图标 + 文字 + 形状；
- 字体缩放 200% 不截断、不重叠；
- TalkBack 可读出：状态、数值、单位、按钮目的、禁用原因；
- 支持"减少动效"：spring → crossfade/standard；
- 支持横屏/平板；不锁死单列；
- 错误提示可被读屏聚焦，且不只显示在 Snackbar。

---

## 8. 可选的品牌玻璃层（不属于 M3 规范）

> 如果主人仍想要"液态玻璃"质感：它可以做，但**不是 Google M3 Expressive 的组件**，也不能成为主视觉。我们把它定义为独立的品牌层 **Frosted Signal**，并严格限范围。

### 8.1 允许的范围

- 只用于 `SignalHero` 背景、BottomSheet 顶部、FloatingToolbar 底板；
- 不做全屏模糊；不在滚动列表/长文本后面实时模糊；
- 默认开启仅限支持设备；设置里可关闭。

### 8.2 实现

- API 31+：`RenderEffect.createBlurEffect` + 半透明渐变 + 细边框；
- API 33+：可用 AGSL `RuntimeShader` 做轻微折射/噪点；
- 低端/省电/减少动效：降级为 `surfaceContainer` 纯色/渐变；
- 文字必须放在足够不透明的 scrim 上，保证 4.5:1。

### 8.3 性能预算

- 玻璃区域面积 ≤ 屏幕 25%；
- 不嵌套多层 blur；
- 缓存静态背景；只在状态变化时重绘；
- 用 Macrobenchmark 对比开启/关闭的帧时间与耗电；
- 出现掉帧/发热时自动降级。

### 8.4 原创性

- 不复制 FlClash 的 `liquid_glass.frag` 或任何 shader；
- 不复制其玻璃卡片布局、圆角参数、配色；
- 独立实现，记录设计来源与参数。

---

## 9. Compose 实现结构

```text
app/src/main/java/com/btmy/wifi7hotspot/
├── ui/
│   ├── theme/
│   │   ├── Color.kt        # 品牌 fallback + StatusColors
│   │   ├── Type.kt         # Typography + tabular numbers
│   │   ├── Shape.kt        # M3 shape scale + 品牌 Shape
│   │   ├── Motion.kt       # expressive/standard 选择
│   │   └── Theme.kt        # MaterialExpressiveTheme + dynamic color
│   ├── components/
│   │   ├── SignalHero.kt
│   │   ├── MetricTile.kt
│   │   ├── SpectrumRuler.kt
│   │   ├── BandwidthSelector.kt
│   │   ├── SecuritySelector.kt
│   │   ├── PermissionBanner.kt
│   │   ├── DraftBadge.kt
│   │   ├── DebugDisclosure.kt
│   │   ├── ConsoleSheet.kt
│   │   └── RiskNotice.kt
│   ├── screens/
│   │   ├── home/
│   │   ├── radio/
│   │   ├── diagnostics/
│   │   └── settings/
│   └── navigation/
└── ...
```

### 9.1 主题骨架

```kotlin
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        darkTheme -> BrandDarkColors
        else -> BrandLightColors
    }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}
```

> 如果 `MaterialExpressiveTheme` 在锁定版本中不可用，退回 `MaterialTheme` + 自定义 motion/typography；组件层不变。

### 9.2 版本与构建

- `material3:1.5.0-beta02` 锁定；不追 alpha；
- 说明：截至 2026-10，`material3` 稳定版 1.4.0 不含完整的 Expressive 组件集；完整组件在 1.5.0-beta02。首版接受 beta，但必须锁版本、包 wrapper；如果 beta 阻塞，退回 1.4.0 + 自实现 Expressive 效果；
- `androidx.graphics.shapes` 用于 shape morph；
- `compileSdk` 按依赖要求抬高（可能 36/37）；
- R8 + Baseline Profile；
- 新增 Compose 依赖后，APK 体积预期从 <1 MB 到几 MB；记录实际值；
- 保留现有 Rust core 与 Shizuku/Root 执行路径，不在本次 UI 重构中改特权边界。

### 9.3 状态与数据

- `ViewModel` + `StateFlow`；
- `collectAsStateWithLifecycle`；
- UI 只消费 `wifi7core` 的 JSON；不复制信道表/校验逻辑；
- 仅前台轮询；退后台停止；
- 日志限长；诊断按需加载。

---

## 10. 不抄 FlClash：验收清单

发布前逐项确认：

- [ ] 没有 FlClash 的源代码、shader、图标、插画、字体、音频；
- [ ] 没有复制其页面结构（代理/订阅/连接/日志）；
- [ ] 没有复制其配色值、圆角参数、玻璃参数、动效曲线；
- [ ] 没有复制其文案/名称/品牌元素；
- [ ] 所有视觉决策能回溯到本文的 token 或 M3 官方规范；
- [ ] 玻璃层是独立实现，有设计记录；
- [ ] 仓库中不存在 GPL-3.0 代码片段；
- [ ] 第三方依赖的许可证已记录。

> "参考高层交互"可以；"复制实现"不可以。拿不准时，按"没有它也能从 M3 文档推导出来"来判断。

---

## 11. 迁移计划

1. **Phase 0：主题与 token** — Color/Type/Shape/Motion/Theme，先做一个静态预览页。
2. **Phase 1：壳与 Home** — `Scaffold` + NavigationBar + SignalHero + MetricTile；Java 旧界面保留回退。
3. **Phase 2：Radio** — SpectrumRuler、分段选择、草稿/运行分离、Apply 流。
4. **Phase 3：Diagnostics** — DebugDisclosure、ConsoleSheet、复制脱敏报告。
5. **Phase 4：Settings** — 外观/语言/闲置/关于。
6. **Phase 5：Expressive polish** — 动效、形变、玻璃层（可选）、Baseline Profile。
7. **Phase 6：清理** — 删除旧 Java UI，更新文档与截图。

每阶段验收：M3 角色无硬编码、浅/深色、字体 200%、TalkBack、减少动效、截图对比。

---

## 12. 设计验收清单

### 12.1 视觉

- [ ] 所有颜色来自 `MaterialTheme.colorScheme` 或 `StatusColors`；
- [ ] 所有圆角来自 `MaterialTheme.shapes` 或品牌 Shape；
- [ ] 字体来自 `MaterialTheme.typography`；
- [ ] 数字使用 tabular；
- [ ] 页面只有一个英雄区域；
- [ ] 没有"每个卡片都在动"。

### 12.2 交互

- [ ] 主操作在首屏可见；
- [ ] 草稿/运行值明确区分；
- [ ] 失败显示实测值 + 下一步；
- [ ] 未知状态显示"未知"，不显示 0/成功；
- [ ] 破坏性操作二次确认。

### 12.3 无障碍

- [ ] 48dp 触摸目标；
- [ ] 4.5:1 对比度；
- [ ] 字体 200% 不截断；
- [ ] TalkBack 可读；
- [ ] 减少动效生效；
- [ ] 状态不只靠颜色。

### 12.4 性能

- [ ] 冷启动有 Baseline Profile；
- [ ] 长列表稳定 key；
- [ ] 玻璃层面积/帧时间/耗电有数据；
- [ ] APK 体积记录；
- [ ] 前后台轮询可控。

### 12.5 原创性

- [ ] 第 10 节全部勾选。

---

## 13. 待定决策

1. 品牌 seed 最终用 `#006A6A` 还是其他？建议先做 A/B 静态对比。
2. 动态取色默认开还是关？建议默认开，设置可关。
3. 玻璃层默认开还是仅 Hero？建议仅 Hero，且可关。
4. 是否保留"连续圆角"作为品牌细节？建议只用于 Hero/图标底板。
5. 宽屏（平板/折叠）是否首版支持？建议布局预留，首版只做手机。

---

## 14. 参考

- [Material 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)
- [Compose Material 3 releases](https://developer.android.com/jetpack/androidx/releases/compose-material3)
- [Material Design 3](https://m3.material.io/)
- [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles)
- [项目读本](../GUIDE.md)
- [文档导航](../README.md)
