package com.yourapp.gifmaker.engine.calligraphy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import com.yourapp.gifmaker.engine.shaders.MetallicPbrShader
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import com.yourapp.gifmaker.model.ChromeFinishMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object CalligraphyColorizer {

    fun stylize(
        calligraphySource: Bitmap,
        uniforms: ShaderUniforms,
        applySmartGradient: Boolean = true,
        applyChromeSheen: Boolean = true,
        applyLiquidReflection: Boolean = true,
        applyInnerEngrave: Boolean = uniforms.calligraphyEngraved
    ): Bitmap {
        val result = calligraphySource.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val w = result.width
        val h = result.height
        val sharp = uniforms.chromeFinishMode == ChromeFinishMode.SHARP_POLISHED
        val contrast = if (sharp) 1.42f + 0.38f * uniforms.metallic else 1.12f + 0.22f * uniforms.metallic
        val dark = uniforms.palette.firstOrNull() ?: Color.DKGRAY
        val bright = uniforms.palette.lastOrNull() ?: Color.WHITE
        val chrome = buildChromePalette(uniforms.palette, sharp)

        if (applySmartGradient && chrome.isNotEmpty()) {
            val angle = uniforms.lightAngleRad.toDouble()
            val radius = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.62f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val dx = cos(angle).toFloat() * radius
            val dy = sin(angle).toFloat() * radius
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    cx - dx, cy - dy, cx + dx, cy + dy,
                    chrome, SmartGradientPalette.evenlySpacedPositions(chrome.size),
                    Shader.TileMode.MIRROR
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }

        // Preserve the existing PBR overlay while sharpening or softening its finish.
        if (applyChromeSheen) {
            MetallicPbrShader.applyChromeOverlayToAlphaLayer(result, uniforms)
            val angle = uniforms.lightAngleRad.toDouble()
            val span = maxOf(w, h) * 0.72f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val alpha = ((if (sharp) 238f else 165f) * uniforms.specularIntensity *
                (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(0, 235)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    cx - cos(angle).toFloat() * span, cy - sin(angle).toFloat() * span,
                    cx + cos(angle).toFloat() * span, cy + sin(angle).toFloat() * span,
                    intArrayOf(
                        Color.argb(if (sharp) 125 else 80, Color.red(dark), Color.green(dark), Color.blue(dark)),
                        Color.argb(alpha, 255, 255, 255),
                        Color.argb((alpha * 0.75f).toInt(), Color.red(bright), Color.green(bright), Color.blue(bright)),
                        Color.argb(if (sharp) 112 else 70, 0, 0, 0),
                        Color.argb((alpha * 0.9f).toInt(), 255, 255, 255)
                    ),
                    floatArrayOf(0.04f, 0.22f, 0.48f, 0.72f, 0.94f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }

        if (applyLiquidReflection) {
            val angle = uniforms.lightAngleRad.toDouble()
            val wave = sin(uniforms.progress * 2.0 * PI * uniforms.liquidFlowSpeed)
            val sweepAngle = angle + wave * 0.42
            val span = maxOf(w, h) * 0.72f
            val sx = cos(sweepAngle).toFloat() * span
            val sy = sin(sweepAngle).toFloat() * span
            val alpha = ((if (sharp) 220f else 150f) * uniforms.specularIntensity *
                (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(0, 220)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                shader = LinearGradient(
                    w * 0.5f - sx, h * 0.5f - sy, w * 0.5f + sx, h * 0.5f + sy,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(alpha / 3, Color.red(bright), Color.green(bright), Color.blue(bright)),
                        Color.argb(alpha, 255, 255, 255),
                        Color.argb(alpha / 3, Color.red(bright), Color.green(bright), Color.blue(bright)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.30f, 0.44f, 0.50f, 0.56f, 0.70f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }

        if (applyInnerEngrave) {
            // Directional inset shading: shifted alpha silhouettes are clipped to the
            // original glyph alpha by SRC_ATOP, so transparent pixels remain untouched.
            val angle = uniforms.lightAngleRad.toDouble()
            val shadowDx = (-cos(angle) * 1.8).toFloat()
            val shadowDy = (-sin(angle) * 1.8).toFloat()
            val lipDx = (cos(angle) * 1.2).toFloat()
            val lipDy = (sin(angle) * 1.2).toFloat()
            val shadowAlpha = ((if (sharp) 178f else 132f) *
                (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(55, 190)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                colorFilter = android.graphics.PorterDuffColorFilter(
                    Color.argb(shadowAlpha, 0, 0, 0), PorterDuff.Mode.SRC_IN
                )
            }
            canvas.drawBitmap(calligraphySource, Matrix().apply { setTranslate(shadowDx, shadowDy) }, shadowPaint)

            val lipAlpha = ((if (sharp) 138f else 92f) * uniforms.specularIntensity)
                .toInt().coerceIn(24, 145)
            val lipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                colorFilter = android.graphics.PorterDuffColorFilter(
                    Color.argb(lipAlpha, Color.red(bright), Color.green(bright), Color.blue(bright)),
                    PorterDuff.Mode.SRC_IN
                )
            }
            canvas.drawBitmap(calligraphySource, Matrix().apply { setTranslate(lipDx, lipDy) }, lipPaint)

            // Slightly lower the engraved face luminance without flattening its palette.
            val dimAlpha = if (sharp) 18 else 12
            val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(dimAlpha, 0, 0, 0)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), dimPaint)
        }

        return result
    }

    private fun buildChromePalette(palette: IntArray, sharp: Boolean): IntArray {
        val dark = palette.firstOrNull() ?: Color.DKGRAY
        val low = palette.getOrElse(1) { dark }
        val middle = palette.getOrElse(palette.size / 2) { Color.GRAY }
        val bright = palette.getOrElse((palette.size * 3) / 4) { Color.LTGRAY }
        val peak = palette.lastOrNull() ?: Color.WHITE
        return if (sharp) intArrayOf(dark, low, Color.WHITE, bright, dark, middle, Color.WHITE, peak, dark)
        else intArrayOf(dark, middle, bright, peak, bright, middle, dark)
    }
}
