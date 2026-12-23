package com.yourapp.gifmaker.engine.opengl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns an EGL14 ES3 pbuffer context on a dedicated HandlerThread.
 * Every GL resource must be created, used and destroyed inside execute().
 * The context is never made current on the Compose/UI thread.
 */
class EglOffscreenThread(
    private val width: Int = QifRenderSpec.DEFAULT.sizePx,
    private val height: Int = QifRenderSpec.DEFAULT.sizePx,
    threadName: String = "QifEglRenderer"
) : Closeable {
    private val thread = HandlerThread(threadName)
    private lateinit var handler: Handler
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    @Synchronized
    fun start() {
        check(!closed.get()) { "EGL executor is closed." }
        if (!started.compareAndSet(false, true)) return
        thread.start()
        handler = Handler(thread.looper)

        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        val posted = handler.post {
            try {
                initializeEgl()
            } catch (error: Throwable) {
                failure = error
            } finally {
                latch.countDown()
            }
        }
        if (!posted) {
            close()
            throw IllegalStateException("Unable to post EGL initialization.")
        }

        val initialized = try {
            latch.await(15, TimeUnit.SECONDS)
        } catch (interrupted: InterruptedException) {
            close()
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while creating the EGL context.", interrupted)
        }
        if (!initialized) {
            // Do not leave a HandlerThread alive when initialization stalls.
            // close() queues cleanup behind any initialization already in flight.
            close()
            throw IllegalStateException("Timed out creating the EGL context.")
        }
        failure?.let {
            close()
            throw IllegalStateException("EGL ES 3 initialization failed.", it)
        }
    }

    @Synchronized
    fun <T> execute(block: () -> T): CompletableFuture<T> {
        check(started.get() && !closed.get()) { "Start EGL executor before submitting work." }
        val result = CompletableFuture<T>()
        val accepted = handler.post {
            try {
                check(EGL14.eglGetCurrentContext() == context) {
                    "EGL context is not current on its owner thread."
                }
                result.complete(block())
            } catch (error: Throwable) {
                result.completeExceptionally(error)
            }
        }
        if (!accepted) result.completeExceptionally(IllegalStateException("EGL thread rejected work."))
        return result
    }

    private fun initializeEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { eglError("eglGetDisplay") }

        val versions = IntArray(2)
        check(EGL14.eglInitialize(display, versions, 0, versions, 1)) { eglError("eglInitialize") }

        val configAttributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            eglError("eglChooseConfig(ES3)")
        }
        val config = requireNotNull(configs[0]) { "No EGL ES3 config was returned." }

        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE),
            0
        )
        check(context != EGL14.EGL_NO_CONTEXT) { eglError("eglCreateContext(ES3)") }

        surface = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE),
            0
        )
        check(surface != EGL14.EGL_NO_SURFACE) { eglError("eglCreatePbufferSurface") }
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { eglError("eglMakeCurrent") }
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (!started.get()) return

        val cleanup = {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    display,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            surface = EGL14.EGL_NO_SURFACE
            context = EGL14.EGL_NO_CONTEXT
            display = EGL14.EGL_NO_DISPLAY
        }
        var interrupted = false
        if (Thread.currentThread() === thread) {
            cleanup()
        } else {
            val latch = CountDownLatch(1)
            if (handler.post {
                try { cleanup() } finally { latch.countDown() }
            }) {
                try {
                    latch.await(10, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        }

        // Always stop the executor, even if the caller is interrupted while
        // waiting for EGL teardown. Otherwise a failed close can leak a thread.
        thread.quitSafely()
        if (Thread.currentThread() !== thread) {
            try {
                thread.join(10_000)
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private fun eglError(operation: String): String =
        "$operation failed: EGL error 0x${Integer.toHexString(EGL14.eglGetError())}"

    private companion object {
        // EGL_OPENGL_ES3_BIT_KHR from EGL_KHR_create_context.
        const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
    }
}
