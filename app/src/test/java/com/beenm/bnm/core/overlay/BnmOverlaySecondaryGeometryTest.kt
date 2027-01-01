package com.beenm.bnm.core.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class BnmOverlaySecondaryGeometryTest {

    private val portrait = BnmOverlaySecondaryMetrics(
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        statusBarPx = 96,
        density = 3f
    )

    private val landscape = BnmOverlaySecondaryMetrics(
        screenWidthPx = 2400,
        screenHeightPx = 1080,
        statusBarPx = 96,
        density = 3f
    )

    @Test
    fun defaultLayoutRespectsFractionsMinimumsAndGameGap() {
        val layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        val gap = (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.MIN_GAP_FRACTION).roundToInt()

        assertTrue(layout.left.width >= portrait.dp(BnmOverlaySecondaryGeometry.LEFT_MIN_WIDTH_DP))
        assertTrue(layout.left.width <= (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.LEFT_MAX_WIDTH_FRACTION).roundToInt())
        assertTrue(layout.right.width >= portrait.dp(180))
        assertTrue(
            layout.right.width <= maxOf(
                portrait.dp(180),
                (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.RIGHT_MAX_WIDTH_FRACTION).roundToInt()
            )
        )
        assertTrue(layout.right.x - layout.left.right >= gap)
        assertTrue(layout.left.y >= portrait.statusBarPx)
        assertTrue(layout.right.bottom <= portrait.screenHeightPx)
    }

    @Test
    fun clampKeepsWindowInsideScreenAndPreservesMiddleArea() {
        val wild = BnmOverlaySecondaryLayout(
            left = BnmOverlaySecondaryRect(-500, -300, 4000, 4000),
            right = BnmOverlaySecondaryRect(-200, 5000, 4000, 4000)
        )
        val layout = BnmOverlaySecondaryGeometry.clampLayout(wild, portrait)
        val gap = (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.MIN_GAP_FRACTION).roundToInt()

        assertTrue(layout.left.x >= 0)
        assertTrue(layout.right.x >= 0)
        assertTrue(layout.left.y >= portrait.statusBarPx)
        assertTrue(layout.right.y >= portrait.statusBarPx)
        assertTrue(layout.left.right <= portrait.screenWidthPx)
        assertTrue(layout.right.right <= portrait.screenWidthPx)
        assertTrue(layout.left.bottom <= portrait.screenHeightPx)
        assertTrue(layout.right.bottom <= portrait.screenHeightPx)
        assertTrue(layout.right.x - layout.left.right >= gap)
    }

    @Test
    fun landscapeDefaultsKeepNavigationAndContentTallEnough() {
        val layout = BnmOverlaySecondaryGeometry.defaultLayout(landscape)

        assertTrue(layout.left.height >= landscape.dp(240))
        assertTrue(layout.right.height >= landscape.dp(260))
        assertTrue(layout.left.bottom <= landscape.screenHeightPx)
        assertTrue(layout.right.bottom <= landscape.screenHeightPx)
    }

    @Test
    fun movingLeftCannotCrossRightWindowOrLeaveScreen() {
        var layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        layout = BnmOverlaySecondaryGeometry.moveWindow(
            BnmSecondarySide.LEFT, layout, dx = 5000, dy = 0, metrics = portrait
        )
        val gap = (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.MIN_GAP_FRACTION).roundToInt()
        assertTrue(layout.left.right + gap <= layout.right.x)
        assertTrue(layout.left.x >= 0)

        layout = BnmOverlaySecondaryGeometry.moveWindow(
            BnmSecondarySide.LEFT, layout, dx = -5000, dy = -5000, metrics = portrait
        )
        assertTrue(layout.left.x >= 0)
        assertTrue(layout.left.y >= portrait.statusBarPx)
    }

    @Test
    fun movingRightCannotEnterMiddleArea() {
        var layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        val gap = (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.MIN_GAP_FRACTION).roundToInt()
        layout = BnmOverlaySecondaryGeometry.moveWindow(
            BnmSecondarySide.RIGHT, layout, dx = -5000, dy = 0, metrics = portrait
        )
        assertTrue(layout.right.x >= layout.left.right + gap)
    }

    @Test
    fun resizeHonorsMinimumWidthAndMaximumWidth() {
        val layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        val shrunk = BnmOverlaySecondaryGeometry.resizeWindow(
            BnmSecondarySide.RIGHT,
            layout,
            BnmSecondaryResizeEdges(left = true),
            dx = 5000,
            dy = 0,
            metrics = portrait
        )
        assertTrue(shrunk.right.width >= portrait.dp(180))

        val widened = BnmOverlaySecondaryGeometry.resizeWindow(
            BnmSecondarySide.RIGHT,
            layout,
            BnmSecondaryResizeEdges(left = true),
            dx = -5000,
            dy = 0,
            metrics = portrait
        )
        assertTrue(
            widened.right.width <= maxOf(
                portrait.dp(180),
                (portrait.screenWidthPx * BnmOverlaySecondaryGeometry.RIGHT_MAX_WIDTH_FRACTION).roundToInt()
            )
        )
        assertTrue(widened.right.x >= widened.left.right)
    }

    @Test
    fun resizeBottomAndTopKeepMinimumHeightAndSafeArea() {
        val layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        val squeezed = BnmOverlaySecondaryGeometry.resizeWindow(
            BnmSecondarySide.LEFT,
            layout,
            BnmSecondaryResizeEdges(top = true, bottom = true),
            dx = 0,
            dy = 5000,
            metrics = portrait
        )
        assertTrue(squeezed.left.height >= portrait.dp(BnmOverlaySecondaryGeometry.MIN_HEIGHT_DP))
        assertTrue(squeezed.left.y >= portrait.statusBarPx)
        assertTrue(squeezed.left.bottom <= portrait.screenHeightPx)
    }

    @Test
    fun layoutRoundTripSurvivesRotationUsingRatios() {
        val layout = BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        val encoded = BnmOverlaySecondaryGeometry.encodeLayoutText(layout, portrait)
        assertNotNull(encoded)

        val restoredPortrait = BnmOverlaySecondaryGeometry.decodeLayout(encoded, portrait)
        assertNotNull(restoredPortrait)
        assertEquals(layout.left.width, restoredPortrait!!.left.width)
        assertEquals(layout.right.x, restoredPortrait.right.x)

        val restoredLandscape = BnmOverlaySecondaryGeometry.decodeLayout(encoded, landscape)
        assertNotNull(restoredLandscape)
        val gap = (landscape.screenWidthPx * BnmOverlaySecondaryGeometry.MIN_GAP_FRACTION).roundToInt()
        assertTrue(restoredLandscape!!.left.right + gap <= restoredLandscape.right.x)
        assertTrue(restoredLandscape.right.right <= landscape.screenWidthPx)
    }

    @Test
    fun malformedLayoutFallsBackToDefaults() {
        assertEquals(null, BnmOverlaySecondaryGeometry.decodeLayout("not-json", portrait))
        assertEquals(null, BnmOverlaySecondaryGeometry.decodeLayout("{}", portrait))
        assertEquals(
            BnmOverlaySecondaryGeometry.defaultLayout(portrait),
            BnmOverlaySecondaryGeometry.decodeLayout(null, portrait)
                ?: BnmOverlaySecondaryGeometry.defaultLayout(portrait)
        )
    }
}
