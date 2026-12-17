package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import kotlin.math.cos
import kotlin.math.sin

/**
 * إطار كرومي ناعم مشطوف (Bevel & Chrome)
 * نصف القطر الخارجي ثابت 160f والسماكة تمتد للداخل فقط.
 */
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

        val ringPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)
            addCircle(cx, cy, innerR, Path.Direction.CCW)
        }

        val positions = SmartGradientPalette.evenlySpacedPositions(uniforms.palette.size)
        val sweep = SweepGradient(cx, cy, uniforms.palette, positions).apply {
            val matrix = Matrix()
            val deg = Math.toDegrees(uniforms.lightAngleRad.toDouble()).toFloat()
            matrix.setRotate(deg, cx, cy)
            setLocalMatrix(matrix)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = sweep
            style = Paint.Style.FILL
        }

        canvas.save()
        canvas.clipPath(ringPath)
        canvas.drawPaint(fillPaint)

        // لمعة كرومية اتجاهية (Specular Highlight) على الحافة المشطوفة
        val hlAngle = uniforms.lightAngleRad.toDouble()
        val hx = cx + (cos(hlAngle) * (outerR - band * 0.5f)).toFloat()
        val hy = cy + (sin(hlAngle) * (outerR - band * 0.5f)).toFloat()

        val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(
                (uniforms.specularIntensity * 190f).toInt().coerceIn(25, 235),
                255,
                255,
                255
            )
            style = Paint.Style.STROKE
            strokeWidth = (band * 0.35f).coerceAtLeast(1f)
        }
        canvas.drawCircle(hx, hy, band * 0.9f, specPaint)

        // خط فاصل حاد ناعم عند الحافة الداخلية لزيادة وضوح السماكة
        val innerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 0, 0, 0)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawCircle(cx, cy, innerR, innerEdgePaint)

        canvas.restore()
    }
}
