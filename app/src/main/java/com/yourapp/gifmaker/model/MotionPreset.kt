package com.yourapp.gifmaker.model

enum class FrameMotionPreset(val titleAr: String) {
    ROTATE_LIGHT_CW("دوران الإضاءة مع العقارب"),
    ROTATE_LIGHT_CCW("دوران الإضاءة عكس العقارب"),
    LIQUID_WAVE_FLOW("انسياب السائل المعدني"),
    BEZEL_PULSE("نبض السماكة للداخل"),
    SHIMMER_SWEEP("مسحة لمعان متقطعة")
}

enum class CalligraphyMotionPreset(val titleAr: String) {
    STATIC("ثابت"),
    ROTATE_360_CW("دوران كامل 360° مع العقارب"),
    ROTATE_360_CCW("دوران كامل 360° عكس العقارب"),
    PENDULUM_SWAY("تذبذب/تأرجح"),
    BREATH_SCALE("نبض وتكبير ناعم")
}
