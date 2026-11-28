package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Official Material 3 circular corner scale for standard components (Chip, Menu, Dialog, Tile).
 * Staying on [RoundedCornerShape] preserves M3 proportions and hardware `Outline.Rounded` fast paths.
 * 中文：标准组件使用的官方 Material 3 圆角阶梯，保留 [RoundedCornerShape] 以复用硬件圆角裁切与阴影快路径。
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

/**
 * Opt-in brand shapes outside Material 3's 6-step scale:
 * - `hero`: G2-continuous 28dp corners reserved for the Dashboard `SignalHero` card.
 * - `card`: G2-continuous 24dp corners reserved for `SectionCard`.
 * - `dockIndicator`: full stadium capsule concentric with the outer [AppPillShape] dock.
 * 中文：M3 标准六阶之外的品牌定制形状，分别用于主视觉卡片（28dp 连续圆角）、分组卡片（24dp 连续圆角）与胶囊指示器。
 */
object BrandShapes {
    val hero = ContinuousCornerShape(28.dp)
    val card = ContinuousCornerShape(24.dp)
    val dockIndicator = CircleShape
}

/** Full stadium pill shape shared by status pills and floating capsules. 中文：状态标签与悬浮胶囊共用的全圆角胶囊形状。 */
val AppPillShape = CircleShape
