package com.yourapp.gifmaker.engine.export

import android.graphics.Bitmap
import com.yourapp.gifmaker.engine.opengl.EglOffscreenThread
import com.yourapp.gifmaker.engine.opengl.GlesBitmapTextureUploader
import com.yourapp.gifmaker.engine.opengl.QifGlesPipelineFactory
import com.yourapp.gifmaker.engine.opengl.QifRenderPipeline
import com.yourapp.gifmaker.engine.opengl.QifRenderSpec
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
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
    },
    private val temporaryDirectory: File = File(System.getProperty("java.io.tmpdir") ?: ".")
) : Closeable {
    private val prepared = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val eglStarted = AtomicBoolean(false)
    private val ownedTextureIds = ConcurrentHashMap.newKeySet<Int>()

    private fun startEgl() {
        if (eglStarted.compareAndSet(false, true)) {
            try {
                eglThread.start()
            } catch (error: Throwable) {
                eglStarted.set(false)
                throw error
            }
        }
    }

    /**
     * Uploads a source/environment/mask Bitmap into this coordinator's EGL context.
     * The returned texture is owned by the coordinator and deleted during close().
     */
    fun uploadBitmap(bitmap: Bitmap, generateMipmaps: Boolean = false): CompletableFuture<Int> {
        check(!closed.get()) { "Export coordinator is closed." }
        return CompletableFuture.supplyAsync({ startEgl() }, encoderExecutor).thenCompose {
            eglThread.execute {
                GlesBitmapTextureUploader.upload(bitmap, generateMipmaps).also {
                    ownedTextureIds.add(it)
                }
            }
        }
    }

    fun deleteTexture(textureId: Int): CompletableFuture<Unit> {
        check(!closed.get()) { "Export coordinator is closed." }
        check(eglStarted.get()) { "Start the EGL session before deleting textures." }
        return eglThread.execute {
            if (ownedTextureIds.remove(textureId)) GlesBitmapTextureUploader.delete(textureId)
            Unit
        }
    }

    fun prepare(environmentTextureId: Int, innerMaskTextureId: Int): CompletableFuture<Unit> {
        check(!closed.get()) { "Export coordinator is closed." }
        return CompletableFuture.supplyAsync({
            startEgl()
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
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float = { _, _ -> 6f / 160f },
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> },
        sourceTextureProvider: ((frameIndex: Int, timeSeconds: Float) -> Int)? = null
    ): CompletableFuture<SmartGifExportResult> {
        check(!closed.get()) { "Export coordinator is closed." }
        check(prepared.get()) { "Call prepare() before renderAndEncode()." }

        // A seekable temporary spool keeps the 60 RGBA frames off the Java heap.
        // Frames may complete out of order from the PBO ring, so each is written
        // at its deterministic frame offset rather than appended blindly.
        return CompletableFuture.supplyAsync({
            check(temporaryDirectory.exists() || temporaryDirectory.mkdirs()) {
                "Unable to create the temporary export directory."
            }
            check(temporaryDirectory.isDirectory && temporaryDirectory.canWrite()) {
                "The temporary export directory is not writable."
            }
            File.createTempFile("adko-qif-frames-", ".rgba", temporaryDirectory)
        }, encoderExecutor).thenCompose { frameFile ->
            val frameBytes = QifRenderSpec.DEFAULT.frameByteCountRgba
            val renderFuture = try {
                eglThread.execute {
                    RandomAccessFile(frameFile, "rw").use { spool ->
                        spool.setLength(frameBytes.toLong() * QifRenderSpec.DEFAULT.totalFrames)
                        renderPipeline.renderSequenceTo(
                            sourceTextureId = sourceTextureId,
                            sourceWidth = sourceWidth,
                            sourceHeight = sourceHeight,
                            thicknessRatioProvider = thicknessRatioProvider,
                            onFrameRgbaReady = { frameIndex, rgba ->
                                require(rgba.size == frameBytes) {
                                    "Rendered frame $frameIndex has an invalid byte count."
                                }
                                spool.seek(frameIndex.toLong() * frameBytes)
                                spool.write(rgba)
                            },
                            onProgress = onProgress,
                            sourceTextureProvider = sourceTextureProvider
                        )
                    }
                }
            } catch (error: Throwable) {
                frameFile.delete()
                throw error
            }

            renderFuture.thenApplyAsync({
                val verticalWings = sourceHeight > sourceWidth
                val aspect = sourceWidth.toFloat() / sourceHeight.toFloat()
                val coreHalf = if (verticalWings) {
                    (0.5f * minOf(aspect, 1f)).coerceIn(0.15f, 0.5f)
                } else {
                    (0.5f / aspect).coerceIn(0.15f, 0.5f)
                }
                RandomAccessFile(frameFile, "r").use { spool ->
                    gifExporter.exportWithinBudget(
                        frameCount = QifRenderSpec.DEFAULT.totalFrames,
                        frameProvider = { frameIndex ->
                            val rgba = ByteArray(frameBytes)
                            spool.seek(frameIndex.toLong() * frameBytes)
                            spool.readFully(rgba)
                            rgba
                        },
                        wingVerticalAxis = verticalWings,
                        wingCoreHalfExtent = coreHalf
                    )
                }
            }, encoderExecutor).whenComplete { _, _ ->
                if (frameFile.exists()) frameFile.delete()
            }
        }
    }

    /**
     * Renders a disk-backed frame provider without materializing a Bitmap list.
     * Each provider result is caller-owned and is recycled immediately after its
     * pixels have been uploaded into the reusable EGL texture.
     */
    fun renderFrameProviderAndEncode(
        frameCount: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceFrameProvider: (frameIndex: Int) -> Bitmap,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float = { _, _ -> 6f / 160f },
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> }
    ): CompletableFuture<SmartGifExportResult> {
        check(!closed.get()) { "Export coordinator is closed." }
        check(prepared.get()) { "Call prepare() before rendering Bitmap frames." }
        require(frameCount == QifRenderSpec.DEFAULT.totalFrames) {
            "Exactly ${QifRenderSpec.DEFAULT.totalFrames} source frames are required."
        }
        require(sourceWidth > 0 && sourceHeight > 0)

        val first = sourceFrameProvider(0)
        val upload = try {
            require(!first.isRecycled && first.width == sourceWidth && first.height == sourceHeight) {
                "The first source Bitmap has invalid dimensions."
            }
            uploadBitmap(first)
        } catch (error: Throwable) {
            if (!first.isRecycled) first.recycle()
            throw error
        }

        return upload.whenComplete { _, _ ->
            if (!first.isRecycled) first.recycle()
        }.thenCompose { textureId ->
            renderAndEncode(
                sourceTextureId = textureId,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                thicknessRatioProvider = thicknessRatioProvider,
                onProgress = onProgress,
                sourceTextureProvider = { frameIndex, _ ->
                    val frame = sourceFrameProvider(frameIndex)
                    try {
                        require(!frame.isRecycled && frame.width == sourceWidth && frame.height == sourceHeight) {
                            "Source frame $frameIndex has invalid dimensions."
                        }
                        GlesBitmapTextureUploader.update(textureId, frame, sourceWidth, sourceHeight)
                        textureId
                    } finally {
                        if (!frame.isRecycled) frame.recycle()
                    }
                }
            )
        }
    }

    /**
     * Renders a changing 60-frame Bitmap sequence through one reusable GL texture.
     * The caller must keep all source Bitmaps alive and unrecycled until completion.
     */
    fun renderBitmapsAndEncode(
        sourceFrames: List<Bitmap>,
        thicknessRatioProvider: (frameIndex: Int, timeSeconds: Float) -> Float = { _, _ -> 6f / 160f },
        onProgress: (completedFrames: Int, totalFrames: Int) -> Unit = { _, _ -> }
    ): CompletableFuture<SmartGifExportResult> {
        check(!closed.get()) { "Export coordinator is closed." }
        check(prepared.get()) { "Call prepare() before rendering Bitmap frames." }
        check(sourceFrames.size == QifRenderSpec.DEFAULT.totalFrames) {
            "Exactly ${QifRenderSpec.DEFAULT.totalFrames} source frames are required."
        }
        val first = sourceFrames.first()
        require(!first.isRecycled && first.width > 0 && first.height > 0)
        require(sourceFrames.all {
            !it.isRecycled && it.width == first.width && it.height == first.height
        }) { "All source Bitmaps must be valid and have identical dimensions." }

        return uploadBitmap(first).thenCompose { reusableTextureId ->
            renderAndEncode(
                sourceTextureId = reusableTextureId,
                sourceWidth = first.width,
                sourceHeight = first.height,
                thicknessRatioProvider = thicknessRatioProvider,
                onProgress = onProgress,
                sourceTextureProvider = { frameIndex, _ ->
                    GlesBitmapTextureUploader.update(
                        reusableTextureId,
                        sourceFrames[frameIndex],
                        first.width,
                        first.height
                    )
                    reusableTextureId
                }
            )
        }
    }

    /**
     * Wait for in-flight work before closing. Callers should still await the
     * returned renderAndEncode future so failures are observed by the UI.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            if (eglStarted.get()) {
                eglThread.execute {
                    if (prepared.getAndSet(false)) renderPipeline.release()
                    ownedTextureIds.toList().forEach { textureId ->
                        GlesBitmapTextureUploader.delete(textureId)
                        ownedTextureIds.remove(textureId)
                    }
                }.get(15, TimeUnit.SECONDS)
            }
        } finally {
            encoderExecutor.shutdown()
            try {
                if (!encoderExecutor.awaitTermination(30, TimeUnit.SECONDS)) {
                    encoderExecutor.shutdownNow()
                }
            } finally {
                eglThread.close()
            }
        }
    }

    companion object {
        /** Creates the production GLES pipeline with the concrete 3D/glyph engines. */
        fun createGles(
            spec: QifRenderSpec = QifRenderSpec.DEFAULT,
            calligraphyBitmap: Bitmap? = null,
            calligraphyOffsetXPx: Float = 0f,
            calligraphyOffsetYPx: Float = 0f,
            calligraphyRotationDegrees: Float = 0f,
            calligraphyScale: Float = 1f,
            paletteArgb: IntArray = intArrayOf(
                0xFF252A31.toInt(), 0xFF77818C.toInt(),
                0xFFE6EBF0.toInt(), 0xFFFFFFFF.toInt()
            ),
            metallic: Float = 0.92f,
            roughness: Float = 0.22f,
            specularIntensity: Float = 0.9f,
            proceduralRecipeId: Int = 0,
            temporaryDirectory: File = File(System.getProperty("java.io.tmpdir") ?: ".")
        ): QifExportCoordinator {
            val egl = EglOffscreenThread(spec.sizePx, spec.sizePx)
            val pipeline = QifGlesPipelineFactory.create(
                spec = spec,
                calligraphyBitmap = calligraphyBitmap,
                calligraphyOffsetXPx = calligraphyOffsetXPx,
                calligraphyOffsetYPx = calligraphyOffsetYPx,
                calligraphyRotationDegrees = calligraphyRotationDegrees,
                calligraphyScale = calligraphyScale,
                paletteArgb = paletteArgb,
                metallic = metallic,
                roughness = roughness,
                specularIntensity = specularIntensity,
                proceduralRecipeId = proceduralRecipeId
            )
            return QifExportCoordinator(egl, pipeline, temporaryDirectory = temporaryDirectory)
        }
    }
}
