package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** User-directed iOS-inspired card radii (2026-11-15), expressed as M3 theme tokens.
 * Hero 28dp, standard cards 24dp, inset tiles 12dp; pills keep component defaults.
 * Independent G2-continuous corner approximation; not Apple's proprietary contour.
 * Values describe corner footprints rather than circular radii.
 */
val AppShapes = Shapes(
    extraSmall = ContinuousCornerShape(4.dp),
    small = ContinuousCornerShape(8.dp),
    medium = ContinuousCornerShape(12.dp),
    large = ContinuousCornerShape(24.dp),
    extraLarge = ContinuousCornerShape(28.dp),
    extraExtraLarge = ContinuousCornerShape(48.dp),
)

val AppPillShape = CircleShape
