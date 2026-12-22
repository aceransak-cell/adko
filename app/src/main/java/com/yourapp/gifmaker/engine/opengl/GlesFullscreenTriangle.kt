package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Reusable GLES 3 full-screen triangle with an interleaved position/UV VBO. */
internal class GlesFullscreenTriangle {
    private var program = 0
    private var vertexBuffer = 0
    private var vertexArray = 0

    fun create(fragmentSource: String) {
        check(program == 0) { "Fullscreen pass is already created." }
        val vertexSource = """
            #version 300 es
            layout(location = 0) in vec2 aPosition;
            layout(location = 1) in vec2 aUv;
            out vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """.trimIndent()

        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        program = GLES30.glCreateProgram()
        check(program != 0) { "glCreateProgram returned zero." }
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        val log = GLES30.glGetProgramInfoLog(program)
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)
        check(linkStatus[0] == GLES30.GL_TRUE) { "Fullscreen shader link failed: $log" }

        val vertices = floatArrayOf(
            -1f, -1f, 0f, 0f,
             3f, -1f, 2f, 0f,
            -1f,  3f, 0f, 2f
        )
        val floatBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(vertices)
                position(0)
            }

        val buffers = IntArray(1)
        val arrays = IntArray(1)
        GLES30.glGenBuffers(1, buffers, 0)
        GLES30.glGenVertexArrays(1, arrays, 0)
        vertexBuffer = buffers[0]
        vertexArray = arrays[0]
        check(vertexBuffer != 0 && vertexArray != 0) { "Failed to allocate fullscreen geometry." }

        GLES30.glBindVertexArray(vertexArray)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            vertices.size * 4,
            floatBuffer,
            GLES30.GL_STATIC_DRAW
        )
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        checkGl("create fullscreen triangle")
    }

    fun draw(targetFramebuffer: Int, sourceTextureId: Int, width: Int, height: Int, uniforms: (Int) -> Unit = {}) {
        check(program != 0 && vertexArray != 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFramebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTextureId)
        val sampler = GLES30.glGetUniformLocation(program, "uSourceTex")
        if (sampler >= 0) GLES30.glUniform1i(sampler, 0)
        uniforms(program)
        GLES30.glBindVertexArray(vertexArray)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glBindVertexArray(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glUseProgram(0)
        checkGl("draw fullscreen triangle")
    }

    fun release() {
        if (vertexArray != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vertexArray), 0)
        if (vertexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(vertexBuffer), 0)
        if (program != 0) GLES30.glDeleteProgram(program)
        vertexArray = 0
        vertexBuffer = 0
        program = 0
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed for type $type." }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        val log = GLES30.glGetShaderInfoLog(shader)
        if (status[0] != GLES30.GL_TRUE) {
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("GLSL compilation failed: $log")
        }
        return shader
    }

    private fun checkGl(operation: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) {
            "$operation failed with GL error 0x${Integer.toHexString(error)}."
        }
    }
}

/** Concrete mirror/wing shader pass; only the outer wing bands are blurred. */
class GlesQifMirrorBlurPass : QifMirrorBlurPass {
    private val triangle = GlesFullscreenTriangle()

    override fun create() {
        triangle.create(
            """
            #version 300 es
            precision highp float;
            in vec2 vUv;
            out vec4 fragColor;
            uniform sampler2D uSourceTex;
            uniform float uCoreHalfExtent;
            uniform float uSeamHalfWidth;
            uniform float uBlurMinRadiusUv;
            uniform float uBlurMaxRadiusUv;
            uniform int uFallbackVertical;

            vec2 mirroredUv(vec2 uv) {
                vec2 p = uv;
                if (uFallbackVertical == 0) {
                    float edge = uv.x < 0.5 ? 0.5 - uCoreHalfExtent : 0.5 + uCoreHalfExtent;
                    p.x = 2.0 * edge - uv.x;
                } else {
                    float edge = uv.y < 0.5 ? 0.5 - uCoreHalfExtent : 0.5 + uCoreHalfExtent;
                    p.y = 2.0 * edge - uv.y;
                }
                return clamp(p, vec2(0.002), vec2(0.998));
            }

            vec3 blurredWing(vec2 uv, float progress) {
                vec2 axis = uFallbackVertical == 0 ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
                float radius = mix(uBlurMinRadiusUv, uBlurMaxRadiusUv, progress) / 3.0;
                vec3 sum = vec3(0.0);
                float weightSum = 0.0;
                for (int i = -3; i <= 3; ++i) {
                    float fi = float(i);
                    float weight = exp(-0.5 * fi * fi / 2.25);
                    vec2 sampleUv = clamp(uv + axis * radius * fi,
                                          vec2(0.002), vec2(0.998));
                    sum += texture(uSourceTex, sampleUv).rgb * weight;
                    weightSum += weight;
                }
                return sum / max(weightSum, 0.00001);
            }

            void main() {
                float coord = uFallbackVertical == 0 ? vUv.x : vUv.y;
                float distanceFromCenter = abs(coord - 0.5);
                float seam = smoothstep(
                    uCoreHalfExtent - uSeamHalfWidth,
                    uCoreHalfExtent + uSeamHalfWidth,
                    distanceFromCenter
                );
                float wingProgress = clamp(
                    (distanceFromCenter - uCoreHalfExtent) /
                    max(0.5 - uCoreHalfExtent, 0.0001), 0.0, 1.0
                );
                vec3 sharpCore = texture(uSourceTex, vUv).rgb;
                vec3 wing = blurredWing(mirroredUv(vUv), wingProgress);
                fragColor = vec4(mix(sharpCore, wing, seam), 1.0);
            }
            """.trimIndent()
        )
    }

    override fun render(
        sourceTextureId: Int,
        targetFramebuffer: Int,
        sourceAspectRatio: Float,
        mode: AspectFallbackMode,
        seamHalfWidthUv: Float,
        blurMinRadiusUv: Float,
        blurMaxRadiusUv: Float,
        width: Int,
        height: Int,
        innerRadius: Float
    ) {
        require(sourceAspectRatio > 0f)
        val recipeCore = (innerRadius * 0.62f).coerceIn(0.20f, 0.50f)
        val aspectCore = if (mode == AspectFallbackMode.HORIZONTAL_DEFAULT) {
            (0.5f / sourceAspectRatio).coerceIn(0.15f, 0.5f)
        } else {
            (0.5f * minOf(sourceAspectRatio, 1f)).coerceIn(0.15f, 0.5f)
        }
        val coreHalf = minOf(recipeCore, aspectCore)
        triangle.draw(targetFramebuffer, sourceTextureId, width, height) { program ->
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uCoreHalfExtent"), coreHalf)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSeamHalfWidth"), seamHalfWidthUv)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlurMinRadiusUv"), blurMinRadiusUv)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlurMaxRadiusUv"), blurMaxRadiusUv)
            GLES30.glUniform1i(
                GLES30.glGetUniformLocation(program, "uFallbackVertical"),
                if (mode == AspectFallbackMode.HORIZONTAL_DEFAULT) 0 else 1
            )
        }
    }

    override fun release() = triangle.release()
}

/** Concrete sharp copy pass used before the metallic and calligraphy overlays. */
class GlesQifTextureCopyPass : QifTextureCopyPass {
    private val triangle = GlesFullscreenTriangle()

    override fun create() {
        triangle.create(
            """
            #version 300 es
            precision highp float;
            in vec2 vUv;
            out vec4 fragColor;
            uniform sampler2D uSourceTex;
            void main() { fragColor = texture(uSourceTex, vUv); }
            """.trimIndent()
        )
    }

    override fun render(sourceTextureId: Int, targetFramebuffer: Int, width: Int, height: Int) {
        triangle.draw(targetFramebuffer, sourceTextureId, width, height)
    }

    override fun release() = triangle.release()
}
