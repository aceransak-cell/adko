package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.model.ChromeFinishMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Recessed/chiseled ring clipped to the fixed 160px outer radius. */
class EngravedMetalBezel : BezelRenderer {
    override fun render(canvas: Canvas, uniforms: ShaderUniforms, effectiveThicknessPx: Float) {
        val cx = uniforms.centerX
        val cy = uniforms.centerY
        val outer = uniforms.outerRadius
        val thickness = effectiveThicknessPx.coerceIn(0f, outer - 1f)
        val inner = (outer - thickness).coerceAtLeast(1f)
        val band = (outer - inner).coerceAtLeast(1f)
        val palette = uniforms.palette.ifEmpty { intArrayOf(Color.DKGRAY, Color.GRAY, Color.LTGRAY, Color.WHITE) }
        val dark = palette.first()
        val mid = palette[palette.size / 2]
        val light = palette.last()
        val sharp = uniforms.chromeFinishMode == ChromeFinishMode.SHARP_POLISHED
        val ring = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(cx, cy, outer, Path.Direction.CW)
            addCircle(cx, cy, inner, Path.Direction.CCW)
        }
        canvas.save()
        canvas.clipPath(ring)

        val colors = if (sharp) intArrayOf(shade(dark,.22f), shade(dark,.48f), light, Color.WHITE,
            shade(dark,.30f), mid, Color.WHITE, shade(dark,.38f))
        else intArrayOf(shade(dark,.38f), mid, light, Color.WHITE, light, mid, shade(dark,.42f))
        val stops = FloatArray(colors.size) { it.toFloat() / (colors.size - 1).coerceAtLeast(1) }
        canvas.drawPaint(Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(cx-outer,cy-outer,cx+outer,cy+outer,colors,stops,Shader.TileMode.MIRROR)
        })

        val grooveWidth = (band*.34f).coerceIn(1f,4.8f)
        canvas.drawCircle(cx,cy,inner+grooveWidth*.42f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if(sharp)232 else 180,0,0,0)
            style = Paint.Style.STROKE
            strokeWidth = grooveWidth
        })
        canvas.drawCircle(cx,cy,inner+.45f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230,0,0,0)
            style = Paint.Style.STROKE
            strokeWidth = if(sharp)1.35f else .9f
        })

        val angle = uniforms.lightAngleRad.toDouble()
        val dx = cos(angle).toFloat()*outer
        val dy = sin(angle).toFloat()*outer
        val slopeAlpha = ((if(sharp)178f else 128f)*uniforms.metallic).toInt().coerceIn(35,185)
        val slope = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            shader = LinearGradient(cx+dx,cy+dy,cx-dx,cy-dy,
                intArrayOf(Color.TRANSPARENT,Color.argb(slopeAlpha,90,90,90),
                    Color.argb((slopeAlpha*.9f).toInt(),12,12,12)),
                floatArrayOf(.05f,.52f,1f),Shader.TileMode.CLAMP)
        }
        canvas.drawRect(cx-outer,cy-outer,cx+outer,cy+outer,slope)

        val phase = uniforms.progress*2.0*PI*uniforms.liquidFlowSpeed
        val movingAngle = angle+sin(phase)*.38
        val sx = cos(movingAngle).toFloat()*outer
        val sy = sin(movingAngle).toFloat()*outer
        val spec = ((if(sharp)220f else 145f)*uniforms.specularIntensity*
            (.55f+.45f*uniforms.metallic)).toInt().coerceIn(25,225)
        val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
            shader = LinearGradient(cx-sx,cy-sy,cx+sx,cy+sy,
                intArrayOf(Color.TRANSPARENT,Color.argb(spec/2,Color.red(light),Color.green(light),Color.blue(light)),
                    Color.argb(spec,255,255,255),Color.TRANSPARENT),
                floatArrayOf(.28f,.46f,.53f,.76f),Shader.TileMode.CLAMP)
        }
        canvas.drawRect(cx-outer,cy-outer,cx+outer,cy+outer,highlight)
        val lip = (band*.13f).coerceIn(.75f,1.7f)
        canvas.drawCircle(cx,cy,outer-lip*.5f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((spec*.82f).toInt().coerceIn(30,220),255,255,255)
            style = Paint.Style.STROKE
            strokeWidth = lip
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        })
        canvas.restore()
    }

    private fun shade(color:Int,factor:Float):Int = Color.rgb(
        (Color.red(color)*factor).toInt().coerceIn(0,255),
        (Color.green(color)*factor).toInt().coerceIn(0,255),
        (Color.blue(color)*factor).toInt().coerceIn(0,255)
    )
}
