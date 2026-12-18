package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30
import java.nio.ByteBuffer

/**
 * Owns the ping-pong FBO pair and the asynchronous PBO queue under one
 * current EGLContext. This is the bridge between offscreen rendering and
 * the CPU-side GIF encoder.
 *
 * The class does not create an EGLContext: Android's GLSurfaceView.Renderer
 * (or another EGL owner) must make the context current before every call.
 */
class GlOffscreenReadbackPipeline(
    private val spec: QifRenderSpec = QifRenderSpec.DEFAULT,
    pboSlotCount: Int = 3
) {
    private val targets = GlFramebufferPair(spec.sizePx, spec.sizePx)
    private val readback = OffscreenPboRing(spec, pboSlotCount)
    private var initialized = false
    private var ownerThreadId: Long? = null

    fun initialize() {
        check(!initialized)
        checkCurrentContext()
        ownerThreadId = Thread.currentThread().id
        try {
            targets.initialize()
            readback.initialize()
            initialized = true
        } catch (error: Throwable) {
            runCatching { readback.release() }
            runCatching { targets.release() }
            ownerThreadId = null
            throw error
        }
    }

    /** Bind the next ping-pong target before running a shader or 3D pass. */
    fun beginPass(): GlFramebufferPair.Target {
        checkReady()
        return targets.bindWriteTarget()
    }

    /** Call exactly once after the pass has completed all its draw calls. */
    fun endPass() {
        checkReady()
        targets.swap()
    }

    /** Texture output from the most recently completed pass. */
    fun completedTextureId(): Int {
        checkReady()
        return targets.currentTextureId()
    }

    /**
     * Queue readback from the latest completed FBO. Returns false if all PBO
     * slots are still occupied; caller should poll and retry, not overwrite.
     */
    fun queueCompletedFrame(frameIndex: Int): Boolean {
        checkReady()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targets.currentFramebufferId())
        return try {
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            readback.enqueueRead(frameIndex)
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }
    }

    /** Non-blocking; call on later render-loop iterations until all frames drain. */
    fun pollCompletedFrame(): Pair<Int, ByteBuffer>? {
        checkReady()
        return readback.pollReady()
    }

    fun release() {
        if (!initialized) return
        checkReady()
        readback.release()
        targets.release()
        initialized = false
        ownerThreadId = null
    }

    private fun checkReady() {
        check(initialized) { "Offscreen readback pipeline is not initialized." }
        checkCurrentContext()
        check(ownerThreadId == Thread.currentThread().id) {
            "Offscreen pipeline must be used on its EGL owner thread."
        }
    }

    private fun checkCurrentContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGLContext is required."
        }
    }
}
