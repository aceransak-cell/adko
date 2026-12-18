package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * إطار بحافة داخلية سائلة معدنية متموجة (نصف القطر الخارجي يبقى ثابتاً عند 160f).
 */
class LiquidEdgeBezel : BezelRenderer {

    override fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    ) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val baseInnerR = innerRadius(uniforms, effectiveThicknessPx)
        val phase = uniforms.progress * 2.0 * PI * uniforms.liquidFlowSpeed

        val steps = 90
        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)

            val innerPath = Path()
            for (i in 0..steps) {
                val theta = (i.toDouble() / steps) * 2.0 * PI
                // التموج يبقى محصوراً داخل [baseInnerR, outerR - 1f] حتى لا يتجاوز 160f
                val maxWave = min(
                    ((outerR - baseInnerR) * 0.45).coerceAtLeast(0.5),
                    (outerR - 1.0 - baseInnerR).coerceAtLeast(0.0)
                )
                val wave = sin(theta * 4.0 + phase) * maxWave * 0.65 +
                    cos(theta * 2.0 - phase * 0.7) * maxWave * 0.35
                val r = (baseInnerR + wave).coerceIn(baseInnerR - 1.5, (outerR - 1.0).toDouble()).toFloat()
                val px = cx + (cos(theta) * r).toFloat()
                val py = cy + (sin(theta) * r).toFloat()
                if (i == 0) innerPath.moveTo(px, py) else innerPath.lineTo(px, py)
            }
            innerPath.close()
            addPath(innerPath)
        }

        val palette = uniforms.palette
        val liquidColor = palette.getOrElse((palette.size * 3) / 4) { Color.CYAN }
        val sheenColor = palette.lastOrNull() ?: Color.WHITE

        canvas.drawPath(
            path,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = liquidColor }
        )

        canvas.drawPath(
            path,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.4f
                color = Color.argb(
                    (175 * uniforms.metallic).toInt().coerceIn(40, 235),
                    Color.red(sheenColor),
                    Color.green(sheenColor),
                    Color.blue(sheenColor)
                )
            }
        )
    }
}
