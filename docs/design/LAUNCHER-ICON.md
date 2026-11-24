# 桌面图标适配：ColorOS 的「四格 / 双格」到底是怎么来的

> 面向：想让 `hotspot unlock` 的图标在 OPPO / 一加 / realme 桌面上不论怎么变形都好看的开发者。
> 结论先看第 1 节；只想改代码的直接跳到第 4 节。
> 最后校对：2026-10-26，对应 App `1.10.0` / versionCode `13`，设备 OPPO Find X7 Ultra（PHY120）/ Android 16 / ColorOS。

---

## 1. 一句话结论

**「四格」= 2×2 磁贴，「双格」= 1×2 / 2×1 磁贴**，是 ColorOS 16「灵感桌面」里长按图标、拖底部白色弧线就能把图标撑大的那三种尺寸。

- **系统预置应用走 ART+ 多比例资源**：`/data/oplus/uxicons/<包名>/` 下按比例分文件，背景按新比例重绘、主体保持 1×1 尺寸居中。
- **普通 APK 没有这条通道**：ART+ 目录属于系统（写它要 root 或主题/图标包），APK 里没有"2×2 图标"这种资源位。
- 所以第三方 App 的"适配"落在**自适应图标的几何分层**上：让系统无论把 108dp 画布缩放、裁切还是换遮罩，都不会露出白边、切掉主体、或者把背景撕开。

---

## 2. ColorOS 侧：ART+ 的多比例规格

OPPO 没有公开这份规范。下面的取值来自社区逆向项目 [Costben/ArtPlus](https://github.com/Costben/ArtPlus)（直接读写 `/data/oplus/uxicons` 的 ColorOS 15+ 主题工具）与 [peasoft/PICP-ColorOS](https://github.com/peasoft/PICP-ColorOS)（ColorOS 7 时代的 `/data/oppo/uxicons`）。**当作"实测值"看，不要当作官方保证。**

每个包一个目录，按后缀区分磁贴比例：

| 磁贴 | 后缀 | 画布尺寸（社区逆向值） | 说明 |
|---|---|---|---|
| 1×1 | 无 | 240 × 240 | 普通图标，桌面绝大多数情况 |
| 1×2 | `_1x2` | 240 × 820 | 竖着拉长的「双格」 |
| 2×1 | `_2x1` | 820 × 240 | 横着拉长的「双格」 |
| 2×2 | `_2x2` | 704 × 704 | 「四格」大图标 |

每种比例一套图层：

```
recbg.png            recbg_1x2.png      recbg_2x1.png      recbg_2x2.png      背景（可延展）
recfg.png            recfg_1x2.png      recfg_2x1.png      recfg_2x2.png      主体前景
rec_night.png        rec_night_1x2.png  ...                                 暗色主体
monochrome.png       monochrome_1x2.png monochrome_2x1.png monochrome_2x2.png  单色（主题图标）
```

**关键在布局规则，不在文件名**：生成 `_1x2` / `_2x1` / `_2x2` 时，ArtPlus 走的是

1. **背景**：按新宽高比重新渲染（拉伸 / 重新铺满），拿到一块更大的"盘子"；
2. **前景**：拿 1×1 的 240×240 直接 `centerOnCanvas` 居中放进 240×820 / 820×240 / 704×704 画布，**不放大**；
3. **单色**：同样只居中、不放大。

换成视觉语言：**图标变大时，长大的是底板，不是主体。** 这正是它比"把 1×1 图标硬放大 2 倍"高级的地方——主体不会糊、不会被裁，也不会显得脸贴脸。

本项目按同一规则生成的四套资源（[launcher-icon-artplus.png](launcher-icon-artplus.png)，`--artplus` 产物）：底板随比例变形、主体始终是那一个尺寸居中。

---

## 3. 系统拿不到 ART+ 时怎么办

第三方 App（没 root、没装图标包）没有 `_1x2` / `_2x2` 资源，ColorOS 会**回退到应用自己的 `AdaptiveIconDrawable`**，也就是你 APK 里 `mipmap-anydpi-v26/ic_launcher.xml` 那一层。此时系统大概率的做法是把这张 108dp 画布按新磁贴去缩放 / 居中 / 套遮罩——细节随 ColorOS 版本变，不可控。

不可控的部分交给系统，可控的部分（也就是 APK 里能改的）只有五条：

| # | 要求 | 为什么 |
|---|---|---|
| 1 | 画布 108dp，可见视口 72dp，**主体落在中心 66dp 安全圆内** | 换个遮罩（圆 / 方 / 水滴 / 云朵）也会被裁；出圈就被切 |
| 2 | **背景满幅到边**，不要留透明边 | 变形 / 缩放时任何透明区域都会露底、露白边 |
| 3 | **不要烘焙圆角、边框、投影** | 系统会自己套遮罩；你自己烘焙一层，放大后就变成"框中框" |
| 4 | 提供 `monochrome` 单色层（API 33+） | ColorOS 13+ 的「主题图标」/ 单色桌面靠它重上色；没有它就只能退化成灰图或原图 |
| 5 | 各密度 `mipmap-*/` 兜底 + `android:roundIcon` | 非自适应图标的启动器、快捷方式、分享面板等仍会取位图 |

反过来说：**你没法让"四格"里主体比"一格"更大或更小**——那是系统/ART+ 决定的。App 侧能做的是"被怎么摆都不难看"。

---

## 4. 本项目怎么做（已落地）

### 4.1 图层拆成三层

```
drawable/ic_launcher_background.xml   ← 满幅竖向渐变（#142138 → #05080E），无圆角无边框
mipmap-*/ic_launcher_foreground.png   ← 108dp 画布，主体居中，边缘柔化到透明
mipmap-*/ic_launcher_monochrome.png   ← 平涂白色剪影（系统负责重上色）
mipmap-anydpi-v26/ic_launcher.xml     ← background + foreground
mipmap-anydpi-v33/ic_launcher.xml     ← 同上 + monochrome
```

- `mipmap-anydpi-v33` 只在 API 33+ 被选中（Android 13 才认识 `<monochrome>`），29～32 继续落回 `-v26`。
- 前景把原图的 `#050505` 底色键掉，主体缩到 76dp 并做椭圆柔边（`FADE = 0.24`），所以**没有一条硬边会落进可见视口**：系统把它撑成 1×2 / 2×2 时，接上去的是渐变背景，不是照片截断线。
- 旧的 `tools/icon-src/ic_launcher_art.png` 保留原始美术稿，图标只是它的一次渲染结果。

### 4.2 重新生成

```bash
python3 tools/gen_launcher_icons.py --preview     # 重写 res/ 下的位图 + 出对比图
python3 tools/gen_launcher_icons.py --artplus     # 额外生成 ART+ 包（root 设备用）
```

- `--preview` → `build/icon-preview/ratios.png`：1×1 / 1×2 / 2×1 / 2×2 四种磁贴 + 圆/方/圆角三种遮罩的模拟图（仓库里存了一份：[launcher-icon-ratios.png](launcher-icon-ratios.png)）。
- `--artplus` → `build/artplus/com.btmy.wifi7hotspot/`，按第 2 节规则生成 `recbg_1x2.png` / `recfg_2x2.png` / `monochrome_2x1.png` 等 16 个文件（recbg / recfg / rec_night / monochrome × 四种比例），并打印推送到 `/data/oplus/uxicons/` 的命令。
- 想换美术：改 `tools/icon-src/ic_launcher_art.png`（建议 432×432、纯色背景、主体居中）再重跑。要退回旧的满幅照片版：`git checkout -- app/src/main/res`，再删掉新增的 `mipmap-anydpi-v33/`、`mipmap-*/ic_launcher_monochrome.png` 与 `drawable/ic_launcher_background.xml`。

### 4.3 真机验证（Find X7 Ultra / ColorOS 16）

```bash
./build.sh --install            # 或 adb install -r hotspot-unlock.apk
# 桌面长按图标 → 拖底部白色弧线 → 逐个试 1×2 / 2×1 / 2×2
```

改完图标桌面不刷新时，按顺序试：

1. `adb shell am force-stop <桌面包名>`（ColorOS 桌面一般是 `com.oplus.launcher`）或直接重启手机；
2. 卸载重装（versionCode 不变时桌面图标缓存最容易赖着不走；`1.10.0` 记得同步改 versionCode）；
3. 桌面设置里切一次图标风格（方格 ↔ 圆形）强制重绘。

检查 APK 里到底吃的是哪一层：

```bash
tools/aapt2 dump badging hotspot-unlock.apk | grep application-icon
# API 33 设备上应指向 res/mipmap-anydpi-v33/ic_launcher.xml
tools/aapt2 dump resources hotspot-unlock.apk | grep -A2 "mipmap/ic_launcher_monochrome"
```

---

## 5. 坑

- **ColorOS 的「重绘 / ART+」图标风格会盖掉你的图标**：设置里选了重绘，系统会按自己的形状重画第三方图标（OPPO 官方说法是"保留原设计方式、统一形状"）。这时你的自适应图标只是被参考的素材，四格/双格也由它接管——想验证自己的图标，先把图标风格切回默认。
- **`monochrome` 层要平涂**：带渐变或阴影的剪影被系统染成单色后会糊成一团。
- **别在 `-v26` 里写 `<monochrome>`**：虽然新 aapt2 能编过、旧系统一般也会忽略未知子标签，但用 `-v33` 目录是零风险的做法。
- **ART+ 目录不属于 App**：普通安装写不进去；要么 root 后手工写（`--artplus`），要么做成主题包。这也是"为什么 OPPO 自家图标能完美变形、我的不行"的根本原因。
- **单个 App 无法选择磁贴尺寸**：1×2 / 2×2 是用户在桌面上拖出来的，App 只能保证被拖大以后不崩。

---

## 6. 参考

- [ColorOS 16「灵感桌面」桌面图标自由缩放（社区实测：1X2 / 2X1 / 2X2）](https://www.douyin.com/search/coloros16%E5%BA%94%E7%94%A8%E5%9B%BE%E6%A0%87%E5%A4%AA%E5%A4%A7%E4%BA%86)
- [ColorOS 16 桌面图标自由缩放（ZOL 问答）](https://ask.zol.com.cn/x/35871893.html)
- [OPPO 官方：桌面图标风格的设置方法（重绘第三方图标的态度）](https://support.oppo.com/cn/answer/?aid=SI2107127)
- [Costben/ArtPlus：ART+ 分层图标规格、`/data/oplus/uxicons` 目录结构](https://github.com/Costben/ArtPlus)
- [peasoft/PICP-ColorOS：ColorOS 7 时代的 Art+ 图标格式与原理](https://github.com/peasoft/PICP-ColorOS)
- [Android 自适应图标官方规范（108 / 72 / 66dp）](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive)
