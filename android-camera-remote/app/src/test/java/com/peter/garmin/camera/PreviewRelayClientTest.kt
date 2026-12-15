package com.peter.garmin.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewRelayClientTest {
    @Test
    fun squareSourceUsesFixedWatchPreviewCanvas() {
        val (width, height) = PreviewRelayClient.calculatePreviewSize(4000, 4000)

        assertEquals(224, width)
        assertEquals(224, height)
        assertWithinLimits(width, height)
    }

    @Test
    fun landscapeSourceBecomesCenteredSquareCanvas() {
        val (width, height) = PreviewRelayClient.calculatePreviewSize(4000, 3000)

        assertEquals(224, width)
        assertEquals(224, height)
        assertWithinLimits(width, height)
    }

    @Test
    fun portraitSourceBecomesCenteredSquareCanvas() {
        val (width, height) = PreviewRelayClient.calculatePreviewSize(3000, 4000)

        assertEquals(224, width)
        assertEquals(224, height)
        assertWithinLimits(width, height)
    }

    @Test
    fun wideSourceStillUsesSquareCanvas() {
        val (width, height) = PreviewRelayClient.calculatePreviewSize(4000, 2250)

        assertEquals(224, width)
        assertEquals(224, height)
        assertWithinLimits(width, height)
    }

    @Test
    fun twoPartPlanUsesHorizontalOverlapToHideSeam() {
        val regions = PreviewRelayClient.splitRegions(224, 224, 2)

        assertEquals(
            listOf(
                PreviewRelayClient.TileRegion(0, 0, 224, 113),
                PreviewRelayClient.TileRegion(0, 111, 224, 113)
            ),
            regions
        )
        assertEquals(2, regions[0].y + regions[0].height - regions[1].y)
    }

    @Test
    fun previewEncodingKeepsResolutionAndAlwaysUsesTwoParts() {
        assertEquals(2, PreviewRelayClient.MIN_PREVIEW_PARTS)
        assertEquals(2, PreviewRelayClient.MAX_PREVIEW_PARTS)
        assertEquals(6 * 1024, PreviewRelayClient.MAX_TILE_BYTES)
        assertEquals(85, PreviewRelayClient.JPEG_QUALITY)
        assertEquals(50, PreviewRelayClient.MIN_JPEG_QUALITY)
        assertEquals(3, PreviewRelayClient.UPLOAD_ATTEMPTS)
        assertEquals(
            listOf(
                2 to 85,
                2 to 80,
                2 to 75,
                2 to 70,
                2 to 65,
                2 to 60,
                2 to 55,
                2 to 50
            ),
            PreviewRelayClient.encodingPlanSummary()
        )
    }

    @Test
    fun oneAndFourPartPlansAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PreviewRelayClient.splitRegions(224, 224, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PreviewRelayClient.splitRegions(224, 224, 4)
        }
    }

    private fun assertWithinLimits(width: Int, height: Int) {
        assertTrue(width * height <= PreviewRelayClient.MAX_PREVIEW_PIXELS)
        assertTrue(maxOf(width, height) <= PreviewRelayClient.MAX_PREVIEW_EDGE)
    }
}
