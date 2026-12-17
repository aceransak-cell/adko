package com.yourapp.gifmaker.engine.calligraphy

import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.PI
import kotlin.math.sin

/**
 * محرك دوران وحركة المخطوطة عبر الـ 60 إطاراً.
 */
object CalligraphyMotionEngine {

    data class CalligraphyTransformState(
        val offsetX: Float,
        val offsetY: Float,
        val rotationDeg: Float,
        val scale: Float
    )

    fun evaluate(
        frameIndex: Int,
        totalFrames: Int = RenderConfig.FRAME_COUNT,
        preset: CalligraphyMotionPreset,
        baseOffsetX: Float = 0f,
        baseOffsetY: Float = 0f,
        baseRotationDeg: Float = 0f,
        baseScale: Float = 1f
    ): CalligraphyTransformState {
        val safeTotal = totalFrames.coerceAtLeast(1)
        val clampedIndex = frameIndex.coerceIn(0, safeTotal - 1)
        val progress = clampedIndex.toFloat() / safeTotal.toFloat()
        val twoPi = (2.0 * PI).toFloat()

        return when (preset) {
            CalligraphyMotionPreset.STATIC -> CalligraphyTransformState(
                offsetX = baseOffsetX,
                offsetY = baseOffsetY,
                rotationDeg = baseRotationDeg,
                scale = baseScale
            )

            CalligraphyMotionPreset.ROTATE_360_CW -> CalligraphyTransformState(
                offsetX = baseOffsetX,
                offsetY = baseOffsetY,
                rotationDeg = baseRotationDeg + progress * 360f,
                scale = baseScale
            )

            CalligraphyMotionPreset.ROTATE_360_CCW -> CalligraphyTransformState(
                offsetX = baseOffsetX,
                offsetY = baseOffsetY,
                rotationDeg = baseRotationDeg - progress * 360f,
                scale = baseScale
            )

            CalligraphyMotionPreset.PENDULUM_SWAY -> {
                val sway = sin(progress * twoPi).toFloat() * 18f
                CalligraphyTransformState(
                    offsetX = baseOffsetX,
                    offsetY = baseOffsetY,
                    rotationDeg = baseRotationDeg + sway,
                    scale = baseScale
                )
            }

            CalligraphyMotionPreset.BREATH_SCALE -> {
                val pulse = sin(progress * twoPi).toFloat() * 0.08f
                CalligraphyTransformState(
                    offsetX = baseOffsetX,
                    offsetY = baseOffsetY,
                    rotationDeg = baseRotationDeg,
                    scale = (baseScale + pulse).coerceIn(0.35f, 1.8f)
                )
            }
        }
    }
}
