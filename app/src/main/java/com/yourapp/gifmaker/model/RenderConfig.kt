package com.yourapp.gifmaker.model

enum class ChromeFinishMode(val titleAr: String) {
    SHARP_POLISHED("كروم مصقول حاد"),
    SOFT_SATIN("كروم ناعم ساتاني")
}

object RenderConfig {
    // أبعاد اللوحة الدائرية
    const val CANVAS_SIZE = 320
    const val CENTER_X = 160f
    const val CENTER_Y = 160f

    // نصف القطر الخارجي ثابت ويلامس حواف 320x320 من الداخل
    const val OUTER_RADIUS = 160f

    // سماكة الإطار المعدني للداخل فقط (3 إلى 12 بيكسل)
    const val MIN_BEZEL_THICKNESS = 3f
    const val MAX_BEZEL_THICKNESS = 12f
    const val DEFAULT_BEZEL_THICKNESS = 7f

    // مواصفات الحركة والإطارات
    const val FPS = 10
    const val FRAME_COUNT = 60
    const val FRAME_DELAY_MS = 1000 / FPS // 100ms لكل إطار (6 ثوانٍ)

    // لوحة الألوان إجبارية 256 لوناً
    const val MANDATORY_COLOR_COUNT = 256

    // الحد الأقصى لحجم الملف: 2.4 ميجابايت
    const val MAX_FILE_SIZE_BYTES: Long = (2.4 * 1024 * 1024).toLong() // 2,516,582 bytes

    fun innerRadiusForThickness(thicknessPx: Float): Float {
        val clamped = thicknessPx.coerceIn(MIN_BEZEL_THICKNESS, MAX_BEZEL_THICKNESS)
        return OUTER_RADIUS - clamped
    }
}
