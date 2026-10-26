package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Centralized dimensions from project design spec §3.4/3.7. */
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
    val icon = 24.dp
    val inlineIcon = 20.dp

    fun pagePadding(availableWidth: Dp): Dp =
        if (availableWidth >= railBreakpoint) pageWide else page
}
