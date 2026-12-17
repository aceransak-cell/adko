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
import kotlin.math.sin

/**
 * يطبّق التدرجات اللونية الذكية (7–8 ألوان)، اللمعان، انعكاس الكروم، والسائل المعدني
 * على المخطوطة المستوردة مع الحفاظ على قناتها الشفافة (Alpha).
 */
object CalligraphyColorizer {

    fun stylize(
        calligraphySource: Bitmap,
        uniforms: ShaderUniforms,
        applySmartGradient: Boolean = true,
        applyChromeSheen: Boolean = true,
        applyLiquidReflection: Boolean = true
    ): Bitmap {
        val w = calligraphySource.width
        val h = calligraphySource.height
        val result = calligraphySource.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)

        if (applySmartGradient && uniforms.palette.isNotEmpty()) {
            val positions = SmartGradientPalette.evenlySpacedPositions(uniforms.palette.size)
            val angle = uniforms.lightAngleRad.toDouble()
            val radius = kotlin.math.hypot(w.toDouble(), h.toDouble()).toFloat() * 0.55f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val dx = cos(angle).toFloat() * radius
            val dy = sin(angle).toFloat() * radius

            val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    cx - dx,
                    cy - dy,
                    cx + dx,
                    cy + dy,
                    uniforms.palette,
                    positions,
                    Shader.TileMode.MIRROR
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradientPaint)
        }

        if (applyChromeSheen) {
            MetallicPbrShader.applyChromeOverlayToAlphaLayer(result, uniforms)
        }

        if (applyLiquidReflection) {
            val highlight = uniforms.palette.lastOrNull() ?: Color.WHITE
            val waveShift = sin(uniforms.progress * Math.PI * 2.0 * uniforms.liquidFlowSpeed).toFloat()
            val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                shader = LinearGradient(
                    0f,
                    h * (0.5f + 0.25f * waveShift),
                    w.toFloat(),
                    h * (0.5f - 0.25f * waveShift),
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(
                            (155f * uniforms.specularIntensity).toInt().coerceIn(25, 220),
                            Color.red(highlight),
                            Color.green(highlight),
                            Color.blue(highlight)
                        ),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.15f, 0.5f, 0.85f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), liquidPaint)
        }

        return result
    }
}
