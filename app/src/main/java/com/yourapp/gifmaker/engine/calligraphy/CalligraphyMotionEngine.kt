package com.yourapp.gifmaker.engine.calligraphy

import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Seamless multi-harmonic transforms for the imported calligraphy layer.
 */
object CalligraphyMotionEngine {

    data class CalligraphyTransformState(
        val offsetX: Float,
        val offsetY: Float,
        val rotationDeg: Float,
        val scale: Float
    )

    private fun easeInOut(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return (0.5 - 0.5 * cos(c * PI)).toFloat()
    }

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
        val p = clampedIndex.toFloat() / safeTotal.toFloat()
        val twoPi = (2.0 * PI).toFloat()

        return when (preset) {
            CalligraphyMotionPreset.STATIC -> {
                val floatY = sin(p * twoPi) * 1.6f
                val floatX = cos(p * twoPi) * 1.2f
                CalligraphyTransformState(
                    offsetX = baseOffsetX + floatX,
                    offsetY = baseOffsetY + floatY,
                    rotationDeg = baseRotationDeg,
                    scale = baseScale
                )
            }

            CalligraphyMotionPreset.ROTATE_360_CW -> {
                val easedProgress = p + 0.045f * sin(p * twoPi * 2.0f)
                CalligraphyTransformState(
                    offsetX = baseOffsetX,
                    offsetY = baseOffsetY,
                    rotationDeg = baseRotationDeg + easedProgress * 360f,
                    scale = baseScale
                )
            }

            CalligraphyMotionPreset.ROTATE_360_CCW -> {
                val easedProgress = p + 0.045f * sin(p * twoPi * 2.0f)
                CalligraphyTransformState(
                    offsetX = baseOffsetX,
                    offsetY = baseOffsetY,
                    rotationDeg = baseRotationDeg - easedProgress * 360f,
                    scale = baseScale
                )
            }

            CalligraphyMotionPreset.PENDULUM_SWAY -> {
                val rawWave = sin(p * twoPi)
                val shaped = rawWave * (
                    0.78f + 0.22f * easeInOut(0.5f + 0.5f * rawWave)
                )
                CalligraphyTransformState(
                    offsetX = baseOffsetX + shaped * 4.5f,
                    offsetY = baseOffsetY + (1f - abs(shaped)) * 2.5f,
                    rotationDeg = baseRotationDeg + shaped * 22f,
                    scale = baseScale
                )
            }

            CalligraphyMotionPreset.BREATH_SCALE -> {
                val breath = sin(p * twoPi)
                val subtleTilt = cos(p * twoPi) * 4.5f
                CalligraphyTransformState(
                    offsetX = baseOffsetX,
                    offsetY = baseOffsetY,
                    rotationDeg = baseRotationDeg + subtleTilt,
                    scale = (baseScale + breath * 0.11f).coerceIn(0.35f, 1.8f)
                )
            }
        }
    }
}
