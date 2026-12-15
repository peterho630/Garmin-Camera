package com.peter.garmin.camera

import android.graphics.Bitmap
import android.util.Base64
import kotlin.math.roundToInt

object ThumbnailCodec {
    const val FORMAT_PALETTE4 = "p4"
    const val FORMAT_RGB332 = "r8"
    const val CHUNK_CHAR_COUNT = 1536

    private const val PALETTE_MAX_EDGE = 88
    private const val FALLBACK_MAX_EDGE = 64
    private const val PALETTE_SIZE = 16
    private const val PALETTE_BYTES = PALETTE_SIZE * 3
    private const val K_MEANS_ITERATIONS = 4

    data class EncodedThumbnail(
        val format: String,
        val width: Int,
        val height: Int,
        val base64: String,
        val checksum: Int
    ) {
        fun chunks(): List<String> = base64.chunked(CHUNK_CHAR_COUNT)
    }

    fun encode(source: Bitmap): EncodedThumbnail =
        runCatching { encodePalette4(source) }
            .getOrElse { encodeRgb332(source) }

    private fun encodePalette4(source: Bitmap): EncodedThumbnail {
        val scaled = scale(source, PALETTE_MAX_EDGE)
        val width = scaled.width
        val height = scaled.height
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        if (scaled !== source) scaled.recycle()
        val payload = packPalette4Pixels(pixels, width, height)
        return encoded(FORMAT_PALETTE4, width, height, payload)
    }

    private fun encodeRgb332(source: Bitmap): EncodedThumbnail {
        val scaled = scale(source, FALLBACK_MAX_EDGE)
        val width = scaled.width
        val height = scaled.height
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        if (scaled !== source) scaled.recycle()

        val payload = ByteArray(pixels.size)
        pixels.forEachIndexed { index, color ->
            val red = red(color)
            val green = green(color)
            val blue = blue(color)
            payload[index] = (
                ((red shr 5) shl 5) or
                    ((green shr 5) shl 2) or
                    (blue shr 6)
                ).toByte()
        }
        return encoded(FORMAT_RGB332, width, height, payload)
    }

    private fun scale(source: Bitmap, maxEdge: Int): Bitmap {
        val sourceWidth = source.width.coerceAtLeast(1)
        val sourceHeight = source.height.coerceAtLeast(1)
        val scale = maxEdge.toFloat() / maxOf(sourceWidth, sourceHeight)
        val width = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    internal fun packPalette4Pixels(
        pixels: IntArray,
        width: Int,
        height: Int
    ): ByteArray {
        require(width > 0 && height > 0 && pixels.size == width * height)
        val palette = buildAdaptivePalette(pixels)
        val indexBytes = ByteArray((pixels.size + 1) / 2)
        ditherAndPack(pixels, width, height, palette, indexBytes)

        val payload = ByteArray(PALETTE_BYTES + indexBytes.size)
        palette.forEachIndexed { index, color ->
            val offset = index * 3
            payload[offset] = red(color).toByte()
            payload[offset + 1] = green(color).toByte()
            payload[offset + 2] = blue(color).toByte()
        }
        indexBytes.copyInto(payload, PALETTE_BYTES)
        return payload
    }

    private fun buildAdaptivePalette(pixels: IntArray): IntArray {
        val paletteRed = IntArray(PALETTE_SIZE)
        val paletteGreen = IntArray(PALETTE_SIZE)
        val paletteBlue = IntArray(PALETTE_SIZE)

        var redTotal = 0L
        var greenTotal = 0L
        var blueTotal = 0L
        pixels.forEach { color ->
            redTotal += red(color)
            greenTotal += green(color)
            blueTotal += blue(color)
        }
        paletteRed[0] = (redTotal / pixels.size).toInt()
        paletteGreen[0] = (greenTotal / pixels.size).toInt()
        paletteBlue[0] = (blueTotal / pixels.size).toInt()

        for (paletteIndex in 1 until PALETTE_SIZE) {
            var farthestColor = pixels[paletteIndex * pixels.size / PALETTE_SIZE]
            var farthestDistance = -1
            pixels.forEach { color ->
                val pixelRed = red(color)
                val pixelGreen = green(color)
                val pixelBlue = blue(color)
                var nearestDistance = Int.MAX_VALUE
                for (existing in 0 until paletteIndex) {
                    val distance = colorDistance(
                        pixelRed,
                        pixelGreen,
                        pixelBlue,
                        paletteRed[existing],
                        paletteGreen[existing],
                        paletteBlue[existing]
                    )
                    if (distance < nearestDistance) nearestDistance = distance
                }
                if (nearestDistance > farthestDistance) {
                    farthestDistance = nearestDistance
                    farthestColor = color
                }
            }
            paletteRed[paletteIndex] = red(farthestColor)
            paletteGreen[paletteIndex] = green(farthestColor)
            paletteBlue[paletteIndex] = blue(farthestColor)
        }

        repeat(K_MEANS_ITERATIONS) {
            val counts = IntArray(PALETTE_SIZE)
            val redSums = LongArray(PALETTE_SIZE)
            val greenSums = LongArray(PALETTE_SIZE)
            val blueSums = LongArray(PALETTE_SIZE)
            pixels.forEach { color ->
                val pixelRed = red(color)
                val pixelGreen = green(color)
                val pixelBlue = blue(color)
                val nearest = nearestPaletteIndex(
                    pixelRed,
                    pixelGreen,
                    pixelBlue,
                    paletteRed,
                    paletteGreen,
                    paletteBlue
                )
                counts[nearest] += 1
                redSums[nearest] += pixelRed
                greenSums[nearest] += pixelGreen
                blueSums[nearest] += pixelBlue
            }
            for (index in 0 until PALETTE_SIZE) {
                if (counts[index] > 0) {
                    paletteRed[index] = (redSums[index] / counts[index]).toInt()
                    paletteGreen[index] = (greenSums[index] / counts[index]).toInt()
                    paletteBlue[index] = (blueSums[index] / counts[index]).toInt()
                }
            }
        }

        return IntArray(PALETTE_SIZE) { index ->
            rgb(paletteRed[index], paletteGreen[index], paletteBlue[index])
        }
    }

    private fun ditherAndPack(
        pixels: IntArray,
        width: Int,
        height: Int,
        palette: IntArray,
        destination: ByteArray
    ) {
        val paletteRed = IntArray(PALETTE_SIZE) { red(palette[it]) }
        val paletteGreen = IntArray(PALETTE_SIZE) { green(palette[it]) }
        val paletteBlue = IntArray(PALETTE_SIZE) { blue(palette[it]) }
        var currentRedError = FloatArray(width + 2)
        var currentGreenError = FloatArray(width + 2)
        var currentBlueError = FloatArray(width + 2)
        var nextRedError = FloatArray(width + 2)
        var nextGreenError = FloatArray(width + 2)
        var nextBlueError = FloatArray(width + 2)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val source = pixels[y * width + x]
                val errorIndex = x + 1
                val pixelRed = (red(source) + currentRedError[errorIndex])
                    .roundToInt().coerceIn(0, 255)
                val pixelGreen = (green(source) + currentGreenError[errorIndex])
                    .roundToInt().coerceIn(0, 255)
                val pixelBlue = (blue(source) + currentBlueError[errorIndex])
                    .roundToInt().coerceIn(0, 255)
                val paletteIndex = nearestPaletteIndex(
                    pixelRed,
                    pixelGreen,
                    pixelBlue,
                    paletteRed,
                    paletteGreen,
                    paletteBlue
                )

                val pixelIndex = y * width + x
                val byteIndex = pixelIndex / 2
                if (pixelIndex % 2 == 0) {
                    destination[byteIndex] = (paletteIndex shl 4).toByte()
                } else {
                    destination[byteIndex] =
                        ((destination[byteIndex].toInt() and 0xF0) or paletteIndex).toByte()
                }

                distributeError(
                    pixelRed - paletteRed[paletteIndex],
                    errorIndex,
                    currentRedError,
                    nextRedError
                )
                distributeError(
                    pixelGreen - paletteGreen[paletteIndex],
                    errorIndex,
                    currentGreenError,
                    nextGreenError
                )
                distributeError(
                    pixelBlue - paletteBlue[paletteIndex],
                    errorIndex,
                    currentBlueError,
                    nextBlueError
                )
            }

            currentRedError = nextRedError.also { nextRedError = FloatArray(width + 2) }
            currentGreenError = nextGreenError.also { nextGreenError = FloatArray(width + 2) }
            currentBlueError = nextBlueError.also { nextBlueError = FloatArray(width + 2) }
        }
    }

    private fun distributeError(
        error: Int,
        index: Int,
        current: FloatArray,
        next: FloatArray
    ) {
        current[index + 1] += error * 7f / 16f
        next[index - 1] += error * 3f / 16f
        next[index] += error * 5f / 16f
        next[index + 1] += error / 16f
    }

    private fun nearestPaletteIndex(
        red: Int,
        green: Int,
        blue: Int,
        paletteRed: IntArray,
        paletteGreen: IntArray,
        paletteBlue: IntArray
    ): Int {
        var nearest = 0
        var nearestDistance = Int.MAX_VALUE
        for (index in paletteRed.indices) {
            val distance = colorDistance(
                red,
                green,
                blue,
                paletteRed[index],
                paletteGreen[index],
                paletteBlue[index]
            )
            if (distance < nearestDistance) {
                nearestDistance = distance
                nearest = index
            }
        }
        return nearest
    }

    private fun colorDistance(
        firstRed: Int,
        firstGreen: Int,
        firstBlue: Int,
        secondRed: Int,
        secondGreen: Int,
        secondBlue: Int
    ): Int {
        val redDifference = firstRed - secondRed
        val greenDifference = firstGreen - secondGreen
        val blueDifference = firstBlue - secondBlue
        return redDifference * redDifference +
            greenDifference * greenDifference +
            blueDifference * blueDifference
    }

    private fun red(color: Int): Int = (color shr 16) and 0xFF
    private fun green(color: Int): Int = (color shr 8) and 0xFF
    private fun blue(color: Int): Int = color and 0xFF
    private fun rgb(red: Int, green: Int, blue: Int): Int =
        (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

    private fun encoded(
        format: String,
        width: Int,
        height: Int,
        payload: ByteArray
    ): EncodedThumbnail {
        var checksum = 0
        payload.forEach { value ->
            checksum = (checksum + (value.toInt() and 0xFF)) and 0xFFFF
        }
        return EncodedThumbnail(
            format = format,
            width = width,
            height = height,
            base64 = Base64.encodeToString(payload, Base64.NO_WRAP),
            checksum = checksum
        )
    }
}
