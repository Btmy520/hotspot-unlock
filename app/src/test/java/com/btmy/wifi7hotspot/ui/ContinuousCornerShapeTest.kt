package com.btmy.wifi7hotspot.ui

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.ui.theme.ContinuousCornerShape
import com.btmy.wifi7hotspot.ui.theme.CornerPoint
import com.btmy.wifi7hotspot.ui.theme.CornerSegment
import com.btmy.wifi7hotspot.ui.theme.continuousCornerExtent
import com.btmy.wifi7hotspot.ui.theme.continuousCornerSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ContinuousCornerShapeTest {
    private fun difference(a: CornerPoint, b: CornerPoint) = CornerPoint(a.x - b.x, a.y - b.y)
    private fun first(s: CornerSegment, end: Boolean): CornerPoint =
        if (end) difference(s.end, s.control2) else difference(s.control1, s.start)
    private fun second(s: CornerSegment, end: Boolean): CornerPoint = if (end) {
        CornerPoint(s.end.x - 2f * s.control2.x + s.control1.x,
            s.end.y - 2f * s.control2.y + s.control1.y)
    } else {
        CornerPoint(s.control2.x - 2f * s.control1.x + s.start.x,
            s.control2.y - 2f * s.control1.y + s.start.y)
    }
    private fun cross(a: CornerPoint, b: CornerPoint) = a.x * b.y - a.y * b.x
    private fun assertPoint(a: CornerPoint, b: CornerPoint) {
        assertEquals(a.x, b.x, 0.0001f)
        assertEquals(a.y, b.y, 0.0001f)
    }

    @Test fun cornersJoinStraightEdgesWithZeroCurvature() {
        for (extent in listOf(4f, 12f, 24f, 28f, 96f)) {
            val (a, b) = continuousCornerSegments(extent)
            val startTangent = first(a, false)
            val endTangent = first(b, true)
            assertTrue(startTangent.x < 0f)
            assertEquals(0f, startTangent.y, 0f)
            assertEquals(0f, endTangent.x, 0f)
            assertTrue(endTangent.y > 0f)
            assertEquals(0f, cross(startTangent, second(a, false)), 0.0001f)
            assertEquals(0f, cross(endTangent, second(b, true)), 0.0001f)
        }
    }

    @Test fun midpointHasMatchingPositionTangentAndCurvature() {
        for (extent in listOf(4f, 12f, 24f, 28f, 96f)) {
            val (a, b) = continuousCornerSegments(extent)
            assertPoint(a.end, b.start)
            assertPoint(first(a, true), first(b, false))
            assertPoint(second(a, true), second(b, false))
            assertTrue(abs(cross(first(a, true), second(a, true))) > 0f)
        }
    }

    @Test fun curveStaysWithinCornerFootprintAndDoesNotReverse() {
        val extent = 28f
        for (s in continuousCornerSegments(extent)) {
            var previous = s.start
            for (step in 1..100) {
                val t = step / 100f
                val u = 1f - t
                val p = CornerPoint(
                    u*u*u*s.start.x + 3*u*u*t*s.control1.x + 3*u*t*t*s.control2.x + t*t*t*s.end.x,
                    u*u*u*s.start.y + 3*u*u*t*s.control1.y + 3*u*t*t*s.control2.y + t*t*t*s.end.y,
                )
                assertTrue(p.x >= 0f && p.x <= extent && p.y >= 0f && p.y <= extent)
                assertTrue(p.x <= previous.x + 0.0001f && p.y >= previous.y - 0.0001f)
                previous = p
            }
        }
    }

    @Test fun tinyAndEmptyComponentsClampCornersWithoutOverlap() {
        assertEquals(10f, continuousCornerExtent(28f, 20f, 100f), 0f)
        assertEquals(0f, continuousCornerExtent(28f, 0f, 100f), 0f)
        assertEquals(0f, continuousCornerExtent(28f, 100f, 0f), 0f)
        assertEquals(0f, continuousCornerExtent(-1f, 100f, 100f), 0f)
    }

    @Test fun copyAndEqualityMatchSuperclassCornerProperties() {
        val base = ContinuousCornerShape(24.dp)
        val same = ContinuousCornerShape(24.dp)
        val altered = base.copy(topStart = CornerSize(12.dp))
        assertEquals(base, same)
        assertEquals(base.hashCode(), same.hashCode())
        assertEquals(CornerSize(12.dp), altered.topStart)
        assertEquals(CornerSize(24.dp), altered.bottomEnd)
        assertTrue(base != altered)
    }
}
