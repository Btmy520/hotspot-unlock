package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Official M3 circular corner scale for standard components (Chip, Menu, Dialog, Tile).
 * Keeping M3 tokens on RoundedCornerShape preserves standard proportions and hardware
 * Outline.Rounded clipping/shadow fast paths.
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

/** Opt-in custom shapes outside M3's 6-step scale.
 * - hero: G2-continuous 28dp corners reserved for the Dashboard SignalHero card.
 * - card: G2-continuous 24dp corners reserved for SectionCard.
 * - dockIndicator: full stadium capsule concentric with the outer AppPillShape FloatingDock.
 */
object BrandShapes {
    val hero = ContinuousCornerShape(28.dp)
    val card = ContinuousCornerShape(24.dp)
    val dockIndicator = CircleShape
}

val AppPillShape = CircleShape
