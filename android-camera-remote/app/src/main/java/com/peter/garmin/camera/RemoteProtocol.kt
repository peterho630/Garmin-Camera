package com.peter.garmin.camera

object RemoteProtocol {
    const val VERSION = 1

    // Must match the Connect IQ manifest id, without dashes.
    const val WATCH_APP_ID = "9fe7c945c6334b34a9d6b4036acdf38f"

    const val KEY_VERSION = "v"
    const val KEY_TYPE = "type"
    const val KEY_ID = "id"
    const val KEY_DELAY = "delay"
    const val KEY_CAMERA = "camera"
    const val KEY_MESSAGE = "message"
    const val KEY_WIDTH = "w"
    const val KEY_HEIGHT = "h"
    const val KEY_FORMAT = "fmt"
    const val KEY_TOTAL = "total"
    const val KEY_SEQUENCE = "seq"
    const val KEY_DATA = "data"
    const val KEY_CHECKSUM = "sum"
    const val KEY_URL = "url"
    const val KEY_EXPIRES_AT = "expires"
    const val KEY_PREVIEW = "preview"
    const val KEY_PART_COUNT = "parts"
    const val KEY_CANVAS_WIDTH = "cw"
    const val KEY_CANVAS_HEIGHT = "ch"

    const val TYPE_HELLO = "hello"
    const val TYPE_CAPTURE = "capture"
    const val TYPE_THUMBNAIL_ACK = "thumbnail_ack"
    const val TYPE_READY = "ready"
    const val TYPE_CAPTURE_STARTED = "capture_started"
    const val TYPE_CAPTURED = "captured"
    const val TYPE_THUMBNAIL_START = "thumbnail_start"
    const val TYPE_THUMBNAIL_CHUNK = "thumbnail_chunk"
    const val TYPE_THUMBNAIL_END = "thumbnail_end"
    const val TYPE_PREVIEW_URL = "preview_url"
    const val TYPE_PREVIEW_MANIFEST = "preview_manifest"
    const val TYPE_PREVIEW_ACK = "preview_ack"
    const val TYPE_PREVIEW_NACK = "preview_nack"
    const val TYPE_PREVIEW_FAILED = "preview_failed"
    const val TYPE_ERROR = "error"

    data class WatchCommand(
        val type: String,
        val id: Int,
        val requestedDelaySeconds: Int,
        val sequence: Int = -1,
        val message: String? = null,
        val session: Int = 0
    )

    fun parseWatchMessage(message: List<Any>): WatchCommand? {
        val payload = message.firstNotNullOfOrNull { it as? Map<*, *> } ?: return null
        val version = (payload[KEY_VERSION] as? Number)?.toInt() ?: return null
        if (version != VERSION) return null

        return WatchCommand(
            type = payload[KEY_TYPE]?.toString() ?: return null,
            id = (payload[KEY_ID] as? Number)?.toInt() ?: 0,
            requestedDelaySeconds = (payload[KEY_DELAY] as? Number)?.toInt() ?: -1,
            sequence = (payload[KEY_SEQUENCE] as? Number)?.toInt() ?: -1,
            message = payload[KEY_MESSAGE]?.toString(),
            session = (payload["session"] as? Number)?.toInt() ?: 0
        )
    }

    fun phoneMessage(
        type: String,
        id: Int = 0,
        camera: String? = null,
        message: String? = null
    ): Map<String, Any> = buildMap {
        put(KEY_VERSION, VERSION)
        put(KEY_TYPE, type)
        put(KEY_ID, id)
        camera?.let { put(KEY_CAMERA, it) }
        message?.let { put(KEY_MESSAGE, it) }
    }

    fun thumbnailStart(
        id: Int,
        format: String,
        width: Int,
        height: Int,
        total: Int
    ): Map<String, Any> =
        phoneMessage(TYPE_THUMBNAIL_START, id).toMutableMap().apply {
            put(KEY_FORMAT, format)
            put(KEY_WIDTH, width)
            put(KEY_HEIGHT, height)
            put(KEY_TOTAL, total)
        }

    fun thumbnailChunk(id: Int, sequence: Int, data: String): Map<String, Any> =
        phoneMessage(TYPE_THUMBNAIL_CHUNK, id).toMutableMap().apply {
            put(KEY_SEQUENCE, sequence)
            put(KEY_DATA, data)
        }

    fun thumbnailEnd(id: Int, checksum: Int): Map<String, Any> =
        phoneMessage(TYPE_THUMBNAIL_END, id).toMutableMap().apply {
            put(KEY_CHECKSUM, checksum)
        }

    fun previewUrl(id: Int, url: String, expiresAt: Long): Map<String, Any> =
        phoneMessage(TYPE_PREVIEW_URL, id).toMutableMap().apply {
            put(KEY_URL, url)
            put(KEY_EXPIRES_AT, expiresAt)
        }

    internal fun previewManifest(
        id: Int,
        bundle: PreviewRelayClient.UploadBundleResult
    ): Map<String, Any> =
        phoneMessage(TYPE_PREVIEW_MANIFEST, id).toMutableMap().apply {
            put(KEY_PART_COUNT, bundle.parts.size)
            put(KEY_CANVAS_WIDTH, bundle.canvasWidth)
            put(KEY_CANVAS_HEIGHT, bundle.canvasHeight)
            put(KEY_EXPIRES_AT, bundle.parts.minOf { it.expiresAt })
            bundle.parts.forEach { part ->
                put("u${part.index}", part.url)
                put("x${part.index}", part.x)
                put("y${part.index}", part.y)
                put("w${part.index}", part.width)
                put("h${part.index}", part.height)
            }
        }

    fun captured(id: Int, previewExpected: Boolean): Map<String, Any> =
        phoneMessage(TYPE_CAPTURED, id).toMutableMap().apply {
            put(KEY_PREVIEW, previewExpected)
        }

    fun previewFailed(id: Int, reason: String): Map<String, Any> =
        phoneMessage(TYPE_PREVIEW_FAILED, id, message = reason)
}
