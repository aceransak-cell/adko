package com.yourapp.gifmaker.engine.pipeline

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.yourapp.gifmaker.engine.calligraphy.CalligraphyColorizer
import com.yourapp.gifmaker.engine.calligraphy.CalligraphyMotionEngine
import com.yourapp.gifmaker.engine.calligraphy.FrameMotionEngine
import com.yourapp.gifmaker.engine.frames.BezelRenderer
import com.yourapp.gifmaker.engine.frames.DoubleRingBezel
import com.yourapp.gifmaker.engine.frames.EngravedMetalBezel
import com.yourapp.gifmaker.engine.frames.LiquidEdgeBezel
import com.yourapp.gifmaker.engine.frames.RibbedRopeBezel
import com.yourapp.gifmaker.engine.frames.SegmentedTechBezel
import com.yourapp.gifmaker.engine.frames.SmoothChromeBezel
import com.yourapp.gifmaker.engine.mirror.BlurredMirrorEffect
import com.yourapp.gifmaker.engine.mirror.CircularMaskEngine
import com.yourapp.gifmaker.engine.mirror.StandardMirrorEffect
import com.yourapp.gifmaker.engine.shaders.LiquidMetalFlowShader
import com.yourapp.gifmaker.engine.shaders.ShaderUniforms
import com.yourapp.gifmaker.model.ChromeFinishMode
import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.FrameStyle
import com.yourapp.gifmaker.model.MirrorMode
import com.yourapp.gifmaker.model.RenderConfig

/**
 * يدمج طبقات الإطار الواحد (320x320) وفق جميع قواعد المشروع.
 */
object FrameLayerComposer {

    data class ComposeRequest(
        val frameIndex: Int,
        val totalFrames: Int = RenderConfig.FRAME_COUNT,
        val baseMediaFrame: Bitmap,
        val mirrorMode: MirrorMode = MirrorMode.BLURRED_MIRROR,
        val frameStyle: FrameStyle = FrameStyle.SMOOTH_CHROME,
        val frameMotionPreset: FrameMotionPreset = FrameMotionPreset.ROTATE_LIGHT_CW,
        val baseBezelThicknessPx: Float = RenderConfig.DEFAULT_BEZEL_THICKNESS,
        val baseBezelAngleDeg: Float = 0f,
        val calligraphyBitmap: Bitmap? = null,
        /** Pre-stylized bitmap owned by the caller/cache; the composer must never recycle it. */
        val preStyledCalligraphyBitmap: Bitmap? = null,
        val recyclePreStyledCalligraphyBitmap: Boolean = false,
        val calligraphyMotionPreset: CalligraphyMotionPreset = CalligraphyMotionPreset.STATIC,
        val calligraphyOffsetX: Float = 0f,
        val calligraphyOffsetY: Float = 0f,
        val calligraphyRotationDeg: Float = 0f,
        val calligraphyScale: Float = 1f,
        val applySmartGradientToCalligraphy: Boolean = true,
        val applyChromeSheenToCalligraphy: Boolean = true,
        val applyLiquidToCalligraphy: Boolean = true,
        val calligraphyEngraved: Boolean = false,
        val chromeFinishMode: ChromeFinishMode = ChromeFinishMode.SHARP_POLISHED,
        val enableLiquidMetalBand: Boolean = true,
        val palette: IntArray,
        val metallic: Float = 0.88f,
        val roughness: Float = 0.22f,
        val specularIntensity: Float = 0.85f,
        val backgroundColor: Int = Color.BLACK
    )

    fun composeFrame(request: ComposeRequest): Bitmap {
        val safeTotal = request.totalFrames.coerceAtLeast(1)
        val idx = request.frameIndex.coerceIn(0, safeTotal - 1)
        val progress = idx.toFloat() / safeTotal.toFloat()

        // 1. حساب حركة الإطار
        val frameMotion = FrameMotionEngine.evaluate(
            frameIndex = idx,
            totalFrames = safeTotal,
            preset = request.frameMotionPreset,
            baseThicknessPx = request.baseBezelThicknessPx,
            baseAngleDeg = request.baseBezelAngleDeg
        )

        val uniforms = ShaderUniforms(
            width = RenderConfig.CANVAS_SIZE.toFloat(),
            height = RenderConfig.CANVAS_SIZE.toFloat(),
            centerX = RenderConfig.CENTER_X,
            centerY = RenderConfig.CENTER_Y,
            outerRadius = RenderConfig.OUTER_RADIUS,
            thicknessPx = frameMotion.effectiveThicknessPx,
            progress = progress,
            lightAngleRad = frameMotion.lightAngleRad,
            metallic = request.metallic,
            roughness = request.roughness,
            specularIntensity = (request.specularIntensity * frameMotion.specularBoost).coerceIn(0f, 1f),
            liquidFlowSpeed = frameMotion.liquidSpeedMultiplier,
            palette = request.palette,
            chromeFinishMode = request.chromeFinishMode,
            calligraphyEngraved = request.calligraphyEngraved
        )

        // 2. تطبيق المرآة (ضبابية أو عادية أو غيرها)
        val mirrored = when (request.mirrorMode) {
            MirrorMode.NONE -> request.baseMediaFrame.copy(Bitmap.Config.ARGB_8888, true)
            MirrorMode.BLURRED_MIRROR -> BlurredMirrorEffect.apply(request.baseMediaFrame)
            MirrorMode.STANDARD_MIRROR,
            MirrorMode.SPLIT_HORIZONTAL,
            MirrorMode.QUAD_KALEIDOSCOPE -> StandardMirrorEffect.apply(request.baseMediaFrame, request.mirrorMode)
        }

        // 3. قص دائري بنصف قطر 160px داخل 320x320
        val circularBase = try {
            CircularMaskEngine.applyCircularCrop(
                source = mirrored,
                outerRadius = RenderConfig.OUTER_RADIUS,
                backgroundColor = request.backgroundColor
            )
        } finally {
            if (!mirrored.isRecycled) mirrored.recycle()
        }

        // If any later layer fails, do not strand the newly allocated output bitmap.
        var compositionCompleted = false
        try {
        val canvas = Canvas(circularBase)

        // قص رسم المخطوطة داخل نصف القطر الداخلي للإطار حتى لا تتداخل مع الإطار المعدني
        val innerClipRadius = (RenderConfig.innerRadiusForThickness(frameMotion.effectiveThicknessPx) - 2f).coerceAtLeast(1f)

        // 4. رسم المخطوطة المستوردة وتطبيق التدرج والكروم والسائل المعدني عليها
        val suppliedStyled = request.preStyledCalligraphyBitmap
        val rawCalligraphy = request.calligraphyBitmap
        if (suppliedStyled != null || rawCalligraphy != null) {
            val styledCalligraphy = suppliedStyled ?: CalligraphyColorizer.stylize(
                calligraphySource = rawCalligraphy!!,
                uniforms = uniforms,
                applySmartGradient = request.applySmartGradientToCalligraphy,
                applyChromeSheen = request.applyChromeSheenToCalligraphy,
                applyLiquidReflection = request.applyLiquidToCalligraphy,
                applyInnerEngrave = request.calligraphyEngraved
            )
            val ownsStyledCalligraphy = suppliedStyled == null || request.recyclePreStyledCalligraphyBitmap
            var shadowAlpha: Bitmap? = null
            var rimAlpha: Bitmap? = null
            var canvasSaved = false
            try {
                val transformState = CalligraphyMotionEngine.evaluate(
                    frameIndex = idx,
                    totalFrames = safeTotal,
                    preset = request.calligraphyMotionPreset,
                    baseOffsetX = request.calligraphyOffsetX,
                    baseOffsetY = request.calligraphyOffsetY,
                    baseRotationDeg = request.calligraphyRotationDeg,
                    baseScale = request.calligraphyScale
                )

                canvas.save()
                canvasSaved = true
                canvas.clipPath(
                    CircularMaskEngine.createCirclePath(
                        centerX = RenderConfig.CENTER_X,
                        centerY = RenderConfig.CENTER_Y,
                        radius = innerClipRadius
                    )
                )

                val drawCenterX = RenderConfig.CENTER_X + transformState.offsetX
                val drawCenterY = RenderConfig.CENTER_Y + transformState.offsetY
                val matrix = Matrix().apply {
                    postTranslate(-styledCalligraphy.width * 0.5f, -styledCalligraphy.height * 0.5f)
                    postScale(transformState.scale, transformState.scale)
                    postRotate(transformState.rotationDeg)
                    postTranslate(drawCenterX, drawCenterY)
                }

                val shadowOffset = IntArray(2)
                shadowAlpha = styledCalligraphy.extractAlpha(
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        maskFilter = BlurMaskFilter(3.4f, BlurMaskFilter.Blur.NORMAL)
                    },
                    shadowOffset
                )
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = android.graphics.PorterDuffColorFilter(
                        Color.argb(142, 0, 0, 0),
                        android.graphics.PorterDuff.Mode.SRC_IN
                    )
                }
                val shadowMatrix = Matrix(matrix).apply {
                    postTranslate(shadowOffset[0] + 2.4f, shadowOffset[1] + 3.0f)
                }
                canvas.drawBitmap(shadowAlpha!!, shadowMatrix, shadowPaint)

                val rimOffset = IntArray(2)
                rimAlpha = styledCalligraphy.extractAlpha(
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        maskFilter = BlurMaskFilter(1.15f, BlurMaskFilter.Blur.OUTER)
                    },
                    rimOffset
                )
                val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = android.graphics.PorterDuffColorFilter(
                        Color.argb(76, 224, 238, 255),
                        android.graphics.PorterDuff.Mode.SRC_IN
                    )
                }
                val rimMatrix = Matrix(matrix).apply {
                    postTranslate(rimOffset[0] - 0.7f, rimOffset[1] - 0.7f)
                }
                canvas.drawBitmap(rimAlpha!!, rimMatrix, rimPaint)
                canvas.drawBitmap(
                    styledCalligraphy,
                    matrix,
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                )
            } finally {
                if (canvasSaved) canvas.restore()
                shadowAlpha?.let { if (!it.isRecycled) it.recycle() }
                rimAlpha?.let { if (!it.isRecycled) it.recycle() }
                if (ownsStyledCalligraphy && !styledCalligraphy.isRecycled) {
                    styledCalligraphy.recycle()
                }
            }
        }

        // 5. رسم الإطار المعدني المختار (نصف القطر الخارجي ثابت 160 والسماكة للداخل فقط)
        val bezelRenderer: BezelRenderer = when (request.frameStyle) {
            FrameStyle.SMOOTH_CHROME -> SmoothChromeBezel()
            FrameStyle.ENGRAVED_METAL -> EngravedMetalBezel()
            FrameStyle.RIBBED_ROPE -> RibbedRopeBezel()
            FrameStyle.DOUBLE_RING -> DoubleRingBezel()
            FrameStyle.LIQUID_EDGE -> LiquidEdgeBezel()
            FrameStyle.SEGMENTED_TECH -> SegmentedTechBezel()
        }
        bezelRenderer.render(canvas, uniforms, frameMotion.effectiveThicknessPx)

        // 6. طبقة السائل المعدني الإضافية على الإطار
        if (request.enableLiquidMetalBand) {
            LiquidMetalFlowShader.drawLiquidMetalBand(canvas, uniforms)
        }

        compositionCompleted = true
        return circularBase
        } finally {
            if (!compositionCompleted && !circularBase.isRecycled) {
                circularBase.recycle()
            }
        }
    }
}
