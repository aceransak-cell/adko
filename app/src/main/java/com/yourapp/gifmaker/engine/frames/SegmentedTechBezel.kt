package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import kotlin.math.PI
import kotlin.math.sin

/**
 * إطار معدني هندسي مقطع (Segmented Arcs) مع إضاءة متتابعة حول المحيط
 * ضمن نصف قطر خارجي ثابت 160f وسماكة داخلية فقط.
 */
class SegmentedTechBezel : BezelRenderer {

    override fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val innerR = innerRadius(uniforms, effectiveThicknessPx)
        val strokeW = (outerR - innerR).coerceAtLeast(1.5f)
        val midR = outerR - (strokeW * 0.5f)

        val arcRect = RectF(cx - midR, cy - midR, cx + midR, cy + midR)
        val segmentCount = 12
        val sweepPerSeg = 360f / segmentCount
        val gapDeg = 5.5f
        val activeSweep = (sweepPerSeg - gapDeg).coerceAtLeast(4f)

        val palette = uniforms.palette
        val darkCol = palette.firstOrNull() ?: Color.DKGRAY
        val brightCol = palette.lastOrNull() ?: Color.WHITE

        val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.BUTT
        }

        val rotOffsetDeg = Math.toDegrees(uniforms.lightAngleRad.toDouble()).toFloat()

        for (i in 0 until segmentCount) {
            val startDeg = rotOffsetDeg + i * sweepPerSeg + gapDeg * 0.5f
            val wave = 0.5 + 0.5 * sin((i.toDouble() / segmentCount) * 2.0 * PI + uniforms.progress * 2.0 * PI)
            val intensity = (wave * uniforms.specularIntensity).coerceIn(0.0, 1.0)

            segPaint.color = if (intensity > 0.55) {
                Color.argb(
                    (150 + 105 * intensity).toInt().coerceIn(0, 255),
                    Color.red(brightCol),
                    Color.green(brightCol),
                    Color.blue(brightCol)
                )
            } else {
                Color.argb(
                    210,
                    Color.red(darkCol),
                    Color.green(darkCol),
                    Color.blue(darkCol)
                )
            }

            canvas.drawArc(arcRect, startDeg, activeSweep, false, segPaint)
        }
    }
}
