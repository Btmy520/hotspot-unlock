package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the complete 35-shape Material 3 Expressive catalog, shuffle-bag rotation fairness,
 * LRU morph cache stability, and strict FloatingToolbarDefaults dimension alignment.
 * 中文：验证环绕 Dock 全部 35 个官方 MD3E 多边形、洗牌袋均衡轮换、LRU Morph 缓存与胶囊尺寸规范。
 */
class FloatingDockShapesTest {

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun satellitePoolContainsAll35DistinctOfficialMaterialShapes() {
        val pool = Md3eSatelliteShapePool
        assertEquals("Official MD3E MaterialShapes catalog must contain exactly 35 polygons", 35, pool.size)
        val distinctIdentityCount = pool.map { System.identityHashCode(it) }.toSet().size
        assertEquals("Every entry in the 35-shape pool must be a distinct MaterialShapes instance", 35, distinctIdentityCount)
        pool.forEachIndexed { idx, polygon ->
            val bounds = polygon.calculateBounds()
            assertTrue("Shape #$idx width must be positive", bounds[2] > bounds[0])
            assertTrue("Shape #$idx height must be positive", bounds[3] > bounds[1])
        }
    }

    @Test
    fun shuffleBagDeckCoversAll35ShapesWithoutAdjacentSlotRepeats() {
        val deck = Md3eShapeDeck(poolSize = 35, random = Random(20261129))
        val seenIdle = HashSet<Int>()
        var previousIdle: List<Int>? = null

        repeat(24) { round ->
            val assignments = deck.nextAssignments(count = 3, previousIdleIndices = previousIdle)
            assertEquals(3, assignments.size)
            val idles = assignments.map { it.first }
            assertEquals("Round $round must assign 3 distinct idle shapes", 3, idles.toSet().size)
            assignments.forEachIndexed { slot, (idle, active) ->
                assertTrue("Idle index $idle out of bounds", idle in 0 until 35)
                assertTrue("Active index $active out of bounds", active in 0 until 35)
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
        assertEquals("Shuffle bag must traverse all 35 official MD3E polygons", 35, seenIdle.size)
    }

    @Test
    fun morphCacheHandlesAll35PolygonsAndClampsOutOfRangeIndices() {
        for (i in 0 until 35) {
            val morph = md3eMorphFor(i, (i + 1) % 35)
            val cubics = morph.asCubics(0.5f)
            assertTrue("Morph($i -> ${(i + 1) % 35}) must produce cubics", cubics.isNotEmpty())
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
