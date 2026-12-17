package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.SweepGradient
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.model.ChromeFinishMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SmoothChromeBezel : BezelRenderer {
    override fun render(canvas: Canvas, uniforms: ShaderUniforms, effectiveThicknessPx: Float) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outerR = uniforms.outerRadius
        val thickness = effectiveThicknessPx.coerceIn(0f, outerR - 1f)
        val innerR = (outerR - thickness).coerceAtLeast(1f)
        val band = (outerR - innerR).coerceAtLeast(1f)
        val palette = uniforms.palette.ifEmpty { intArrayOf(Color.DKGRAY, Color.GRAY, Color.LTGRAY, Color.WHITE) }
        fun shade(color: Int, factor: Float) = Color.rgb(
            (Color.red(color) * factor).toInt().coerceIn(0,255),
            (Color.green(color) * factor).toInt().coerceIn(0,255),
            (Color.blue(color) * factor).toInt().coerceIn(0,255)
        )
        val dark = shade(palette.first(), 0.36f)
        val mid = palette[palette.size / 2]
        val bright = palette.last()
        val sharp = uniforms.chromeFinishMode == ChromeFinishMode.SHARP_POLISHED
        val colors = if (sharp) intArrayOf(dark, bright, Color.WHITE, mid, dark, Color.WHITE, bright, dark)
            else intArrayOf(dark, mid, bright, Color.WHITE, bright, mid, dark)
        val positions = FloatArray(colors.size) { it.toFloat() / (colors.size - 1).coerceAtLeast(1) }
        val sweep = SweepGradient(cx, cy, colors, positions).apply {
            setLocalMatrix(Matrix().apply {
                setRotate(Math.toDegrees(uniforms.lightAngleRad.toDouble()).toFloat(), cx, cy)
            })
        }
        val ring = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outerR, Path.Direction.CW)
            addCircle(cx, cy, innerR, Path.Direction.CCW)
        }
        canvas.save()
        canvas.clipPath(ring)
        canvas.drawPaint(Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sweep })

        // Chisel slope: a bright plane transitions to a dark trough across the band.
        val angle = uniforms.lightAngleRad.toDouble()
        val dx = cos(angle).toFloat() * outerR
        val dy = sin(angle).toFloat() * outerR
        val bevelAlpha = ((if (sharp) 176f else 118f) * uniforms.metallic).toInt().coerceIn(35, 185)
        val bevel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            shader = LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy,
                intArrayOf(Color.argb(bevelAlpha,255,255,255), Color.TRANSPARENT,
                    Color.argb((bevelAlpha * 0.92f).toInt(),0,0,0)),
                floatArrayOf(0.08f,0.48f,0.92f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(cx-outerR,cy-outerR,cx+outerR,cy+outerR,bevel)

        // Double-peaked moving environmental reflection.
        val phase = uniforms.progress * 2.0 * PI * uniforms.liquidFlowSpeed
        val waveAngle = angle + sin(phase) * 0.42
        val sx = cos(waveAngle).toFloat() * outerR
        val sy = sin(waveAngle).toFloat() * outerR
        val spec = ((if (sharp) 242f else 168f) * uniforms.specularIntensity *
            (0.55f + 0.45f * uniforms.metallic)).toInt().coerceIn(35,245)
        val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
            shader = LinearGradient(cx-sx,cy-sy,cx+sx,cy+sy,
                intArrayOf(Color.TRANSPARENT,Color.argb(spec/2,255,255,255),
                    Color.argb(spec,255,255,255),Color.TRANSPARENT),
                floatArrayOf(0.30f,0.46f,0.53f,0.72f),Shader.TileMode.CLAMP)
        }
        canvas.drawRect(cx-outerR,cy-outerR,cx+outerR,cy+outerR,sweepPaint)

        val rimWidth = (band * 0.16f).coerceIn(0.8f, 2.2f)
        canvas.drawCircle(cx,cy,outerR-rimWidth*0.5f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(spec,255,255,255); style = Paint.Style.STROKE
            strokeWidth = rimWidth; xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        })
        canvas.drawCircle(cx,cy,innerR+0.55f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (sharp) 220 else 165,0,0,0)
            style = Paint.Style.STROKE; strokeWidth = if (sharp) 1.5f else 1.0f
        })
        canvas.restore()
    }
}
