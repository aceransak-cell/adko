package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.util.ArrayDeque

/**
 * Asynchronous pixel-pack readback.
 *
 * The caller must:
 * 1. Bind the completed 320x320 FBO.
 * 2. Call enqueueRead() on the GL thread.
 * 3. Poll the oldest slot with pollReady() on later GL frames.
 * 4. Consume/copy the returned bytes before returning to the GL loop.
 *
 * A fence is attached to every read. A slot is never mapped before its fence
 * signals. Mapping can still fail; callers must handle null without blocking.
 */
class OffscreenPboRing(
    private val spec: QifRenderSpec = QifRenderSpec.DEFAULT,
    private val slotCount: Int = 3
) {
    private data class Slot(
        var bufferId: Int = 0,
        var fence: Long = 0L,
        var frameIndex: Int = -1,
        var pending: Boolean = false
    )

    private val slots = Array(slotCount) { Slot() }
    private val pendingOrder = ArrayDeque<Int>()
    private var nextWriteIndex = 0
    private var initialized = false
    private var ownerThreadId: Long? = null

    init {
        require(slotCount >= 2) { "At least two PBO slots are required." }
    }

    fun initialize() {
        checkGlThreadAndContext()
        check(!initialized) { "PBO ring is already initialized." }
        ownerThreadId = Thread.currentThread().id

        val ids = IntArray(slotCount)
        try {
            GLES30.glGenBuffers(slotCount, ids, 0)
            checkNoGlError("glGenBuffers")
            for (i in ids.indices) {
                check(ids[i] != 0) { "OpenGL returned an invalid PBO id at slot $i." }
                slots[i].bufferId = ids[i]
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, ids[i])
                GLES30.glBufferData(
                    GLES30.GL_PIXEL_PACK_BUFFER,
                    spec.frameByteCountRgba,
                    null,
                    GLES30.GL_STREAM_READ
                )
                checkNoGlError("glBufferData(PBO slot $i)")
            }
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            initialized = true
        } catch (error: Throwable) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            ids.filter { it != 0 }.toIntArray().let {
                if (it.isNotEmpty()) GLES30.glDeleteBuffers(it.size, it, 0)
            }
            slots.forEach { it.bufferId = 0 }
            ownerThreadId = null
            throw error
        }
    }

    /**
     * Queues a readback without mapping or waiting. Returns false when all
     * slots are still in flight; dropping a frame is safer than overwriting
     * a buffer that the GPU may still be writing.
     */
    fun enqueueRead(frameIndex: Int): Boolean {
        checkReady()
        require(frameIndex >= 0)
        val slotIndex = findFreeSlot() ?: return false
        val slot = slots[slotIndex]

        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, slot.bufferId)
        GLES30.glReadPixels(
            0,
            0,
            spec.sizePx,
            spec.sizePx,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            0
        )
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        checkNoGlError("glReadPixels(PBO)")

        val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        check(fence != 0L) { "glFenceSync failed for frame $frameIndex." }
        // A pbuffer has no swap operation to flush the command stream for us.
        GLES30.glFlush()
        slot.fence = fence
        slot.frameIndex = frameIndex
        slot.pending = true
        pendingOrder.addLast(slotIndex)
        nextWriteIndex = (slotIndex + 1) % slotCount
        return true
    }

    /**
     * Returns the oldest completed frame, null when no frame is ready.
     * The returned buffer is a detached heap copy and remains valid after
     * this method returns. No GPU wait is issued.
     */
    fun pollReady(): Pair<Int, ByteArray>? {
        checkReady()
        val slotIndex = pendingOrder.peekFirst() ?: return null
        val slot = slots[slotIndex]
        val waitResult = GLES30.glClientWaitSync(slot.fence, 0, 0L)

        when (waitResult) {
            GLES30.GL_TIMEOUT_EXPIRED -> return null
            GLES30.GL_ALREADY_SIGNALED,
            GLES30.GL_CONDITION_SATISFIED -> Unit
            GLES30.GL_WAIT_FAILED -> {
                retireSlot(slotIndex)
                throw IllegalStateException("GPU fence wait failed for frame ${slot.frameIndex}.")
            }
            else -> {
                retireSlot(slotIndex)
                throw IllegalStateException("Unexpected GPU fence status: $waitResult")
            }
        }

        // Allocate the final heap frame before mapping. The old implementation
        // allocated a new direct buffer here and copied it again into a ByteArray
        // in QifRenderPipeline, retaining avoidable native-memory pressure.
        val copy = ByteArray(spec.frameByteCountRgba)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, slot.bufferId)
        val mapped = GLES30.glMapBufferRange(
            GLES30.GL_PIXEL_PACK_BUFFER,
            0,
            spec.frameByteCountRgba,
            GLES30.GL_MAP_READ_BIT
        ) as? ByteBuffer

        if (mapped == null) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            retireSlot(slotIndex)
            throw IllegalStateException("PBO mapping returned null for frame ${slot.frameIndex}.")
        }

        var readFailure: Throwable? = null
        try {
            mapped.position(0)
            mapped.get(copy)
        } catch (error: Throwable) {
            readFailure = error
        }
        val unmapped = GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)

        val frameIndex = slot.frameIndex
        retireSlot(slotIndex)
        readFailure?.let { throw it }
        check(unmapped) { "PBO contents became invalid while reading frame $frameIndex." }
        return frameIndex to copy
    }

    private fun findFreeSlot(): Int? {
        for (offset in 0 until slotCount) {
            val index = (nextWriteIndex + offset) % slotCount
            if (!slots[index].pending) return index
        }
        return null
    }

    private fun retireSlot(index: Int) {
        val slot = slots[index]
        if (slot.fence != 0L) {
            GLES30.glDeleteSync(slot.fence)
            slot.fence = 0L
        }
        if (pendingOrder.peekFirst() == index) pendingOrder.removeFirst()
        else pendingOrder.remove(index)
        slot.pending = false
        slot.frameIndex = -1
    }

    fun release() {
        if (!initialized) return
        checkGlThreadAndContext()
        slots.forEach { slot ->
            if (slot.fence != 0L) {
                GLES30.glDeleteSync(slot.fence)
                slot.fence = 0L
            }
        }
        val ids = slots.map { it.bufferId }.filter { it != 0 }.toIntArray()
        if (ids.isNotEmpty()) GLES30.glDeleteBuffers(ids.size, ids, 0)
        slots.forEach {
            it.bufferId = 0
            it.pending = false
            it.frameIndex = -1
        }
        pendingOrder.clear()
        nextWriteIndex = 0
        initialized = false
        ownerThreadId = null
    }

    private fun checkReady() {
        check(initialized) { "PBO ring must be initialized first." }
        checkGlThreadAndContext()
    }

    private fun checkGlThreadAndContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGL context is required."
        }
        val expectedThread = ownerThreadId
        check(expectedThread == null || expectedThread == Thread.currentThread().id) {
            "PBO resources must be used on their EGL owner thread."
        }
    }

    private fun checkNoGlError(operation: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) {
            "$operation failed with OpenGL error 0x${Integer.toHexString(error)}."
        }
    }
}
