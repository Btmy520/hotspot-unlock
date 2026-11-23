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
    val extendedRailWidth = 204.dp
    val icon = 24.dp
    val inlineIcon = 20.dp

    fun windowWidthClass(availableWidth: Dp): WindowWidthClass = when {
        availableWidth >= expandedBreakpoint -> WindowWidthClass.Expanded
        availableWidth >= railBreakpoint -> WindowWidthClass.Medium
        else -> WindowWidthClass.Compact
    }

    fun usesNavigationRail(availableWidth: Dp): Boolean =
        availableWidth >= railBreakpoint

    fun usesExtendedRail(availableWidth: Dp): Boolean =
        availableWidth >= extendedRailBreakpoint

    fun usesTwoPaneContent(contentWidth: Dp, fontScale: Float = 1f): Boolean =
        contentWidth >= twoPaneContentBreakpoint && fontScale < LargeFontSingleColumnThreshold

    fun pagePadding(availableWidth: Dp): Dp =
        if (availableWidth >= railBreakpoint) pageWide else page
}

private const val LargeFontSingleColumnThreshold = 1.5f
