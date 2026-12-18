package com.yourapp.gifmaker.engine.opengl

/**
 * Separate ownership boundaries are intentional:
 * the frame engine owns the 3D metallic bezel; the calligraphy engine owns
 * the glyph mesh/material and must not apply blur to the glyph surface.
 *
 * Implementations are invoked only on the EGL context thread.
 */
interface FrameEngine3D {
    fun create()
    fun renderMetallicRing(
        timeSeconds: Float,
        thicknessRatio: Float,
        environmentTextureId: Int,
        innerMaskTextureId: Int
    )
    fun release()
}

interface CalligraphyEngine {
    fun create()
    fun renderOverlay(
        timeSeconds: Float,
        targetWidth: Int,
        targetHeight: Int
    )
    fun release()
}

/** One full-screen image pass, such as horizontal mirror or wing blur. */
interface GlImagePass {
    fun create() {}
    fun release() {}
    fun render(sourceTextureId: Int, targetFramebuffer: Int, width: Int, height: Int)
}

/** Called after the 3D frame and calligraphy engines have rendered. */
interface GlFinalLayerPass {
    fun create() {}
    fun release() {}
    fun render(
        sourceTextureId: Int,
        targetFramebuffer: Int,
        frameEngine: FrameEngine3D,
        calligraphyEngine: CalligraphyEngine,
        frameIndex: Int,
        spec: QifRenderSpec
    )
}
