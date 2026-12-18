package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30

/**
 * Two RGBA8 texture-backed FBOs for ping-pong post-processing.
 * Construct, bind, swap and release only while the same EGL context is current.
 */
class GlFramebufferPair(
    private val width: Int = QifRenderSpec.DEFAULT.sizePx,
    private val height: Int = QifRenderSpec.DEFAULT.sizePx
) {
    data class Target(val framebufferId: Int, val textureId: Int)

    private val targets = arrayOf(Target(0, 0), Target(0, 0))
    private val depthRenderbuffers = IntArray(2)
    private var writeIndex = 0
    private var initialized = false
    private var ownerThreadId: Long? = null

    fun initialize() {
        check(!initialized)
        checkCurrentContext()
        ownerThreadId = Thread.currentThread().id

        try {
            for (index in targets.indices) {
                val texture = IntArray(1)
                val framebuffer = IntArray(1)
                GLES30.glGenTextures(1, texture, 0)
                GLES30.glGenFramebuffers(1, framebuffer, 0)
                check(texture[0] != 0 && framebuffer[0] != 0) {
                    "Failed to allocate ping-pong target $index."
                }

                targets[index] = Target(framebuffer[0], texture[0])
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D,
                    0,
                    GLES30.GL_RGBA8,
                    width,
                    height,
                    0,
                    GLES30.GL_RGBA,
                    GLES30.GL_UNSIGNED_BYTE,
                    null
                )

                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer[0])
                GLES30.glFramebufferTexture2D(
                    GLES30.GL_FRAMEBUFFER,
                    GLES30.GL_COLOR_ATTACHMENT0,
                    GLES30.GL_TEXTURE_2D,
                    texture[0],
                    0
                )
                val depth = IntArray(1)
                GLES30.glGenRenderbuffers(1, depth, 0)
                check(depth[0] != 0) { "Failed to allocate depth renderbuffer $index." }
                depthRenderbuffers[index] = depth[0]
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, depth[0])
                GLES30.glRenderbufferStorage(
                    GLES30.GL_RENDERBUFFER,
                    GLES30.GL_DEPTH_COMPONENT16,
                    width,
                    height
                )
                GLES30.glFramebufferRenderbuffer(
                    GLES30.GL_FRAMEBUFFER,
                    GLES30.GL_DEPTH_ATTACHMENT,
                    GLES30.GL_RENDERBUFFER,
                    depth[0]
                )
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, 0)
                val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
                check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
                    "FBO $index is incomplete: 0x${Integer.toHexString(status)}."
                }
                checkNoGlError("FBO allocation $index")
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            initialized = true
        } catch (error: Throwable) {
            releaseAllocatedTargets()
            throw error
        }
    }

    /** Bind the current write target before a full-screen pass. */
    fun bindWriteTarget(): Target {
        checkReady()
        val target = targets[writeIndex]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebufferId)
        GLES30.glViewport(0, 0, width, height)
        return target
    }

    /** The texture produced by the most recently completed pass. */
    fun currentTextureId(): Int {
        checkReady()
        return targets[1 - writeIndex].textureId
    }

    /** Framebuffer containing the last completed pass; suitable for glReadPixels. */
    fun currentFramebufferId(): Int {
        checkReady()
        return targets[1 - writeIndex].framebufferId
    }

    /** Swap only after a pass has finished writing its target. */
    fun swap() {
        checkReady()
        writeIndex = 1 - writeIndex
    }

    fun bindDefaultFramebuffer() {
        checkReady()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    fun release() {
        if (!initialized && targets.all { it.framebufferId == 0 && it.textureId == 0 }) return
        checkCurrentContext()
        checkOwnerThread()
        releaseAllocatedTargets()
        initialized = false
        ownerThreadId = null
        writeIndex = 0
    }

    private fun releaseAllocatedTargets() {
        val framebuffers = targets.map { it.framebufferId }.filter { it != 0 }.toIntArray()
        val textures = targets.map { it.textureId }.filter { it != 0 }.toIntArray()
        if (framebuffers.isNotEmpty()) GLES30.glDeleteFramebuffers(framebuffers.size, framebuffers, 0)
        if (textures.isNotEmpty()) GLES30.glDeleteTextures(textures.size, textures, 0)
        val depths = depthRenderbuffers.filter { it != 0 }.toIntArray()
        if (depths.isNotEmpty()) GLES30.glDeleteRenderbuffers(depths.size, depths, 0)
        depthRenderbuffers.fill(0)
        for (i in targets.indices) targets[i] = Target(0, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun checkReady() {
        check(initialized) { "FBO pair is not initialized." }
        checkCurrentContext()
        checkOwnerThread()
    }

    private fun checkCurrentContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGLContext is required."
        }
    }

    private fun checkOwnerThread() {
        val expected = ownerThreadId
        check(expected == null || expected == Thread.currentThread().id) {
            "FBO resources must be used on their EGL owner thread."
        }
    }

    private fun checkNoGlError(operation: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) {
            "$operation failed with OpenGL error 0x${Integer.toHexString(error)}."
        }
    }
}
