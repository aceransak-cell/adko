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

    fun generateStaticImageFrames(
        sourceBitmap: Bitmap,
        frameCount: Int = RenderConfig.FRAME_COUNT
    ): List<Bitmap> {
        require(!sourceBitmap.isRecycled) { "الصورة المصدر غير متاحة." }
        val safeCount = frameCount.coerceIn(1, RenderConfig.FRAME_COUNT)
        val cropped = centerCropToCanvas(sourceBitmap, RenderConfig.CANVAS_SIZE)
        val frames = ArrayList<Bitmap>(safeCount)
        try {
            frames.add(cropped)
            repeat(safeCount - 1) {
                frames.add(cropped.copy(Bitmap.Config.ARGB_8888, true))
            }
            return frames
        } catch (error: OutOfMemoryError) {
            recycleFrames(frames)
            if (!cropped.isRecycled && !frames.contains(cropped)) cropped.recycle()
            throw error
        } catch (error: Exception) {
            recycleFrames(frames)
            if (!cropped.isRecycled && !frames.contains(cropped)) cropped.recycle()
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
