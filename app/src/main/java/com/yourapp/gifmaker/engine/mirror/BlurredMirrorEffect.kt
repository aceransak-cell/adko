package com.yourapp.gifmaker.engine.mirror

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import com.yourapp.gifmaker.model.RenderConfig

/**
 * محرك المرآة الضبابية (Blurred Mirror)
 * يولّد انعكاساً ضبابياً جانبياً/خلفياً ناعماً ليملأ الأطراف بشكل فني متناسق.
 */
object BlurredMirrorEffect {

    fun apply(
        source: Bitmap,
        blurRadius: Float = 18f,
        mirrorSideAlpha: Int = 195
    ): Bitmap {
        val size = RenderConfig.CANVAS_SIZE
        val base = if (source.width != size || source.height != size) {
            Bitmap.createScaledBitmap(source, size, size, true)
        } else {
            source
        }

        val blurredBg = createSoftBlurredBitmap(base, blurRadius)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // طبقة ضبابية كاملة كأرضية مرآة ضبابية
        canvas.drawBitmap(blurredBg, 0f, 0f, null)

        // انعكاس مرآتي ضبابي على الأطراف اليمنى واليسرى
        val sidePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = mirrorSideAlpha.coerceIn(40, 255)
        }
        val flipX = Matrix().apply {
            setScale(-1f, 1f)
            postTranslate(size.toFloat(), 0f)
        }
        canvas.save()
        canvas.clipRect(0f, 0f, size * 0.25f, size.toFloat())
        canvas.drawBitmap(blurredBg, flipX, sidePaint)
        canvas.restore()

        canvas.save()
        canvas.clipRect(size * 0.75f, 0f, size.toFloat(), size.toFloat())
        canvas.drawBitmap(blurredBg, flipX, sidePaint)
        canvas.restore()

        // الصورة الرئيسية في المنتصف مع دمج ناعم للأطراف
        val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(base, 0f, 0f, centerPaint)

        // طبقة تعتيم خفيفة جداً لرفع تباين المعدن والمخطوطة فوق المرآة الضبابية
        val veilPaint = Paint().apply {
            color = Color.argb(32, 0, 0, 0)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_OVER)
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), veilPaint)

        if (!blurredBg.isRecycled) blurredBg.recycle()
        if (base !== source && !base.isRecycled) base.recycle()

        return out
    }

    private fun createSoftBlurredBitmap(src: Bitmap, radius: Float): Bitmap {
        val safeRadius = radius.coerceIn(1f, 35f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val w = src.width
            val h = src.height
            val renderNode = RenderNode("BlurredMirrorNode").apply {
                setPosition(0, 0, w, h)
                val recordingCanvas = beginRecording(w, h)
                recordingCanvas.drawBitmap(src, 0f, 0f, null)
                endRecording()
                setRenderEffect(
                    RenderEffect.createBlurEffect(
                        safeRadius,
                        safeRadius,
                        Shader.TileMode.CLAMP
                    )
                )
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            if (canvas.isHardwareAccelerated) {
                canvas.drawRenderNode(renderNode)
                return out
            }
            renderNode.discardDisplayList()
        }

        // بديل متوافق مع جميع الإصدارات عبر التصغير والتكبير المزدوج
        val downW = (src.width / 8).coerceAtLeast(16)
        val downH = (src.height / 8).coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(src, downW, downH, true)
        val blurred = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        if (!small.isRecycled) small.recycle()
        return blurred
    }
}
