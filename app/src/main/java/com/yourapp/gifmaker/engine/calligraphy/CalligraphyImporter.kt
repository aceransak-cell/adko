package com.yourapp.gifmaker.engine.calligraphy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Imports calligraphy while preserving existing alpha, removing only background
 * connected to the image border, and trimming transparent margins.
 *
 * Processing is intentionally bounded to maxDim before allocating work arrays.
 */
object CalligraphyImporter {

    fun loadFromUri(
        context: Context,
        uri: Uri,
        maxDim: Int = 220,
        autoRemoveEdgeBackground: Boolean = true,
        tolerance: Int = 34
    ): Bitmap? {
        if (maxDim <= 0) return null

        var decoded: Bitmap? = null
        var fitted: Bitmap? = null
        var keyed: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsDecoded = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            boundsDecoded?.recycleIfPossible()

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(
                bounds.outWidth, bounds.outHeight, maxDim, maxDim
            )
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            decoded = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOptions)
            } ?: return null

            fitted = fitWithinMaxDim(decoded!!, maxDim)
            if (fitted !== decoded) decoded.recycleIfPossible()
            decoded = null

            val input = fitted ?: return null
            val result = if (!autoRemoveEdgeBackground || hasMeaningfulTransparency(input)) {
                trimTransparentBounds(input)
            } else {
                keyed = removeConnectedEdgeBackgroundEdgeAware(input, tolerance)
                trimTransparentBounds(keyed!!)
            }

            if (result !== input) input.recycleIfPossible()
            if (keyed != null && result !== keyed) keyed.recycleIfPossible()
            fitted = null
            keyed = null
            return result
        } catch (_: Exception) {
            return null
        } finally {
            decoded.recycleIfPossible()
            fitted.recycleIfPossible()
            keyed.recycleIfPossible()
        }
    }

    fun fitWithinMaxDim(source: Bitmap, maxDim: Int = 220): Bitmap {
        require(maxDim > 0) { "maxDim must be positive" }
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source.copy(Bitmap.Config.ARGB_8888, true)

        val scale = min(maxDim.toFloat() / w, maxDim.toFloat() / h).coerceAtMost(1f)
        val targetW = max(1, (w * scale).toInt())
        val targetH = max(1, (h * scale).toInt())

        if (targetW == w && targetH == h && source.config == Bitmap.Config.ARGB_8888) {
            return source.copy(Bitmap.Config.ARGB_8888, true)
        }

        return Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also { out ->
            Canvas(out).drawBitmap(
                source,
                Rect(0, 0, w, h),
                RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
        }
    }

    /**
     * Treats an image as already transparent if a non-trivial number of pixels
     * contain transparent or partially-transparent alpha. This avoids applying
     * color keying to ordinary transparent PNG artwork.
     */
    fun hasMeaningfulTransparency(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val count = w.toLong() * h.toLong()
        require(count <= Int.MAX_VALUE) { "Image is too large to inspect" }

        val pixels = IntArray(count.toInt())
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var transparent = 0
        var semiTransparent = 0
        for (pixel in pixels) {
            val alpha = Color.alpha(pixel)
            if (alpha < 20) transparent++
            else if (alpha < 245) semiTransparent++
        }
        val total = pixels.size.coerceAtLeast(1)
        return transparent.toFloat() / total > 0.04f ||
            semiTransparent.toFloat() / total > 0.03f
    }

    /**
     * Backward-compatible entry point retained for existing callers.
     */
    fun removeConnectedEdgeBackground(source: Bitmap, tolerance: Int = 34): Bitmap =
        removeConnectedEdgeBackgroundEdgeAware(source, tolerance)

    /**
     * Removes only border-connected background pixels. A local gradient estimate
     * reduces removal tolerance at strong edges to protect thin calligraphy strokes.
     */
    fun removeConnectedEdgeBackgroundEdgeAware(
        source: Bitmap,
        tolerance: Int = 34
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2) return source.copy(Bitmap.Config.ARGB_8888, true)

        val count = w.toLong() * h.toLong()
        require(count <= Int.MAX_VALUE) { "Image is too large to process" }
        val pixels = IntArray(count.toInt())
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val edgeStrength = FloatArray(pixels.size)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val index = row + x
                val gx = colorDistance(pixels[index - 1], pixels[index + 1]) * 0.5f
                val gy = colorDistance(pixels[index - w], pixels[index + w]) * 0.5f
                edgeStrength[index] = sqrt(gx * gx + gy * gy)
            }
        }

        val background = sampleBorderColor(pixels, w, h)
        val bgR = Color.red(background)
        val bgG = Color.green(background)
        val bgB = Color.blue(background)
        val safeTolerance = tolerance.coerceIn(0, 128)
        val visited = BooleanArray(pixels.size)
        val queue = ArrayDeque<Int>()

        fun isBackground(index: Int): Boolean {
            val pixel = pixels[index]
            if (Color.alpha(pixel) < 10) return true
            val distance = max(
                abs(Color.red(pixel) - bgR),
                max(abs(Color.green(pixel) - bgG), abs(Color.blue(pixel) - bgB))
            )
            val effectiveTolerance =
                if (edgeStrength[index] > 42f) (safeTolerance * 0.45f).toInt()
                else safeTolerance
            return distance <= effectiveTolerance
        }

        fun enqueue(x: Int, y: Int) {
            if (x !in 0 until w || y !in 0 until h) return
            val index = y * w + x
            if (!visited[index] && isBackground(index)) {
                visited[index] = true
                queue.addLast(index)
            }
        }

        for (x in 0 until w) {
            enqueue(x, 0)
            enqueue(x, h - 1)
        }
        for (y in 0 until h) {
            enqueue(0, y)
            enqueue(w - 1, y)
        }

        while (queue.isNotEmpty()) {
            val index = queue.removeFirst()
            pixels[index] = Color.TRANSPARENT
            val x = index % w
            val y = index / w
            enqueue(x - 1, y)
            enqueue(x + 1, y)
            enqueue(x, y - 1)
            enqueue(x, y + 1)
        }

        // Feather only the first surviving pixel layer beside removed background.
        // Read from the completed mask so the result does not depend on scan order.
        val output = pixels.copyOf()
        val featherSpan = max(18f, safeTolerance * 1.6f)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val index = row + x
                val pixel = pixels[index]
                val alpha = Color.alpha(pixel)
                if (alpha == 0) continue

                val adjacentToRemoved =
                    (x > 0 && Color.alpha(pixels[index - 1]) == 0) ||
                    (x + 1 < w && Color.alpha(pixels[index + 1]) == 0) ||
                    (y > 0 && Color.alpha(pixels[index - w]) == 0) ||
                    (y + 1 < h && Color.alpha(pixels[index + w]) == 0)

                if (adjacentToRemoved) {
                    val distance = max(
                        abs(Color.red(pixel) - bgR),
                        max(abs(Color.green(pixel) - bgG), abs(Color.blue(pixel) - bgB))
                    ).toFloat()
                    if (distance < featherSpan) {
                        val factor = (distance / featherSpan).coerceIn(0.15f, 1f)
                        output[index] = Color.argb(
                            (alpha * factor).toInt().coerceIn(0, 255),
                            Color.red(pixel),
                            Color.green(pixel),
                            Color.blue(pixel)
                        )
                    }
                }
            }
        }

        return Bitmap.createBitmap(output, w, h, Bitmap.Config.ARGB_8888)
    }

    fun trimTransparentBounds(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source.copy(Bitmap.Config.ARGB_8888, true)

        val count = w.toLong() * h.toLong()
        require(count <= Int.MAX_VALUE) { "Image is too large to trim" }
        val pixels = IntArray(count.toInt())
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (Color.alpha(pixels[row + x]) > 14) {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                }
            }
        }

        if (maxX < minX || maxY < minY) {
            return source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val padding = 2
        val left = max(0, minX - padding)
        val top = max(0, minY - padding)
        val right = min(w, maxX + 1 + padding)
        val bottom = min(h, maxY + 1 + padding)
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    }

    private fun colorDistance(a: Int, b: Int): Float {
        val dr = (Color.red(a) - Color.red(b)).toFloat()
        val dg = (Color.green(a) - Color.green(b)).toFloat()
        val db = (Color.blue(a) - Color.blue(b)).toFloat()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun sampleBorderColor(pixels: IntArray, w: Int, h: Int): Int {
        var redSum = 0L
        var greenSum = 0L
        var blueSum = 0L
        var count = 0L

        for (x in 0 until w) {
            val top = pixels[x]
            val bottom = pixels[(h - 1) * w + x]
            redSum += Color.red(top) + Color.red(bottom)
            greenSum += Color.green(top) + Color.green(bottom)
            blueSum += Color.blue(top) + Color.blue(bottom)
            count += 2
        }
        for (y in 1 until h - 1) {
            val left = pixels[y * w]
            val right = pixels[y * w + w - 1]
            redSum += Color.red(left) + Color.red(right)
            greenSum += Color.green(left) + Color.green(right)
            blueSum += Color.blue(left) + Color.blue(right)
            count += 2
        }

        if (count == 0L) return Color.BLACK
        return Color.rgb(
            (redSum / count).toInt(),
            (greenSum / count).toInt(),
            (blueSum / count).toInt()
        )
    }

    private fun calculateInSampleSize(
        width: Int,
        height: Int,
        requestedWidth: Int,
        requestedHeight: Int
    ): Int {
        var sampleSize = 1
        if (height > requestedHeight || width > requestedWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (
                (halfHeight / sampleSize) >= requestedHeight &&
                (halfWidth / sampleSize) >= requestedWidth
            ) {
                sampleSize *= 2
            }
        }
        return sampleSize.coerceAtLeast(1)
    }

    private fun Bitmap?.recycleIfPossible() {
        if (this != null && !isRecycled) recycle()
    }
}
