package com.yourapp.gifmaker.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yourapp.gifmaker.engine.calligraphy.CalligraphyImporter
import com.yourapp.gifmaker.engine.export.GifEncoderEngine
import com.yourapp.gifmaker.engine.export.GifSizeBudgetGuard
import com.yourapp.gifmaker.engine.export.MediaStoreSaver
import com.yourapp.gifmaker.engine.pipeline.BatchRenderManager
import com.yourapp.gifmaker.engine.pipeline.FrameLayerComposer
import com.yourapp.gifmaker.engine.pipeline.VideoFrameExtractor
import com.yourapp.gifmaker.engine.shaders.SmartGradientPalette
import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.FrameStyle
import com.yourapp.gifmaker.model.MirrorMode
import com.yourapp.gifmaker.model.RenderConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var sourceFrames: List<Bitmap> = emptyList()
    private var exportJob: Job? = null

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
        _uiState.update {
            it.copy(
                selectedMediaUri = uri,
                isRendering = true,
                progressText = "جاري تجهيز الإطارات...",
                statusMessage = null
            )
        }
        viewModelScope.launch {
            val extracted = if (isVideo) {
                VideoFrameExtractor.extractVideoFrames(
                    context = getApplication(),
                    videoUri = uri,
                    startTimeMs = _uiState.value.videoStartTimeMs,
                    frameCount = _uiState.value.frameCount,
                    fps = _uiState.value.fps
                )
            } else {
                val bmp = CalligraphyImporter.loadFromUri(getApplication(), uri, maxDim = RenderConfig.CANVAS_SIZE)
                if (bmp != null) VideoFrameExtractor.generateStaticImageFrames(bmp, _uiState.value.frameCount)
                else emptyList()
            }

            if (extracted.isNotEmpty()) {
                BatchRenderManager.recycleFrames(sourceFrames)
                sourceFrames = extracted
            }
            _uiState.update { it.copy(isRendering = false, progressText = "") }
            refreshSinglePreview(frameIndex = 0)
        }
    }

    fun onCalligraphyPicked(uri: Uri) {
        viewModelScope.launch {
            val loaded = CalligraphyImporter.loadFromUri(getApplication(), uri, maxDim = 210)
            if (loaded != null) {
                _uiState.update {
                    it.copy(
                        calligraphyBitmap = loaded,
                        statusMessage = "تم استيراد المخطوطة بنجاح"
                    )
                }
                refreshSinglePreview(frameIndex = 0)
            }
        }
    }

    fun setMirrorMode(mode: MirrorMode) {
        _uiState.update { it.copy(mirrorMode = mode) }
        refreshSinglePreview()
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
        refreshSinglePreview()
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

    fun setCalligraphyOffset(dx: Float, dy: Float) {
        _uiState.update { it.copy(calligraphyOffsetX = dx, calligraphyOffsetY = dy) }
        refreshSinglePreview()
    }

    fun refreshSinglePreview(frameIndex: Int = 0) {
        val state = _uiState.value
        val src = sourceFrames.firstOrNull() ?: return
        val palette = SmartGradientPalette.generate(
            baseColor = state.baseColorArgb,
            colorCount = state.gradientColorCount,
            metallicBoost = state.metallic
        )

        val preview = FrameLayerComposer.composeFrame(
            FrameLayerComposer.ComposeRequest(
                frameIndex = frameIndex,
                totalFrames = state.frameCount,
                baseMediaFrame = src,
                mirrorMode = state.mirrorMode,
                frameStyle = state.frameStyle,
                frameMotionPreset = state.frameMotionPreset,
                baseBezelThicknessPx = state.bezelThicknessPx,
                baseBezelAngleDeg = state.bezelBaseAngleDeg,
                calligraphyBitmap = state.calligraphyBitmap,
                calligraphyMotionPreset = state.calligraphyMotionPreset,
                calligraphyOffsetX = state.calligraphyOffsetX,
                calligraphyOffsetY = state.calligraphyOffsetY,
                calligraphyRotationDeg = state.calligraphyRotationDeg,
                calligraphyScale = state.calligraphyScale,
                applySmartGradientToCalligraphy = state.applySmartGradientToCalligraphy,
                applyChromeSheenToCalligraphy = state.applyChromeSheenToCalligraphy,
                applyLiquidToCalligraphy = state.applyLiquidToCalligraphy,
                enableLiquidMetalBand = state.enableLiquidMetalBand,
                palette = palette,
                metallic = state.metallic,
                roughness = state.roughness,
                specularIntensity = state.specularIntensity
            )
        )

        val old = _uiState.value.previewBitmap
        _uiState.update { it.copy(previewBitmap = preview) }
        if (old != null && old !== preview && !old.isRecycled) {
            old.recycle()
        }
    }

    fun exportGif() {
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
                        calligraphyMotionPreset = state.calligraphyMotionPreset,
                        calligraphyOffsetX = state.calligraphyOffsetX,
                        calligraphyOffsetY = state.calligraphyOffsetY,
                        calligraphyRotationDeg = state.calligraphyRotationDeg,
                        calligraphyScale = state.calligraphyScale,
                        applySmartGradientToCalligraphy = state.applySmartGradientToCalligraphy,
                        applyChromeSheenToCalligraphy = state.applyChromeSheenToCalligraphy,
                        applyLiquidToCalligraphy = state.applyLiquidToCalligraphy,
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

            val result = GifSizeBudgetGuard.encodeWithinBudget(
                frames = renderedFrames,
                maxBytes = RenderConfig.MAX_FILE_SIZE_BYTES,
                fps = state.fps,
                preferredDither = GifEncoderEngine.DitherMode.ORDERED_LIGHT
            )

            val savedUri = MediaStoreSaver.saveGif(getApplication(), result.bytes)
            BatchRenderManager.recycleFrames(renderedFrames)

            val sizeKb = result.sizeBytes / 1024.0
            _uiState.update {
                it.copy(
                    isRendering = false,
                    progressText = "",
                    lastSavedUri = savedUri,
                    lastFileSizeBytes = result.sizeBytes,
                    statusMessage = if (savedUri != null) {
                        "تم الحفظ (${String.format("%.1f", sizeKb)} KB | ${result.exportedFrameCount} إطار | 256 لون)"
                    } else {
                        "تعذر حفظ الملف"
                    }
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        BatchRenderManager.recycleFrames(sourceFrames)
        _uiState.value.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
    }
}
