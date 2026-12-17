package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.SweepGradient
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import kotlin.math.cos
import kotlin.math.sin

class SmoothChromeBezel : BezelRenderer {

    override fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val innerR = innerRadius(uniforms, effectiveThicknessPx)
        val band = (outerR - innerR).coerceAtLeast(1f)
        val palette = uniforms.palette.ifEmpty { intArrayOf(Color.DKGRAY, Color.LTGRAY, Color.WHITE) }

        val ringPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)
            addCircle(cx, cy, innerR, Path.Direction.CCW)
        }

        val chromeCycle = IntArray(palette.size * 2) { index ->
            val base = palette[index % palette.size]
            if (index < palette.size) base else {
                Color.argb(
                    Color.alpha(base),
                    (Color.red(base) * 1.12f).toInt().coerceIn(0, 255),
                    (Color.green(base) * 1.12f).toInt().coerceIn(0, 255),
                    (Color.blue(base) * 1.12f).toInt().coerceIn(0, 255)
                )
            }
        }
        val positions = SmartGradientPalette.evenlySpacedPositions(chromeCycle.size)
        val sweep = SweepGradient(cx, cy, chromeCycle, positions).apply {
            val matrix = Matrix()
            matrix.setRotate(
                Math.toDegrees(uniforms.lightAngleRad.toDouble()).toFloat(),
                cx,
                cy
            )
            setLocalMatrix(matrix)
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = sweep
            style = Paint.Style.FILL
        }

        canvas.save()
        canvas.clipPath(ringPath)
        canvas.drawPaint(fillPaint)

        val angle = uniforms.lightAngleRad.toDouble()
        val highlightX = cx + (cos(angle) * (outerR - band * 0.32f)).toFloat()
        val highlightY = cy + (sin(angle) * (outerR - band * 0.32f)).toFloat()
        val specularAlpha = (245f * uniforms.specularIntensity *
            (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(0, 245)

        val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(specularAlpha, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (band * 0.34f).coerceIn(1f, 4f)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        canvas.drawCircle(highlightX, highlightY, band * 1.12f, streakPaint)

        val outerRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((specularAlpha * 0.72f).toInt(), 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        canvas.drawCircle(cx, cy, outerR - 0.55f, outerRim)

        val innerBevel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(155, 0, 0, 0)
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        canvas.drawCircle(cx, cy, innerR + 0.55f, innerBevel)
        canvas.restore()
    }
}
