package com.yourapp.gifmaker.engine.export

import android.graphics.Bitmap
import com.yourapp.gifmaker.model.RenderConfig

/**
 * Adaptive export attempts. All 60 frames and the 100 ms delay are invariant.
 * GIF tables are power-of-two sized by the encoder (e.g. 192 -> 128 entries).
 */
object GifSizeBudgetGuard {

    data class ExportResult(
        val bytes: ByteArray,
        val sizeBytes: Long,
        val withinBudget: Boolean,
        val usedDitherMode: GifEncoderEngine.DitherMode,
        val exportedFrameCount: Int,
        val usedPaletteColors: Int = RenderConfig.MANDATORY_COLOR_COUNT,
        val attempts: Int = 1
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false
            other as ExportResult
            return sizeBytes == other.sizeBytes &&
                withinBudget == other.withinBudget &&
                usedDitherMode == other.usedDitherMode &&
                exportedFrameCount == other.exportedFrameCount &&
                usedPaletteColors == other.usedPaletteColors &&
                attempts == other.attempts &&
                bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + sizeBytes.hashCode()
            result = 31 * result + withinBudget.hashCode()
            result = 31 * result + usedDitherMode.hashCode()
            result = 31 * result + exportedFrameCount
            result = 31 * result + usedPaletteColors
            result = 31 * result + attempts
            return result
        }
    }

    private data class Profile(
        val wingQuantizationLevels: Int,
        val ditherStrength: Float
    )

    private val profiles = listOf(
        Profile(256, 0.65f),
        Profile(128, 0.45f),
        Profile(64, 0.30f),
        Profile(32, 0.15f),
        Profile(16, 0.05f),
        Profile(8, 0f)
    )

    fun encodeWithinBudget(
        frames: List<Bitmap>,
        maxBytes: Long = RenderConfig.MAX_FILE_SIZE_BYTES,
        fps: Int = RenderConfig.FPS,
        preferredDither: GifEncoderEngine.DitherMode = GifEncoderEngine.DitherMode.ORDERED_LIGHT,
        wingVerticalAxis: Boolean = false,
        wingCoreHalfExtent: Float = 0.28f
    ): ExportResult {
        require(frames.size == RenderConfig.FRAME_COUNT) {
            "The closed GIF contract requires exactly ${RenderConfig.FRAME_COUNT} frames; got ${frames.size}."
        }
        require(fps == RenderConfig.FPS) {
            "The closed GIF contract requires ${RenderConfig.FPS} FPS; got $fps."
        }
        require(maxBytes in 1..RenderConfig.MAX_FILE_SIZE_BYTES)
        require(frames.all { !it.isRecycled && it.width > 0 && it.height > 0 }) {
            "All 60 source frames must be valid, non-recycled bitmaps."
        }

        val encoder = GifEncoderEngine()
        var lastBytes = ByteArray(0)
        var lastDither = preferredDither
        var lastColors = 256

        profiles.forEachIndexed { index, profile ->
            val mode = when {
                profile.ditherStrength <= 0f -> GifEncoderEngine.DitherMode.NONE
                index == 0 && preferredDither != GifEncoderEngine.DitherMode.ORDERED_LIGHT -> preferredDither
                else -> GifEncoderEngine.DitherMode.ORDERED_LIGHT
            }
            val encoded = encoder.encodeToBytes(
                frames = frames,
                options = GifEncoderEngine.EncodeOptions(
                    width = RenderConfig.CANVAS_SIZE,
                    height = RenderConfig.CANVAS_SIZE,
                    fps = RenderConfig.FPS,
                    ditherMode = mode,
                    useGlobal256Palette = true,
                    paletteColorCount = 256,
                    ditherStrength = profile.ditherStrength,
                    wingQuantizationLevels = profile.wingQuantizationLevels,
                    wingVerticalAxis = wingVerticalAxis,
                    wingCoreHalfExtent = wingCoreHalfExtent
                )
            )
            lastBytes = encoded
            lastDither = mode
            lastColors = 256

            if (encoded.size.toLong() <= maxBytes) {
                return ExportResult(
                    bytes = encoded,
                    sizeBytes = encoded.size.toLong(),
                    withinBudget = true,
                    usedDitherMode = mode,
                    exportedFrameCount = frames.size,
                    usedPaletteColors = lastColors,
                    attempts = index + 1
                )
            }
        }

        return ExportResult(
            bytes = lastBytes,
            sizeBytes = lastBytes.size.toLong(),
            withinBudget = false,
            usedDitherMode = lastDither,
            exportedFrameCount = frames.size,
            usedPaletteColors = lastColors,
            attempts = profiles.size
        )
    }
}
