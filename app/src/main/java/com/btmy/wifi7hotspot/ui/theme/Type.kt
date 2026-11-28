package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/**
 * Official Material 3 typography scale resolved against the system sans-serif family.
 * Avoids bundled font assets or fixed font scaling so accessibility font sizes always apply.
 * 中文：沿用官方 Material 3 排版阶梯与系统无衬线字体，不固定字号缩放以完整支持系统无障碍大字号。
 */
val AppTypography = Typography(fontFamily = FontFamily.SansSerif)

/**
 * Enables tabular numerals (`tnum`) on a [TextStyle] for aligned metrics without affecting prose.
 * 中文：为指标数字开启等宽数字排版特性（`tnum`），避免实时数值跳动并保持正文不变。
 */
fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")
