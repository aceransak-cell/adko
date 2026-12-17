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

object CalligraphyImporter {

    fun loadFromUri(
        context: Context,
        uri: Uri,
        maxDim: Int = 220,
        autoRemoveEdgeBackground: Boolean = true,
        tolerance: Int = 36
    ): Bitmap? {
        var decoded: Bitmap? = null
        var fitted: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            } ?: return null

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim, maxDim)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            decoded = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, options)
            } ?: return null

            fitted = fitWithinMaxDim(decoded!!, maxDim)
            if (fitted !== decoded && decoded?.isRecycled == false) decoded?.recycle()
            decoded = null

            if (!autoRemoveEdgeBackground || hasTransparency(fitted!!)) {
                val result = trimTransparentBounds(fitted!!)
                if (result !== fitted && fitted?.isRecycled == false) fitted?.recycle()
                fitted = null
                return result
            }

            val keyed = removeConnectedEdgeBackground(fitted!!, tolerance)
            if (fitted?.isRecycled == false) fitted?.recycle()
            fitted = null
            return trimTransparentBounds(keyed).also {
                if (it !== keyed && !keyed.isRecycled) keyed.recycle()
            }
        } catch (_: Exception) {
            return null
        } finally {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            fitted?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    fun fitWithinMaxDim(source: Bitmap, maxDim: Int = 220): Bitmap {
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

    fun removeConnectedEdgeBackground(source: Bitmap, tolerance: Int = 36): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source.copy(Bitmap.Config.ARGB_8888, true)
        val count = w.toLong() * h.toLong()
        require(count <= Int.MAX_VALUE) { "Image is too large to process" }
        val pixels = IntArray(count.toInt())
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val bg = sampleBorderColor(pixels, w, h)
        val br = Color.red(bg)
        val bgc = Color.green(bg)
        val bb = Color.blue(bg)
        val visited = BooleanArray(pixels.size)
        val queue = ArrayDeque<Int>()

        fun isBackground(c: Int): Boolean {
            if (Color.alpha(c) < 12) return true
            val distance = max(
                abs(Color.red(c) - br),
                max(abs(Color.green(c) - bgc), abs(Color.blue(c) - bb))
            )
            return distance <= tolerance.coerceIn(0, 128)
        }
        fun enqueue(x: Int, y: Int) {
            if (x !in 0 until w || y !in 0 until h) return
            val index = y * w + x
            if (!visited[index] && isBackground(pixels[index])) {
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

        // إزالة هالة لون الخلفية من حافة الأجسام المتبقية دون تفريغ التجاويف المغلقة.
        val featherLimit = (tolerance.coerceIn(0, 128) * 2).coerceAtLeast(24)
        val output = pixels.copyOf()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = pixels[i]
                if (Color.alpha(c) == 0) continue
                val edge = (x > 0 && Color.alpha(pixels[i - 1]) == 0) ||
                    (x + 1 < w && Color.alpha(pixels[i + 1]) == 0) ||
                    (y > 0 && Color.alpha(pixels[i - w]) == 0) ||
                    (y + 1 < h && Color.alpha(pixels[i + w]) == 0)
                if (edge) {
                    val distance = max(
                        abs(Color.red(c) - br),
                        max(abs(Color.green(c) - bgc), abs(Color.blue(c) - bb))
                    )
                    if (distance < featherLimit) {
                        val alphaFactor = ((distance - tolerance * 0.35f) /
                            (featherLimit - tolerance * 0.35f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        output[i] = Color.argb(
                            (Color.alpha(c) * alphaFactor).toInt(),
                            Color.red(c), Color.green(c), Color.blue(c)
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
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (Color.alpha(pixels[y * w + x]) > 12) {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                }
            }
        }
        if (maxX < minX || maxY < minY) return source.copy(Bitmap.Config.ARGB_8888, true)
        val pad = 2
        val left = max(0, minX - pad)
        val top = max(0, minY - pad)
        val right = min(w, maxX + pad + 1)
        val bottom = min(h, maxY + pad + 1)
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    }

    private fun hasTransparency(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return pixels.any { Color.alpha(it) < 255 }
    }

    private fun sampleBorderColor(pixels: IntArray, w: Int, h: Int): Int {
        val samples = ArrayList<Int>(2 * w + 2 * h)
        for (x in 0 until w) {
            samples.add(pixels[x])
            samples.add(pixels[(h - 1) * w + x])
        }
        for (y in 1 until h - 1) {
            samples.add(pixels[y * w])
            samples.add(pixels[y * w + w - 1])
        }
        val opaque = samples.filter { Color.alpha(it) >= 12 }
        if (opaque.isEmpty()) return Color.TRANSPARENT
        fun median(selector: (Int) -> Int): Int {
            val values = opaque.map(selector).sorted()
            return values[values.size / 2]
        }
        return Color.rgb(
            median { Color.red(it) },
            median { Color.green(it) },
            median { Color.blue(it) }
        )
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}
