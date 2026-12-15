package com.peter.garmin.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteProtocolTest {
    @Test
    fun parsesCaptureCommand() {
        val command = RemoteProtocol.parseWatchMessage(
            listOf(
                mapOf(
                    "v" to 1,
                    "type" to "capture",
                    "id" to 42,
                    "delay" to 2
                )
            )
        )

        assertEquals(RemoteProtocol.TYPE_CAPTURE, command?.type)
        assertEquals(42, command?.id)
        assertEquals(2, command?.requestedDelaySeconds)
    }

    @Test
    fun rejectsUnknownProtocolVersion() {
        val command = RemoteProtocol.parseWatchMessage(
            listOf(mapOf("v" to 99, "type" to "capture", "id" to 1))
        )

        assertNull(command)
    }

    @Test
    fun createsThumbnailEnvelope() {
        val start = RemoteProtocol.thumbnailStart(
            id = 7,
            format = ThumbnailCodec.FORMAT_PALETTE4,
            width = 88,
            height = 66,
            total = 4
        )
        val chunk = RemoteProtocol.thumbnailChunk(id = 7, sequence = 3, data = "abcd")
        val end = RemoteProtocol.thumbnailEnd(id = 7, checksum = 1234)

        assertEquals(RemoteProtocol.TYPE_THUMBNAIL_START, start["type"])
        assertEquals(ThumbnailCodec.FORMAT_PALETTE4, start["fmt"])
        assertEquals(88, start["w"])
        assertEquals(66, start["h"])
        assertEquals(4, start["total"])
        assertEquals(3, chunk["seq"])
        assertEquals("abcd", chunk["data"])
        assertEquals(1234, end["sum"])
    }

    @Test
    fun parsesThumbnailAcknowledgement() {
        val command = RemoteProtocol.parseWatchMessage(
            listOf(mapOf("v" to 1, "type" to "thumbnail_ack", "id" to 17))
        )

        assertEquals(RemoteProtocol.TYPE_THUMBNAIL_ACK, command?.type)
        assertEquals(17, command?.id)
    }

    @Test
    fun createsShortLivedPreviewUrlEnvelope() {
        val message = RemoteProtocol.previewUrl(
            id = 23,
            url = "https://example.test/p/photo",
            expiresAt = 1_700_000_000_000L
        )

        assertEquals(RemoteProtocol.TYPE_PREVIEW_URL, message["type"])
        assertEquals(23, message["id"])
        assertEquals("https://example.test/p/photo", message["url"])
        assertEquals(1_700_000_000_000L, message["expires"])
    }

    @Test
    fun createsFlattenedPreviewManifestForGarminLink() {
        val bundle = PreviewRelayClient.UploadBundleResult(
            canvasWidth = 300,
            canvasHeight = 226,
            jpegQuality = 90,
            parts = listOf(
                PreviewRelayClient.UploadPartResult(
                    index = 0,
                    x = 0,
                    y = 0,
                    width = 144,
                    height = 226,
                    url = "https://example.test/p/left",
                    expiresAt = 1_700_000_000_000L,
                    byteCount = 20_000
                ),
                PreviewRelayClient.UploadPartResult(
                    index = 1,
                    x = 144,
                    y = 0,
                    width = 156,
                    height = 226,
                    url = "https://example.test/p/right",
                    expiresAt = 1_700_000_000_100L,
                    byteCount = 21_000
                )
            )
        )

        val message = RemoteProtocol.previewManifest(23, bundle)

        assertEquals(RemoteProtocol.TYPE_PREVIEW_MANIFEST, message["type"])
        assertEquals(2, message["parts"])
        assertEquals(300, message["cw"])
        assertEquals(226, message["ch"])
        assertEquals("https://example.test/p/left", message["u0"])
        assertEquals(144, message["x1"])
        assertEquals(156, message["w1"])
        assertEquals(1_700_000_000_000L, message["expires"])
    }

    @Test
    fun parsesPreviewAcknowledgement() {
        val command = RemoteProtocol.parseWatchMessage(
            listOf(mapOf("v" to 1, "type" to "preview_ack", "id" to 29))
        )

        assertEquals(RemoteProtocol.TYPE_PREVIEW_ACK, command?.type)
        assertEquals(29, command?.id)
    }

    @Test
    fun parsesPreviewNegativeAcknowledgementWithReason() {
        val command = RemoteProtocol.parseWatchMessage(
            listOf(
                mapOf(
                    "v" to 1,
                    "type" to "preview_nack",
                    "id" to 31,
                    "message" to "decode_200"
                )
            )
        )

        assertEquals(RemoteProtocol.TYPE_PREVIEW_NACK, command?.type)
        assertEquals(31, command?.id)
        assertEquals("decode_200", command?.message)
    }

    @Test
    fun capturedMessageDeclaresWhetherPreviewIsExpected() {
        assertEquals(true, RemoteProtocol.captured(3, true)["preview"])
        assertEquals(false, RemoteProtocol.captured(4, false)["preview"])
    }

    @Test
    fun thumbnailPayloadUsesFourBase64AlignedChunksAtMaximumSize() {
        val thumbnail = ThumbnailCodec.EncodedThumbnail(
            format = ThumbnailCodec.FORMAT_PALETTE4,
            width = 88,
            height = 88,
            base64 = "A".repeat(5_228),
            checksum = 0
        )

        val chunks = thumbnail.chunks()

        assertEquals(4, chunks.size)
        assertTrue(chunks.all { it.length % 4 == 0 })
    }

    @Test
    fun palette4PackingKeeps88SquareWithinCurrentTransferBudget() {
        val pixels = IntArray(88 * 88) { index ->
            val x = index % 88
            val y = index / 88
            (0xFF shl 24) or
                ((x * 255 / 87) shl 16) or
                ((y * 255 / 87) shl 8) or
                ((x + y) * 255 / 174)
        }

        val payload = ThumbnailCodec.packPalette4Pixels(pixels, 88, 88)

        assertEquals(3920, payload.size)
        assertTrue(payload.size <= 4096)
    }
}
