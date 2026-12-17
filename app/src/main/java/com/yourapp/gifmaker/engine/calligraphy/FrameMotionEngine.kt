package com.yourapp.gifmaker.engine.calligraphy

import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Motion curves for the metallic bezel. Radius remains fixed at 160px;
 * animated thickness is constrained to the configured inward-only range.
 */
object FrameMotionEngine {

    data class FrameMotionState(
        val lightAngleRad: Float,
        val effectiveThicknessPx: Float,
        val liquidSpeedMultiplier: Float,
        val specularBoost: Float = 1.0f
    )

    private fun easeInOut(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return (0.5 - 0.5 * cos(c * PI)).toFloat()
    }

    fun evaluate(
        frameIndex: Int,
        totalFrames: Int = RenderConfig.FRAME_COUNT,
        preset: FrameMotionPreset,
        baseThicknessPx: Float,
        baseAngleDeg: Float = 0f
    ): FrameMotionState {
        val safeTotal = totalFrames.coerceAtLeast(1)
        val clampedIndex = frameIndex.coerceIn(0, safeTotal - 1)
        val p = clampedIndex.toFloat() / safeTotal.toFloat()
        val twoPi = (2.0 * PI).toFloat()
        val baseRad = Math.toRadians(baseAngleDeg.toDouble()).toFloat()
        val baseThickness = baseThicknessPx.coerceIn(
            RenderConfig.MIN_BEZEL_THICKNESS,
            RenderConfig.MAX_BEZEL_THICKNESS
        )

        return when (preset) {
            FrameMotionPreset.ROTATE_LIGHT_CW -> {
                val doublePeak = (0.5 + 0.5 * cos(p * twoPi * 2.0)).toFloat()
                FrameMotionState(
                    lightAngleRad = baseRad + p * twoPi,
                    effectiveThicknessPx = baseThickness,
                    liquidSpeedMultiplier = 1.15f,
                    specularBoost = 0.85f + 0.35f * doublePeak
                )
            }

            FrameMotionPreset.ROTATE_LIGHT_CCW -> {
                val doublePeak = (0.5 + 0.5 * cos(p * twoPi * 2.0)).toFloat()
                FrameMotionState(
                    lightAngleRad = baseRad - p * twoPi,
                    effectiveThicknessPx = baseThickness,
                    liquidSpeedMultiplier = 1.15f,
                    specularBoost = 0.85f + 0.35f * doublePeak
                )
            }

            FrameMotionPreset.LIQUID_WAVE_FLOW -> {
                val waveA = sin(p * twoPi)
                val waveB = cos(p * twoPi * 2.0f)
                val pulse = (0.5 + 0.5 * sin(p * twoPi * 3.0)).toFloat()
                FrameMotionState(
                    lightAngleRad = baseRad + waveA * 0.65f + waveB * 0.22f,
                    effectiveThicknessPx = baseThickness,
                    liquidSpeedMultiplier = 1.85f,
                    specularBoost = 0.9f + 0.35f * pulse
                )
            }

            FrameMotionPreset.BEZEL_PULSE -> {
                val smoothWave = easeInOut((0.5 + 0.5 * sin(p * twoPi * 2.0)).toFloat())
                val pulsed = (baseThickness - (smoothWave - 0.5f) * 3.4f).coerceIn(
                    RenderConfig.MIN_BEZEL_THICKNESS,
                    RenderConfig.MAX_BEZEL_THICKNESS
                )
                FrameMotionState(
                    lightAngleRad = baseRad + p * twoPi * 0.5f + smoothWave * 0.4f,
                    effectiveThicknessPx = pulsed,
                    liquidSpeedMultiplier = 1.3f,
                    specularBoost = 0.85f + 0.4f * smoothWave
                )
            }

            FrameMotionPreset.SHIMMER_SWEEP -> {
                val sweep = easeInOut((0.5 + 0.5 * sin(p * twoPi * 2.0)).toFloat())
                val microSparkle = (0.5 + 0.5 * cos(p * twoPi * 4.0)).toFloat()
                FrameMotionState(
                    lightAngleRad = baseRad + (sweep - 0.5f) * 1.45f + p * twoPi * 0.25f,
                    effectiveThicknessPx = baseThickness,
                    liquidSpeedMultiplier = 1.6f,
                    specularBoost = 0.8f + 0.5f * sweep * (0.6f + 0.4f * microSparkle)
                )
            }
        }
    }
}
