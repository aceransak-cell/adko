package com.yourapp.gifmaker.engine.shaders

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.cos
import kotlin.math.sin

/**
 * محرك PBR 2.5D لمعالجة اللمعان، انعكاس الكروم، وعمق الحواف (Bevel & Specular)
 * على الإطار والمخطوطة بأسلوب قريب من إعدادات المعادن في فوتوشوب.
 */
object MetallicPbrShader {

    private const val AGSL_PBR_SRC = """
        uniform float2 uResolution;
        uniform float2 uCenter;
        uniform float uOuterRadius;
        uniform float uThickness;
        uniform float uAngle;
        uniform float uMetallic;
        uniform float uRoughness;
        uniform float uSpecular;
        uniform half4 uC0;
        uniform half4 uC1;
        uniform half4 uC2;
        uniform half4 uC3;
        uniform half4 uC4;
        uniform half4 uC5;
        uniform half4 uC6;
        uniform half4 uC7;

        half4 samplePalette8(float t) {
            float x = clamp(t, 0.0, 0.9999) * 7.0;
            int idx = int(floor(x));
            float f = fract(x);
            if (idx == 0) return mix(uC0, uC1, f);
            if (idx == 1) return mix(uC1, uC2, f);
            if (idx == 2) return mix(uC2, uC3, f);
            if (idx == 3) return mix(uC3, uC4, f);
            if (idx == 4) return mix(uC4, uC5, f);
            if (idx == 5) return mix(uC5, uC6, f);
            return mix(uC6, uC7, f);
        }

        half4 main(float2 fragCoord) {
            vec2 delta = fragCoord - uCenter;
            float dist = length(delta);
            float innerR = max(0.0, uOuterRadius - uThickness);

            // خارج نصف القطر الخارجي الثابت 160 أو داخل نصف القطر الداخلي
            if (dist > uOuterRadius || dist < innerR) {
                return half4(0.0);
            }

            // نسبة الموقع داخل السماكة (0.0 عند الحافة الداخلية، 1.0 عند الحافة الخارجية 160)
            float bandT = clamp((dist - innerR) / max(0.001, uThickness), 0.0, 1.0);

            // زاوية النقطة حول المركز مع دوران الإضاءة/الكروم
            float theta = atan(delta.y, delta.x) + uAngle;
            float normAngle = fract((theta / 6.2831853) + 1.0);

            // انعكاس كرومي متعدد الترددات لمحاكاة لمعان المعدن المصقول
            float chromeWave = 0.5 + 0.5 * sin(normAngle * 12.5663706 + bandT * 3.1415926);
            float microWave = 0.5 + 0.5 * cos(normAngle * 25.1327412 - bandT * 1.5707963);

            // منحنى Bevel يبرز حافتي الإطار (الداخلية والخارجية)
            float bevelCurve = sin(bandT * 3.1415926);
            float paletteCoord = clamp(
                mix(normAngle, chromeWave * 0.75 + microWave * 0.25, uMetallic) * 0.8 + bevelCurve * 0.2,
                0.0,
                1.0
            );

            half4 baseCol = samplePalette8(paletteCoord);

            // لمعة Specular حادة تعتمد على الخشونة (Roughness) والمعدنية (Metallic)
            float shininess = mix(96.0, 12.0, clamp(uRoughness, 0.0, 1.0));
            float highlightDir = max(0.0, cos(theta - uAngle));
            float spec = pow(highlightDir, shininess) * uSpecular * (0.4 + 0.6 * uMetallic);

            // تنعيم الحواف الخارجية والداخلية لمنع التسنن
            float outerAa = smoothstep(uOuterRadius, uOuterRadius - 1.0, dist);
            float innerAa = smoothstep(innerR - 1.0, innerR, dist);
            float alphaMask = clamp(outerAa * innerAa, 0.0, 1.0);

            half3 finalRgb = baseCol.rgb + half3(spec);
            return half4(finalRgb * alphaMask, alphaMask);
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createRuntimeShader(): RuntimeShader = RuntimeShader(AGSL_PBR_SRC)

    /**
     * يطبّق لمعاناً كرومياً وانعكاساً معدنياً فوق مخطوطة أو طبقة شفافة ذات ألفا
     */
    fun applyChromeOverlayToAlphaLayer(
        targetBitmap: Bitmap,
        uniforms: ShaderUniforms
    ) {
        val w = targetBitmap.width
        val h = targetBitmap.height
        val canvas = Canvas(targetBitmap)

        val p = uniforms.palette
        val c0 = p.getOrElse(0) { Color.DKGRAY }
        val c1 = p.getOrElse(p.size / 3) { Color.GRAY }
        val c2 = p.getOrElse((p.size * 2) / 3) { Color.WHITE }
        val c3 = p.lastOrNull() ?: Color.WHITE

        val dx = cos(uniforms.lightAngleRad.toDouble()).toFloat() * w * 0.6f
        val dy = sin(uniforms.lightAngleRad.toDouble()).toFloat() * h * 0.6f
        val cx = w / 2f
        val cy = h / 2f

        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            shader = LinearGradient(
                cx - dx,
                cy - dy,
                cx + dx,
                cy + dy,
                intArrayOf(
                    ColorUtilsBlend(c0, 0.35f),
                    ColorUtilsBlend(c1, 0.55f),
                    ColorUtilsBlend(c2, 0.75f * uniforms.specularIntensity),
                    ColorUtilsBlend(c3, 0.85f * uniforms.specularIntensity),
                    ColorUtilsBlend(c1, 0.45f)
                ),
                floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
                Shader.TileMode.MIRROR
            )
            alpha = (uniforms.metallic * 210f).toInt().coerceIn(40, 235)
        }

        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), sheenPaint)
    }

    private fun ColorUtilsBlend(color: Int, alphaFactor: Float): Int {
        val a = (alphaFactor.coerceIn(0f, 1f) * 255f).toInt()
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
