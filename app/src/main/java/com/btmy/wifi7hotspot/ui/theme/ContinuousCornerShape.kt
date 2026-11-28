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

/**
 * Independently constructed G2-continuous squircle-style corner shape (not Apple's proprietary contour).
 * Two cubic Bézier segments per corner meet with matching first/second derivatives and zero endpoint
 * curvature, joining straight edges smoothly; [extent] is the corner footprint rather than arc radius.
 * 中文：独立构建的 G2 曲率连续超椭圆圆角形状；每个转角由两段三次贝塞尔平滑衔接直线边，
 * 参数 `extent` 表示转角占宽而非传统圆弧半径。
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

/** 2D coordinate used by continuous-corner Bézier geometry. 中文：连续圆角贝塞尔几何使用的二维坐标点。 */
internal data class CornerPoint(val x: Float, val y: Float)

/** Single cubic Bézier segment of a continuous corner. 中文：构成连续圆角的单段三次贝塞尔曲线。 */
internal data class CornerSegment(
    val start: CornerPoint,
    val control1: CornerPoint,
    val control2: CornerPoint,
    val end: CornerPoint,
)

/**
 * Generates the two cubic Bézier segments approximating one fourth-order superellipse corner.
 * The `4m` / `2m` control points enforce C2 continuity at the diagonal midpoint and zero endpoint curvature.
 * 中文：生成逼近四阶超椭圆转角的两段三次贝塞尔曲线，以 `4m`/`2m` 控制点确保中点 C2 连续与端点零曲率。
 */
internal fun continuousCornerSegments(extent: Float): List<CornerSegment> {
    val m = extent * (1f - 2f.pow(-0.25f))
    val middle = CornerPoint(m, m)
    return listOf(
        CornerSegment(CornerPoint(extent, 0f), CornerPoint(4f * m, 0f), CornerPoint(2f * m, 0f), middle),
        CornerSegment(middle, CornerPoint(0f, 2f * m), CornerPoint(0f, 4f * m), CornerPoint(0f, extent)),
    )
}

/** Clamps corner footprint to at most half the shorter box edge. 中文：将圆角占宽限制在容器短边的一半以内。 */
internal fun continuousCornerExtent(requested: Float, width: Float, height: Float): Float =
    min(requested.coerceAtLeast(0f), min(width, height).coerceAtLeast(0f) / 2f)
