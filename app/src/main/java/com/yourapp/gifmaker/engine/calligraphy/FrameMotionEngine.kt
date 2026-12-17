package com.yourapp.gifmaker.engine.calligraphy

import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.PI
import kotlin.math.sin

/**
 * محرك حركة الإطار المعدني عبر الـ 60 إطاراً.
 * يضمن بقاء نصف القطر الخارجي 160f ثابتاً والسماكة ضمن [3f..12f] للداخل فقط.
 */
object FrameMotionEngine {

    data class FrameMotionState(
        val lightAngleRad: Float,
        val effectiveThicknessPx: Float,
        val liquidSpeedMultiplier: Float
    )

    fun evaluate(
        frameIndex: Int,
        totalFrames: Int = RenderConfig.FRAME_COUNT,
        preset: FrameMotionPreset,
        baseThicknessPx: Float,
        baseAngleDeg: Float = 0f
    ): FrameMotionState {
        val safeTotal = totalFrames.coerceAtLeast(1)
        val clampedIndex = frameIndex.coerceIn(0, safeTotal - 1)
        val progress = clampedIndex.toFloat() / safeTotal.toFloat() // 0.0 .. <1.0 دورة مغلقة مثالية
        val twoPi = (2.0 * PI).toFloat()
        val baseRad = Math.toRadians(baseAngleDeg.toDouble()).toFloat()
        val baseThickness = baseThicknessPx.coerceIn(
            RenderConfig.MIN_BEZEL_THICKNESS,
            RenderConfig.MAX_BEZEL_THICKNESS
        )

        return when (preset) {
            FrameMotionPreset.ROTATE_LIGHT_CW -> FrameMotionState(
                lightAngleRad = baseRad + progress * twoPi,
                effectiveThicknessPx = baseThickness,
                liquidSpeedMultiplier = 1.0f
            )

            FrameMotionPreset.ROTATE_LIGHT_CCW -> FrameMotionState(
                lightAngleRad = baseRad - progress * twoPi,
                effectiveThicknessPx = baseThickness,
                liquidSpeedMultiplier = 1.0f
            )

            FrameMotionPreset.LIQUID_WAVE_FLOW -> FrameMotionState(
                lightAngleRad = baseRad + progress * twoPi * 0.5f,
                effectiveThicknessPx = baseThickness,
                liquidSpeedMultiplier = 1.6f
            )

            FrameMotionPreset.BEZEL_PULSE -> {
                // النبض يغيّر السماكة للداخل فقط ضمن حدود [3..12]
                val wave = (0.5 + 0.5 * sin(progress * twoPi)).toFloat()
                val pulsed = (baseThickness + (wave - 0.5f) * 3.0f).coerceIn(
                    RenderConfig.MIN_BEZEL_THICKNESS,
                    RenderConfig.MAX_BEZEL_THICKNESS
                )
                FrameMotionState(
                    lightAngleRad = baseRad + progress * twoPi * 0.5f,
                    effectiveThicknessPx = pulsed,
                    liquidSpeedMultiplier = 1.0f
                )
            }

            FrameMotionPreset.SHIMMER_SWEEP -> {
                val sweep = (0.5 + 0.5 * sin(progress * twoPi * 2.0)).toFloat()
                FrameMotionState(
                    lightAngleRad = baseRad + progress * twoPi + sweep * 0.35f,
                    effectiveThicknessPx = baseThickness,
                    liquidSpeedMultiplier = 1.25f
                )
            }
        }
    }
}
