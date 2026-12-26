package com.hwb.aianswerer.ui.components

import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.LH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DismissZoneGeometryTest {

    private val portraitWidth = 1080f
    private val portraitHeight = 2400f
    private val density = 3f
    private val defaultInsetPx = 72f

    @Test
    fun `exact target center is inside dismiss zone and has proximity 1`() {
        val (cx, cy) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = defaultInsetPx,
            density = density
        )

        assertEquals(portraitWidth / 2f, cx, 0.001f)
        assertTrue(
            DismissZoneGeometry.isPointInDismissZone(
                fingerCenterX = cx,
                fingerCenterY = cy,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density,
                wasActive = false
            )
        )
        assertTrue(
            DismissZoneGeometry.isPointInDismissZone(
                fingerCenterX = cx,
                fingerCenterY = cy,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density,
                wasActive = true
            )
        )
        assertEquals(
            1f,
            DismissZoneGeometry.computeProximity(
                fingerCenterX = cx,
                fingerCenterY = cy,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density
            ),
            0.0001f
        )
    }

    @Test
    fun `top and middle of screen are outside dismiss zone with proximity 0`() {
        val samplePoints = listOf(
            portraitWidth / 2f to 100f,
            0f to 0f,
            portraitWidth to 200f,
            portraitWidth / 2f to portraitHeight / 2f,
            120f to portraitHeight * 0.4f
        )

        for ((x, y) in samplePoints) {
            assertFalse(
                "Point ($x, $y) should not be in dismiss zone",
                DismissZoneGeometry.isPointInDismissZone(
                    fingerCenterX = x,
                    fingerCenterY = y,
                    screenWidth = portraitWidth,
                    screenHeight = portraitHeight,
                    safeBottomInsetPx = defaultInsetPx,
                    density = density,
                    wasActive = false
                )
            )
            assertFalse(
                "Point ($x, $y) should not stay active in dismiss zone",
                DismissZoneGeometry.isPointInDismissZone(
                    fingerCenterX = x,
                    fingerCenterY = y,
                    screenWidth = portraitWidth,
                    screenHeight = portraitHeight,
                    safeBottomInsetPx = defaultInsetPx,
                    density = density,
                    wasActive = true
                )
            )
            assertEquals(
                "Point ($x, $y) should have 0 proximity",
                0f,
                DismissZoneGeometry.computeProximity(
                    fingerCenterX = x,
                    fingerCenterY = y,
                    screenWidth = portraitWidth,
                    screenHeight = portraitHeight,
                    safeBottomInsetPx = defaultInsetPx,
                    density = density
                ),
                0.0001f
            )
        }
    }

    @Test
    fun `hysteresis at 1_10x hit radius prevents boundary flickering`() {
        val (cx, cy) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = defaultInsetPx,
            density = density
        )
        val hitRadiusPx = DismissZoneGeometry.HIT_RADIUS_DP * density
        val offsetPx = 1.10f * hitRadiusPx

        // Test both horizontal and upward offsets at 1.10 * HIT_RADIUS
        val hysteresisPoints = listOf(
            cx + offsetPx to cy,
            cx - offsetPx to cy,
            cx to cy - offsetPx
        )

        for ((x, y) in hysteresisPoints) {
            assertFalse(
                "Point ($x, $y) at 1.10x radius should NOT enter when wasActive=false",
                DismissZoneGeometry.isPointInDismissZone(
                    fingerCenterX = x,
                    fingerCenterY = y,
                    screenWidth = portraitWidth,
                    screenHeight = portraitHeight,
                    safeBottomInsetPx = defaultInsetPx,
                    density = density,
                    wasActive = false
                )
            )
            assertTrue(
                "Point ($x, $y) at 1.10x radius SHOULD stay active when wasActive=true",
                DismissZoneGeometry.isPointInDismissZone(
                    fingerCenterX = x,
                    fingerCenterY = y,
                    screenWidth = portraitWidth,
                    screenHeight = portraitHeight,
                    safeBottomInsetPx = defaultInsetPx,
                    density = density,
                    wasActive = true
                )
            )
        }

        // Beyond 1.25x exit multiplier should exit cleanly even when wasActive=true
        val outsideHysteresisOffset = 1.30f * hitRadiusPx
        assertFalse(
            DismissZoneGeometry.isPointInDismissZone(
                fingerCenterX = cx + outsideHysteresisOffset,
                fingerCenterY = cy,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density,
                wasActive = true
            )
        )
    }

    @Test
    fun `safe bottom inset shifts target center upward by exact safeBottomInsetPx`() {
        val (cxNoInset, cyNoInset) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = 0f,
            density = density
        )
        val insetPx = 96f
        val (cxWithInset, cyWithInset) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = insetPx,
            density = density
        )

        assertEquals(cxNoInset, cxWithInset, 0.001f)
        assertEquals(insetPx, cyNoInset - cyWithInset, 0.001f)
    }

    @Test
    fun `proximity monotonically increases from 0 to 1 as point moves closer to target center`() {
        val (cx, cy) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = defaultInsetPx,
            density = density
        )
        val hitRadiusPx = DismissZoneGeometry.HIT_RADIUS_DP * density
        val outerRadiusPx = hitRadiusPx * DismissZoneGeometry.PROXIMITY_START_MULTIPLIER

        val steps = 20
        val startDistance = outerRadiusPx * 1.2f
        var previousProximity = -1f

        for (i in 0..steps) {
            val fraction = i.toFloat() / steps
            val distance = startDistance * (1f - fraction)
            val currentProximity = DismissZoneGeometry.computeProximity(
                fingerCenterX = cx,
                fingerCenterY = cy - distance,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density
            )
            assertTrue(
                "Proximity should stay in [0, 1] at step $i, got $currentProximity",
                currentProximity in 0f..1f
            )
            assertTrue(
                "Proximity should be monotonically non-decreasing: prev=$previousProximity, curr=$currentProximity",
                currentProximity >= previousProximity
            )
            previousProximity = currentProximity
        }

        // Exact boundary verification: outer -> 0f, midpoint -> 0.5f, inner -> 1f
        val midDistance = (hitRadiusPx + outerRadiusPx) / 2f
        assertEquals(
            0f,
            DismissZoneGeometry.computeProximity(cx, cy - outerRadiusPx, portraitWidth, portraitHeight, defaultInsetPx, density),
            0.0001f
        )
        assertEquals(
            0.5f,
            DismissZoneGeometry.computeProximity(cx, cy - midDistance, portraitWidth, portraitHeight, defaultInsetPx, density),
            0.0001f
        )
        assertEquals(
            1f,
            DismissZoneGeometry.computeProximity(cx, cy - hitRadiusPx, portraitWidth, portraitHeight, defaultInsetPx, density),
            0.0001f
        )
    }

    @Test
    fun `landscape screen dimensions produce valid non-negative coordinates and accurate hit-testing`() {
        val landscapeCases = listOf(
            Triple(2400f, 1080f, 48f),
            Triple(1920f, 1080f, 0f),
            Triple(800f, 400f, 24f),
            // Extreme compact viewport must still never yield negative coordinates
            Triple(480f, 120f, 40f)
        )

        for ((w, h, inset) in landscapeCases) {
            val (cx, cy) = DismissZoneGeometry.targetCenter(
                screenWidth = w,
                screenHeight = h,
                safeBottomInsetPx = inset,
                density = 2f
            )
            assertTrue("cx must be non-negative for ${w}x$h", cx >= 0f)
            assertTrue("cy must be non-negative for ${w}x$h", cy >= 0f)
            assertEquals(w / 2f, cx, 0.001f)
            assertTrue("cy must remain within screen height for ${w}x$h", cy <= h)
            assertTrue(
                "Target center must hit in landscape ${w}x$h",
                DismissZoneGeometry.isPointInDismissZone(cx, cy, w, h, inset, 2f)
            )
            assertEquals(
                1f,
                DismissZoneGeometry.computeProximity(cx, cy, w, h, inset, 2f),
                0.0001f
            )
        }
    }

    @Test
    fun `forgiving bottom-edge slam activates near bottom center but rejects bottom corners`() {
        val (cx, _) = DismissZoneGeometry.targetCenter(
            screenWidth = portraitWidth,
            screenHeight = portraitHeight,
            safeBottomInsetPx = defaultInsetPx,
            density = density
        )
        val hitRadiusPx = DismissZoneGeometry.HIT_RADIUS_DP * density
        val slamY = portraitHeight - defaultInsetPx - (12f * density)

        // Slightly outside circular hit radius horizontally, but slammed into bottom band -> true
        assertTrue(
            DismissZoneGeometry.isPointInDismissZone(
                fingerCenterX = cx + hitRadiusPx * 1.25f,
                fingerCenterY = slamY,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density,
                wasActive = false
            )
        )

        // Bottom corner well beyond 1.4x hit radius -> false
        assertFalse(
            DismissZoneGeometry.isPointInDismissZone(
                fingerCenterX = cx + hitRadiusPx * 1.6f,
                fingerCenterY = slamY,
                screenWidth = portraitWidth,
                screenHeight = portraitHeight,
                safeBottomInsetPx = defaultInsetPx,
                density = density,
                wasActive = false
            )
        )
    }

    @Test
    fun `invalid density or non-positive screen size or non-finite coordinates fail safely`() {
        assertFalse(
            DismissZoneGeometry.isPointInDismissZone(540f, 2200f, portraitWidth, portraitHeight, 0f, 0f)
        )
        assertFalse(
            DismissZoneGeometry.isPointInDismissZone(540f, 2200f, 0f, portraitHeight, 0f, density)
        )
        assertFalse(
            DismissZoneGeometry.isPointInDismissZone(Float.NaN, 2200f, portraitWidth, portraitHeight, 0f, density)
        )
        assertEquals(
            0f,
            DismissZoneGeometry.computeProximity(540f, 2200f, portraitWidth, portraitHeight, 0f, -1f),
            0.0001f
        )
        assertEquals(
            0f,
            DismissZoneGeometry.computeProximity(Float.POSITIVE_INFINITY, 2200f, portraitWidth, portraitHeight, 0f, density),
            0.0001f
        )
    }

    @Test
    fun `visual palette maintains high opacity and stronger active scrim across light and dark themes`() {
        for (theme in listOf(LH, DH)) {
            val idle = resolveDismissZoneVisual(theme, isTargetActive = false, proximity = 0f)
            val active = resolveDismissZoneVisual(theme, isTargetActive = true, proximity = 1f)

            assertTrue("Idle target should be opaque enough over apps", idle.targetTopBg.alpha >= 0.90f)
            assertTrue("Idle label pill should be opaque enough over apps", idle.labelBg.alpha >= 0.90f)
            assertTrue("Active scrim should be stronger than idle scrim", active.scrimBottom.alpha > idle.scrimBottom.alpha)
            assertEquals("Active icon tint should be fully opaque", 1f, active.iconTint.alpha, 0.001f)
            assertEquals("Active label text should be fully opaque", 1f, active.labelText.alpha, 0.001f)
        }
    }
}
