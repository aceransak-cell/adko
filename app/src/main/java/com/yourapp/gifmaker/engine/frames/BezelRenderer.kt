package com.yourapp.gifmaker.engine.frames

import android.graphics.Canvas
import android.graphics.RectF
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.model.RenderConfig

interface BezelRenderer {
    fun render(
        canvas: Canvas,
        uniforms: ShaderUniforms,
        effectiveThicknessPx: Float
    )

    fun outerBounds(uniforms: ShaderUniforms): RectF {
        val r = RenderConfig.OUTER_RADIUS
        return RectF(
            uniforms.centerX - r,
            uniforms.centerY - r,
            uniforms.centerX + r,
            uniforms.centerY + r
        )
    }

    fun innerRadius(uniforms: ShaderUniforms, effectiveThicknessPx: Float): Float {
        val clamped = effectiveThicknessPx.coerceIn(
            RenderConfig.MIN_BEZEL_THICKNESS,
            RenderConfig.MAX_BEZEL_THICKNESS
        )
        return RenderConfig.OUTER_RADIUS - clamped
    }
}
