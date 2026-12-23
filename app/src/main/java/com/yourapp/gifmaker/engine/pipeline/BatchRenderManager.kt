package com.yourapp.gifmaker.engine.pipeline

import android.graphics.Bitmap
import com.yourapp.gifmaker.model.RenderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * يدير معالجة جميع الإطارات (الافتراضي 60 إطاراً) في خيط الخلفية (Default/IO)
 * مع متابعة التقدم وإمكانية الإلغاء النظيف.
 */
object BatchRenderManager {

    suspend fun renderAllFrames(
        sourceFrames: List<Bitmap>,
        totalFrames: Int = RenderConfig.FRAME_COUNT,
        buildRequest: (frameIndex: Int, sourceFrame: Bitmap) -> FrameLayerComposer.ComposeRequest,
        onFrameRendered: ((current: Int, total: Int, preview: Bitmap?) -> Unit)? = null
    ): List<Bitmap> = withContext(Dispatchers.Default) {
        require(sourceFrames.isNotEmpty()) { "Source frames list must not be empty" }

        val targetCount = totalFrames.coerceAtLeast(1)
        val rendered = ArrayList<Bitmap>(targetCount)
        var completed = false
        try {
            for (i in 0 until targetCount) {
                ensureActive()
                val src = sourceFrames[i % sourceFrames.size]
                val req = buildRequest(i, src)
                val composed = FrameLayerComposer.composeFrame(req)
                rendered.add(composed)
                onFrameRendered?.invoke(i + 1, targetCount, composed)
            }
            completed = true
            rendered
        } finally {
            // Cancellation or callback/render failure must not strand frames
            // that were successfully composed earlier in this batch.
            if (!completed) recycleFrames(rendered)
        }
    }

    fun recycleFrames(frames: List<Bitmap>) {
        for (bmp in frames) {
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }
}
