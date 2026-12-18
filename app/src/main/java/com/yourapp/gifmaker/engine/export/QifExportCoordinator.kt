package com.yourapp.gifmaker.engine.export

import com.yourapp.gifmaker.engine.opengl.EglOffscreenThread
import com.yourapp.gifmaker.engine.opengl.QifRenderPipeline
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * End-to-end bridge: render on the EGL pbuffer thread, then quantize/LZW encode
 * on a separate CPU worker. No GL or GIF work is performed on the Compose thread.
 *
 * The source, environment and mask textures must belong to this EGL context.
 */
class QifExportCoordinator(
    private val eglThread: EglOffscreenThread,
    private val renderPipeline: QifRenderPipeline,
    private val gifExporter: SmartGifExporter = SmartGifExporter(),
    private val encoderExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "QifGifEncoder").apply { isDaemon = true }
    }
) : Closeable {
    private val prepared = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    fun prepare(environmentTextureId: Int, innerMaskTextureId: Int): CompletableFuture<Unit> {
        check(!closed.get()) { "Export coordinator is closed." }
        return CompletableFuture.supplyAsync({
            eglThread.start()
            Unit
        }, encoderExecutor).thenCompose {
            eglThread.execute {
                renderPipeline.prepare(environmentTextureId, innerMaskTextureId)
                prepared.set(true)
            }
        }
    }

    fun renderAndEncode(
        sourceTextureId: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float,
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> }
    ): CompletableFuture<SmartGifExportResult> {
        check(!closed.get()) { "Export coordinator is closed." }
        check(prepared.get()) { "Call prepare() before renderAndEncode()." }

        val rendered = eglThread.execute {
            renderPipeline.renderSequence(
                sourceTextureId = sourceTextureId,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                thicknessRatioProvider = thicknessRatioProvider,
                onFrameRgbaReady = { _, _ -> },
                onProgress = onProgress
            )
        }
        return rendered.thenApplyAsync({ frames ->
            val verticalWings = sourceHeight > sourceWidth
            val aspect = sourceWidth.toFloat() / sourceHeight.toFloat()
            val coreHalf = if (verticalWings) {
                (0.5f * minOf(aspect, 1f)).coerceIn(0.15f, 0.5f)
            } else {
                (0.5f / aspect).coerceIn(0.15f, 0.5f)
            }
            gifExporter.exportWithinBudget(
                frames,
                wingVerticalAxis = verticalWings,
                wingCoreHalfExtent = coreHalf
            )
        }, encoderExecutor)
    }

    /** Must be called after any in-flight renderAndEncode future has completed. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            if (prepared.getAndSet(false)) {
                eglThread.execute {
                    renderPipeline.release()
                }.get()
            }
        } finally {
            encoderExecutor.shutdown()
            eglThread.close()
        }
    }
}
