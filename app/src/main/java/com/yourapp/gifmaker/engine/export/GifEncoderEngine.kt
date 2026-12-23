package com.yourapp.gifmaker.engine.export

import android.graphics.Bitmap
import android.graphics.Color
import com.yourapp.gifmaker.model.RenderConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.LinkedHashSet
import kotlin.math.max
import kotlin.math.min

/**
 * محرك ترميز GIF قياسي بمقاس 320x320 ولوحة ألوان إجبارية 256 لوناً
 * ومعدل إطارات 10 FPS (تأخير 100ms لكل إطار).
 */
class GifEncoderEngine {

    private companion object {
        const val MAX_RGBA_COLOR_CACHE_ENTRIES = 8_192
    }

    enum class DitherMode {
        FLOYD_STEINBERG,
        ORDERED_LIGHT,
        NONE
    }

    data class EncodeOptions(
        val width: Int = RenderConfig.CANVAS_SIZE,
        val height: Int = RenderConfig.CANVAS_SIZE,
        val fps: Int = RenderConfig.FPS,
        val loopCount: Int = 0, // 0 = تكرار لا نهائي
        val ditherMode: DitherMode = DitherMode.ORDERED_LIGHT,
        val useGlobal256Palette: Boolean = true,
        val paletteColorCount: Int = 256,
        val ditherStrength: Float = 0.65f,
        val wingQuantizationLevels: Int = 256,
        val wingVerticalAxis: Boolean = false,
        val wingCoreHalfExtent: Float = 0.28f,
        val wingMaxRadiusPx: Float = 145f
    )

    private fun normalizePaletteSize(requested: Int): Int {
        require(requested in 2..256) { "Palette color count must be between 2 and 256." }
        return Integer.highestOneBit(requested).coerceAtLeast(2)
    }

    fun encodeToBytes(
        frames: List<Bitmap>,
        options: EncodeOptions = EncodeOptions()
    ): ByteArray {
        require(frames.isNotEmpty()) { "Frames list cannot be empty" }
        val out = ByteArrayOutputStream()
        writeGif(frames, out, options)
        return out.toByteArray()
    }

    fun writeGif(
        frames: List<Bitmap>,
        output: OutputStream,
        options: EncodeOptions
    ) {
        val w = options.width
        val h = options.height
        val delayCentiseconds = max(1, (100f / options.fps.coerceAtLeast(1)).toInt()) // 10 FPS -> 10 cs (100ms)

        val paletteSize = normalizePaletteSize(options.paletteColorCount)
        val paletteBits = Integer.numberOfTrailingZeros(paletteSize)
        val globalPalette = if (options.useGlobal256Palette) {
            buildPalette(frames, paletteSize, options)
        } else {
            null
        }

        // 1. Header ("GIF89a")
        writeAscii(output, "GIF89a")

        // 2. Logical Screen Descriptor (320x320)
        writeShortLE(output, w)
        writeShortLE(output, h)

        val gctFlag = if (globalPalette != null) 1 else 0
        val colorRes = 7 // 8 bits per channel
        val sortFlag = 0
        val gctSize = paletteBits - 1
        val packedLsd = (gctFlag shl 7) or (colorRes shl 4) or (sortFlag shl 3) or gctSize
        output.write(packedLsd)
        output.write(0) // Background Color Index
        output.write(0) // Pixel Aspect Ratio

        // 3. Global Color Table (256 * 3 = 768 bytes)
        if (globalPalette != null) {
            writePalette(output, globalPalette, paletteSize)
        }

        // 4. Netscape Looping Extension
        output.write(0x21)
        output.write(0xFF)
        output.write(11)
        writeAscii(output, "NETSCAPE2.0")
        output.write(3)
        output.write(1)
        writeShortLE(output, options.loopCount)
        output.write(0)

        // 5. ترميز كل إطار (60 إطاراً افتراضياً)
        for (frame in frames) {
            val scaled = if (frame.width != w || frame.height != h) {
                Bitmap.createScaledBitmap(frame, w, h, true)
            } else {
                frame
            }

            val palette = globalPalette ?: buildPalette(listOf(scaled), paletteSize, options)
            val indexedPixels = mapBitmapToPalette(scaled, palette, options.ditherMode, options.ditherStrength, options)

            // Graphic Control Extension (Delay = 100ms عند 10 FPS)
            output.write(0x21)
            output.write(0xF9)
            output.write(4)
            output.write(0x04) // Do not dispose (تراكم الإطارات يقلل حجم LZW)
            writeShortLE(output, delayCentiseconds)
            output.write(0) // Transparent index
            output.write(0)

            // Image Descriptor
            output.write(0x2C)
            writeShortLE(output, 0)
            writeShortLE(output, 0)
            writeShortLE(output, w)
            writeShortLE(output, h)

            val lctFlag = if (globalPalette == null) 1 else 0
            val lctSize = paletteBits - 1
            val packedImg = (lctFlag shl 7) or lctSize
            output.write(packedImg)

            if (globalPalette == null) {
                writePalette(output, palette, paletteSize)
            }

            // GIF LZW minimum code size follows the active power-of-two palette.
            writeLzwImageData(output, minCodeSize = max(2, paletteBits), pixels = indexedPixels)

            if (scaled !== frame && !scaled.isRecycled) {
                scaled.recycle()
            }
        }

        // 6. Trailer
        output.write(0x3B)
        output.flush()
    }


    /**
     * Encodes RGBA frames directly without materializing 60 intermediate Bitmaps.
     * The caller retains ownership of the input arrays. The global palette is
     * sampled across the complete sequence before the first image descriptor.
     */
    fun encodeRgbaFramesToBytes(
        framesRgba: List<ByteArray>,
        options: EncodeOptions = EncodeOptions()
    ): ByteArray {
        val width = options.width
        val height = options.height
        require(width == RenderConfig.CANVAS_SIZE && height == RenderConfig.CANVAS_SIZE) {
            "The QIF encoder requires 320x320 frames."
        }
        require(options.fps == RenderConfig.FPS) { "The QIF encoder requires 10 FPS." }
        require(framesRgba.size == RenderConfig.FRAME_COUNT) {
            "The QIF encoder requires exactly 60 frames; got ${framesRgba.size}."
        }
        val expectedBytes = width * height * 4
        require(framesRgba.all { it.size == expectedBytes }) {
            "Every frame must contain exactly 320x320 RGBA pixels."
        }
        require(options.useGlobal256Palette) {
            "Direct RGBA encoding currently requires one global GIF palette."
        }

        val paletteSize = normalizePaletteSize(options.paletteColorCount)
        val palette = buildPaletteFromRgbaFrames(framesRgba, width, height, paletteSize, options)
        val paletteBits = Integer.numberOfTrailingZeros(paletteSize)
        val output = ByteArrayOutputStream()

        writeAscii(output, "GIF89a")
        writeShortLE(output, width)
        writeShortLE(output, height)
        output.write((1 shl 7) or (7 shl 4) or (paletteBits - 1))
        output.write(0)
        output.write(0)
        writePalette(output, palette, paletteSize)

        output.write(0x21)
        output.write(0xFF)
        output.write(11)
        writeAscii(output, "NETSCAPE2.0")
        output.write(3)
        output.write(1)
        writeShortLE(output, options.loopCount)
        output.write(0)

        val delayCentiseconds = max(1, (100f / options.fps.toFloat()).toInt())
        framesRgba.forEach { rgba ->
            val indexed = mapRgbaToPalette(
                rgba, width, height, palette, options.ditherMode, options.ditherStrength, options
            )
            output.write(0x21)
            output.write(0xF9)
            output.write(4)
            output.write(0x04)
            writeShortLE(output, delayCentiseconds)
            output.write(0)
            output.write(0)

            output.write(0x2C)
            writeShortLE(output, 0)
            writeShortLE(output, 0)
            writeShortLE(output, width)
            writeShortLE(output, height)
            output.write(paletteBits - 1)
            writeLzwImageData(output, max(2, paletteBits), indexed)
        }
        output.write(0x3B)
        output.flush()
        return output.toByteArray()
    }

    private fun buildPaletteFromRgbaFrames(
        frames: List<ByteArray>,
        width: Int,
        height: Int,
        targetCount: Int,
        options: EncodeOptions
    ): IntArray = buildPaletteFromRgbaFrameProvider(
        frameCount = frames.size,
        frameProvider = { index -> frames[index] },
        width = width,
        height = height,
        targetCount = targetCount,
        options = options
    )

    private fun buildPaletteFromRgbaFrameProvider(
        frameCount: Int,
        frameProvider: (Int) -> ByteArray,
        width: Int,
        height: Int,
        targetCount: Int,
        options: EncodeOptions
    ): IntArray {
        require(frameCount > 0)
        val selected = LinkedHashSet<Int>(targetCount)
        val neutralCount = (targetCount / 5).coerceIn(8, 48)
        for (i in 0 until neutralCount) {
            val value = (i * 255 / (neutralCount - 1).coerceAtLeast(1)).coerceIn(0, 255)
            selected.add(Color.rgb(value, value, value))
        }

        val histogram = HashMap<Int, Int>(8192)
        for (frameIndex in 0 until frameCount) {
            val frame = frameProvider(frameIndex)
            require(frame.size == width * height * 4) {
                "RGBA frame $frameIndex has an invalid byte count."
            }
            for (y in 0 until height step 2) {
                val row = y * width * 4
                for (x in 0 until width step 2) {
                    val offset = row + x * 4
                    val red = frame[offset].toInt() and 0xFF
                    val green = frame[offset + 1].toInt() and 0xFF
                    val blue = frame[offset + 2].toInt() and 0xFF
                    val original = Color.rgb(red, green, blue)
                    val adjusted = if (isWingPixel(x, y, width, height, options)) {
                        quantizeWingColor(original, options.wingQuantizationLevels)
                    } else original
                    val key = Color.rgb(
                        (Color.red(adjusted) ushr 3) shl 3,
                        (Color.green(adjusted) ushr 3) shl 3,
                        (Color.blue(adjusted) ushr 3) shl 3
                    )
                    histogram[key] = (histogram[key] ?: 0) + 1
                }
            }
        }

        medianCutPalette(histogram, (targetCount - selected.size).coerceAtLeast(0))
            .forEach { selected.add(it) }
        var fallback = 0
        while (selected.size < targetCount) {
            val value = fallback++ and 0xFF
            selected.add(Color.rgb(value, value, value))
        }
        return selected.take(targetCount).toIntArray()
    }

    /**
     * Encodes a frame sequence from a random-access provider. Only one RGBA
     * frame is resident while the global palette is sampled and while each
     * frame is quantized; the caller owns the backing store and returned bytes.
     */
    fun encodeRgbaFrameSequenceToBytes(
        frameCount: Int,
        frameProvider: (Int) -> ByteArray,
        options: EncodeOptions = EncodeOptions()
    ): ByteArray {
        val width = options.width
        val height = options.height
        require(width == RenderConfig.CANVAS_SIZE && height == RenderConfig.CANVAS_SIZE)
        require(options.fps == RenderConfig.FPS)
        require(frameCount == RenderConfig.FRAME_COUNT) {
            "The QIF encoder requires exactly 60 frames; got $frameCount."
        }
        require(options.useGlobal256Palette) {
            "Streaming QIF encoding requires one global palette."
        }

        val paletteSize = normalizePaletteSize(options.paletteColorCount)
        val palette = buildPaletteFromRgbaFrameProvider(
            frameCount, frameProvider, width, height, paletteSize, options
        )
        val paletteBits = Integer.numberOfTrailingZeros(paletteSize)
        val output = ByteArrayOutputStream()

        writeAscii(output, "GIF89a")
        writeShortLE(output, width)
        writeShortLE(output, height)
        output.write((1 shl 7) or (7 shl 4) or (paletteBits - 1))
        output.write(0)
        output.write(0)
        writePalette(output, palette, paletteSize)
        output.write(0x21)
        output.write(0xFF)
        output.write(11)
        writeAscii(output, "NETSCAPE2.0")
        output.write(3)
        output.write(1)
        writeShortLE(output, options.loopCount)
        output.write(0)

        val delayCentiseconds = max(1, (100f / options.fps.toFloat()).toInt())
        for (frameIndex in 0 until frameCount) {
            val rgba = frameProvider(frameIndex)
            require(rgba.size == width * height * 4) {
                "RGBA frame $frameIndex has an invalid byte count."
            }
            val indexed = mapRgbaToPalette(
                rgba, width, height, palette, options.ditherMode, options.ditherStrength, options
            )
            output.write(0x21)
            output.write(0xF9)
            output.write(4)
            output.write(0x04)
            writeShortLE(output, delayCentiseconds)
            output.write(0)
            output.write(0)
            output.write(0x2C)
            writeShortLE(output, 0)
            writeShortLE(output, 0)
            writeShortLE(output, width)
            writeShortLE(output, height)
            output.write(paletteBits - 1)
            writeLzwImageData(output, max(2, paletteBits), indexed)
        }
        output.write(0x3B)
        output.flush()
        return output.toByteArray()
    }

    private fun mapRgbaToPalette(
        rgba: ByteArray,
        width: Int,
        height: Int,
        palette: IntArray,
        ditherMode: DitherMode,
        ditherStrength: Float,
        options: EncodeOptions
    ): ByteArray {
        val pixelCount = width * height
        val indexed = ByteArray(pixelCount)
        // Noisy photographic frames can contain nearly one RGB value per pixel.
        // Cap the exact-color memoization table so a single frame cannot grow an
        // unbounded HashMap; misses use the same nearest-palette calculation.
        val cache = HashMap<Int, Int>(MAX_RGBA_COLOR_CACHE_ENTRIES)
        val useErrorDiffusion = ditherMode == DitherMode.FLOYD_STEINBERG
        val redBuffer = if (useErrorDiffusion) IntArray(pixelCount) else null
        val greenBuffer = if (useErrorDiffusion) IntArray(pixelCount) else null
        val blueBuffer = if (useErrorDiffusion) IntArray(pixelCount) else null
        if (useErrorDiffusion) {
            for (i in 0 until pixelCount) {
                val offset = i * 4
                redBuffer!![i] = rgba[offset].toInt() and 0xFF
                greenBuffer!![i] = rgba[offset + 1].toInt() and 0xFF
                blueBuffer!![i] = rgba[offset + 2].toInt() and 0xFF
            }
        }

        val bayer = arrayOf(
            intArrayOf(0, 8, 2, 10),
            intArrayOf(12, 4, 14, 6),
            intArrayOf(3, 11, 1, 9),
            intArrayOf(15, 7, 13, 5)
        )
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val offset = index * 4
                var red = redBuffer?.get(index) ?: (rgba[offset].toInt() and 0xFF)
                var green = greenBuffer?.get(index) ?: (rgba[offset + 1].toInt() and 0xFF)
                var blue = blueBuffer?.get(index) ?: (rgba[offset + 2].toInt() and 0xFF)

                if (isWingPixel(x, y, width, height, options)) {
                    val quantized = quantizeWingColor(Color.rgb(red, green, blue), options.wingQuantizationLevels)
                    red = Color.red(quantized)
                    green = Color.green(quantized)
                    blue = Color.blue(quantized)
                }
                if (ditherMode == DitherMode.ORDERED_LIGHT) {
                    val threshold = ((bayer[y and 3][x and 3] - 7.5f) * 1.2f *
                        ditherStrength.coerceIn(0f, 1f)).toInt()
                    red = (red + threshold).coerceIn(0, 255)
                    green = (green + threshold).coerceIn(0, 255)
                    blue = (blue + threshold).coerceIn(0, 255)
                }

                val key = (red shl 16) or (green shl 8) or blue
                val cachedIndex = cache[key]
                val paletteIndex = cachedIndex ?: findNearestPaletteIndex(red, green, blue, palette).also {
                    if (cache.size < MAX_RGBA_COLOR_CACHE_ENTRIES) cache[key] = it
                }
                indexed[index] = paletteIndex.toByte()

                if (useErrorDiffusion) {
                    val redWork = requireNotNull(redBuffer)
                    val greenWork = requireNotNull(greenBuffer)
                    val blueWork = requireNotNull(blueBuffer)
                    val chosen = palette[paletteIndex]
                    val errorRed = red - Color.red(chosen)
                    val errorGreen = green - Color.green(chosen)
                    val errorBlue = blue - Color.blue(chosen)
                    distributeError(redWork, greenWork, blueWork,
                        x + 1, y, width, height, errorRed, errorGreen, errorBlue, 7, 16)
                    distributeError(redWork, greenWork, blueWork,
                        x - 1, y + 1, width, height, errorRed, errorGreen, errorBlue, 3, 16)
                    distributeError(redWork, greenWork, blueWork,
                        x, y + 1, width, height, errorRed, errorGreen, errorBlue, 5, 16)
                    distributeError(redWork, greenWork, blueWork,
                        x + 1, y + 1, width, height, errorRed, errorGreen, errorBlue, 1, 16)
                }
            }
        }
        return indexed
    }

    /**
     * يبني لوحة ألوان من 256 لوناً بالضبط (MANDATORY_COLOR_COUNT = 256)
     */
    fun buildMandatory256Palette(frames: List<Bitmap>): IntArray = buildPalette(frames, 256, EncodeOptions())

    fun buildPalette(
        frames: List<Bitmap>,
        targetCount: Int,
        options: EncodeOptions = EncodeOptions()
    ): IntArray {
        require(targetCount in 2..256 && (targetCount and (targetCount - 1)) == 0) {
            "GIF palette size must be a power of two between 2 and 256."
        }

        // Reserve 48 neutral chrome values across the full luminance range.
        // The remaining entries are selected from the actual rendered frames.
        val selected = LinkedHashSet<Int>(targetCount)
        val neutralCount = (targetCount / 5).coerceIn(8, 48)
        for (i in 0 until neutralCount) {
            val value = (i * 255 / (neutralCount - 1).coerceAtLeast(1)).coerceIn(0, 255)
            selected.add(Color.rgb(value, value, value))
        }

        val counts = HashMap<Int, Int>(8192)
        for (bitmap in frames) {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) continue
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            // 2x2 spatial sampling keeps the histogram bounded while covering every frame.
            for (y in 0 until height step 2) {
                val row = y * width
                for (x in 0 until width step 2) {
                    val color = pixels[row + x]
                    val wingAdjusted = if (isWingPixel(x, y, width, height, options)) {
                        quantizeWingColor(color, options.wingQuantizationLevels)
                    } else color
                    val histogramColor = Color.rgb(
                        (Color.red(wingAdjusted) ushr 3) shl 3,
                        (Color.green(wingAdjusted) ushr 3) shl 3,
                        (Color.blue(wingAdjusted) ushr 3) shl 3
                    )
                    counts[histogramColor] = (counts[histogramColor] ?: 0) + 1
                }
            }
        }

        val adaptiveColors = medianCutPalette(counts, (targetCount - selected.size).coerceAtLeast(0))
        adaptiveColors.forEach { selected.add(it) }

        // Deterministic fallback for unusually flat inputs; always produce the requested table size.
        var fallback = 0
        while (selected.size < targetCount) {
            val value = fallback++ and 0xFF
            selected.add(Color.rgb(value, value, value))
        }

        return selected.take(targetCount).toIntArray()
    }

    private fun mapBitmapToPalette(
        bitmap: Bitmap,
        palette: IntArray,
        ditherMode: DitherMode,
        ditherStrength: Float,
        options: EncodeOptions
    ): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val out = ByteArray(w * h)
        val cache = HashMap<Int, Int>(2048)

        val rBuf = IntArray(w * h)
        val gBuf = IntArray(w * h)
        val bBuf = IntArray(w * h)
        val sourcePixels = IntArray(w * h)
        bitmap.getPixels(sourcePixels, 0, w, 0, 0, w, h)

        for (i in 0 until w * h) {
            val color = sourcePixels[i]
            rBuf[i] = Color.red(color)
            gBuf[i] = Color.green(color)
            bBuf[i] = Color.blue(color)
        }

        val bayer4 = arrayOf(
            intArrayOf(0, 8, 2, 10),
            intArrayOf(12, 4, 14, 6),
            intArrayOf(3, 11, 1, 9),
            intArrayOf(15, 7, 13, 5)
        )

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                var r = rBuf[idx].coerceIn(0, 255)
                var g = gBuf[idx].coerceIn(0, 255)
                var b = bBuf[idx].coerceIn(0, 255)
                if (isWingPixel(x, y, w, h, options)) {
                    val wingAdjusted = quantizeWingColor(Color.rgb(r, g, b), options.wingQuantizationLevels)
                    r = Color.red(wingAdjusted)
                    g = Color.green(wingAdjusted)
                    b = Color.blue(wingAdjusted)
                }

                if (ditherMode == DitherMode.ORDERED_LIGHT) {
                    val threshold = ((bayer4[y and 3][x and 3] - 7.5f) * 1.2f * ditherStrength.coerceIn(0f, 1f)).toInt()
                    r = (r + threshold).coerceIn(0, 255)
                    g = (g + threshold).coerceIn(0, 255)
                    b = (b + threshold).coerceIn(0, 255)
                }

                val key = (r shl 16) or (g shl 8) or b
                val palIdx = if (ditherMode != DitherMode.FLOYD_STEINBERG) {
                    // Ordered dithering adjusts RGB before key creation, so the cache key
                    // remains exact for the adjusted sample and is safe to reuse. Keep the
                    // same hard cap as the direct-RGBA path for photographic inputs.
                    cache[key] ?: findNearestPaletteIndex(r, g, b, palette).also {
                        if (cache.size < MAX_RGBA_COLOR_CACHE_ENTRIES) cache[key] = it
                    }
                } else {
                    findNearestPaletteIndex(r, g, b, palette)
                }

                out[idx] = palIdx.toByte()

                if (ditherMode == DitherMode.FLOYD_STEINBERG) {
                    val chosen = palette[palIdx]
                    val errR = r - Color.red(chosen)
                    val errG = g - Color.green(chosen)
                    val errB = b - Color.blue(chosen)

                    distributeError(rBuf, gBuf, bBuf, x + 1, y, w, h, errR, errG, errB, 7, 16)
                    distributeError(rBuf, gBuf, bBuf, x - 1, y + 1, w, h, errR, errG, errB, 3, 16)
                    distributeError(rBuf, gBuf, bBuf, x, y + 1, w, h, errR, errG, errB, 5, 16)
                    distributeError(rBuf, gBuf, bBuf, x + 1, y + 1, w, h, errR, errG, errB, 1, 16)
                }
            }
        }

        return out
    }

    private data class PalettePoint(val red: Int, val green: Int, val blue: Int, val weight: Int)

    /** Weighted Median Cut: split the box with the largest weighted channel range. */
    private fun medianCutPalette(histogram: Map<Int, Int>, targetColors: Int): List<Int> {
        if (targetColors <= 0 || histogram.isEmpty()) return emptyList()
        val initial = histogram.map { (color, weight) ->
            PalettePoint(Color.red(color), Color.green(color), Color.blue(color), weight.coerceAtLeast(1))
        }
        val boxes = mutableListOf(initial)
        while (boxes.size < targetColors) {
            val splitIndex = boxes.indices.filter { boxes[it].size > 1 }.maxByOrNull { index ->
                val points = boxes[index]
                val totalWeight = points.sumOf { it.weight.toLong() }
                val maxRange = maxOf(channelRange(points, 0), channelRange(points, 1), channelRange(points, 2))
                totalWeight * maxRange.toLong()
            } ?: break
            val box = boxes.removeAt(splitIndex)
            val ranges = intArrayOf(channelRange(box, 0), channelRange(box, 1), channelRange(box, 2))
            val channel = ranges.indices.maxByOrNull { ranges[it] } ?: 0
            val sorted = box.sortedBy { channelValue(it, channel) }
            val totalWeight = sorted.sumOf { it.weight.toLong() }
            var accumulated = 0L
            var cut = 1
            for (index in 0 until sorted.lastIndex) {
                accumulated += sorted[index].weight.toLong()
                cut = index + 1
                if (accumulated * 2L >= totalWeight) break
            }
            cut = cut.coerceIn(1, sorted.lastIndex)
            boxes.add(sorted.subList(0, cut))
            boxes.add(sorted.subList(cut, sorted.size))
        }
        return boxes.map { box ->
            val total = box.sumOf { it.weight.toLong() }.coerceAtLeast(1L)
            val red = (box.sumOf { it.red.toLong() * it.weight } / total).toInt()
            val green = (box.sumOf { it.green.toLong() * it.weight } / total).toInt()
            val blue = (box.sumOf { it.blue.toLong() * it.weight } / total).toInt()
            Color.rgb(red, green, blue)
        }
    }

    private fun channelValue(point: PalettePoint, channel: Int): Int = when (channel) {
        0 -> point.red
        1 -> point.green
        else -> point.blue
    }

    private fun channelRange(points: List<PalettePoint>, channel: Int): Int {
        val values = points.map { channelValue(it, channel) }
        return (values.maxOrNull() ?: 0) - (values.minOrNull() ?: 0)
    }

    private fun isWingPixel(x: Int, y: Int, width: Int, height: Int, options: EncodeOptions): Boolean {
        if (options.wingQuantizationLevels >= 256) return false
        val normalizedAxis = if (options.wingVerticalAxis) y.toFloat() / height.toFloat() else x.toFloat() / width.toFloat()
        val outsideCore = kotlin.math.abs(normalizedAxis - 0.5f) > options.wingCoreHalfExtent.coerceIn(0f, 0.5f)
        val dx = x - width * 0.5f
        val dy = y - height * 0.5f
        val insideMediaDisk = dx * dx + dy * dy <= options.wingMaxRadiusPx * options.wingMaxRadiusPx
        return outsideCore && insideMediaDisk
    }

    private fun quantizeWingColor(color: Int, requestedLevels: Int): Int {
        val levels = requestedLevels.coerceIn(2, 256)
        if (levels >= 256) return color
        fun quantize(channel: Int): Int {
            val step = 255f / (levels - 1).toFloat()
            return (kotlin.math.round(channel / step) * step).toInt().coerceIn(0, 255)
        }
        return Color.rgb(quantize(Color.red(color)), quantize(Color.green(color)), quantize(Color.blue(color)))
    }
    private fun distributeError(
        rBuf: IntArray,
        gBuf: IntArray,
        bBuf: IntArray,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        errR: Int,
        errG: Int,
        errB: Int,
        num: Int,
        den: Int
    ) {
        if (x !in 0 until w || y !in 0 until h) return
        val idx = y * w + x
        rBuf[idx] = (rBuf[idx] + (errR * num) / den).coerceIn(0, 255)
        gBuf[idx] = (gBuf[idx] + (errG * num) / den).coerceIn(0, 255)
        bBuf[idx] = (bBuf[idx] + (errB * num) / den).coerceIn(0, 255)
    }

    private fun findNearestPaletteIndex(r: Int, g: Int, b: Int, palette: IntArray): Int {
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in palette.indices) {
            val c = palette[i]
            val dr = r - Color.red(c)
            val dg = g - Color.green(c)
            val db = b - Color.blue(c)
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
                if (dist == 0) break
            }
        }
        return bestIdx
    }

    private fun writePalette(output: OutputStream, palette: IntArray, colorCount: Int) {
        for (i in 0 until colorCount) {
            val c = palette.getOrElse(i) { Color.BLACK }
            output.write(Color.red(c))
            output.write(Color.green(c))
            output.write(Color.blue(c))
        }
    }

    @Throws(IOException::class)
    private fun writeLzwImageData(output: OutputStream, minCodeSize: Int, pixels: ByteArray) {
        output.write(minCodeSize)

        val clearCode = 1 shl minCodeSize // 256
        val eoiCode = clearCode + 1      // 257
        var codeSize = minCodeSize + 1
        var nextCode = eoiCode + 1
        val maxCode = 4095

        var codeTable = HashMap<Long, Int>(4096)
        fun resetTable() {
            codeSize = minCodeSize + 1
            nextCode = eoiCode + 1
            codeTable.clear()
        }

        val bitBuffer = ByteArrayOutputStream()
        var currentBits = 0
        var bitCount = 0

        fun emitCode(code: Int) {
            currentBits = currentBits or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                bitBuffer.write(currentBits and 0xFF)
                currentBits = currentBits ushr 8
                bitCount -= 8
            }
        }

        fun flushBits() {
            if (bitCount > 0) {
                bitBuffer.write(currentBits and 0xFF)
                currentBits = 0
                bitCount = 0
            }
        }

        resetTable()
        emitCode(clearCode)

        if (pixels.isNotEmpty()) {
            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until pixels.size) {
                val k = pixels[i].toInt() and 0xFF
                val key = (prefix.toLong() shl 8) or k.toLong()
                val existing = codeTable[key]
                if (existing != null) {
                    prefix = existing
                } else {
                    emitCode(prefix)
                    if (nextCode <= maxCode) {
                        codeTable[key] = nextCode++
                        if (nextCode >= (1 shl codeSize) && codeSize < 12) {
                            codeSize++
                        }
                    } else {
                        emitCode(clearCode)
                        resetTable()
                    }
                    prefix = k
                }
            }
            emitCode(prefix)
        }

        emitCode(eoiCode)
        flushBits()

        val rawBytes = bitBuffer.toByteArray()
        var offset = 0
        while (offset < rawBytes.size) {
            val blockLen = min(255, rawBytes.size - offset)
            output.write(blockLen)
            output.write(rawBytes, offset, blockLen)
            offset += blockLen
        }
        output.write(0) // Block Terminator
    }

    private fun writeAscii(out: OutputStream, s: String) {
        out.write(s.toByteArray(Charsets.US_ASCII))
    }

    private fun writeShortLE(out: OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
}
