package com.yourapp.gifmaker.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.yourapp.gifmaker.model.ChromeFinishMode
import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.FrameStyle
import com.yourapp.gifmaker.model.MirrorMode
import com.yourapp.gifmaker.model.RenderConfig

data class EditorUiState(
    val selectedMediaUri: Uri? = null,
    val videoStartTimeMs: Long = 0L,
    val mirrorMode: MirrorMode = MirrorMode.BLURRED_MIRROR,
    val frameStyle: FrameStyle = FrameStyle.SMOOTH_CHROME,
    val selectedProceduralRecipeId: Int = 0,
    val chromeFinishMode: ChromeFinishMode = ChromeFinishMode.SHARP_POLISHED,
    val calligraphyEngraved: Boolean = false,
    val frameMotionPreset: FrameMotionPreset = FrameMotionPreset.ROTATE_LIGHT_CW,
    val bezelThicknessPx: Float = RenderConfig.DEFAULT_BEZEL_THICKNESS, // 3f..12f للداخل فقط
    val bezelBaseAngleDeg: Float = 0f,
    val baseColorArgb: Int = Color.rgb(0, 145, 255),
    val gradientColorCount: Int = 8, // 7 أو 8 ألوان ذكية
    val metallic: Float = 0.90f,
    val roughness: Float = 0.20f,
    val specularIntensity: Float = 0.88f,
    val enableLiquidMetalBand: Boolean = true,
    val calligraphyBitmap: Bitmap? = null,
    val calligraphyMotionPreset: CalligraphyMotionPreset = CalligraphyMotionPreset.STATIC,
    val calligraphyOffsetX: Float = 0f,
    val calligraphyOffsetY: Float = 0f,
    val calligraphyRotationDeg: Float = 0f,
    val calligraphyScale: Float = 1f,
    val applySmartGradientToCalligraphy: Boolean = true,
    val applyChromeSheenToCalligraphy: Boolean = true,
    val applyLiquidToCalligraphy: Boolean = true,
    val fps: Int = RenderConfig.FPS, // 10 FPS
    val frameCount: Int = RenderConfig.FRAME_COUNT, // 60 إطاراً
    val previewBitmap: Bitmap? = null,
    val isPlayingPreview: Boolean = false,
    val previewFrameIndex: Int = 0,
    val isRendering: Boolean = false,
    val progressText: String = "",
    val lastSavedUri: Uri? = null,
    val lastFileSizeBytes: Long? = null,
    val statusMessage: String? = null
)
