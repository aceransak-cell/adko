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
import com.yourapp.gifmaker.engine.export.GifEncoderEngine
import com.yourapp.gifmaker.engine.export.GifSizeBudgetGuard
import com.yourapp.gifmaker.engine.export.MediaStoreSaver
import com.yourapp.gifmaker.engine.pipeline.BatchRenderManager
import com.yourapp.gifmaker.engine.pipeline.FrameLayerComposer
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
import kotlinx.coroutines.Dispatchers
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

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var sourceFrames: List<Bitmap> = emptyList()
    private var exportJob: Job? = null
    private var previewPlaybackJob: Job? = null

    // At 210x210 ARGB_8888, 60 cached frames require about 10 MiB.
    // The cache owns these bitmaps; FrameLayerComposer only borrows them.
    private var cachedCalligraphySignature: String = ""
    private val stylizedCalligraphyCache = HashMap<Int, Bitmap>(RenderConfig.FRAME_COUNT)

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
            try {
                val extracted = withContext(Dispatchers.IO) {
                    if (isVideo) {
                        VideoFrameExtractor.extractVideoFrames(
                            context = getApplication<Application>(),
                            videoUri = uri,
                            startTimeMs = requestState.videoStartTimeMs,
                            frameCount = requestState.frameCount,
                            fps = requestState.fps,
                            onProgress = { current, total ->
                                _uiState.update {
                                    it.copy(progressText = "استخراج الإطار $current من $total...")
                                }
                            }
                        )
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
                }

                val oldFrames = sourceFrames
                sourceFrames = extracted
                BatchRenderManager.recycleFrames(oldFrames)

                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "تم تحميل ${extracted.size} إطاراً بنجاح"
                    )
                }
                refreshSinglePreview(frameIndex = 0)
            } catch (cancelled: CancellationException) {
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
                    CalligraphyImporter.loadFromUri(
                        context = getApplication<Application>(),
                        uri = uri,
                        maxDim = 210
                    )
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

    fun refreshSinglePreview(frameIndex: Int = _uiState.value.previewFrameIndex) {
        val state = _uiState.value
        val safeIndex = frameIndex.coerceIn(0, state.frameCount.coerceAtLeast(1) - 1)
        val src = sourceFrames.getOrNull(safeIndex) ?: sourceFrames.firstOrNull() ?: return
        val palette = SmartGradientPalette.generate(
            baseColor = state.baseColorArgb,
            colorCount = state.gradientColorCount,
            metallicBoost = state.metallic
        )

        val cachedCalligraphy = getOrBuildStylizedCalligraphy(state, safeIndex, palette)
        val preview = FrameLayerComposer.composeFrame(
            FrameLayerComposer.ComposeRequest(
                frameIndex = safeIndex,
                totalFrames = state.frameCount,
                baseMediaFrame = src,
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

        val old = _uiState.value.previewBitmap
        _uiState.update { it.copy(previewBitmap = preview, previewFrameIndex = safeIndex) }
        if (old != null && old !== preview && !old.isRecycled) {
            old.recycle()
        }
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
                    refreshSinglePreview(frameIndex = nextIndex)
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
    fun exportGif() {
        stopPreviewPlayback()
        if (_uiState.value.isRendering) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            val state = _uiState.value
            _uiState.update {
                it.copy(
                    isRendering = true,
                    progressText = "تجهيز الإطارات (${state.frameCount} إطار @ ${state.fps} FPS)...",
                    statusMessage = null
                )
            }

            val palette = SmartGradientPalette.generate(
                baseColor = state.baseColorArgb,
                colorCount = state.gradientColorCount,
                metallicBoost = state.metallic
            )

            val renderedFrames = BatchRenderManager.renderAllFrames(
                sourceFrames = sourceFrames,
                totalFrames = state.frameCount,
                buildRequest = { idx, srcFrame ->
                    val cachedFrameCalligraphy = getOrBuildStylizedCalligraphy(state, idx, palette)
                    FrameLayerComposer.ComposeRequest(
                        frameIndex = idx,
                        totalFrames = state.frameCount,
                        baseMediaFrame = srcFrame,
                        mirrorMode = state.mirrorMode,
                        frameStyle = state.frameStyle,
                        frameMotionPreset = state.frameMotionPreset,
                        baseBezelThicknessPx = state.bezelThicknessPx,
                        baseBezelAngleDeg = state.bezelBaseAngleDeg,
                        calligraphyBitmap = state.calligraphyBitmap,
                        preStyledCalligraphyBitmap = cachedFrameCalligraphy,
                        recyclePreStyledCalligraphyBitmap = cachedFrameCalligraphy != null,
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
                },
                onFrameRendered = { current, total, _ ->
                    _uiState.update {
                        it.copy(progressText = "معالجة الإطار $current من $total...")
                    }
                }
            )

            _uiState.update { it.copy(progressText = "ضغط وتصدير GIF (256 لوناً، حد 2.4 MB)...") }

            val result = try {
                withContext(Dispatchers.Default) {
                    GifSizeBudgetGuard.encodeWithinBudget(
                        frames = renderedFrames,
                        maxBytes = RenderConfig.MAX_FILE_SIZE_BYTES,
                        fps = state.fps,
                        preferredDither = GifEncoderEngine.DitherMode.ORDERED_LIGHT
                    )
                }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(isRendering = false, progressText = "", statusMessage = "تم إلغاء التصدير") }
                throw cancelled
            } catch (_: OutOfMemoryError) {
                _uiState.update { it.copy(isRendering = false, progressText = "", statusMessage = "نفدت الذاكرة أثناء ضغط GIF") }
                return@launch
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isRendering = false,
                        progressText = "",
                        statusMessage = "فشل ترميز GIF: ${error.localizedMessage ?: "خطأ غير معروف"}"
                    )
                }
                return@launch
            } finally {
                BatchRenderManager.recycleFrames(renderedFrames)
            }

            val savedUri = if (result.withinBudget) {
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

            val sizeKb = result.sizeBytes / 1024.0
            _uiState.update {
                it.copy(
                    isRendering = false,
                    progressText = "",
                    lastSavedUri = savedUri,
                    lastFileSizeBytes = result.sizeBytes,
                    statusMessage = when {
                        !result.withinBudget ->
                            "لم يُحفظ GIF: الحجم ${String.format("%.1f", sizeKb)} KB تجاوز سقف 2.4 MB بعد ${result.attempts} محاولات ضغط. تم الحفاظ على الإطارات الستين."
                        savedUri != null ->
                            "تم الحفظ (${String.format("%.1f", sizeKb)} KB | ${result.exportedFrameCount} إطار | ${result.usedPaletteColors} لون)"
                        else -> "تعذر حفظ الملف"
                    }
                )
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
        clearStylizedCalligraphyCache()
        super.onCleared()
        BatchRenderManager.recycleFrames(sourceFrames)
        _uiState.value.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
    }
}
