package com.yourapp.gifmaker.engine.calligraphy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import com.yourapp.gifmaker.engine.shaders.MetallicPbrShader
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object CalligraphyColorizer {

    fun stylize(
        calligraphySource: Bitmap,
        uniforms: ShaderUniforms,
        applySmartGradient: Boolean = true,
        applyChromeSheen: Boolean = true,
        applyLiquidReflection: Boolean = true
    ): Bitmap {
        val result = calligraphySource.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val w = result.width
        val h = result.height

        if (applySmartGradient && uniforms.palette.isNotEmpty()) {
            val chromePalette = buildChromePalette(uniforms.palette)
            val positions = SmartGradientPalette.evenlySpacedPositions(chromePalette.size)
            val angle = uniforms.lightAngleRad.toDouble()
            val radius = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.62f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val dx = cos(angle).toFloat() * radius
            val dy = sin(angle).toFloat() * radius
            val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    cx - dx, cy - dy, cx + dx, cy + dy,
                    chromePalette, positions, Shader.TileMode.MIRROR
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradientPaint)
        }

        if (applyChromeSheen) {
            // Preserve the established PBR treatment, then add narrow directional chrome bands.
            MetallicPbrShader.applyChromeOverlayToAlphaLayer(result, uniforms)
            val dark = uniforms.palette.firstOrNull() ?: Color.DKGRAY
            val bright = uniforms.palette.lastOrNull() ?: Color.WHITE
            val angle = uniforms.lightAngleRad.toDouble()
            val span = maxOf(w, h) * 0.72f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val alpha = (220f * uniforms.specularIntensity *
                (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(0, 220)
            val chromePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    cx - cos(angle).toFloat() * span,
                    cy - sin(angle).toFloat() * span,
                    cx + cos(angle).toFloat() * span,
                    cy + sin(angle).toFloat() * span,
                    intArrayOf(
                        Color.argb(105, Color.red(dark), Color.green(dark), Color.blue(dark)),
                        Color.argb(alpha, 255, 255, 255),
                        Color.argb((alpha * 0.72f).toInt(), Color.red(bright), Color.green(bright), Color.blue(bright)),
                        Color.argb(90, Color.red(dark), Color.green(dark), Color.blue(dark)),
                        Color.argb((alpha * 0.85f).toInt(), 255, 255, 255)
                    ),
                    floatArrayOf(0.06f, 0.25f, 0.49f, 0.73f, 0.94f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), chromePaint)
        }

        if (applyLiquidReflection) {
            val highlight = uniforms.palette.lastOrNull() ?: Color.WHITE
            val wave = sin(uniforms.progress * Math.PI * 2.0 * uniforms.liquidFlowSpeed).toFloat()
            val streakAlpha = (180f * uniforms.specularIntensity *
                (0.5f + 0.5f * uniforms.metallic)).toInt().coerceIn(0, 190)
            val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    0f, h * (0.5f + 0.34f * wave),
                    w.toFloat(), h * (0.5f - 0.34f * wave),
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(streakAlpha, Color.red(highlight), Color.green(highlight), Color.blue(highlight)),
                        Color.argb((streakAlpha * 0.9f).toInt(), 255, 255, 255),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.12f, 0.46f, 0.55f, 0.9f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), liquidPaint)
        }
        return result
    }

    private fun buildChromePalette(palette: IntArray): IntArray {
        val dark = palette.firstOrNull() ?: Color.DKGRAY
        val low = palette.getOrElse(1) { dark }
        val middle = palette.getOrElse(palette.size / 2) { Color.GRAY }
        val bright = palette.getOrElse((palette.size * 3) / 4) { Color.LTGRAY }
        val peak = palette.lastOrNull() ?: Color.WHITE
        return intArrayOf(dark, bright, peak, low, middle, Color.WHITE, bright, dark)
    }
}
