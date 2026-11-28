package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the curated 27-shape Material 3 Expressive catalog, exact 2D area-centroid pivot math,
 * rotational envelope scaling, shuffle-bag fairness, LRU morph cache, and FloatingToolbar specs.
 * 中文：验证 27 个精选 MD3E 多边形、面积质心旋转圆心算法、安全包络缩放、洗牌袋均衡轮换、
 * LRU Morph 缓存与胶囊尺寸规范。
 */
class FloatingDockShapesTest {

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun satellitePoolContains27CuratedDistinctOfficialMaterialShapes() {
        val pool = Md3eSatelliteShapePool
        assertEquals("Curated MD3E satellite catalog must contain exactly 27 polygons", 27, pool.size)
        val distinctIdentityCount = pool.map { System.identityHashCode(it) }.toSet().size
        assertEquals("Every entry in the 27-shape pool must be distinct", 27, distinctIdentityCount)

        val excluded = setOf(
            System.identityHashCode(MaterialShapes.Heart),
            System.identityHashCode(MaterialShapes.Boom),
            System.identityHashCode(MaterialShapes.SoftBoom),
            System.identityHashCode(MaterialShapes.SemiCircle),
            System.identityHashCode(MaterialShapes.PixelTriangle),
            System.identityHashCode(MaterialShapes.Arrow),
            System.identityHashCode(MaterialShapes.Bun),
            System.identityHashCode(MaterialShapes.Fan),
        )
        pool.forEachIndexed { idx, polygon ->
            assertTrue(
                "Shape #$idx must not include excluded deep-concave/flat/directional shapes",
                System.identityHashCode(polygon) !in excluded,
            )
            val metrics = md3eShapeMetricsFor(idx)
            assertTrue(
                "Shape #$idx minRadius=${metrics.minRadius} must comfortably enclose 25dp icon (>= 0.32)",
                metrics.minRadius >= 0.32f,
            )
            assertTrue(
                "Shape #$idx scaled maxRadius must stay within 0.545 rotational envelope",
                metrics.maxRadius * md3eEnvelopeScale(metrics.maxRadius) <= 0.545f,
            )
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun areaCentroidCorrectsEccentricShapesWhileKeepingSymmetricShapesCentered() {
        val circle = computePolygonMetrics(MaterialShapes.Circle)
        assertEquals(0.50f, circle.centroidX, 0.01f)
        assertEquals(0.50f, circle.centroidY, 0.01f)

        val square = computePolygonMetrics(MaterialShapes.Square)
        assertEquals(0.50f, square.centroidX, 0.01f)
        assertEquals(0.50f, square.centroidY, 0.01f)

        // Triangle's true center of mass sits well below its 0.50 bounding-box midpoint (~0.60).
        val triangle = computePolygonMetrics(MaterialShapes.Triangle)
        assertEquals(0.50f, triangle.centroidX, 0.01f)
        assertTrue(
            "Triangle area centroid Y (${triangle.centroidY}) must shift downward from bbox 0.50",
            triangle.centroidY in 0.57f..0.63f,
        )

        // Arch & Pentagon also shift downward toward their wider base so rotation stays wobble-free.
        val arch = computePolygonMetrics(MaterialShapes.Arch)
        assertTrue("Arch area centroid Y (${arch.centroidY}) > 0.52", arch.centroidY > 0.52f)
        assertTrue("Arch envelope scale (${md3eEnvelopeScale(arch.maxRadius)}) tames diagonal overshoot", md3eEnvelopeScale(arch.maxRadius) < 0.95f)

        val pentagon = computePolygonMetrics(MaterialShapes.Pentagon)
        assertTrue("Pentagon area centroid Y (${pentagon.centroidY}) > 0.515", pentagon.centroidY > 0.515f)
    }

    @Test
    fun shuffleBagDeckCoversAll27ShapesWithoutAdjacentSlotRepeats() {
        val deck = Md3eShapeDeck(poolSize = 27, random = Random(20261129))
        val seenIdle = HashSet<Int>()
        var previousIdle: List<Int>? = null

        repeat(18) { round ->
            val assignments = deck.nextAssignments(count = 3, previousIdleIndices = previousIdle)
            assertEquals(3, assignments.size)
            val idles = assignments.map { it.first }
            assertEquals("Round $round must assign 3 distinct idle shapes", 3, idles.toSet().size)
            assignments.forEachIndexed { slot, (idle, active) ->
                assertTrue("Idle index $idle out of bounds", idle in 0 until 27)
                assertTrue("Active index $active out of bounds", active in 0 until 27)
                assertNotEquals("Idle and active shapes must differ on slot $slot", idle, active)
                if (previousIdle != null) {
                    assertNotEquals(
                        "Slot $slot must not repeat previous summon shape in round $round",
                        previousIdle!![slot],
                        idle,
                    )
                }
            }
            seenIdle += idles
            previousIdle = idles
        }
        assertEquals("Shuffle bag must traverse all 27 curated MD3E polygons", 27, seenIdle.size)
    }

    @Test
    fun morphCacheHandlesAll27PolygonsAndClampsOutOfRangeIndices() {
        for (i in 0 until 27) {
            val morph = md3eMorphFor(i, (i + 1) % 27)
            val cubics = morph.asCubics(0.5f)
            assertTrue("Morph($i -> ${(i + 1) % 27}) must produce cubics", cubics.isNotEmpty())
        }
        val clamped = md3eMorphFor(-5, 999)
        assertTrue(clamped.asCubics(0.5f).isNotEmpty())
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun classicCapsuleDockMatchesOfficialMd3eFloatingToolbarMetrics() {
        assertEquals(FloatingToolbarDefaults.ContainerSize, ClassicDockContainerHeight)
        assertEquals(64.dp, ClassicDockContainerHeight)
        assertEquals(8.dp, ClassicDockContentPadding)
        assertEquals(48.dp, ClassicDockItemHeight)
        assertEquals(4.dp, ClassicDockBetweenSpace)
        assertEquals(8.dp, ClassicDockToFabGap)
        assertEquals(ClassicDockContainerHeight, ClassicDockItemHeight + ClassicDockContentPadding * 2)
    }
}
