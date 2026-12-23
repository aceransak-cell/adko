package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30

/** Mirror pass draws only the media and its mirrored wings; no metal or glyphs. */
interface QifMirrorBlurPass {
    fun create() {}
    fun release() {}
    fun render(
        sourceTextureId: Int,
        targetFramebuffer: Int,
        sourceAspectRatio: Float,
        mode: AspectFallbackMode,
        seamHalfWidthUv: Float,
        blurMinRadiusUv: Float,
        blurMaxRadiusUv: Float,
        width: Int,
        height: Int,
        innerRadius: Float
    )
}

/** Copies the mirror FBO texture into the final FBO before 3D and calligraphy overlays. */
interface QifTextureCopyPass {
    fun create() {}
    fun release() {}
    fun render(sourceTextureId: Int, targetFramebuffer: Int, width: Int, height: Int)
}

/**
 * Three ordered render stages:
 * 1) mirror/wing blur into FBO A,
 * 2) copy to FBO B then draw the 3D metal frame,
 * 3) draw calligraphy last, with no blur pass after it.
 *
 * The 3-slot PBO ring is drained without dropping frames. The caller must
 * invoke this method on EglOffscreenThread.execute(), never on the UI thread.
 */
class QifRenderPipeline(
    private val spec: QifRenderSpec,
    private val mirrorPass: QifMirrorBlurPass,
    private val copyPass: QifTextureCopyPass,
    private val frameEngine3D: FrameEngine3D,
    private val calligraphyEngine: CalligraphyEngine,
    pboSlotCount: Int = 3,
    private val mirrorInnerRadius: Float = 0.80f
) {
    private val readback = GlOffscreenReadbackPipeline(spec, pboSlotCount)
    private val rowScratch = ByteArray(spec.sizePx * 4)
    private var prepared = false

    fun prepare(environmentTextureId: Int, innerMaskTextureId: Int) {
        check(!prepared)
        checkCurrentGlThread()
        readback.initialize()
        try {
            mirrorPass.create()
            copyPass.create()
            frameEngine3D.create()
            calligraphyEngine.create()
            this.environmentTextureId = environmentTextureId
            this.innerMaskTextureId = innerMaskTextureId
            prepared = true
        } catch (error: Throwable) {
            runCatching { calligraphyEngine.release() }
            runCatching { frameEngine3D.release() }
            runCatching { copyPass.release() }
            runCatching { mirrorPass.release() }
            readback.release()
            throw error
        }
    }

    private var environmentTextureId: Int = 0
    private var innerMaskTextureId: Int = 0

    fun renderSequence(
        sourceTextureId: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float,
        onFrameRgbaReady: (frameIndex: Int, rgbaTopDown: ByteArray) -> Unit,
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> },
        sourceTextureProvider: ((frameIndex: Int, timeSeconds: Float) -> Int)? = null
    ): List<ByteArray> = renderSequenceInternal(
        sourceTextureId, sourceWidth, sourceHeight, thicknessRatioProvider,
        onFrameRgbaReady, onProgress, sourceTextureProvider, collectFrames = true
    )

    /** Streams completed frames to the consumer without retaining the 60-frame RGBA list. */
    fun renderSequenceTo(
        sourceTextureId: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float,
        onFrameRgbaReady: (frameIndex: Int, rgbaTopDown: ByteArray) -> Unit,
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> },
        sourceTextureProvider: ((frameIndex: Int, timeSeconds: Float) -> Int)? = null
    ) {
        renderSequenceInternal(
            sourceTextureId, sourceWidth, sourceHeight, thicknessRatioProvider,
            onFrameRgbaReady, onProgress, sourceTextureProvider, collectFrames = false
        )
    }

    private fun renderSequenceInternal(
        sourceTextureId: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float,
        onFrameRgbaReady: (frameIndex: Int, rgbaTopDown: ByteArray) -> Unit,
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit,
        sourceTextureProvider: ((frameIndex: Int, timeSeconds: Float) -> Int)?,
        collectFrames: Boolean
    ): List<ByteArray> {
        checkPrepared()
        require(sourceTextureId != 0 || sourceTextureProvider != null) {
            "A valid source texture or per-frame texture provider is required."
        }
        require(sourceWidth > 0 && sourceHeight > 0)
        val mode = resolveAspectMode(sourceWidth, sourceHeight)
        val aspectRatio = sourceWidth.toFloat() / sourceHeight.toFloat()
        val completed = if (collectFrames) arrayOfNulls<ByteArray>(spec.totalFrames) else null
        val receivedFrames = BooleanArray(spec.totalFrames)
        var completedCount = 0

        fun collectReady() {
            while (true) {
                val ready = readback.pollCompletedFrame() ?: return
                val (index, rgba) = ready
                check(index in 0 until spec.totalFrames) { "Unexpected PBO frame index $index." }
                check(!receivedFrames[index]) { "Duplicate PBO frame index $index." }
                receivedFrames[index] = true
                val bytes = flipRowsToTopDown(rgba)
                if (completed != null) {
                    check(completed[index] == null) { "Duplicate PBO frame index $index." }
                    completed[index] = bytes
                }
                completedCount++
                onFrameRgbaReady(index, bytes)
                onProgress(completedCount, spec.totalFrames)
            }
        }

        try {
            for (frameIndex in 0 until spec.totalFrames) {
                val timeSeconds = frameIndex.toFloat() / spec.framesPerSecond.toFloat()

                // A video export may update one reusable GL texture for each source frame.
                val frameSourceTextureId = sourceTextureProvider?.invoke(frameIndex, timeSeconds)
                    ?: sourceTextureId
                require(frameSourceTextureId != 0) { "Source texture provider returned texture zero." }

                // Stage 1: mirrored media only. The mirror shader owns the wing seam/blur.
                val mirrorTarget = readback.beginPass()
                GLES30.glClearColor(0f, 0f, 0f, 0f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
                mirrorPass.render(
                    sourceTextureId = frameSourceTextureId,
                    targetFramebuffer = mirrorTarget.framebufferId,
                    sourceAspectRatio = aspectRatio,
                    mode = mode,
                    seamHalfWidthUv = spec.seamHalfWidthUv * 0.5f,
                    blurMinRadiusUv = spec.wingBlurMinUv,
                    blurMaxRadiusUv = spec.wingBlurMaxUv,
                    width = spec.sizePx,
                    height = spec.sizePx,
                    innerRadius = mirrorInnerRadius
                )
                readback.endPass()

                // Stage 2 + 3: copy sharp mirror result, draw metal, then glyphs.
                val finalTarget = readback.beginPass()
                GLES30.glClearColor(0f, 0f, 0f, 0f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
                copyPass.render(
                    sourceTextureId = readback.completedTextureId(),
                    targetFramebuffer = finalTarget.framebufferId,
                    width = spec.sizePx,
                    height = spec.sizePx
                )
                GLES30.glEnable(GLES30.GL_DEPTH_TEST)
                GLES30.glDepthFunc(GLES30.GL_LEQUAL)
                GLES30.glDepthMask(true)
                frameEngine3D.renderMetallicRing(
                    timeSeconds = timeSeconds,
                    thicknessRatio = thicknessRatioProvider(frameIndex, timeSeconds),
                    environmentTextureId = environmentTextureId,
                    innerMaskTextureId = innerMaskTextureId
                )
                GLES30.glDisable(GLES30.GL_DEPTH_TEST)
                calligraphyEngine.renderOverlay(
                    timeSeconds = timeSeconds,
                    targetWidth = spec.sizePx,
                    targetHeight = spec.sizePx
                )
                GLES30.glDisable(GLES30.GL_DEPTH_TEST)
                readback.endPass()

                // Never overwrite an in-flight PBO. Drain completed slots and retry.
                while (!readback.queueCompletedFrame(frameIndex)) {
                    collectReady()
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("QIF rendering interrupted.")
                    }
                    Thread.sleep(1L)
                }
                collectReady()
            }

            // Drain the tail. No fixed "last PBO" assumption; every frame has its own fence.
            while (completedCount < spec.totalFrames) {
                collectReady()
                if (completedCount < spec.totalFrames) {
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("QIF PBO drain interrupted.")
                    }
                    Thread.sleep(1L)
                }
            }
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        }

        check(completedCount == spec.totalFrames && receivedFrames.all { it }) {
            "The render pipeline completed $completedCount of ${spec.totalFrames} unique frames."
        }
        return completed?.let { frames ->
            List(spec.totalFrames) { index ->
                requireNotNull(frames[index]) { "Missing rendered frame $index." }
            }
        } ?: emptyList()
    }

    fun release() {
        if (!prepared) return
        checkPrepared()
        try {
            calligraphyEngine.release()
        } finally {
            try {
                frameEngine3D.release()
            } finally {
                try {
                    copyPass.release()
                } finally {
                    try {
                        mirrorPass.release()
                    } finally {
                        readback.release()
                        prepared = false
                    }
                }
            }
        }
    }

    /**
     * Flips the detached PBO result in place. Reusing one scanline scratch
     * buffer avoids allocating a second 409,600-byte array for every frame.
     */
    private fun flipRowsToTopDown(pixels: ByteArray): ByteArray {
        require(pixels.size == spec.frameByteCountRgba) {
            "Unexpected PBO byte count: ${pixels.size}."
        }
        val rowBytes = spec.sizePx * 4
        val lastRow = spec.sizePx - 1
        for (row in 0 until spec.sizePx / 2) {
            val topOffset = row * rowBytes
            val bottomOffset = (lastRow - row) * rowBytes
            System.arraycopy(pixels, topOffset, rowScratch, 0, rowBytes)
            System.arraycopy(pixels, bottomOffset, pixels, topOffset, rowBytes)
            System.arraycopy(rowScratch, 0, pixels, bottomOffset, rowBytes)
        }
        return pixels
    }

    private fun checkPrepared() {
        check(prepared) { "QIF render pipeline is not prepared." }
        checkCurrentGlThread()
    }

    private fun checkCurrentGlThread() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGL ES context is required."
        }
    }
}
