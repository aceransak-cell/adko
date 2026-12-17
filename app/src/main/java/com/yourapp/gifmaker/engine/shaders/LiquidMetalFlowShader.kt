package com.yourapp.gifmaker.engine.shaders

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * محرك انعكاس السائل المعدني (Liquid Metal Reflection)
 * يولّد موجات وانعكاسات معدنية متدفقة ومتصلة عبر الـ 60 إطاراً.
 */
object LiquidMetalFlowShader {

    fun drawLiquidMetalBand(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        bandWidthPx: Float = 18f
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val innerR = uniforms.innerRadius
        val phase = uniforms.progress * 2.0 * PI * uniforms.liquidFlowSpeed
        val palette = uniforms.palette

        val steps = 72
        val path = Path()
        for (i in 0..steps) {
            val angle = (i.toDouble() / steps.toDouble()) * 2.0 * PI
            val wave = sin(angle * 3.0 + phase) * (bandWidthPx * 0.25) +
                cos(angle * 5.0 - phase * 1.4) * (bandWidthPx * 0.12)
            val rMid = ((outerR + innerR) * 0.5) + wave
            val px = cx + (cos(angle) * rMid).toFloat()
            val py = cy + (sin(angle) * rMid).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()

        val highlightColor = palette.lastOrNull() ?: Color.WHITE
        val midColor = palette.getOrElse(palette.size / 2) { Color.LTGRAY }

        val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (outerR - innerR).coerceAtLeast(2f) * 0.7f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(
                (140f * uniforms.specularIntensity).toInt().coerceIn(30, 210),
                Color.red(highlightColor),
                Color.green(highlightColor),
                Color.blue(highlightColor)
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }

        canvas.drawPath(path, liquidPaint)

        // لمعة داخلية سائلة إضافية
        val innerLiquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = Color.argb(
                (175f * uniforms.metallic).toInt().coerceIn(40, 230),
                Color.red(midColor),
                Color.green(midColor),
                Color.blue(midColor)
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        canvas.drawCircle(cx, cy, (outerR + innerR) * 0.5f, innerLiquidPaint)
    }

    fun createPreviewBitmap(uniforms: ShaderUniforms): Bitmap {
        val bmp = Bitmap.createBitmap(
            uniforms.width.toInt(),
            uniforms.height.toInt(),
            Bitmap.Config.ARGB_8888
        )
        val c = Canvas(bmp)
        drawLiquidMetalBand(c, uniforms)
        return bmp
    }
}
