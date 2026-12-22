package com.yourapp.gifmaker.engine.opengl

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import com.yourapp.gifmaker.engine.procedural.GlesProceduralMetallicRingEngine
import com.yourapp.gifmaker.engine.procedural.ProceduralFrameCatalog

/**
 * Wires the concrete GLES mirror, 3D metal and calligraphy implementations
 * into the existing three-stage QIF pipeline. Construct this on any thread;
 * create/prepare/release the returned pipeline only on EglOffscreenThread.
 */
object QifGlesPipelineFactory {
    fun create(
        spec: QifRenderSpec = QifRenderSpec.DEFAULT,
        calligraphyBitmap: Bitmap? = null,
        calligraphyOffsetXPx: Float = 0f,
        calligraphyOffsetYPx: Float = 0f,
        calligraphyRotationDegrees: Float = 0f,
        calligraphyScale: Float = 1f,
        paletteArgb: IntArray = intArrayOf(
            0xFF252A31.toInt(),
            0xFF77818C.toInt(),
            0xFFE6EBF0.toInt(),
            0xFFFFFFFF.toInt()
        ),
        metallic: Float = 0.92f,
        roughness: Float = 0.22f,
        specularIntensity: Float = 0.9f,
        proceduralRecipeId: Int = 0
    ): QifRenderPipeline = QifRenderPipeline(
        spec = spec,
        mirrorInnerRadius = ProceduralFrameCatalog().recipeAt(proceduralRecipeId).innerRadius,
        mirrorPass = GlesQifMirrorBlurPass(),
        copyPass = GlesQifTextureCopyPass(),
        frameEngine3D = GlesProceduralMetallicRingEngine(
            recipeId = proceduralRecipeId,
            paletteArgb = paletteArgb
        ),
        calligraphyEngine = GlesCalligraphyOverlayEngine(
            source = calligraphyBitmap,
            offsetXPx = calligraphyOffsetXPx,
            offsetYPx = calligraphyOffsetYPx,
            rotationDegrees = calligraphyRotationDegrees,
            scale = calligraphyScale
        )
    )
}

/**
 * Uploads a Bitmap into the currently-bound EGL context. The returned texture
 * belongs to that context and must be deleted on the same EGL owner thread.
 */
object GlesBitmapTextureUploader {
    fun upload(bitmap: Bitmap, generateMipmaps: Boolean = false): Int {
        checkCurrentContext()
        require(!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            "Cannot upload a recycled or empty Bitmap."
        }
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val textureId = textures[0]
        check(textureId != 0) { "glGenTextures returned zero." }
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
            GLES30.glTexParameteri(
                GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
                if (generateMipmaps) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
            if (generateMipmaps) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            val error = GLES30.glGetError()
            check(error == GLES30.GL_NO_ERROR) {
                "Bitmap texture upload failed: GL 0x${Integer.toHexString(error)}"
            }
            return textureId
        } catch (error: Throwable) {
            GLES30.glDeleteTextures(1, textures, 0)
            throw error
        } finally {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }
    }

    fun update(textureId: Int, bitmap: Bitmap, expectedWidth: Int, expectedHeight: Int) {
        checkCurrentContext()
        require(textureId != 0) { "Texture id must be non-zero." }
        require(!bitmap.isRecycled && bitmap.width == expectedWidth && bitmap.height == expectedHeight) {
            "Updated Bitmap dimensions must match the allocated texture."
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        val error = GLES30.glGetError()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        check(error == GLES30.GL_NO_ERROR) {
            "Bitmap texture update failed: GL 0x${Integer.toHexString(error)}"
        }
    }

    fun delete(textureId: Int) {
        checkCurrentContext()
        if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
    }

    private fun checkCurrentContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGL context is required for Bitmap texture upload/release."
        }
    }
}
