package com.yourapp.gifmaker.engine.export

import android.graphics.Bitmap
import com.yourapp.gifmaker.model.RenderConfig

/**
 * Enforces the closed GIF contract without silently changing animation timing.
 *
 * The exporter may reduce dithering to improve LZW compression, but it must
 * never drop frames: 60 frames at 10 FPS is a fixed six-second animation.
 * If the encoded result is still too large, the result reports the failure
 * and the caller must not publish it as a successful export.
 */
object GifSizeBudgetGuard {

    data class ExportResult(
        val bytes: ByteArray,
        val sizeBytes: Long,
        val withinBudget: Boolean,
        val usedDitherMode: GifEncoderEngine.DitherMode,
        val exportedFrameCount: Int
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false
            other as ExportResult
            return sizeBytes == other.sizeBytes &&
                withinBudget == other.withinBudget &&
                usedDitherMode == other.usedDitherMode &&
                exportedFrameCount == other.exportedFrameCount &&
                bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + sizeBytes.hashCode()
            result = 31 * result + withinBudget.hashCode()
            result = 31 * result + usedDitherMode.hashCode()
            result = 31 * result + exportedFrameCount
            return result
        }
    }

    fun encodeWithinBudget(
        frames: List<Bitmap>,
        maxBytes: Long = RenderConfig.MAX_FILE_SIZE_BYTES,
        fps: Int = RenderConfig.FPS,
        preferredDither: GifEncoderEngine.DitherMode = GifEncoderEngine.DitherMode.ORDERED_LIGHT
    ): ExportResult {
        require(frames.size == RenderConfig.FRAME_COUNT) {
            "The closed GIF contract requires exactly ${RenderConfig.FRAME_COUNT} frames; got ${frames.size}."
        }
        require(fps == RenderConfig.FPS) {
            "The closed GIF contract requires ${RenderConfig.FPS} FPS; got $fps."
        }
        require(maxBytes in 1..RenderConfig.MAX_FILE_SIZE_BYTES) {
            "The maximum GIF size must be between 1 and ${RenderConfig.MAX_FILE_SIZE_BYTES} bytes."
        }
        require(frames.all { !it.isRecycled && it.width > 0 && it.height > 0 }) {
            "All 60 source frames must be valid, non-recycled bitmaps."
        }

        val encoder = GifEncoderEngine()
        var dither = preferredDither

        fun encode(mode: GifEncoderEngine.DitherMode): ByteArray =
            encoder.encodeToBytes(
                frames = frames,
                options = GifEncoderEngine.EncodeOptions(
                    width = RenderConfig.CANVAS_SIZE,
                    height = RenderConfig.CANVAS_SIZE,
                    fps = RenderConfig.FPS,
                    ditherMode = mode,
                    useGlobal256Palette = true
                )
            )

        var data = encode(dither)

        // Retry with no dithering. This preserves all pixels' temporal samples,
        // frame count, dimensions, frame delay and the mandatory 256-entry table.
        if (data.size.toLong() > maxBytes && dither != GifEncoderEngine.DitherMode.NONE) {
            dither = GifEncoderEngine.DitherMode.NONE
            data = encode(dither)
        }

        return ExportResult(
            bytes = data,
            sizeBytes = data.size.toLong(),
            withinBudget = data.size.toLong() <= maxBytes,
            usedDitherMode = dither,
            exportedFrameCount = frames.size
        )
    }
}
