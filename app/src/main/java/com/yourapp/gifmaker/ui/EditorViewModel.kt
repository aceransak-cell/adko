package com.yourapp.gifmaker.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yourapp.gifmaker.engine.calligraphy.CalligraphyImporter
import com.yourapp.gifmaker.engine.calligraphy.CalligraphyColorizer
import com.yourapp.gifmaker.engine.calligraphy.FrameMotionEngine
import com.yourapp.gifmaker.engine.export.MediaStoreSaver
import com.yourapp.gifmaker.engine.export.QifExportCoordinator
import com.yourapp.gifmaker.engine.pipeline.BatchRenderManager
import com.yourapp.gifmaker.engine.pipeline.FrameLayerComposer
import com.yourapp.gifmaker.engine.pipeline.FileBackedVideoFrameSource
import com.yourapp.gifmaker.engine.pipeline.VideoFrameExtractor
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.model.ChromeFinishMode
import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.FrameStyle
import com.yourapp.gifmaker.model.MirrorMode
import com.yourapp.gifmaker.model.RenderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var sourceFrames: List<Bitmap> = emptyList()
    private var videoFrameSource: FileBackedVideoFrameSource? = null
    private var exportJob: Job? = null
    private var previewPlaybackJob: Job? = null
    private var previewRenderJob: Job? = null
    @Volatile private var previewRequestGeneration: Long = 0L

    // A small access-ordered cache avoids retaining all 60 stylized frames.
    // Four 210x210 ARGB_8888 entries stay below roughly 0.7 MiB.
    // The cache owns these bitmaps; FrameLayerComposer only borrows them.
    private val calligraphyCacheLimit = 4
    private var cachedCalligraphySignature: String = ""
    private val stylizedCalligraphyCache = LinkedHashMap<Int, Bitmap>(8, 0.75f, true)

    private fun calligraphyCacheSignature(state: EditorUiState, palette: IntArray): String {
        val bitmap = state.calligraphyBitmap
        val identity = if (bitmap == null || bitmap.isRecycled) "none"
            else "${System.identityHashCode(bitmap)}:${bitmap.width}x${bitmap.height}"
        return listOf(
            identity,
            state.baseColorArgb,
            state.gradientColorCount,
            state.metallic.toBits(),
            state.roughness.toBits(),
            state.specularIntensity.toBits(),
            state.applySmartGradientToCalligraphy,
            state.applyChromeSheenToCalligraphy,
            state.applyLiquidToCalligraphy,
            state.enableLiquidMetalBand,
            state.frameMotionPreset.name,
            state.chromeFinishMode.name,
            state.calligraphyEngraved,
            state.frameCount,
            state.bezelThicknessPx.toBits(),
            state.bezelBaseAngleDeg.toBits(),
            palette.contentHashCode()
        ).joinToString("|")
    }

    @Synchronized
    private fun clearStylizedCalligraphyCache() {
        stylizedCalligraphyCache.values.forEach { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        stylizedCalligraphyCache.clear()
        cachedCalligraphySignature = ""
    }

    @Synchronized
    private fun getOrBuildStylizedCalligraphy(
        state: EditorUiState,
        frameIndex: Int,
        palette: IntArray
    ): Bitmap? {
        val source = state.calligraphyBitmap ?: return null
        if (source.isRecycled) return null

        val signature = calligraphyCacheSignature(state, palette)
        if (signature != cachedCalligraphySignature) {
            clearStylizedCalligraphyCache()
            cachedCalligraphySignature = signature
        }

        val safeTotal = state.frameCount.coerceAtLeast(1)
        val index = frameIndex.coerceIn(0, safeTotal - 1)
        stylizedCalligraphyCache[index]?.let { cached ->
            if (!cached.isRecycled) {
                // Return a short-lived draw copy so cache invalidation can never recycle
                // a bitmap that FrameLayerComposer is currently using.
                return cached.copy(Bitmap.Config.ARGB_8888, false)
            }
        }

        val motion = FrameMotionEngine.evaluate(
            frameIndex = index,
            totalFrames = safeTotal,
            preset = state.frameMotionPreset,
            baseThicknessPx = state.bezelThicknessPx,
            baseAngleDeg = state.bezelBaseAngleDeg
        )
        val uniforms = ShaderUniforms(
            width = RenderConfig.CANVAS_SIZE.toFloat(),
            height = RenderConfig.CANVAS_SIZE.toFloat(),
            centerX = RenderConfig.CENTER_X,
            centerY = RenderConfig.CENTER_Y,
            outerRadius = RenderConfig.OUTER_RADIUS,
            thicknessPx = motion.effectiveThicknessPx,
            progress = index.toFloat() / safeTotal.toFloat(),
            lightAngleRad = motion.lightAngleRad,
            metallic = state.metallic,
            roughness = state.roughness,
            specularIntensity = (state.specularIntensity * motion.specularBoost).coerceIn(0f, 1f),
            liquidFlowSpeed = motion.liquidSpeedMultiplier,
            palette = palette,
            chromeFinishMode = state.chromeFinishMode,
            calligraphyEngraved = state.calligraphyEngraved
        )
        val styled = CalligraphyColorizer.stylize(
            calligraphySource = source,
            uniforms = uniforms,
            applySmartGradient = state.applySmartGradientToCalligraphy,
            applyChromeSheen = state.applyChromeSheenToCalligraphy,
            applyLiquidReflection = state.applyLiquidToCalligraphy && state.enableLiquidMetalBand
        )
        stylizedCalligraphyCache[index] = styled
        while (stylizedCalligraphyCache.size > calligraphyCacheLimit) {
            val eldest = stylizedCalligraphyCache.entries.iterator()
            if (!eldest.hasNext()) break
            val evicted = eldest.next().value
            eldest.remove()
            if (!evicted.isRecycled) evicted.recycle()
        }
        return styled.copy(Bitmap.Config.ARGB_8888, false)
    }

    init {
        val defaultFrame = Bitmap.createBitmap(
            RenderConfig.CANVAS_SIZE,
            RenderConfig.CANVAS_SIZE,
            Bitmap.Config.ARGB_8888
        ).apply { eraseColor(Color.rgb(22, 26, 36)) }
        sourceFrames = listOf(defaultFrame)
        refreshSinglePreview(frameIndex = 0)
    }

    fun onMediaPicked(uri: Uri, isVideo: Boolean) {
        stopPreviewPlayback()
        if (_uiState.value.isRendering) return

        val requestState = _uiState.value
        _uiState.update {
            it.copy(
                selectedMediaUri = uri,
                isRendering = true,
                progressText = if (isVideo) {
                    "جاري استخراج ${requestState.frameCount} إطاراً من الفيديو..."
                } else {
                    "جاري تجهيز الصورة..."
                },
                statusMessage = null
            )
        }

        viewModelScope.launch {
            var pendingExtractedFrames: List<Bitmap>? = null
            var pendingVideoSource: FileBackedVideoFrameSource? = null
            try {
                val extracted = withContext(Dispatchers.IO) {
                    val frames = if (isVideo) {
                        pendingVideoSource = VideoFrameExtractor.extractVideoFrameSource(
                            context = getApplication<Application>(),
                            videoUri = uri,
                            cacheDirectory = getApplication<Application>().cacheDir,
                            startTimeMs = requestState.videoStartTimeMs,
                            frameCount = requestState.frameCount,
                            fps = requestState.fps,
                            onProgress = { current, total ->
                                _uiState.update {
                                    it.copy(progressText = "استخراج الإطار $current من $total...")
                                }
                            }
                        )
                        emptyList()
                    } else {
                        val bitmap = CalligraphyImporter.loadFromUri(
                            context = getApplication<Application>(),
                            uri = uri,
                            maxDim = RenderConfig.CANVAS_SIZE
                        ) ?: throw IllegalStateException("تعذرت قراءة الصورة المحددة.")

                        try {
                            VideoFrameExtractor.generateStaticImageFrames(
                                bitmap,
                                requestState.frameCount
                            )
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    }
                    // Capture ownership inside the IO block so cancellation
                    // during the dispatcher hand-off cannot orphan decoded frames.
                    pendingExtractedFrames = frames
                    frames
                }

                pendingExtractedFrames = extracted
                previewRenderJob?.cancelAndJoin()
                val oldFrames = sourceFrames
                val oldVideoSource = videoFrameSource
                sourceFrames = extracted
                videoFrameSource = pendingVideoSource
                pendingVideoSource = null
                pendingExtractedFrames = null
                BatchRenderManager.recycleFrames(oldFrames)
                oldVideoSource?.close()

                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "تم تحميل ${videoFrameSource?.frameCount ?: extracted.size} إطاراً بنجاح"
                    )
                }
                refreshSinglePreview(frameIndex = 0)
            } catch (cancelled: CancellationException) {
                _uiState.update {
                    it.copy(isRendering = false, progressText = "", statusMessage = "تم إلغاء استيراد الوسائط")
                }
                throw cancelled
            } catch (_: OutOfMemoryError) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "نفدت الذاكرة أثناء استيراد الوسائط. أغلق التطبيقات الأخرى وحاول مجدداً."
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "تعذر استيراد ${if (isVideo) "الفيديو" else "الصورة"}: ${error.localizedMessage ?: "خطأ غير معروف"}"
                    )
                }
            } finally {
                pendingExtractedFrames?.let { BatchRenderManager.recycleFrames(it) }
                pendingVideoSource?.close()
            }
        }
    }

    fun onCalligraphyPicked(uri: Uri) {
        stopPreviewPlayback()
        if (_uiState.value.isRendering) return

        _uiState.update {
            it.copy(
                isRendering = true,
                progressText = "جاري معالجة المخطوطة...",
                statusMessage = null
            )
        }

        viewModelScope.launch {
            var loaded: Bitmap? = null
            try {
                loaded = withContext(Dispatchers.IO) {
                    val decoded = CalligraphyImporter.loadFromUri(
                        context = getApplication<Application>(),
                        uri = uri,
                        maxDim = 210
                    )
                    // Keep a cleanup handle even if cancellation wins the
                    // dispatcher hand-off immediately after decoding returns.
                    loaded = decoded
                    decoded
                } ?: throw IllegalArgumentException("تعذر فك ترميز صورة المخطوطة أو أن الملف غير مدعوم.")

                if (loaded.isRecycled) {
                    throw IllegalStateException("تم تحرير صورة المخطوطة أثناء الاستيراد.")
                }

                // Re-check because another render/export request may have started
                // while the content resolver was decoding the selected URI.
                if (!_uiState.value.isRendering) {
                    throw CancellationException("تم إلغاء استيراد المخطوطة.")
                }

                clearStylizedCalligraphyCache()
                _uiState.update {
                    it.copy(
                        calligraphyBitmap = loaded,
                        isRendering = false,
                        progressText = "",
                        statusMessage = "تم استيراد المخطوطة بنجاح"
                    )
                }

                // The old bitmap may still be referenced by a Compose draw pass.
                // Do not recycle it here; allow it to become unreachable naturally.
                loaded = null

                try {
                    refreshSinglePreview(frameIndex = _uiState.value.previewFrameIndex)
                } catch (previewError: OutOfMemoryError) {
                    _uiState.update {
                        it.copy(statusMessage = "تم استيراد المخطوطة، لكن تعذّر تحديث المعاينة لنقص الذاكرة.")
                    }
                } catch (previewError: Exception) {
                    _uiState.update {
                        it.copy(statusMessage = "تم استيراد المخطوطة، لكن تعذّر تحديث المعاينة: ${previewError.localizedMessage ?: "خطأ غير معروف"}")
                    }
                }
            } catch (cancelled: CancellationException) {
                _uiState.update {
                    it.copy(isRendering = false, progressText = "", statusMessage = "تم إلغاء استيراد المخطوطة")
                }
                throw cancelled
            } catch (memoryError: OutOfMemoryError) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "نفدت الذاكرة أثناء استيراد المخطوطة. أغلق التطبيقات الأخرى وحاول مجدداً."
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "فشل استيراد المخطوطة: ${error.localizedMessage ?: error::class.simpleName ?: "خطأ غير معروف"}"
                    )
                }
            } finally {
                loaded?.let { bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
        }
    }

    fun setMirrorMode(mode: MirrorMode) {
        _uiState.update { it.copy(mirrorMode = mode) }
        refreshSinglePreview()
    }

    fun setChromeFinishMode(mode: ChromeFinishMode) {
        clearStylizedCalligraphyCache()
        _uiState.update { it.copy(chromeFinishMode = mode) }
        refreshSinglePreview(_uiState.value.previewFrameIndex)
    }

    fun setCalligraphyEngraved(enabled: Boolean) {
        clearStylizedCalligraphyCache()
        _uiState.update { it.copy(calligraphyEngraved = enabled) }
        refreshSinglePreview(_uiState.value.previewFrameIndex)
    }

    fun setProceduralRecipeId(recipeId: Int) {
        _uiState.update { it.copy(selectedProceduralRecipeId = recipeId.coerceIn(0, 99)) }
    }

    fun setFrameStyle(style: FrameStyle) {
        _uiState.update { it.copy(frameStyle = style) }
        refreshSinglePreview()
    }

    fun setFrameMotionPreset(preset: FrameMotionPreset) {
        _uiState.update { it.copy(frameMotionPreset = preset) }
        refreshSinglePreview()
    }

    fun setBezelThickness(thicknessPx: Float) {
        val clamped = thicknessPx.coerceIn(
            RenderConfig.MIN_BEZEL_THICKNESS,
            RenderConfig.MAX_BEZEL_THICKNESS
        )
        _uiState.update { it.copy(bezelThicknessPx = clamped) }
        refreshSinglePreview()
    }

    fun setBezelBaseAngle(angleDeg: Float) {
        _uiState.update { it.copy(bezelBaseAngleDeg = angleDeg) }
        refreshSinglePreview()
    }

    fun setBaseColor(colorArgb: Int) {
        _uiState.update { it.copy(baseColorArgb = colorArgb) }
        refreshSinglePreview(_uiState.value.previewFrameIndex)
    }

    fun setGradientColorCount(count: Int) {
        val valid = if (count == 7) 7 else 8
        _uiState.update { it.copy(gradientColorCount = valid) }
        refreshSinglePreview()
    }

    fun setMetallic(value: Float) {
        _uiState.update { it.copy(metallic = value.coerceIn(0f, 1f)) }
        refreshSinglePreview()
    }

    fun setSpecularIntensity(value: Float) {
        _uiState.update { it.copy(specularIntensity = value.coerceIn(0f, 1f)) }
        refreshSinglePreview()
    }

    fun setLiquidMetalBandEnabled(enabled: Boolean) {
        _uiState.update { it.copy(enableLiquidMetalBand = enabled) }
        refreshSinglePreview()
    }

    fun setCalligraphyMotion(preset: CalligraphyMotionPreset) {
        _uiState.update { it.copy(calligraphyMotionPreset = preset) }
        refreshSinglePreview()
    }

    fun setCalligraphyRotation(deg: Float) {
        _uiState.update { it.copy(calligraphyRotationDeg = deg) }
        refreshSinglePreview()
    }

    fun setCalligraphyScale(scale: Float) {
        _uiState.update { it.copy(calligraphyScale = scale.coerceIn(0.35f, 1.8f)) }
        refreshSinglePreview()
    }

    private val maxCalligraphyOffset = RenderConfig.OUTER_RADIUS * 0.65f

    fun setCalligraphyOffsetX(offsetX: Float) {
        val clampedX = offsetX.coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset)
        _uiState.update { it.copy(calligraphyOffsetX = clampedX) }
        refreshSinglePreview()
    }

    fun setCalligraphyOffsetY(offsetY: Float) {
        val clampedY = offsetY.coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset)
        _uiState.update { it.copy(calligraphyOffsetY = clampedY) }
        refreshSinglePreview()
    }

    fun nudgeCalligraphy(dx: Float, dy: Float) {
        _uiState.update { state ->
            state.copy(
                calligraphyOffsetX = (state.calligraphyOffsetX + dx)
                    .coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset),
                calligraphyOffsetY = (state.calligraphyOffsetY + dy)
                    .coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset)
            )
        }
        refreshSinglePreview()
    }

    fun setCalligraphyOffset(dx: Float, dy: Float) {
        _uiState.update {
            it.copy(
                calligraphyOffsetX = dx.coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset),
                calligraphyOffsetY = dy.coerceIn(-maxCalligraphyOffset, maxCalligraphyOffset)
            )
        }
        refreshSinglePreview()
    }

    /**
     * Schedules preview composition off the main thread. Each request invalidates
     * the previous generation; stale completed bitmaps are always recycled rather
     * than being published over a newer editor state.
     */
    fun refreshSinglePreview(frameIndex: Int = _uiState.value.previewFrameIndex) {
        requestPreview(frameIndex)
    }

    private fun requestPreview(frameIndex: Int): Job? {
        val state = _uiState.value
        val safeIndex = frameIndex.coerceIn(0, state.frameCount.coerceAtLeast(1) - 1)
        val sourceStore = videoFrameSource
        val source = sourceFrames.getOrNull(safeIndex) ?: sourceFrames.firstOrNull()
        if (sourceStore == null && source == null) return null
        val generation = ++previewRequestGeneration
        previewRenderJob?.cancel()

        val job = viewModelScope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            var rendered: Bitmap? = null
            try {
                val composeFrame: (Bitmap) -> Bitmap = { sourceBitmap ->
                    val palette = SmartGradientPalette.generate(
                        baseColor = state.baseColorArgb,
                        colorCount = state.gradientColorCount,
                        metallicBoost = state.metallic
                    )
                    val cachedCalligraphy = getOrBuildStylizedCalligraphy(state, safeIndex, palette)

                    try {
                        FrameLayerComposer.composeFrame(
                            FrameLayerComposer.ComposeRequest(
                                frameIndex = safeIndex,
                                totalFrames = state.frameCount,
                                baseMediaFrame = sourceBitmap,
                                mirrorMode = state.mirrorMode,
                                frameStyle = state.frameStyle,
                                frameMotionPreset = state.frameMotionPreset,
                                baseBezelThicknessPx = state.bezelThicknessPx,
                                baseBezelAngleDeg = state.bezelBaseAngleDeg,
                                calligraphyBitmap = state.calligraphyBitmap,
                                preStyledCalligraphyBitmap = cachedCalligraphy,
                                recyclePreStyledCalligraphyBitmap = cachedCalligraphy != null,
                                calligraphyMotionPreset = state.calligraphyMotionPreset,
                                calligraphyOffsetX = state.calligraphyOffsetX,
                                calligraphyOffsetY = state.calligraphyOffsetY,
                                calligraphyRotationDeg = state.calligraphyRotationDeg,
                                calligraphyScale = state.calligraphyScale,
                                applySmartGradientToCalligraphy = state.applySmartGradientToCalligraphy,
                                applyChromeSheenToCalligraphy = state.applyChromeSheenToCalligraphy,
                                applyLiquidToCalligraphy = state.applyLiquidToCalligraphy,
                                calligraphyEngraved = state.calligraphyEngraved,
                                chromeFinishMode = state.chromeFinishMode,
                                enableLiquidMetalBand = state.enableLiquidMetalBand,
                                palette = palette,
                                metallic = state.metallic,
                                roughness = state.roughness,
                                specularIntensity = state.specularIntensity
                            )
                    )
                    } finally {
                        cachedCalligraphy?.let { bitmap ->
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    }
                }
                rendered = sourceStore?.withFrame(safeIndex) { bitmap ->
                    composeFrame(bitmap)
                } ?: composeFrame(source!!)


                currentCoroutineContext().ensureActive()
                withContext(Dispatchers.Main.immediate) {
                    if (generation == previewRequestGeneration && !_uiState.value.isRendering) {
                        val old = _uiState.value.previewBitmap
                        _uiState.update { it.copy(previewBitmap = rendered, previewFrameIndex = safeIndex) }
                        if (old != null && old !== rendered && !old.isRecycled) old.recycle()
                        rendered = null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: OutOfMemoryError) {
                withContext(Dispatchers.Main.immediate) {
                    if (generation == previewRequestGeneration) {
                        _uiState.update { it.copy(statusMessage = "تعذّر إنشاء المعاينة لنقص الذاكرة.") }
                    }
                }
            } catch (error: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    if (generation == previewRequestGeneration) {
                        _uiState.update {
                            it.copy(statusMessage = "تعذّر تحديث المعاينة: ${error.localizedMessage ?: "خطأ غير معروف"}")
                        }
                    }
                }
            } finally {
                rendered?.let { if (!it.isRecycled) it.recycle() }
                if (previewRenderJob === currentCoroutineContext()[Job]) {
                    previewRenderJob = null
                }
            }
        }
        // Publish the job reference before it can complete, avoiding a fast
        // worker racing the assignment and leaving a stale completed job stored.
        previewRenderJob = job
        job.start()
        return job
    }

    fun togglePreviewPlayback() {
        if (_uiState.value.isPlayingPreview) stopPreviewPlayback() else startPreviewPlayback()
    }

    fun startPreviewPlayback() {
        if (_uiState.value.isRendering || _uiState.value.isPlayingPreview) return
        previewPlaybackJob?.cancel()
        _uiState.update { it.copy(isPlayingPreview = true) }

        previewPlaybackJob = viewModelScope.launch {
            val intervalNanos = 1_000_000_000L / _uiState.value.fps.coerceAtLeast(1).toLong()
            try {
                while (currentCoroutineContext().isActive && _uiState.value.isPlayingPreview) {
                    val tickStart = System.nanoTime()
                    val state = _uiState.value
                    val total = state.frameCount.coerceAtLeast(1)
                    val nextIndex = (state.previewFrameIndex + 1) % total
                    requestPreview(nextIndex)?.join()
                    val remainingNanos = (intervalNanos - (System.nanoTime() - tickStart)).coerceAtLeast(0L)
                    if (remainingNanos > 0L) delay((remainingNanos / 1_000_000L).coerceAtLeast(1L))
                }
            } finally {
                if (currentCoroutineContext()[Job] === previewPlaybackJob) {
                    previewPlaybackJob = null
                    _uiState.update { it.copy(isPlayingPreview = false) }
                }
            }
        }
    }

    fun stopPreviewPlayback() {
        previewPlaybackJob?.cancel()
        previewPlaybackJob = null
        if (_uiState.value.isPlayingPreview) {
            _uiState.update { it.copy(isPlayingPreview = false) }
        }
    }
    private fun buildMetalEnvironmentMap(palette: IntArray): Bitmap {
        val width = 256
        val height = 128
        val colors = palette.ifEmpty { intArrayOf(Color.DKGRAY, Color.GRAY, Color.LTGRAY, Color.WHITE) }
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val vertical = y.toFloat() / (height - 1).toFloat()
            val band = when {
                vertical < 0.16f -> 0.18f
                vertical < 0.23f -> 1.65f
                vertical < 0.47f -> 0.42f
                vertical < 0.54f -> 1.28f
                vertical < 0.82f -> 0.34f
                else -> 0.12f
            }
            for (x in 0 until width) {
                val position = x.toFloat() / (width - 1).toFloat() * (colors.size - 1)
                val lower = position.toInt().coerceIn(0, colors.lastIndex)
                val upper = (lower + 1).coerceAtMost(colors.lastIndex)
                val blend = position - lower
                val wave = 0.88f + 0.12f * kotlin.math.cos(x.toFloat() / width * 6.2831853f)
                val factor = (band * wave).coerceIn(0f, 1.8f)
                val a = colors[lower]
                val b = colors[upper]
                val red = (Color.red(a) * (1f - blend) + Color.red(b) * blend) * factor
                val green = (Color.green(a) * (1f - blend) + Color.green(b) * blend) * factor
                val blue = (Color.blue(a) * (1f - blend) + Color.blue(b) * blend) * factor
                pixels[y * width + x] = Color.rgb(
                    red.toInt().coerceIn(0, 255),
                    green.toInt().coerceIn(0, 255),
                    blue.toInt().coerceIn(0, 255)
                )
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    fun exportGif() {
        stopPreviewPlayback()
        if (_uiState.value.isRendering) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            previewRenderJob?.cancelAndJoin()
            val state = _uiState.value
            _uiState.update {
                it.copy(
                    isRendering = true,
                    progressText = "تهيئة EGL والرندر ثلاثي الأبعاد...",
                    statusMessage = null
                )
            }

            var coordinator: QifExportCoordinator? = null
            var environmentMap: Bitmap? = null
            var styledCalligraphy: Bitmap? = null
            try {
                val palette = SmartGradientPalette.generate(
                    baseColor = state.baseColorArgb,
                    colorCount = state.gradientColorCount,
                    metallicBoost = state.metallic
                )
                val videoSource = videoFrameSource
                // Export reads each frame once; release the preview LRU before EGL starts.
                videoSource?.clearDecodedCache()
                if (videoSource == null && sourceFrames.isEmpty()) {
                    throw IllegalStateException("لا توجد وسائط مصدر للتصدير.")
                }

                environmentMap = withContext(Dispatchers.Default) {
                    buildMetalEnvironmentMap(palette)
                }
                styledCalligraphy = withContext(Dispatchers.Default) {
                    getOrBuildStylizedCalligraphy(state, 0, palette)
                }

                coordinator = QifExportCoordinator.createGles(
                    calligraphyBitmap = styledCalligraphy,
                    calligraphyOffsetXPx = state.calligraphyOffsetX,
                    calligraphyOffsetYPx = state.calligraphyOffsetY,
                    calligraphyRotationDegrees = state.calligraphyRotationDeg,
                    calligraphyScale = state.calligraphyScale,
                    paletteArgb = palette,
                    metallic = state.metallic,
                    roughness = state.roughness,
                    specularIntensity = state.specularIntensity,
                    proceduralRecipeId = state.selectedProceduralRecipeId,
                    temporaryDirectory = getApplication<Application>().cacheDir
                )

                val result = withContext(Dispatchers.Default) {
                    val environmentTextureId = coordinator!!.uploadBitmap(environmentMap!!).get()
                    environmentMap?.recycle()
                    environmentMap = null

                    coordinator!!.prepare(environmentTextureId, 0).get()
                    // Calligraphy pixels have been uploaded to their owned GL texture.
                    styledCalligraphy?.let { if (!it.isRecycled) it.recycle() }
                    styledCalligraphy = null

                    _uiState.update {
                        it.copy(progressText = "رندر 60 إطاراً عبر EGL14 وOpenGL ES 3.0...")
                    }
                    coordinator!!.renderFrameProviderAndEncode(
                        frameCount = RenderConfig.FRAME_COUNT,
                        sourceWidth = RenderConfig.CANVAS_SIZE,
                        sourceHeight = RenderConfig.CANVAS_SIZE,
                        sourceFrameProvider = { frameIndex ->
                            videoSource?.decodeFrame(frameIndex % videoSource.frameCount)
                                ?: sourceFrames[frameIndex % sourceFrames.size].copy(Bitmap.Config.ARGB_8888, false)
                        },
                        thicknessRatioProvider = { frameIndex, _ ->
                            val motion = FrameMotionEngine.evaluate(
                                frameIndex = frameIndex,
                                totalFrames = RenderConfig.FRAME_COUNT,
                                preset = state.frameMotionPreset,
                                baseThicknessPx = state.bezelThicknessPx,
                                baseAngleDeg = state.bezelBaseAngleDeg
                            )
                            motion.effectiveThicknessPx / RenderConfig.OUTER_RADIUS
                        },
                        onProgress = { completed, total ->
                            _uiState.update {
                                it.copy(progressText = "رندر الإطار $completed من $total...")
                            }
                        }
                    ).get()
                }

                _uiState.update { it.copy(progressText = "حفظ GIF والتحقق من سقف 2.4 MB...") }
                val savedUri = if (result.success) {
                    try {
                        withContext(Dispatchers.IO) {
                            MediaStoreSaver.saveGif(getApplication(), result.bytes)
                        }
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }

                val sizeBytes = result.bytes.size.toLong()
                val sizeKb = sizeBytes / 1024.0
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        lastSavedUri = savedUri,
                        lastFileSizeBytes = sizeBytes,
                        statusMessage = when {
                            !result.success ->
                                "لم يُحفظ GIF: الحجم ${String.format("%.1f", sizeKb)} KB تجاوز سقف 2.4 MB بعد ${result.attempts} محاولات. تم الحفاظ على الإطارات الستين."
                            savedUri != null ->
                                "تم الحفظ برندر 3D حقيقي (${String.format("%.1f", sizeKb)} KB | 60 إطاراً | 10 FPS | دقة 320×320)."
                            else -> "اكتمل الترميز لكن تعذر حفظ الملف."
                        }
                    )
                }
            } catch (cancelled: CancellationException) {
                _uiState.update {
                    it.copy(isRendering = false, progressText = "", statusMessage = "تم إلغاء التصدير")
                }
                throw cancelled
            } catch (_: OutOfMemoryError) {
                _uiState.update {
                    it.copy(isRendering = false, progressText = "", statusMessage = "نفدت الذاكرة أثناء رندر أو ترميز GIF.")
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "فشل التصدير: ${error.cause?.localizedMessage ?: error.localizedMessage ?: "خطأ غير معروف"}"
                    )
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Default) {
                    runCatching { coordinator?.close() }
                    environmentMap?.let { if (!it.isRecycled) it.recycle() }
                    styledCalligraphy?.let { if (!it.isRecycled) it.recycle() }
                }
            }
        }
    }

    fun resetAllDesignAndMotionSettings() {
        stopPreviewPlayback()
        clearStylizedCalligraphyCache()
        val defaults = EditorUiState()
        _uiState.update { current ->
            current.copy(
                mirrorMode = defaults.mirrorMode,
                frameStyle = defaults.frameStyle,
                selectedProceduralRecipeId = defaults.selectedProceduralRecipeId,
                chromeFinishMode = defaults.chromeFinishMode,
                calligraphyEngraved = defaults.calligraphyEngraved,
                frameMotionPreset = defaults.frameMotionPreset,
                bezelThicknessPx = defaults.bezelThicknessPx,
                bezelBaseAngleDeg = defaults.bezelBaseAngleDeg,
                baseColorArgb = defaults.baseColorArgb,
                gradientColorCount = defaults.gradientColorCount,
                metallic = defaults.metallic,
                roughness = defaults.roughness,
                specularIntensity = defaults.specularIntensity,
                enableLiquidMetalBand = defaults.enableLiquidMetalBand,
                calligraphyMotionPreset = defaults.calligraphyMotionPreset,
                calligraphyOffsetX = defaults.calligraphyOffsetX,
                calligraphyOffsetY = defaults.calligraphyOffsetY,
                calligraphyRotationDeg = defaults.calligraphyRotationDeg,
                calligraphyScale = defaults.calligraphyScale,
                applySmartGradientToCalligraphy = defaults.applySmartGradientToCalligraphy,
                applyChromeSheenToCalligraphy = defaults.applyChromeSheenToCalligraphy,
                applyLiquidToCalligraphy = defaults.applyLiquidToCalligraphy,
                previewFrameIndex = 0,
                statusMessage = "تمت إعادة ضبط إعدادات التصميم والحركة دون حذف الوسائط أو المخطوطة"
            )
        }
        refreshSinglePreview(0)
    }

    override fun onCleared() {
        stopPreviewPlayback()
        val pendingPreview = previewRenderJob
        val pendingExport = exportJob
        pendingPreview?.cancel()
        pendingExport?.cancel()
        clearStylizedCalligraphyCache()
        super.onCleared()

        // A synchronous Canvas composition or EGL frame upload may still be
        // reading a source. Release source assets only after both jobs exit.
        val framesToRelease = sourceFrames
        val videoSourceToRelease = videoFrameSource
        sourceFrames = emptyList()
        videoFrameSource = null
        val activeUsers = listOfNotNull(pendingPreview, pendingExport).filter { it.isActive }
        if (activeUsers.isEmpty()) {
            BatchRenderManager.recycleFrames(framesToRelease)
            videoSourceToRelease?.close()
        } else {
            val remaining = AtomicInteger(activeUsers.size)
            activeUsers.forEach { job ->
                job.invokeOnCompletion {
                    if (remaining.decrementAndGet() == 0) {
                        BatchRenderManager.recycleFrames(framesToRelease)
                        videoSourceToRelease?.close()
                    }
                }
            }
        }
        _uiState.value.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
    }
}
