package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/** Keep the official M3 scale, line heights, weights and emphasized styles.
 * Android resolves the system sans-serif family; no font assets or fixed font scale.
 */
val AppTypography = Typography(fontFamily = FontFamily.SansSerif)

/** Opt in for metrics without forcing tabular figures on prose. */
fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")
