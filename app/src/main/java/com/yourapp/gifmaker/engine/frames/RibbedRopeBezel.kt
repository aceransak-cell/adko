package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * إطار معدني مجدول/محزز (شبيه بالتحزيزات والانعكاسات المعدنية الدقيقة)
 * ضمن نصف قطر خارجي ثابت 160f وسماكة داخلية فقط.
 */
class RibbedRopeBezel : BezelRenderer {

    override fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val innerR = innerRadius(uniforms, effectiveThicknessPx)
        val midR = (outerR + innerR) * 0.5f
        val band = (outerR - innerR).coerceAtLeast(1f)

        val ringPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)
            addCircle(cx, cy, innerR, Path.Direction.CCW)
        }

        val palette = uniforms.palette
        val baseCol = palette.getOrElse(palette.size / 2) { Color.LTGRAY }
        val lightCol = palette.lastOrNull() ?: Color.WHITE
        val darkCol = palette.firstOrNull() ?: Color.DKGRAY

        canvas.save()
        canvas.clipPath(ringPath)

        // قاعدة معدنية
        canvas.drawPaint(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseCol })

        // تحزيزات مائلة حول المحيط تتحرك مع زاوية الإضاءة/الزمن
        val ribCount = 72
        val ribPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = (band * 0.22f).coerceIn(1f, 3.2f)
            strokeCap = Paint.Cap.ROUND
        }

        for (i in 0 until ribCount) {
            val baseAngle = (i.toDouble() / ribCount) * 2.0 * PI + uniforms.lightAngleRad * 0.35
            val wave = 0.5 + 0.5 * sin(baseAngle * 2.0 + uniforms.progress * 2.0 * PI)
            ribPaint.color = if (wave > 0.55) {
                Color.argb(
                    (130 + 110 * wave * uniforms.specularIntensity).toInt().coerceIn(0, 255),
                    Color.red(lightCol),
                    Color.green(lightCol),
                    Color.blue(lightCol)
                )
            } else {
                Color.argb(
                    155,
                    Color.red(darkCol),
                    Color.green(darkCol),
                    Color.blue(darkCol)
                )
            }

            val tilt = 0.22
            val x1 = cx + (cos(baseAngle - tilt) * (innerR + 0.5f)).toFloat()
            val y1 = cy + (sin(baseAngle - tilt) * (innerR + 0.5f)).toFloat()
            val x2 = cx + (cos(baseAngle + tilt) * (outerR - 0.5f)).toFloat()
            val y2 = cy + (sin(baseAngle + tilt) * (outerR - 0.5f)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, ribPaint)
        }

        // خيط لمعان علوي على منتصف السماكة
        val threadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (band * 0.18f).coerceAtLeast(0.8f)
            color = Color.argb(
                (140 * uniforms.metallic).toInt().coerceIn(40, 220),
                Color.red(lightCol),
                Color.green(lightCol),
                Color.blue(lightCol)
            )
        }
        canvas.drawCircle(cx, cy, midR, threadPaint)

        canvas.restore()
    }
}
