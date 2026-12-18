package com.yourapp.gifmaker.engine.shaders

import com.yourapp.gifmaker.model.ChromeFinishMode
import com.yourapp.gifmaker.model.RenderConfig

/**
 * متغيرات الإضاءة والزمن والـ PBR الممررة إلى الشيدرات في كل إطار (0..59).
 */
data class ShaderUniforms(
    val width: Float = RenderConfig.CANVAS_SIZE.toFloat(),
    val height: Float = RenderConfig.CANVAS_SIZE.toFloat(),
    val centerX: Float = RenderConfig.CENTER_X,
    val centerY: Float = RenderConfig.CENTER_Y,
    val outerRadius: Float = RenderConfig.OUTER_RADIUS,
    val thicknessPx: Float = RenderConfig.DEFAULT_BEZEL_THICKNESS,
    val progress: Float = 0f,          // 0.0f .. 1.0f عبر الـ 60 إطاراً
    val lightAngleRad: Float = 0f,     // زاوية دوران مصدر الإضاءة/الكروم بالراديان
    val metallic: Float = 0.88f,       // 0.0f (مطفي) .. 1.0f (معدن/كروم كامل)
    val roughness: Float = 0.22f,      // 0.05f (لامع جداً كالكروم) .. 0.85f (معدن مصقول/خشن)
    val specularIntensity: Float = 0.85f,
    val liquidFlowSpeed: Float = 1.0f,
    val palette: IntArray = SmartGradientPalette.generate(android.graphics.Color.CYAN, 8),
    val chromeFinishMode: ChromeFinishMode = ChromeFinishMode.SHARP_POLISHED,
    val calligraphyEngraved: Boolean = false
) {
    val innerRadius: Float
        get() = RenderConfig.innerRadiusForThickness(thicknessPx)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ShaderUniforms
        return width == other.width &&
            height == other.height &&
            thicknessPx == other.thicknessPx &&
            progress == other.progress &&
            lightAngleRad == other.lightAngleRad &&
            metallic == other.metallic &&
            roughness == other.roughness &&
            specularIntensity == other.specularIntensity &&
            liquidFlowSpeed == other.liquidFlowSpeed &&
            chromeFinishMode == other.chromeFinishMode &&
            calligraphyEngraved == other.calligraphyEngraved &&
            palette.contentEquals(other.palette)
    }

    override fun hashCode(): Int {
        var result = width.hashCode()
        result = 31 * result + thicknessPx.hashCode()
        result = 31 * result + progress.hashCode()
        result = 31 * result + lightAngleRad.hashCode()
        result = 31 * result + liquidFlowSpeed.hashCode()
        result = 31 * result + chromeFinishMode.hashCode()
        result = 31 * result + calligraphyEngraved.hashCode()
        result = 31 * result + palette.contentHashCode()
        return result
    }
}
