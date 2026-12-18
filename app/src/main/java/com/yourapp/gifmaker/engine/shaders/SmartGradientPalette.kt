package com.yourapp.gifmaker.engine.shaders

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt

/**
 * يولّد سلسلة ألوان ذكية من 7 أو 8 ألوان من أي لون يختاره المستخدم
 * لتغذية الإطار المعدني، انعكاس الكروم، السائل المعدني، والمخطوطة.
 */
object SmartGradientPalette {

    /**
     * @param baseColor أي لون يختاره المستخدم (مثل أزرق، ذهبي، فضي، أحمر، أخضر...)
     * @param colorCount يجب أن يكون 7 أو 8 (يُضبط تلقائياً إلى 7 أو 8)
     * @param metallicBoost قوة اللمعان والسطوع الكرومي (0.0f .. 1.0f)
     */
    fun generate(
        baseColor: Int,
        colorCount: Int = 8,
        metallicBoost: Float = 0.65f
    ): IntArray {
        val count = if (colorCount == 7) 7 else 8
        val boost = metallicBoost.coerceIn(0f, 1f)

        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(baseColor, hsl)
        val hue = hsl[0]
        val sat = hsl[1].coerceIn(0.15f, 1f)

        // توزيع درجات الإضاءة (L) من ظل معدني عميق إلى هايلايت كرومي لامع
        val lightnessStops: FloatArray = if (count == 8) {
            floatArrayOf(
                0.08f,
                0.17f,
                0.28f,
                0.42f,
                0.56f,
                0.70f,
                0.84f,
                (0.93f + 0.05f * boost).coerceAtMost(0.98f)
            )
        } else {
            floatArrayOf(
                0.09f,
                0.20f,
                0.34f,
                0.50f,
                0.66f,
                0.81f,
                (0.93f + 0.05f * boost).coerceAtMost(0.98f)
            )
        }

        // توزيع ذكي للتشبع (S) بحيث تبقى الظلال غنية واللمعات العالية أقرب للكروم اللامع
        val saturationStops: FloatArray = if (count == 8) {
            floatArrayOf(
                (sat * 0.95f).coerceIn(0.1f, 1f),
                sat,
                sat,
                (sat * 0.96f).coerceIn(0.1f, 1f),
                (sat * 0.88f).coerceIn(0.1f, 1f),
                (sat * 0.72f).coerceIn(0.1f, 1f),
                (sat * 0.45f).coerceIn(0.05f, 1f),
                (sat * 0.22f).coerceIn(0.05f, 1f)
            )
        } else {
            floatArrayOf(
                (sat * 0.95f).coerceIn(0.1f, 1f),
                sat,
                (sat * 0.96f).coerceIn(0.1f, 1f),
                (sat * 0.86f).coerceIn(0.1f, 1f),
                (sat * 0.68f).coerceIn(0.1f, 1f),
                (sat * 0.42f).coerceIn(0.05f, 1f),
                (sat * 0.20f).coerceIn(0.05f, 1f)
            )
        }

        // انزياح طفيف في درجة اللون (Hue Shift) في الظلال واللمعات لإعطاء عمق شبيه بفوتوشوب
        val hueShiftStops: FloatArray = if (count == 8) {
            floatArrayOf(-12f, -7f, -3f, 0f, 3f, 6f, 9f, 12f)
        } else {
            floatArrayOf(-11f, -5f, -2f, 0f, 4f, 8f, 12f)
        }

        val alpha = Color.alpha(baseColor)
        return IntArray(count) { index ->
            val shiftedHue = ((hue + hueShiftStops[index]) % 360f + 360f) % 360f
            val stopHsl = floatArrayOf(
                shiftedHue,
                saturationStops[index],
                lightnessStops[index].coerceIn(0.02f, 0.99f)
            )
            val rgb = ColorUtils.HSLToColor(stopHsl)
            ColorUtils.setAlphaComponent(rgb, alpha)
        }
    }

    /**
     * يحوّل مصفوفة الألوان (7 أو 8) إلى نقاط توقف متساوية (Positions) لاستخدامها في SweepGradient / LinearGradient
     */
    fun evenlySpacedPositions(colorCount: Int): FloatArray {
        val count = if (colorCount == 7) 7 else 8
        return FloatArray(count) { i ->
            i.toFloat() / (count - 1).toFloat()
        }
    }

    fun argbToFloat4(color: Int): FloatArray = floatArrayOf(
        Color.red(color) / 255f,
        Color.green(color) / 255f,
        Color.blue(color) / 255f,
        Color.alpha(color) / 255f
    )

    fun quantizeStepLabel(count: Int): Int = if (count == 7) 7 else 8

    fun smoothValue(from: Float, to: Float, t: Float): Float =
        from + (to - from) * t.coerceIn(0f, 1f)

    fun roundInt(v: Float): Int = v.roundToInt()
}
