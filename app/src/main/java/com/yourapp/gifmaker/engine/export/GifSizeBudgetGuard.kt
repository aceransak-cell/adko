package com.yourapp.gifmaker.engine.export

import android.graphics.Bitmap
import com.yourapp.gifmaker.model.RenderConfig

/**
 * يضمن عدم تجاوز حجم ملف GIF النهائي 2.4 ميجابايت (2,516,582 بايت)
 * مع الإبقاء الصارم على لوحة 256 لوناً ومعدل إطارات 10 FPS.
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
            return result
        }
    }

    fun encodeWithinBudget(
        frames: List<Bitmap>,
        maxBytes: Long = RenderConfig.MAX_FILE_SIZE_BYTES,
        fps: Int = RenderConfig.FPS,
        preferredDither: GifEncoderEngine.DitherMode = GifEncoderEngine.DitherMode.ORDERED_LIGHT
    ): ExportResult {
        require(frames.isNotEmpty()) { "Frames list cannot be empty" }
        val encoder = GifEncoderEngine()

        // المحاولة 1: الإعداد المفضل مع لوحة 256 لوناً و10 FPS
        var dither = preferredDither
        var candidateFrames = frames
        var data = encoder.encodeToBytes(
            frames = candidateFrames,
            options = GifEncoderEngine.EncodeOptions(
                width = RenderConfig.CANVAS_SIZE,
                height = RenderConfig.CANVAS_SIZE,
                fps = fps,
                ditherMode = dither,
                useGlobal256Palette = true
            )
        )

        // المحاولة 2: تخفيف عشوائية البكسلات (Dither = NONE) لتقليل حجم LZW دون تغيير الـ 256 لوناً
        if (data.size.toLong() > maxBytes && dither != GifEncoderEngine.DitherMode.NONE) {
            dither = GifEncoderEngine.DitherMode.NONE
            data = encoder.encodeToBytes(
                frames = candidateFrames,
                options = GifEncoderEngine.EncodeOptions(
                    width = RenderConfig.CANVAS_SIZE,
                    height = RenderConfig.CANVAS_SIZE,
                    fps = fps,
                    ditherMode = dither,
                    useGlobal256Palette = true
                )
            )
        }

        // المحاولة 3: إذا استمر الحجم فوق 2.4 MB، نقلّص عدد الإطارات تدريجياً بنسبة 15% في كل خطوة
        // مع بقاء FPS = 10 وبقاء لوحة 256 لوناً كاملة
        while (data.size.toLong() > maxBytes && candidateFrames.size > 10) {
            val nextCount = ((candidateFrames.size * 0.85f).toInt()).coerceAtLeast(10)
            candidateFrames = sampleEvenly(frames, nextCount)
            data = encoder.encodeToBytes(
                frames = candidateFrames,
                options = GifEncoderEngine.EncodeOptions(
                    width = RenderConfig.CANVAS_SIZE,
                    height = RenderConfig.CANVAS_SIZE,
                    fps = fps,
                    ditherMode = GifEncoderEngine.DitherMode.NONE,
                    useGlobal256Palette = true
                )
            )
        }

        return ExportResult(
            bytes = data,
            sizeBytes = data.size.toLong(),
            withinBudget = data.size.toLong() <= maxBytes,
            usedDitherMode = dither,
            exportedFrameCount = candidateFrames.size
        )
    }

    private fun sampleEvenly(source: List<Bitmap>, targetCount: Int): List<Bitmap> {
        if (targetCount >= source.size) return source
        return List(targetCount) { i ->
            val idx = ((i.toLong() * source.size) / targetCount).toInt().coerceIn(0, source.lastIndex)
            source[idx]
        }
    }
}
