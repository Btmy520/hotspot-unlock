package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min
import kotlin.math.pow

/** Independently constructed squircle-style corners, not Apple's proprietary contour.
 * Two cubic segments per corner meet with matching first and second derivatives.
 * Each end has zero curvature, joining the straight edges with geometric G2 continuity.
 * The extent is the corner footprint, not a circular arc radius.
 */
class ContinuousCornerShape private constructor(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    constructor(extent: Dp) : this(CornerSize(extent), CornerSize(extent), CornerSize(extent), CornerSize(extent)) {
        require(extent.value.isFinite() && extent.value >= 0f)
    }

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize): CornerBasedShape =
        ContinuousCornerShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?): Boolean = other is ContinuousCornerShape &&
        topStart == other.topStart && topEnd == other.topEnd &&
        bottomEnd == other.bottomEnd && bottomStart == other.bottomStart

    override fun hashCode(): Int =
        31 * (31 * (31 * topStart.hashCode() + topEnd.hashCode()) + bottomEnd.hashCode()) + bottomStart.hashCode()

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val rawTopLeft = if (layoutDirection == LayoutDirection.Ltr) topStart else topEnd
        val rawTopRight = if (layoutDirection == LayoutDirection.Ltr) topEnd else topStart
        val rawBottomRight = if (layoutDirection == LayoutDirection.Ltr) bottomEnd else bottomStart
        val rawBottomLeft = if (layoutDirection == LayoutDirection.Ltr) bottomStart else bottomEnd
        val tl = continuousCornerExtent(rawTopLeft, size.width, size.height)
        val tr = continuousCornerExtent(rawTopRight, size.width, size.height)
        val br = continuousCornerExtent(rawBottomRight, size.width, size.height)
        val bl = continuousCornerExtent(rawBottomLeft, size.width, size.height)
        if (tl + tr + br + bl == 0f) {
            return Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
        }
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(tl, 0f)
            lineTo(w - tr, 0f)
            continuousCornerSegments(tr).forEach { segment ->
                cubicTo(w - segment.control1.x, segment.control1.y,
                    w - segment.control2.x, segment.control2.y,
                    w - segment.end.x, segment.end.y)
            }
            lineTo(w, h - br)
            continuousCornerSegments(br).forEach { segment ->
                cubicTo(w - segment.control1.y, h - segment.control1.x,
                    w - segment.control2.y, h - segment.control2.x,
                    w - segment.end.y, h - segment.end.x)
            }
            lineTo(bl, h)
            continuousCornerSegments(bl).forEach { segment ->
                cubicTo(segment.control1.x, h - segment.control1.y,
                    segment.control2.x, h - segment.control2.y,
                    segment.end.x, h - segment.end.y)
            }
            lineTo(0f, tl)
            continuousCornerSegments(tl).forEach { segment ->
                cubicTo(segment.control1.y, segment.control1.x,
                    segment.control2.y, segment.control2.x,
                    segment.end.y, segment.end.x)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

internal data class CornerPoint(val x: Float, val y: Float)
internal data class CornerSegment(
    val start: CornerPoint,
    val control1: CornerPoint,
    val control2: CornerPoint,
    val end: CornerPoint,
)

/** The diagonal point follows the fourth-order superellipse; cubics are a smooth approximation.
 * The 4m/2m controls enforce C2 at the middle and zero endpoint curvature.
 */
internal fun continuousCornerSegments(extent: Float): List<CornerSegment> {
    val m = extent * (1f - 2f.pow(-0.25f))
    val middle = CornerPoint(m, m)
    return listOf(
        CornerSegment(CornerPoint(extent, 0f), CornerPoint(4f * m, 0f), CornerPoint(2f * m, 0f), middle),
        CornerSegment(middle, CornerPoint(0f, 2f * m), CornerPoint(0f, 4f * m), CornerPoint(0f, extent)),
    )
}

internal fun continuousCornerExtent(requested: Float, width: Float, height: Float): Float =
    min(requested.coerceAtLeast(0f), min(width, height).coerceAtLeast(0f) / 2f)
