package com.catsmoker.app.screens.gaming.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Canvas renderer's two untestable-looking decisions, made testable.
 *
 * "Does a 1x1 cell get a word?" and "will a 4x4 resize blow the Binder limit?" are arithmetic, and
 * a `TransactionTooLargeException` in a launcher is a bug you cannot reproduce from a unit test —
 * unless the math that prevents it is pinned here.
 */
class GamingWidgetCanvasSpecTest {

    @Test
    fun oneCellIsCompactAndGetsNoWord() {
        // A 1x1 cell on a 3x density launcher: ~70dp square.
        assertFalse(GamingWidgetCanvasSpec.hasRoomForLabel(70, 70))
        // A sliver with no height for a word, whichever way round it is.
        assertFalse(GamingWidgetCanvasSpec.hasRoomForLabel(150, 45))
        assertFalse(GamingWidgetCanvasSpec.hasRoomForLabel(45, 150))
    }

    @Test
    fun twoByTwoAndWiderGetTheWord() {
        assertTrue("2x2", GamingWidgetCanvasSpec.hasRoomForLabel(150, 150))
        assertTrue("2x1", GamingWidgetCanvasSpec.hasRoomForLabel(150, 70))
        assertTrue("4x4", GamingWidgetCanvasSpec.hasRoomForLabel(360, 360))
        assertTrue("the threshold itself", GamingWidgetCanvasSpec.hasRoomForLabel(108, 56))
    }

    @Test
    fun aSideThatIsNotThereIsNeverRoomy() {
        assertFalse(GamingWidgetCanvasSpec.hasRoomForLabel(0, 0))
        assertFalse(GamingWidgetCanvasSpec.hasRoomForLabel(-1, 200))
    }

    @Test
    fun aSmallWidgetIsRenderedAtItsOwnPixelSize() {
        val size = GamingWidgetCanvasSpec.pixelSize(widthDp = 70, heightDp = 70, density = 3f)
        assertEquals(210, size.width)
        assertEquals(210, size.height)
        assertEquals(210 * 210 * 4, size.byteCount)
        assertTrue(size.byteCount < GamingWidgetCanvasSpec.MAX_BITMAP_BYTES)
    }

    @Test
    fun aFourByFourResizeNeverBlowsTheBinderLimit() {
        // 360dp at density 3 is 1080px: 4.6 MB as ARGB_8888, six times what Binder will carry.
        val size = GamingWidgetCanvasSpec.pixelSize(widthDp = 360, heightDp = 360, density = 3f)
        assertTrue(
            "capped frame was ${size.byteCount} bytes",
            size.byteCount <= GamingWidgetCanvasSpec.MAX_BITMAP_BYTES
        )
        assertTrue(size.width <= GamingWidgetCanvasSpec.MAX_EDGE_PX)
        assertTrue(size.height <= GamingWidgetCanvasSpec.MAX_EDGE_PX)
    }

    @Test
    fun theCapKeepsTheAspectRatioOfAWideWidget() {
        val size = GamingWidgetCanvasSpec.pixelSize(widthDp = 360, heightDp = 90, density = 3f)
        assertTrue(size.byteCount <= GamingWidgetCanvasSpec.MAX_BITMAP_BYTES)
        val ratio = size.width.toFloat() / size.height.toFloat()
        assertEquals("a 4x1 pill must still be 4:1", 4f, ratio, 0.05f)
    }

    @Test
    fun theByteCapAndTheEdgeCapAreBothHonoured() {
        listOf(40 to 40, 150 to 150, 360 to 360, 360 to 60, 1000 to 1000).forEach { (w, h) ->
            val size = GamingWidgetCanvasSpec.pixelSize(w, h, density = 3.5f)
            assertTrue(
                "${w}x$h at 3.5x rendered ${size.byteCount} bytes",
                size.byteCount <= GamingWidgetCanvasSpec.MAX_BITMAP_BYTES
            )
            assertTrue(maxOf(size.width, size.height) <= GamingWidgetCanvasSpec.MAX_EDGE_PX)
            assertTrue("never zero-sized", size.width >= 1 && size.height >= 1)
        }
    }

    @Test
    fun theSameBoundsAlwaysGiveTheSameFrame() {
        val first = GamingWidgetCanvasSpec.pixelSize(150, 150, 3f)
        val second = GamingWidgetCanvasSpec.pixelSize(150, 150, 3f)
        assertEquals(first, second)
    }

    @Test
    fun aLauncherThatReportsNothingStillGetsAReadableFace() {
        assertEquals(70 to 70, GamingWidgetCanvasSpec.boundsDp(0, 0))
        // A half-reported option keeps the side that arrived instead of discarding it.
        assertEquals(150 to 70, GamingWidgetCanvasSpec.boundsDp(150, 0))
    }

    @Test
    fun theSizeListFixesAMismatchedPortraitPair() {
        // What MIUI hands over for a 237x337 dp placement: the portrait width beside the landscape
        // height. The pairs it also supplies are the honest measurement.
        val sizes = listOf(238 to 338, 238 to 337, 440 to 162, 440 to 162)
        assertEquals(238 to 338, GamingWidgetCanvasSpec.currentBounds(237, 162, sizes, portrait = true))
        assertEquals(440 to 162, GamingWidgetCanvasSpec.currentBounds(237, 162, sizes, portrait = false))
    }

    @Test
    fun theLargestPairWinsWhenTwoRotationsTie() {
        val sizes = listOf(100 to 200, 100 to 201)
        val bounds = GamingWidgetCanvasSpec.currentBounds(100, 0, sizes, portrait = true)
        assertEquals(100 to 201, bounds)
    }

    @Test
    fun aHostWithNoSizeListIsTakenAtItsWord() {
        assertEquals(
            237 to 162,
            GamingWidgetCanvasSpec.currentBounds(237, 162, emptyList(), portrait = true)
        )
        // An empty or all-zero size list is no information at all, so the fallback still applies.
        assertEquals(
            70 to 70,
            GamingWidgetCanvasSpec.currentBounds(0, 0, listOf(0 to 0), portrait = true)
        )
    }

    @Test
    fun zeroDensityCannotProduceAZeroBitmap() {
        val size = GamingWidgetCanvasSpec.pixelSize(70, 70, density = 0f)
        assertTrue(size.width >= 1 && size.height >= 1)
    }
}
