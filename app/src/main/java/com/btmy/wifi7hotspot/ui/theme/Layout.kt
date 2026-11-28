package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 canonical window width classes for phone, foldable, and tablet layouts.
 * 中文：面向直板手机、折叠屏与平板的 Material 3 标准窗口宽度分级。
 */
enum class WindowWidthClass {
    /** < 600dp: standard phones, foldable cover screens, narrow split-screen panes. 中文：< 600dp 紧凑屏（手机/外屏/窄分屏）。 */
    Compact,
    /** 600dp..839dp: unfolded foldables, compact tablets, half split-screen. 中文：600dp..839dp 中等屏（展开折叠屏/小平板）。 */
    Medium,
    /** >= 840dp: tablets and landscape unfolded foldables. 中文：>= 840dp 宽屏（平板/横屏折叠屏）。 */
    Expanded,
}

/**
 * User-selectable UI layout preset enabling slab phones to preview foldable and tablet layouts.
 * 中文：用户可选的界面布局模式，支持在直板手机上切换并预览折叠屏与平板自适应布局。
 */
enum class UiLayoutMode(val key: String) {
    AUTO("auto"),
    PHONE("phone"),
    FOLDABLE("foldable"),
    TABLET("tablet"),
    ;

    companion object {
        /** Resolves a persisted key to [UiLayoutMode], defaulting to [AUTO]. 中文：将持久化键值解析为布局模式，未知时回退至 [AUTO]。 */
        fun fromKey(raw: String?): UiLayoutMode =
            entries.firstOrNull { it.key == raw } ?: AUTO
    }
}

/**
 * User-selectable navigation dock style: classic horizontal pill/rail vs radial arc around the FAB.
 * 中文：用户可选的导航栏样式：经典悬浮胶囊/侧栏，或环绕启停按钮的径向弧形导航。
 */
enum class UiDockStyle(val key: String) {
    CLASSIC("classic"),
    ARC("arc"),
    ;

    companion object {
        /**
         * Resolves a persisted key to [UiDockStyle], falling back to [defaultStyle].
         * 中文：将持久化键值解析为导航样式，缺省回退至 [defaultStyle]。
         */
        fun fromKey(raw: String?, defaultStyle: UiDockStyle = ARC): UiDockStyle =
            entries.firstOrNull { it.key == raw } ?: defaultStyle
    }
}

/**
 * Centralized spacing tokens, arc-dock geometry, and responsive breakpoints (design spec §3.4/3.7).
 * 中文：全应用统一的间距尺寸、弧形导航几何参数与响应式断点定义（设计规范 §3.4/3.7）。
 */
object AppSpacing {
    val grid = 4.dp
    val page = 16.dp
    val pageWide = 24.dp
    val card = 16.dp
    val cardGap = 12.dp
    val group = 24.dp
    val titleGap = 8.dp
    val minimumListHeight = 56.dp
    val minimumTouchTarget = 48.dp
    val railBreakpoint = 600.dp
    val expandedBreakpoint = 840.dp
    val extendedRailBreakpoint = 1040.dp
    val twoPaneContentBreakpoint = 680.dp
    val maxReadableContentWidth = 680.dp
    val maxExpandedContentWidth = 1120.dp
    val compactRailWidth = 88.dp
    val extendedRailWidth = 168.dp
    val foldablePreviewWidth = 860.dp
    val tabletPreviewWidth = 1120.dp
    val phonePreviewMaxWidth = 412.dp
    val arcDockFabSize = 80.dp
    val arcDockFabShadowDiscSize = 68.dp
    val arcDockFabIconSize = 30.dp
    val arcDockOrbitRadius = 102.dp
    val arcDockSatelliteSize = 62.dp
    val arcDockClusterSize = 176.dp
    val icon = 24.dp
    val inlineIcon = 20.dp

    /**
     * Polar angle in degrees for an arc-dock satellite button (180° = left, 225° = up-left, 270° = top).
     * 中文：计算弧形导航卫星按钮的极角（屏幕坐标系：180° 正左、225° 左上、270° 正上）。
     */
    fun arcDockItemAngleDegrees(index: Int, count: Int = 3): Float {
        if (count <= 1) return 225f
        val clamped = index.coerceIn(0, count - 1)
        return 180f + (90f * clamped.toFloat() / (count - 1).toFloat())
    }

    /** Classifies [availableWidth] into a Material 3 [WindowWidthClass]. 中文：按可用宽度返回对应的 Material 3 窗口宽度分级。 */
    fun windowWidthClass(availableWidth: Dp): WindowWidthClass = when {
        availableWidth >= expandedBreakpoint -> WindowWidthClass.Expanded
        availableWidth >= railBreakpoint -> WindowWidthClass.Medium
        else -> WindowWidthClass.Compact
    }

    /** Returns whether the side navigation rail should replace the bottom dock. 中文：判断当前宽度与布局模式是否应切换至左侧导航栏。 */
    fun usesNavigationRail(availableWidth: Dp, mode: UiLayoutMode = UiLayoutMode.AUTO): Boolean = when (mode) {
        UiLayoutMode.PHONE -> false
        UiLayoutMode.FOLDABLE, UiLayoutMode.TABLET -> true
        UiLayoutMode.AUTO -> availableWidth >= railBreakpoint
    }

    /** Returns whether the navigation rail should expand to its wide tablet form. 中文：判断是否应启用平板宽版侧边导航栏。 */
    fun usesExtendedRail(availableWidth: Dp, mode: UiLayoutMode = UiLayoutMode.AUTO): Boolean = when (mode) {
        UiLayoutMode.PHONE, UiLayoutMode.FOLDABLE -> false
        UiLayoutMode.TABLET -> true
        UiLayoutMode.AUTO -> availableWidth >= extendedRailBreakpoint
    }

    /**
     * Returns whether pages should use a two-pane bento layout, falling back to single column at large fonts.
     * 中文：判断页面内容是否启用双栏布局；手机模式或大字号（>= 1.5x）时自动回退单栏。
     */
    fun usesTwoPaneContent(
        contentWidth: Dp,
        fontScale: Float = 1f,
        mode: UiLayoutMode = UiLayoutMode.AUTO,
    ): Boolean {
        if (mode == UiLayoutMode.PHONE) return false
        return contentWidth >= twoPaneContentBreakpoint && fontScale < LargeFontSingleColumnThreshold
    }

    /**
     * Computes a proportional density scale so narrow phones render a full foldable or tablet canvas
     * without clipping or horizontal scrollbars.
     * 中文：计算等比密度缩放系数，使窄屏手机能完整预览 860dp 折叠屏或 1120dp 平板画布而不裁切。
     */
    fun previewDensityScale(actualWidth: Dp, mode: UiLayoutMode): Float {
        if (actualWidth <= 0.dp) return 1f
        val targetWidth = when (mode) {
            UiLayoutMode.FOLDABLE -> foldablePreviewWidth
            UiLayoutMode.TABLET -> tabletPreviewWidth
            UiLayoutMode.AUTO, UiLayoutMode.PHONE -> return 1f
        }
        return (actualWidth.value / targetWidth.value).coerceIn(MinPreviewScale, 1f)
    }

    /** Returns responsive horizontal page padding for [availableWidth]. 中文：按可用宽度返回对应的页面外边距。 */
    fun pagePadding(availableWidth: Dp): Dp =
        if (availableWidth >= railBreakpoint) pageWide else page
}

private const val LargeFontSingleColumnThreshold = 1.5f
private const val MinPreviewScale = 0.34f
