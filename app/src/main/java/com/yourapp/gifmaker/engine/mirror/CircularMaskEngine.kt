package com.yourapp.gifmaker.engine.mirror

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.yourapp.gifmaker.model.RenderConfig

/**
 * محرك القص الدائري الاحترافي لمقاس 320x320 ونصف قطر 160px
 * يضمن بقاء المحتوى داخل الدائرة مع حواف ناعمة وخلفية سوداء خارجية ثابتة للـ GIF.
 */
object CircularMaskEngine {

    fun createCirclePath(
        centerX: Float = RenderConfig.CENTER_X,
        centerY: Float = RenderConfig.CENTER_Y,
        radius: Float = RenderConfig.OUTER_RADIUS
    ): Path = Path().apply {
        addCircle(centerX, centerY, radius, Path.Direction.CW)
    }

    /**
     * يقص Bitmap إلى دائرة نصف قطرها outerRadius (الافتراضي 160px في 320x320)
     * مع خلفية سوداء صلبة خارج الدائرة لتوافق تصدير GIF وضغط الفروق بين الإطارات.
     */
    fun applyCircularCrop(
        source: Bitmap,
        outerRadius: Float = RenderConfig.OUTER_RADIUS,
        backgroundColor: Int = Color.BLACK
    ): Bitmap {
        val size = RenderConfig.CANVAS_SIZE
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        // خلفية خارجية ثابتة (أسود افتراضياً)
        canvas.drawColor(backgroundColor)

        val scaledSource = if (source.width != size || source.height != size) {
            Bitmap.createScaledBitmap(source, size, size, true)
        } else {
            source
        }

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val circlePath = createCirclePath(
            centerX = size / 2f,
            centerY = size / 2f,
            radius = outerRadius
        )

        val saveCount = canvas.save()
        canvas.clipPath(circlePath)
        canvas.drawBitmap(scaledSource, 0f, 0f, maskPaint)
        canvas.restoreToCount(saveCount)

        // لمسة تنعيم حافة خارجية خفيفة جداً
        val edgeSmoothPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = backgroundColor
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_OVER)
        }
        canvas.drawCircle(size / 2f, size / 2f, outerRadius, edgeSmoothPaint)

        if (scaledSource !== source && !scaledSource.isRecycled) {
            scaledSource.recycle()
        }

        return output
    }
}
