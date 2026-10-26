package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Project design spec §3.3. Increased shapes retain Google's M3 defaults.
 * Full/pill buttons retain the component defaults; no global squircle replacement.
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

val AppPillShape = CircleShape
