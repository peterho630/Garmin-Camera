package com.peter.garmin.camera

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

internal class PreviewRelayClient(context: Context) {
    data class UploadPartResult(
        val index: Int,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val url: String,
        val expiresAt: Long,
        val byteCount: Int
    )

    data class UploadBundleResult(
        val canvasWidth: Int,
        val canvasHeight: Int,
        val jpegQuality: Int,
        val parts: List<UploadPartResult>
    )

    private val credentialStore = InstallationCredentialStore(context.applicationContext)

    private val network = Executors.newFixedThreadPool(2)
    private val connections = ConcurrentHashMap.newKeySet<HttpURLConnection>()
    @Volatile private var current = 0
    private val jobId = ThreadLocal<Int>()

    fun select(generation: Int) {
        current = generation
        val stale = connections.toList()
        if (stale.isNotEmpty()) {
            Thread { stale.forEach { runCatching { it.disconnect() } } }.start()
        }
    }

    fun close() {
        select(-1)
        network.shutdownNow()
    }

    private fun checkActive() {
        if (jobId.get() != current || Thread.currentThread().isInterrupted) {
            throw CancellationException()
        }
    }

    fun uploadBundle(source: Bitmap, generation: Int): UploadBundleResult {
        jobId.set(generation)
        checkActive()
        val encoded = encodePreviewBundle(source)
        checkActive()
        val credentials = credentialStore.load() ?: registerInstallation()
        val jobs = encoded.parts.mapIndexed { index, part ->
            FutureTask {
                jobId.set(generation)
                uploadPart(index, part, credentials)
            }
        }
        try {
            jobs.forEach(network::execute)
            return UploadBundleResult(encoded.width, encoded.height, encoded.jpegQuality, jobs.map { it.get() })
        } catch (error: java.util.concurrent.ExecutionException) {
            throw error.cause ?: error
        } finally {
            jobs.forEach { it.cancel(true) }
        }
    }

    @Synchronized
    private fun refresh(old: InstallationCredentials): InstallationCredentials {
        checkActive()
        val saved = credentialStore.load()
        if (saved != null && saved != old) return saved
        return registerInstallation()
    }

    private fun uploadPart(index: Int, part: EncodedPart, initial: InstallationCredentials): UploadPartResult {
        var credentials = initial
        var response: HttpResponse? = null
        var lastFailure: Throwable? = null
        for (attempt in 1..UPLOAD_ATTEMPTS) {
            checkActive()
            try {
                var candidate = uploadJpeg(part.bytes, credentials)
                if (candidate.status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    credentials = refresh(credentials)
                    candidate = uploadJpeg(part.bytes, credentials)
                }
                response = candidate
                if (candidate.status == HttpURLConnection.HTTP_CREATED) {
                    break
                }
                lastFailure = RelayException(
                    "upload_part_${index + 1}_attempt_$attempt",
                    candidate.status
                )
                if (!CapturePolicy.retryHttp(candidate.status)) break
            } catch (error: java.io.IOException) {
                lastFailure = error
            }

            if (attempt < UPLOAD_ATTEMPTS) {
                try {
                    Thread.sleep(UPLOAD_RETRY_DELAY_MS * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw RelayException(
                        "upload_part_${index + 1}_interrupted",
                        0
                    )
                }
            }
        }

        val completed = response
        if (completed?.status != HttpURLConnection.HTTP_CREATED) {
            val status = completed?.status
                ?: (lastFailure as? RelayException)?.status
                ?: 0
            throw RelayException(
                "upload_part_${index + 1}_failed",
                status
            )
        }

        val payload = JSONObject(completed.body)
        return UploadPartResult(
            index = index,
            x = part.region.x,
            y = part.region.y,
            width = part.region.width,
            height = part.region.height,
            url = payload.getString("url"),
            expiresAt = payload.getLong("expiresAt"),
            byteCount = part.bytes.size
        )
    }

    private fun registerInstallation(): InstallationCredentials {
        val response = request(
            method = "POST",
            path = "/v1/installations",
            contentType = "application/json",
            body = ByteArray(0)
        )
        if (response.status != HttpURLConnection.HTTP_CREATED) {
            throw RelayException("registration_failed", response.status)
        }

        val payload = JSONObject(response.body)
        val credentials = InstallationCredentials(
            installationId = payload.getString("installationId"),
            installationToken = payload.getString("installationToken")
        )
        credentialStore.save(credentials)
        return credentials
    }

    private fun uploadJpeg(
        jpeg: ByteArray,
        credentials: InstallationCredentials
    ): HttpResponse = request(
        method = "POST",
        path = "/v1/previews",
        contentType = "image/jpeg",
        body = jpeg,
        headers = mapOf(
            "Authorization" to "Bearer ${credentials.installationToken}",
            "X-GCamera-Installation" to credentials.installationId
        )
    )

    private fun request(
        method: String,
        path: String,
        contentType: String,
        body: ByteArray,
        headers: Map<String, String> = emptyMap()
    ): HttpResponse {
        val connection = (URL("$BASE_URL$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            doInput = true
            doOutput = true
            setFixedLengthStreamingMode(body.size)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("Cache-Control", "no-cache")
            headers.forEach(::setRequestProperty)
        }

        connections.add(connection)
        return try {
            checkActive()
            connection.outputStream.use { output ->
                if (body.isNotEmpty()) output.write(body)
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            HttpResponse(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connections.remove(connection)
            connection.disconnect()
        }
    }

    private fun encodePreviewBundle(source: Bitmap): EncodedBundle {
        val edge = MAX_PREVIEW_EDGE
        val square = createSquarePreview(source, edge)
        try {
            PREVIEW_ENCODING_PLANS.forEach { plan ->
                tryTiledPlan(square, edge, plan)?.let { return it }
            }
        } finally {
            if (square !== source) square.recycle()
        }

        throw RelayException("preview_tile_too_large", 0)
    }

    private fun tryTiledPlan(
        square: Bitmap,
        edge: Int,
        plan: EncodingPlan
    ): EncodedBundle? {
        val regions = splitRegions(edge, edge, plan.partCount)
        val parts = encodeRegions(square, regions, plan.quality)
        return if (parts.all { it.bytes.size <= MAX_TILE_BYTES }) {
            EncodedBundle(edge, edge, plan.quality, parts)
        } else {
            null
        }
    }

    private fun createSquarePreview(source: Bitmap, edge: Int): Bitmap {
        val cropEdge = minOf(source.width, source.height).coerceAtLeast(1)
        val cropX = (source.width - cropEdge) / 2
        val cropY = (source.height - cropEdge) / 2
        val cropped = if (
            cropX == 0 &&
            cropY == 0 &&
            cropEdge == source.width &&
            cropEdge == source.height
        ) {
            source
        } else {
            Bitmap.createBitmap(source, cropX, cropY, cropEdge, cropEdge)
        }

        if (cropped.width == edge && cropped.height == edge) {
            return cropped
        }

        return try {
            Bitmap.createScaledBitmap(cropped, edge, edge, true)
        } finally {
            if (cropped !== source) cropped.recycle()
        }
    }

    private fun encodeRegions(
        source: Bitmap,
        regions: List<TileRegion>,
        quality: Int
    ): List<EncodedPart> = regions.map { encodePart(source, it, quality) }

    private fun encodePart(
        source: Bitmap,
        region: TileRegion,
        quality: Int
    ): EncodedPart {
        val bitmap = if (
            region.x == 0 &&
            region.y == 0 &&
            region.width == source.width &&
            region.height == source.height
        ) {
            source
        } else {
            Bitmap.createBitmap(
                source,
                region.x,
                region.y,
                region.width,
                region.height
            )
        }

        return try {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                throw RelayException("jpeg_encode_failed", 0)
            }
            EncodedPart(region, output.toByteArray())
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }

    internal data class TileRegion(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    private data class EncodedPart(
        val region: TileRegion,
        val bytes: ByteArray
    )

    private data class EncodedBundle(
        val width: Int,
        val height: Int,
        val jpegQuality: Int,
        val parts: List<EncodedPart>
    )

    private data class EncodingPlan(
        val partCount: Int,
        val quality: Int
    )

    private data class HttpResponse(val status: Int, val body: String)

    class RelayException(val reason: String, val status: Int) :
        Exception("$reason ($status)")

    companion object {
        const val BASE_URL = "https://gcamera-preview.peterho630.workers.dev"
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 12_000
        const val MAX_PREVIEW_EDGE = 224
        const val MAX_PREVIEW_PIXELS = MAX_PREVIEW_EDGE * MAX_PREVIEW_EDGE
        const val MIN_PREVIEW_PARTS = 2
        const val MAX_PREVIEW_PARTS = 2
        const val MAX_TILE_BYTES = 6 * 1024
        const val JPEG_QUALITY = 85
        const val MIN_JPEG_QUALITY = 50
        const val UPLOAD_ATTEMPTS = 3
        const val UPLOAD_RETRY_DELAY_MS = 350L

        internal fun calculatePreviewSize(
            sourceWidth: Int,
            sourceHeight: Int
        ): Pair<Int, Int> {
            require(sourceWidth > 0 && sourceHeight > 0)
            return MAX_PREVIEW_EDGE to MAX_PREVIEW_EDGE
        }

        internal fun encodingPlanSummary(): List<Pair<Int, Int>> =
            PREVIEW_ENCODING_PLANS.map { it.partCount to it.quality }

        internal fun splitRegions(
            width: Int,
            height: Int,
            partCount: Int
        ): List<TileRegion> {
            require(width > 0 && height > 0)
            require(partCount == 2)

            val splitY = alignedSplit(height)
            val secondY = (splitY - TILE_OVERLAP_PIXELS).coerceAtLeast(0)
            val topHeight =
                (splitY + TILE_OVERLAP_PIXELS).coerceAtMost(height)
            val bottomHeight = height - secondY
            return listOf(
                TileRegion(
                    0,
                    0,
                    width,
                    topHeight
                ),
                TileRegion(0, secondY, width, bottomHeight)
            )
        }

        private fun alignedSplit(value: Int): Int {
            if (value < 4) return value / 2
            val nearestBlock = ((value / 2) / JPEG_BLOCK) * JPEG_BLOCK
            return nearestBlock.coerceIn(2, value - 2)
        }

        private val PREVIEW_ENCODING_PLANS = arrayOf(
            EncodingPlan(2, 85),
            EncodingPlan(2, 80),
            EncodingPlan(2, 75),
            EncodingPlan(2, 70),
            EncodingPlan(2, 65),
            EncodingPlan(2, 60),
            EncodingPlan(2, 55),
            EncodingPlan(2, 50)
        )
        private const val TILE_OVERLAP_PIXELS = 1
        private const val JPEG_BLOCK = 16
    }
}
