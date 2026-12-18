package com.yourapp.gifmaker.engine.opengl

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Textured glyph overlay rendered after the metallic mesh. The source Bitmap is
 * borrowed (never recycled or mutated); only its GL texture is owned here.
 * No blur pass is applied to this layer.
 */
class GlesCalligraphyOverlayEngine(
    source: Bitmap?,
    private val offsetXPx: Float = 0f,
    private val offsetYPx: Float = 0f,
    private val rotationDegrees: Float = 0f,
    private val scale: Float = 1f,
    private val maxDimensionFraction: Float = 0.72f
) : CalligraphyEngine {
    private var sourceBitmap: Bitmap? = source
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var program = 0
    private var textureId = 0
    private var vertexBuffer = 0
    private var ownerThread: Long? = null
    private val transform = FloatArray(16)

    override fun create() {
        check(program == 0) { "Calligraphy engine is already created." }
        checkCurrentContext()
        ownerThread = Thread.currentThread().id
        val bitmap = sourceBitmap?.takeUnless { it.isRecycled } ?: return
        sourceWidth = bitmap.width
        sourceHeight = bitmap.height
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)

        val texture = IntArray(1)
        GLES30.glGenTextures(1, texture, 0)
        textureId = texture[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        // The GL texture owns the pixels now; do not retain the potentially large Bitmap.
        sourceBitmap = null

        val vertices = floatArrayOf(
            -0.5f, -0.5f, 0f, 1f,
             0.5f, -0.5f, 1f, 1f,
            -0.5f,  0.5f, 0f, 0f,
             0.5f,  0.5f, 1f, 0f
        )
        val data = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        data.put(vertices)
        data.position(0)
        val buffer = IntArray(1)
        GLES30.glGenBuffers(1, buffer, 0)
        vertexBuffer = buffer[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, data, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        checkNoGlError("create calligraphy overlay")
    }

    override fun renderOverlay(timeSeconds: Float, targetWidth: Int, targetHeight: Int) {
        checkReady()
        if (textureId == 0 || sourceWidth <= 0 || sourceHeight <= 0) return
        require(targetWidth > 0 && targetHeight > 0)

        val sourceAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        val maxExtent = maxDimensionFraction.coerceIn(0.1f, 0.95f)
        var width = maxExtent
        var height = maxExtent
        if (sourceAspect >= 1f) height /= sourceAspect else width *= sourceAspect
        val sx = width * scale.coerceIn(0.1f, 2f)
        val sy = height * scale.coerceIn(0.1f, 2f)
        val tx = (offsetXPx / targetWidth.toFloat()) * 2f
        val ty = -(offsetYPx / targetHeight.toFloat()) * 2f

        Matrix.setIdentityM(transform, 0)
        Matrix.translateM(transform, 0, tx, ty, 0f)
        Matrix.rotateM(transform, 0, rotationDegrees, 0f, 0f, 1f)
        Matrix.scaleM(transform, 0, sx, sy, 1f)

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(program, "uTransform"), 1, false, transform, 0
        )
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uGlyph"), 0)

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glUseProgram(0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        checkNoGlError("render calligraphy overlay")
    }

    override fun release() {
        if (program == 0 && textureId == 0 && vertexBuffer == 0) return
        checkReady()
        if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        if (vertexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(vertexBuffer), 0)
        if (program != 0) GLES30.glDeleteProgram(program)
        textureId = 0
        vertexBuffer = 0
        program = 0
        sourceWidth = 0
        sourceHeight = 0
        sourceBitmap = null
        ownerThread = null
    }

    private fun checkReady() {
        checkCurrentContext()
        check(ownerThread == Thread.currentThread().id) {
            "Calligraphy GL resources used outside their EGL owner thread."
        }
    }
    private fun checkCurrentContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGL context is required."
        }
    }
    private fun checkNoGlError(operation: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) { "$operation failed: GL 0x${Integer.toHexString(error)}" }
    }
    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed." }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            error("Calligraphy shader compilation failed: $log")
        }
        return shader
    }
    private fun linkProgram(vertex: String, fragment: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragment)
        val linked = GLES30.glCreateProgram()
        GLES30.glAttachShader(linked, vs)
        GLES30.glAttachShader(linked, fs)
        GLES30.glLinkProgram(linked)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val status = IntArray(1)
        GLES30.glGetProgramiv(linked, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(linked)
            GLES30.glDeleteProgram(linked)
            error("Calligraphy program link failed: $log")
        }
        return linked
    }

    private companion object {
        const val VERTEX_SHADER = """#version 300 es
            precision highp float;
            layout(location=0) in vec2 aPosition;
            layout(location=1) in vec2 aUv;
            uniform mat4 uTransform;
            out vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = uTransform * vec4(aPosition, 0.0, 1.0);
            }
        """
        const val FRAGMENT_SHADER = """#version 300 es
            precision highp float;
            in vec2 vUv;
            uniform sampler2D uGlyph;
            out vec4 outColor;
            void main() {
                vec4 glyph = texture(uGlyph, vUv);
                outColor = vec4(glyph.rgb, glyph.a);
            }
        """
    }
}
