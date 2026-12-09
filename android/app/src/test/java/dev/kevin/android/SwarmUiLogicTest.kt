package dev.kevin.android

import dev.kevin.android.ui.AgentLaunchPreset
import dev.kevin.android.ui.HiveLayoutGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class SwarmUiLogicTest {

    @Test
    fun computeHexCentersHandlesEmptyAndSingleCoordinator() {
        assertEquals(emptyList<Pair<Float, Float>>(), HiveLayoutGeometry.computeHexCenters(0, 200f, 300f, 40f))

        val single = HiveLayoutGeometry.computeHexCenters(1, 200f, 300f, 40f)
        assertEquals(1, single.size)
        assertEquals(200f, single[0].first, 0.001f)
        assertEquals(300f, single[0].second, 0.001f)
    }

    @Test
    fun computeHexCentersFormsNonOverlappingHoneycombRings() {
        val hexRadius = 50f
        val centers = HiveLayoutGeometry.computeHexCenters(count = 19, centerX = 500f, centerY = 500f, hexRadius = hexRadius)
        assertEquals(19, centers.size)
        assertEquals(500f, centers[0].first, 0.001f)
        assertEquals(500f, centers[0].second, 0.001f)

        // All ring-1 neighbors (indices 1..6) should be equidistant from coordinator
        val ring1Distances = (1..6).map { idx ->
            hypot(centers[idx].first - centers[0].first, centers[idx].second - centers[0].second)
        }
        val expectedRing1Dist = ring1Distances.first()
        assertTrue(expectedRing1Dist > hexRadius * 1.73f)
        ring1Distances.forEach { dist ->
            assertEquals(expectedRing1Dist, dist, 0.1f)
        }

        // No two hex centers should ever overlap
        for (i in centers.indices) {
            for (j in i + 1 until centers.size) {
                val dist = hypot(centers[i].first - centers[j].first, centers[i].second - centers[j].second)
                assertTrue(
                    "Hexes $i and $j overlap (dist=$dist, min=${hexRadius * 1.73f})",
                    dist >= hexRadius * 1.73f,
                )
            }
        }
    }

    @Test
    fun hitTestHexMatchesCenterAndNearEdgeAndMissesOutside() {
        val hexRadius = 50f
        val centers = HiveLayoutGeometry.computeHexCenters(count = 7, centerX = 400f, centerY = 400f, hexRadius = hexRadius)

        // Exact center hit on coordinator and ring-1 worker
        assertEquals(0, HiveLayoutGeometry.hitTestHex(400f, 400f, centers, hexRadius))
        assertEquals(3, HiveLayoutGeometry.hitTestHex(centers[3].first, centers[3].second, centers, hexRadius))

        // Near-edge inside pointy-top hex: inradius is sqrt(3)/2 * R ~= 43.3f; 40f is inside flat edge
        assertEquals(0, HiveLayoutGeometry.hitTestHex(400f + 40f, 400f, centers, hexRadius))
        // Near top vertex (0, -R): -45f is inside
        assertEquals(0, HiveLayoutGeometry.hitTestHex(400f, 400f - 45f, centers, hexRadius))

        // Just outside flat edge (48f > 43.3f) and in the gap between hex 0 and hex 1
        val midX = (centers[0].first + centers[1].first) / 2f
        val midY = (centers[0].second + centers[1].second) / 2f
        assertNull(HiveLayoutGeometry.hitTestHex(midX, midY, centers, hexRadius))

        // Far outside
        assertNull(HiveLayoutGeometry.hitTestHex(0f, 0f, centers, hexRadius))

        // Degenerate inputs
        assertNull(HiveLayoutGeometry.hitTestHex(400f, 400f, emptyList(), hexRadius))
        assertNull(HiveLayoutGeometry.hitTestHex(400f, 400f, centers, 0f))
    }

    @Test
    fun abbreviateLabelTrimsAndEllipsizesCleanly() {
        assertEquals("worker", HiveLayoutGeometry.abbreviateLabel("worker"))
        assertEquals("worker-1", HiveLayoutGeometry.abbreviateLabel("  worker-1  "))
        assertEquals("123456789", HiveLayoutGeometry.abbreviateLabel("123456789", maxChars = 9))
        assertEquals("controls…", HiveLayoutGeometry.abbreviateLabel("controls-worker", maxChars = 9))
        assertEquals("a", HiveLayoutGeometry.abbreviateLabel("alpha", maxChars = 1))
        assertEquals("", HiveLayoutGeometry.abbreviateLabel("alpha", maxChars = 0))
    }

    @Test
    fun agentLaunchPresetsHaveExpectedArgvAndMetadata() {
        assertEquals(listOf("agy"), AgentLaunchPreset.ANTIGRAVITY.argv)
        assertEquals("Antigravity (agy)", AgentLaunchPreset.ANTIGRAVITY.label)
        assertEquals("Start agy session", AgentLaunchPreset.ANTIGRAVITY.subtitle)

        assertEquals(listOf("claude"), AgentLaunchPreset.CLAUDE.argv)
        assertEquals("Claude Code", AgentLaunchPreset.CLAUDE.label)
        assertEquals("Start claude session", AgentLaunchPreset.CLAUDE.subtitle)

        assertEquals(listOf("codex"), AgentLaunchPreset.CODEX.argv)
        assertEquals("Codex", AgentLaunchPreset.CODEX.label)
        assertEquals("Start codex session", AgentLaunchPreset.CODEX.subtitle)

        assertEquals(emptyList<String>(), AgentLaunchPreset.TERMINAL.argv)
        assertEquals("Terminal Shell", AgentLaunchPreset.TERMINAL.label)
        assertEquals("Clean login shell", AgentLaunchPreset.TERMINAL.subtitle)
    }
}
