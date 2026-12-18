package com.yourapp.gifmaker.engine.opengl

/**
 * Closed export contract for the QIF renderer.
 *
 * The byte budget is decimal megabytes: 2.4 MB = 2,400,000 bytes.
 * GPU resources must only be created, used and released while the owning EGL
 * context is current on its GL thread.
 */
data class QifRenderSpec(
    val sizePx: Int = 320,
    val durationSeconds: Int = 6,
    val framesPerSecond: Int = 10,
    val maxEncodedBytes: Int = 2_400_000,
    val seamFeatherPixels: Float = 1.5f,
    val wingBlurMinPixels: Float = 0.35f,
    val wingBlurMaxPixels: Float = 5.76f,
    val calligraphyBlurPixels: Float = 0f
) {
    init {
        require(sizePx == 320) { "QIF output size is fixed at 320x320." }
        require(durationSeconds == 6) { "QIF duration is fixed at six seconds." }
        require(framesPerSecond == 10) { "QIF frame rate is fixed at 10 FPS." }
        require(maxEncodedBytes == 2_400_000) { "QIF byte budget is fixed at 2,400,000 bytes." }
        require(seamFeatherPixels in 1f..2f) { "Mirror seam must be 1-2 pixels." }
        require(wingBlurMinPixels >= 0f && wingBlurMaxPixels >= wingBlurMinPixels)
        require(calligraphyBlurPixels == 0f) { "Calligraphy blur is disabled by contract." }
    }

    val totalFrames: Int get() = durationSeconds * framesPerSecond
    val frameDelayMillis: Int get() = 1_000 / framesPerSecond
    val frameByteCountRgba: Int get() = sizePx * sizePx * 4
    val seamHalfWidthUv: Float get() = seamFeatherPixels / sizePx
    val wingBlurMinUv: Float get() = wingBlurMinPixels / sizePx
    val wingBlurMaxUv: Float get() = wingBlurMaxPixels / sizePx

    companion object {
        val DEFAULT = QifRenderSpec()
    }
}

enum class AspectFallbackMode {
    HORIZONTAL_DEFAULT,
    VERTICAL_FALLBACK
}

fun resolveAspectMode(sourceWidth: Int, sourceHeight: Int): AspectFallbackMode {
    require(sourceWidth > 0 && sourceHeight > 0) { "Source dimensions must be positive." }
    return if (sourceWidth >= sourceHeight) {
        AspectFallbackMode.HORIZONTAL_DEFAULT
    } else {
        AspectFallbackMode.VERTICAL_FALLBACK
    }
}

sealed interface ExportBudgetResult {
    data class WithinBudget(val sizeBytes: Int, val maxBytes: Int) : ExportBudgetResult
    data class ExceededBudget(val sizeBytes: Int, val maxBytes: Int) : ExportBudgetResult
}

fun verifyGifBudget(encodedBytes: ByteArray, spec: QifRenderSpec = QifRenderSpec.DEFAULT): ExportBudgetResult =
    if (encodedBytes.size <= spec.maxEncodedBytes) {
        ExportBudgetResult.WithinBudget(encodedBytes.size, spec.maxEncodedBytes)
    } else {
        ExportBudgetResult.ExceededBudget(encodedBytes.size, spec.maxEncodedBytes)
    }
