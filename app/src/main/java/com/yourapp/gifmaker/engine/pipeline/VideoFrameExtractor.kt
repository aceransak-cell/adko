package com.yourapp.gifmaker.engine.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.max

/**
 * يستخرج إطارات الفيديو بمقاس اللوحة المطلوب، أو يولّد إطارات من صورة ثابتة.
 * تُحرّر الصور الوسيطة فوراً، وتُعاد أخطاء القراءة إلى طبقة العرض لمعالجتها.
 */
object VideoFrameExtractor {

    /**
     * Extracts directly into a private cache directory. Each decoded Bitmap is
     * cropped, persisted, and recycled before the next timestamp is requested.
     */
    fun extractVideoFrameSource(
        context: Context,
        videoUri: Uri,
        cacheDirectory: java.io.File,
        startTimeMs: Long = 0L,
        frameCount: Int = RenderConfig.FRAME_COUNT,
        fps: Int = RenderConfig.FPS,
        onProgress: ((Int, Int) -> Unit)? = null
    ): FileBackedVideoFrameSource {
        val safeCount = frameCount.coerceIn(1, RenderConfig.FRAME_COUNT)
        val stepUs = 1_000_000L / fps.coerceAtLeast(1)
        val startUs = startTimeMs.coerceAtLeast(0L) * 1_000L
        val retriever = MediaMetadataRetriever()
        var source: FileBackedVideoFrameSource? = null
        try {
            retriever.setDataSource(context, videoUri)
            source = FileBackedVideoFrameSource.create(cacheDirectory, safeCount)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val durationUs = durationMs * 1_000L
            val spanUs = (safeCount - 1L) * stepUs
            val effectiveStart = if (durationUs > 0L && startUs + spanUs > durationUs) {
                (durationUs - spanUs).coerceAtLeast(0L)
            } else startUs

            for (index in 0 until safeCount) {
                val targetUs = effectiveStart + index * stepUs
                val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        targetUs, MediaMetadataRetriever.OPTION_CLOSEST,
                        RenderConfig.CANVAS_SIZE, RenderConfig.CANVAS_SIZE
                    ) ?: retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST)
                } else {
                    retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }

                if (raw != null) {
                    val cropped = try {
                        centerCropToCanvas(raw, RenderConfig.CANVAS_SIZE)
                    } finally {
                        if (!raw.isRecycled) raw.recycle()
                    }
                    try {
                        source.writeFrame(index, cropped)
                    } finally {
                        if (!cropped.isRecycled) cropped.recycle()
                    }
                } else {
                    if (index == 0) {
                        throw IllegalStateException("لم يتمكن النظام من فك أول إطار من الفيديو.")
                    }
                    source.reuseFrame(index, index - 1)
                }
                onProgress?.invoke(index + 1, safeCount)
            }
            source.seal()
            return source
        } catch (error: Throwable) {
            source?.close()
            throw error
        } finally {
            try { retriever.release() } catch (_: RuntimeException) { }
        }
    }

    fun extractVideoFrames(
        context: Context,
        videoUri: Uri,
        startTimeMs: Long = 0L,
        frameCount: Int = RenderConfig.FRAME_COUNT,
        fps: Int = RenderConfig.FPS,
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<Bitmap> {
        val safeCount = frameCount.coerceIn(1, RenderConfig.FRAME_COUNT)
        val safeFps = fps.coerceAtLeast(1)
        val stepUs = 1_000_000L / safeFps
        val startUs = startTimeMs.coerceAtLeast(0L) * 1_000L
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<Bitmap>(safeCount)

        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
            val durationUs = durationMs * 1_000L
            val spanUs = (safeCount - 1L) * stepUs
            val effectiveStart = if (durationUs > 0L && startUs + spanUs > durationUs) {
                (durationUs - spanUs).coerceAtLeast(0L)
            } else {
                startUs
            }

            for (index in 0 until safeCount) {
                val targetUs = effectiveStart + index * stepUs
                val rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        targetUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        RenderConfig.CANVAS_SIZE,
                        RenderConfig.CANVAS_SIZE
                    ) ?: retriever.getFrameAtTime(
                        targetUs,
                        MediaMetadataRetriever.OPTION_CLOSEST
                    )
                } else {
                    retriever.getFrameAtTime(
                        targetUs,
                        MediaMetadataRetriever.OPTION_CLOSEST
                    )
                }

                val frame = if (rawFrame != null) {
                    try {
                        centerCropToCanvas(rawFrame, RenderConfig.CANVAS_SIZE)
                    } finally {
                        if (!rawFrame.isRecycled) rawFrame.recycle()
                    }
                } else {
                    frames.lastOrNull()?.copy(Bitmap.Config.ARGB_8888, true)
                }

                if (frame != null) frames.add(frame)
                onProgress?.invoke(index + 1, safeCount)
            }

            if (frames.isEmpty()) {
                throw IllegalStateException("لم يتمكن النظام من استخراج أي إطار من الفيديو.")
            }
            return frames
        } catch (error: OutOfMemoryError) {
            recycleFrames(frames)
            throw error
        } catch (error: Exception) {
            recycleFrames(frames)
            throw error
        } finally {
            try {
                retriever.release()
            } catch (_: RuntimeException) {
            }
        }
    }

    /**
     * A still image is immutable input shared by all output timestamps.
     * Reusing one owned Bitmap avoids allocating 60 identical 320x320 copies
     * (about 23.4 MiB) for a single-image export.
     *
     * Callers must treat returned entries as read-only. recycleFrames() is
     * duplicate-safe and releases the shared instance exactly once.
     */
    fun generateStaticImageFrames(
        sourceBitmap: Bitmap,
        frameCount: Int = RenderConfig.FRAME_COUNT
    ): List<Bitmap> {
        require(!sourceBitmap.isRecycled) { "الصورة المصدر غير متاحة." }
        val safeCount = frameCount.coerceIn(1, RenderConfig.FRAME_COUNT)
        val cropped = centerCropToCanvas(sourceBitmap, RenderConfig.CANVAS_SIZE)
        return try {
            List(safeCount) { cropped }
        } catch (error: Throwable) {
            if (!cropped.isRecycled) cropped.recycle()
            throw error
        }
    }

    fun centerCropToCanvas(
        source: Bitmap,
        targetSize: Int = RenderConfig.CANVAS_SIZE
    ): Bitmap {
        require(!source.isRecycled && source.width > 0 && source.height > 0) {
            "الصورة المصدر غير صالحة."
        }

        val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            val scale = max(
                targetSize.toFloat() / source.width.toFloat(),
                targetSize.toFloat() / source.height.toFloat()
            )
            val dx = (targetSize - source.width * scale) * 0.5f
            val dy = (targetSize - source.height * scale) * 0.5f
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, matrix, paint)
            return out
        } catch (error: Throwable) {
            if (!out.isRecycled) out.recycle()
            throw error
        }
    }

    private fun recycleFrames(frames: List<Bitmap>) {
        frames.forEach { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
