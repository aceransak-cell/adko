package com.yourapp.gifmaker.engine.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.yourapp.gifmaker.model.RenderConfig
import kotlin.math.max

/**
 * يستخرج 60 إطاراً بمعدل 10 FPS من مقطع فيديو (بحد أقصى 6 ثوانٍ من نقطة البداية)
 * أو يولّد 60 إطاراً متناسقاً من صورة ثابتة.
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
        val safeCount = frameCount.coerceAtLeast(1)
        val stepUs = (1_000_000L / fps.coerceAtLeast(1))
        val startUs = (startTimeMs.coerceAtLeast(0L)) * 1000L
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<Bitmap>(safeCount)

        try {
            retriever.setDataSource(context, videoUri)
            val durationMsStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val durationUs = (durationMsStr?.toLongOrNull() ?: 0L) * 1000L

            for (i in 0 until safeCount) {
                val targetUs = if (durationUs > 0L) {
                    val spanUs = (safeCount - 1) * stepUs
                    val effectiveStart = if (startUs + spanUs <= durationUs) {
                        startUs
                    } else {
                        (durationUs - spanUs).coerceAtLeast(0L)
                    }
                    effectiveStart + i * stepUs
                } else {
                    startUs + i * stepUs
                }

                val rawFrame = retriever.getFrameAtTime(
                    targetUs,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: frames.lastOrNull()

                if (rawFrame != null) {
                    frames.add(centerCropToCanvas(rawFrame, RenderConfig.CANVAS_SIZE))
                }
                onProgress?.invoke(i + 1, safeCount)
            }
        } catch (_: Exception) {
            // في حال فشل الاستخراج، نُرجع ما تم جمعه دون إسقاط التطبيق
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        return frames
    }

    fun generateStaticImageFrames(
        sourceBitmap: Bitmap,
        frameCount: Int = RenderConfig.FRAME_COUNT
    ): List<Bitmap> {
        val cropped = centerCropToCanvas(sourceBitmap, RenderConfig.CANVAS_SIZE)
        return List(frameCount.coerceAtLeast(1)) { idx ->
            if (idx == 0) cropped else cropped.copy(Bitmap.Config.ARGB_8888, true)
        }
    }

    fun centerCropToCanvas(source: Bitmap, targetSize: Int = RenderConfig.CANVAS_SIZE): Bitmap {
        if (source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        }
        val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val scale = max(
            targetSize.toFloat() / source.width.toFloat(),
            targetSize.toFloat() / source.height.toFloat()
        )
        val scaledW = source.width * scale
        val scaledH = source.height * scale
        val dx = (targetSize - scaledW) * 0.5f
        val dy = (targetSize - scaledH) * 0.5f

        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }
}
