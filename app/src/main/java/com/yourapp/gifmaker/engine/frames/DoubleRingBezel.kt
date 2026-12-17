package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import kotlin.math.cos
import kotlin.math.sin

/**
 * إطار معدني مزدوج (حلقة خارجية ملامسة لـ 160 وحلقة داخلية بفاصل للداخل فقط).
 */
class DoubleRingBezel : BezelRenderer {

    override fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val innerR = innerRadius(uniforms, effectiveThicknessPx)
        val totalSpan = (outerR - innerR).coerceAtLeast(2f)

        val outerBandThickness = (totalSpan * 0.48f).coerceAtLeast(1f)
        val innerBandThickness = (totalSpan * 0.34f).coerceAtLeast(1f)
        val innerRingOuterR = innerR + innerBandThickness
        val outerRingInnerR = outerR - outerBandThickness

        val palette = uniforms.palette
        val brightCol = palette.lastOrNull() ?: Color.WHITE
        val midCol = palette.getOrElse(palette.size / 2) { Color.GRAY }

        // الحلقة الخارجية (تلامس 160 من الخارج)
        val outerRingPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)
            addCircle(cx, cy, outerRingInnerR, Path.Direction.CCW)
        }
        canvas.drawPath(outerRingPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = midCol })

        // الحلقة الداخلية (داخل السماكة المحددة)
        val innerRingPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, innerRingOuterR, Path.Direction.CW)
            addCircle(cx, cy, innerR, Path.Direction.CCW)
        }
        canvas.drawPath(innerRingPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brightCol })

        // نقطة توهج متحركة تدور على الحافة الخارجية
        val angle = uniforms.lightAngleRad.toDouble()
        val gx = cx + (cos(angle) * (outerR - outerBandThickness * 0.5f)).toFloat()
        val gy = cy + (sin(angle) * (outerR - outerBandThickness * 0.5f)).toFloat()
        canvas.drawCircle(
            gx,
            gy,
            (outerBandThickness * 0.7f).coerceAtLeast(1.5f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    (220 * uniforms.specularIntensity).toInt().coerceIn(50, 255),
                    255,
                    255,
                    255
                )
            }
        )
    }
}
