package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Material 3 canonical window width classes for phone, foldable, and tablet layouts. */
enum class WindowWidthClass {
    /** < 600dp: standard phones, foldable cover screens, narrow split-screen panes. */
    Compact,
    /** 600dp..839dp: unfolded foldables (portrait/square), compact tablets, half split-screen. */
    Medium,
    /** >= 840dp: tablets and unfolded foldables in landscape orientation. */
    Expanded,
}

/** User-selectable UI layout preset so slab phones can interactively test foldable & tablet layouts. */
enum class UiLayoutMode(val key: String) {
    AUTO("auto"),
    PHONE("phone"),
    FOLDABLE("foldable"),
    TABLET("tablet"),
    ;

    companion object {
        fun fromKey(raw: String?): UiLayoutMode =
            entries.firstOrNull { it.key == raw } ?: AUTO
    }
}

/** User-selectable navigation dock style: classic horizontal pill/rail vs radial arc wrapping the Start button. */
enum class UiDockStyle(val key: String) {
    CLASSIC("classic"),
    ARC("arc"),
    ;

    companion object {
        fun fromKey(raw: String?, defaultStyle: UiDockStyle = ARC): UiDockStyle =
            entries.firstOrNull { it.key == raw } ?: defaultStyle
    }
}

/** Centralized dimensions and responsive breakpoints from project design spec §3.4/3.7. */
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

    /** Polar angle in degrees (screen coords: 180° = left of FAB, 225° = up-left, 270° = above FAB). */
    fun arcDockItemAngleDegrees(index: Int, count: Int = 3): Float {
        if (count <= 1) return 225f
        val clamped = index.coerceIn(0, count - 1)
        return 180f + (90f * clamped.toFloat() / (count - 1).toFloat())
    }

    fun windowWidthClass(availableWidth: Dp): WindowWidthClass = when {
        availableWidth >= expandedBreakpoint -> WindowWidthClass.Expanded
        availableWidth >= railBreakpoint -> WindowWidthClass.Medium
        else -> WindowWidthClass.Compact
    }

    fun usesNavigationRail(availableWidth: Dp, mode: UiLayoutMode = UiLayoutMode.AUTO): Boolean = when (mode) {
        UiLayoutMode.PHONE -> false
        UiLayoutMode.FOLDABLE, UiLayoutMode.TABLET -> true
        UiLayoutMode.AUTO -> availableWidth >= railBreakpoint
    }

    fun usesExtendedRail(availableWidth: Dp, mode: UiLayoutMode = UiLayoutMode.AUTO): Boolean = when (mode) {
        UiLayoutMode.PHONE, UiLayoutMode.FOLDABLE -> false
        UiLayoutMode.TABLET -> true
        UiLayoutMode.AUTO -> availableWidth >= extendedRailBreakpoint
    }

    fun usesTwoPaneContent(
        contentWidth: Dp,
        fontScale: Float = 1f,
        mode: UiLayoutMode = UiLayoutMode.AUTO,
    ): Boolean {
        if (mode == UiLayoutMode.PHONE) return false
        return contentWidth >= twoPaneContentBreakpoint && fontScale < LargeFontSingleColumnThreshold
    }

    /** Computes proportional density multiplier so a narrow slab phone renders a full 860dp foldable
     * or 1120dp tablet canvas without clipping or horizontal scrollbars.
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

    fun pagePadding(availableWidth: Dp): Dp =
        if (availableWidth >= railBreakpoint) pageWide else page
}

private const val LargeFontSingleColumnThreshold = 1.5f
private const val MinPreviewScale = 0.34f
