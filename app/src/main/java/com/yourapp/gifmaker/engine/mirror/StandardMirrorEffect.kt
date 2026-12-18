package com.yourapp.gifmaker.engine.mirror

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.yourapp.gifmaker.model.MirrorMode
import com.yourapp.gifmaker.model.RenderConfig

/**
 * محرك المرايا العادية والانعكاسات المتناظرة على لوحة 320x320.
 */
object StandardMirrorEffect {

    fun apply(
        source: Bitmap,
        mode: MirrorMode
    ): Bitmap {
        val size = RenderConfig.CANVAS_SIZE
        val base = if (source.width != size || source.height != size) {
            Bitmap.createScaledBitmap(source, size, size, true)
        } else {
            source
        }

        if (mode == MirrorMode.NONE || mode == MirrorMode.BLURRED_MIRROR) {
            return if (base === source) base.copy(Bitmap.Config.ARGB_8888, true) else base
        }

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val halfW = size / 2f
        val halfH = size / 2f

        when (mode) {
            MirrorMode.STANDARD_MIRROR -> {
                // النصف الأيسر أصلي والنصف الأيمن انعكاس أفقي مرآتي
                canvas.save()
                canvas.clipRect(0f, 0f, halfW, size.toFloat())
                canvas.drawBitmap(base, 0f, 0f, paint)
                canvas.restore()

                canvas.save()
                canvas.clipRect(halfW, 0f, size.toFloat(), size.toFloat())
                val flipX = Matrix().apply {
                    setScale(-1f, 1f)
                    postTranslate(size.toFloat(), 0f)
                }
                canvas.drawBitmap(base, flipX, paint)
                canvas.restore()
            }

            MirrorMode.SPLIT_HORIZONTAL -> {
                // النصف العلوي أصلي والنصف السفلي انعكاس رأسي مرآتي
                canvas.save()
                canvas.clipRect(0f, 0f, size.toFloat(), halfH)
                canvas.drawBitmap(base, 0f, 0f, paint)
                canvas.restore()

                canvas.save()
                canvas.clipRect(0f, halfH, size.toFloat(), size.toFloat())
                val flipY = Matrix().apply {
                    setScale(1f, -1f)
                    postTranslate(0f, size.toFloat())
                }
                canvas.drawBitmap(base, flipY, paint)
                canvas.restore()
            }

            MirrorMode.QUAD_KALEIDOSCOPE -> {
                // انعكاس رباعي متناظر حول المركز
                val q1 = Bitmap.createScaledBitmap(base, halfW.toInt(), halfH.toInt(), true)
                canvas.drawBitmap(q1, 0f, 0f, paint)

                val fx = Matrix().apply {
                    setScale(-1f, 1f)
                    postTranslate(size.toFloat(), 0f)
                }
                canvas.save()
                canvas.clipRect(halfW, 0f, size.toFloat(), halfH)
                canvas.drawBitmap(base, fx, paint)
                canvas.restore()

                val fy = Matrix().apply {
                    setScale(1f, -1f)
                    postTranslate(0f, size.toFloat())
                }
                canvas.save()
                canvas.clipRect(0f, halfH, halfW, size.toFloat())
                canvas.drawBitmap(base, fy, paint)
                canvas.restore()

                val fxy = Matrix().apply {
                    setScale(-1f, -1f)
                    postTranslate(size.toFloat(), size.toFloat())
                }
                canvas.save()
                canvas.clipRect(halfW, halfH, size.toFloat(), size.toFloat())
                canvas.drawBitmap(base, fxy, paint)
                canvas.restore()

                if (!q1.isRecycled) q1.recycle()
            }

            else -> canvas.drawBitmap(base, 0f, 0f, paint)
        }

        if (base !== source && !base.isRecycled) {
            base.recycle()
        }

        return out
    }
}
