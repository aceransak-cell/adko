package com.yourapp.gifmaker.engine.opengl

import android.opengl.GLES30
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI

/**
 * Actual GLES 3.0 toroidal bezel renderer.
 *
 * The bezel is a closed indexed mesh (major/minor radii), not a 2D ring painted
 * into a bitmap. It owns its program and buffers and must be used only while
 * the QIF EGL context is current.
 *
 * environmentTextureId is an equirectangular GL_TEXTURE_2D environment map.
 * innerMaskTextureId is an optional GL_TEXTURE_2D mask; zero disables it.
 */
class GlesMetallicRingEngine(
    private val paletteArgb: IntArray = intArrayOf(
        0xFF252A31.toInt(), 0xFF77818C.toInt(), 0xFFE6EBF0.toInt(), 0xFFFFFFFF.toInt()
    ),
    private val metallic: Float = 0.92f,
    private val roughness: Float = 0.22f,
    private val specularIntensity: Float = 0.9f,
    private val radialSegments: Int = 96,
    private val tubeSegments: Int = 20
) : FrameEngine3D {
    private var program = 0
    private var vertexBuffer = 0
    private var indexBuffer = 0
    private var indexCount = 0
    private var ownerThread: Long? = null

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun create() {
        check(program == 0) { "Metallic ring engine is already created." }
        checkGlOwner()
        ownerThread = Thread.currentThread().id
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        val mesh = buildTorusParameterMesh(radialSegments, tubeSegments)
        indexCount = mesh.second.size

        val buffers = IntArray(2)
        GLES30.glGenBuffers(2, buffers, 0)
        vertexBuffer = buffers[0]
        indexBuffer = buffers[1]

        val vertexData = ByteBuffer.allocateDirect(mesh.first.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertexData.put(mesh.first)
        vertexData.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, mesh.first.size * 4, vertexData, GLES30.GL_STATIC_DRAW
        )

        val indexData = ByteBuffer.allocateDirect(mesh.second.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
        indexData.put(mesh.second)
        indexData.position(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.second.size * 2, indexData, GLES30.GL_STATIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        checkNoGlError("create metallic ring")
    }

    override fun renderMetallicRing(
        timeSeconds: Float,
        thicknessRatio: Float,
        environmentTextureId: Int,
        innerMaskTextureId: Int
    ) {
        checkReady()
        require(environmentTextureId >= 0 && innerMaskTextureId >= 0)
        // The fixed 160 px outer radius leaves the entire 3..12 px bezel thickness inward.
        val thickness = thicknessRatio.coerceIn(3f / 160f, 12f / 160f)
        val majorRadius = 1f - thickness * 0.5f
        val minorRadius = thickness * 0.5f

        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, (timeSeconds * 1.8f) % 360f, 0f, 0f, 1f)
        Matrix.rotateM(model, 0, 7f, 1f, 0f, 0f)
        // Orthographic projection maps the world-space outer radius 1.0 to 160 px.
        // Depth, bevel and reflections remain genuinely 3D; only framing is fixed.
        Matrix.orthoM(projection, 0, -1f, 1f, -1f, 1f, 0.1f, 10f)
        Matrix.setLookAtM(view, 0, 0f, 0f, 3.15f, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)

        GLES30.glUseProgram(program)
        uniformMatrix("uMvp", mvp)
        uniformMatrix("uModel", model)
        uniform1f("uMajorRadius", majorRadius)
        uniform1f("uMinorRadius", minorRadius)
        uniform1f("uMetallic", metallic.coerceIn(0f, 1f))
        uniform1f("uRoughness", roughness.coerceIn(0.04f, 1f))
        uniform1f("uSpecular", specularIntensity.coerceIn(0f, 1f))
        uniform1f("uTime", timeSeconds)
        uniformPalette()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, environmentTextureId)
        uniform1i("uEnvironment", 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, innerMaskTextureId)
        uniform1i("uInnerMask", 1)
        uniform1i("uHasMask", if (innerMaskTextureId != 0) 1 else 0)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
        val coord = GLES30.glGetAttribLocation(program, "aRingCoord")
        val uv = GLES30.glGetAttribLocation(program, "aUv")
        GLES30.glEnableVertexAttribArray(coord)
        GLES30.glEnableVertexAttribArray(uv)
        GLES30.glVertexAttribPointer(coord, 4, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glVertexAttribPointer(uv, 2, GLES30.GL_FLOAT, false, 24, 16)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glDisableVertexAttribArray(coord)
        GLES30.glDisableVertexAttribArray(uv)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glUseProgram(0)
        checkNoGlError("render metallic ring")
    }

    override fun release() {
        if (program == 0 && vertexBuffer == 0 && indexBuffer == 0) return
        checkReady()
        if (indexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(indexBuffer), 0)
        if (vertexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(vertexBuffer), 0)
        if (program != 0) GLES30.glDeleteProgram(program)
        program = 0
        vertexBuffer = 0
        indexBuffer = 0
        indexCount = 0
        ownerThread = null
    }

    private fun buildTorusParameterMesh(radial: Int, tube: Int): Pair<FloatArray, ShortArray> {
        require(radial in 24..256 && tube in 8..64)
        val vertices = FloatArray((radial + 1) * (tube + 1) * 6)
        var cursor = 0
        for (i in 0..radial) {
            val theta = (i.toFloat() / radial) * (2f * PI.toFloat())
            val ct = kotlin.math.cos(theta)
            val st = kotlin.math.sin(theta)
            for (j in 0..tube) {
                val phi = (j.toFloat() / tube) * (2f * PI.toFloat())
                vertices[cursor++] = ct
                vertices[cursor++] = st
                vertices[cursor++] = kotlin.math.cos(phi)
                vertices[cursor++] = kotlin.math.sin(phi)
                vertices[cursor++] = i.toFloat() / radial
                vertices[cursor++] = j.toFloat() / tube
            }
        }
        val indices = ShortArray(radial * tube * 6)
        cursor = 0
        val row = tube + 1
        for (i in 0 until radial) {
            for (j in 0 until tube) {
                val a = i * row + j
                val b = a + row
                indices[cursor++] = a.toShort()
                indices[cursor++] = b.toShort()
                indices[cursor++] = (a + 1).toShort()
                indices[cursor++] = (a + 1).toShort()
                indices[cursor++] = b.toShort()
                indices[cursor++] = (b + 1).toShort()
            }
        }
        return vertices to indices
    }

    private fun uniformPalette() {
        val colors = paletteArgb.take(4).let { values ->
            if (values.size >= 4) values else values + List(4 - values.size) { values.lastOrNull() ?: -1 }
        }
        val location = GLES30.glGetUniformLocation(program, "uPalette")
        val values = FloatArray(12)
        for (i in 0..3) {
            val color = colors[i]
            values[i * 3] = ((color shr 16) and 0xFF) / 255f
            values[i * 3 + 1] = ((color shr 8) and 0xFF) / 255f
            values[i * 3 + 2] = (color and 0xFF) / 255f
        }
        GLES30.glUniform3fv(location, 4, values, 0)
    }

    private fun uniformMatrix(name: String, value: FloatArray) {
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, name), 1, false, value, 0)
    }
    private fun uniform1f(name: String, value: Float) {
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, name), value)
    }
    private fun uniform1i(name: String, value: Int) {
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), value)
    }

    private fun checkReady() {
        check(program != 0) { "Metallic ring engine has not been created." }
        checkGlOwner()
        check(ownerThread == Thread.currentThread().id) { "Metallic ring used outside its EGL owner thread." }
    }
    private fun checkGlOwner() {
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
            error("Metallic ring shader compilation failed: $log")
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
            error("Metallic ring program link failed: $log")
        }
        return linked
    }

    private companion object {
        const val VERTEX_SHADER = """#version 300 es
            precision highp float;
            layout(location=0) in vec4 aRingCoord;
            layout(location=1) in vec2 aUv;
            uniform mat4 uMvp;
            uniform mat4 uModel;
            uniform float uMajorRadius;
            uniform float uMinorRadius;
            out vec3 vWorldPosition;
            out vec3 vNormal;
            out vec2 vUv;
            void main() {
                float radial = uMajorRadius + uMinorRadius * aRingCoord.z;
                vec3 localPosition = vec3(
                    radial * aRingCoord.x,
                    radial * aRingCoord.y,
                    uMinorRadius * aRingCoord.w
                );
                vec3 localNormal = normalize(vec3(
                    aRingCoord.z * aRingCoord.x,
                    aRingCoord.z * aRingCoord.y,
                    aRingCoord.w
                ));
                vec4 world = uModel * vec4(localPosition, 1.0);
                vWorldPosition = world.xyz;
                vNormal = normalize(mat3(uModel) * localNormal);
                vUv = aUv;
                gl_Position = uMvp * vec4(localPosition, 1.0);
            }
        """
        const val FRAGMENT_SHADER = """#version 300 es
            precision highp float;
            in vec3 vWorldPosition;
            in vec3 vNormal;
            in vec2 vUv;
            uniform sampler2D uEnvironment;
            uniform sampler2D uInnerMask;
            uniform int uHasMask;
            uniform vec3 uPalette[4];
            uniform float uMetallic;
            uniform float uRoughness;
            uniform float uSpecular;
            uniform float uTime;
            out vec4 outColor;
            const float PI = 3.14159265359;
            void main() {
                vec3 N = normalize(vNormal);
                vec3 V = normalize(vec3(0.0, 0.0, 3.15) - vWorldPosition);
                vec3 L = normalize(vec3(0.35, 0.72, 0.9));
                vec3 H = normalize(L + V);
                float diffuse = max(dot(N, L), 0.0);
                float rough = clamp(uRoughness, 0.04, 1.0);
                float mask = uHasMask == 1 ? texture(uInnerMask, vUv).r : 1.0;
                vec3 reflected = reflect(-V, N);
                vec2 envUv = vec2(
                    atan(reflected.z, reflected.x) / (2.0 * PI) + 0.5,
                    asin(clamp(reflected.y, -1.0, 1.0)) / PI + 0.5
                );
                vec3 environment = texture(uEnvironment, envUv).rgb;
                float paletteT = fract(vUv.x * 2.0 + uTime * 0.018);
                vec3 base = mix(uPalette[0], uPalette[1], smoothstep(0.0, 0.42, paletteT));
                base = mix(base, uPalette[2], smoothstep(0.42, 0.78, paletteT));
                base = mix(base, uPalette[3], smoothstep(0.78, 1.0, paletteT) * 0.55);
                float fresnel = pow(1.0 - max(dot(N, V), 0.0), 5.0);
                float exponent = mix(128.0, 8.0, rough);
                float specular = pow(max(dot(N, H), 0.0), exponent) * uSpecular;
                vec3 metal = mix(base * (0.18 + diffuse * 0.72), environment, 0.25 + 0.62 * uMetallic);
                metal += vec3(specular * (0.4 + fresnel) + fresnel * 0.22);
                metal *= mix(0.82, 1.0, mask);
                outColor = vec4(metal, 1.0);
            }
        """
    }
}
