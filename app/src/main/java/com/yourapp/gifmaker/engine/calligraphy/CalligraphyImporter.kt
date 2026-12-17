package com.yourapp.gifmaker.engine.calligraphy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import kotlin.math.min

/**
 * يستورد المخطوطة ويجهزها بشفافية نظيفة وأبعاد مناسبة داخل لوحة 320x320.
 */
object CalligraphyImporter {

    fun loadFromUri(context: Context, uri: Uri, maxDim: Int = 220): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim, maxDim)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            } ?: return null

            fitWithinMaxDim(decoded, maxDim)
        } catch (_: Exception) {
            null
        }
    }

    fun fitWithinMaxDim(source: Bitmap, maxDim: Int = 220): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val scale = min(maxDim.toFloat() / w, maxDim.toFloat() / h).coerceAtMost(1.25f)
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)

        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            source,
            android.graphics.Rect(0, 0, w, h),
            android.graphics.RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()),
            paint
        )
        return out
    }

    /**
     * إزالة الخلفية السوداء أو البيضاء الصلبة الاختيارية إذا كانت المخطوطة غير شفافة
     */
    fun removeSolidBackgroundIfNeeded(
        source: Bitmap,
        targetBgColor: Int? = null,
        tolerance: Int = 28
    ): Bitmap {
        val bg = targetBgColor ?: return source.copy(Bitmap.Config.ARGB_8888, true)
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val tr = Color.red(bg)
        val tg = Color.green(bg)
        val tb = Color.blue(bg)

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = Color.alpha(c)
            if (a == 0) continue
            val dr = kotlin.math.abs(Color.red(c) - tr)
            val dg = kotlin.math.abs(Color.green(c) - tg)
            val db = kotlin.math.abs(Color.blue(c) - tb)
            if (dr <= tolerance && dg <= tolerance && db <= tolerance) {
                pixels[i] = Color.TRANSPARENT
            }
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqH && (halfWidth / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
