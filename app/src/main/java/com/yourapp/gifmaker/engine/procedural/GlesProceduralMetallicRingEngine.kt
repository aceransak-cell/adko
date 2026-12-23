package com.yourapp.gifmaker.engine.procedural

import android.opengl.GLES30
import android.opengl.Matrix
import com.yourapp.gifmaker.engine.opengl.FrameEngine3D
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI

/**
 * GLES 3.0 renderer for the procedural mesh. All GL calls and destruction must
 * happen on the current EGL owner thread. The 3-12px physical bezel thickness
 * is kept independent from the recipe's inner mirror-mask radius.
 */
class GlesProceduralMetallicRingEngine(
    private val recipeId: Int = 0,
    private val catalog: ProceduralFrameCatalog = ProceduralFrameCatalog(),
    private val paletteArgb: IntArray = intArrayOf(
        0xFF252A31.toInt(), 0xFF77818C.toInt(), 0xFFE6EBF0.toInt(), 0xFFFFFFFF.toInt()
    ),
    private val radialSegments: Int = 160,
    private val tubeSegments: Int = 32
) : FrameEngine3D {
    private var program = 0
    private var vertexBuffer = 0
    private var indexBuffer = 0
    private var indexCount = 0
    private var ownerThread: Long? = null
    private val recipe = catalog.recipeAt(recipeId)
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val vp = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun create() {
        check(program == 0) { "Procedural ring is already created." }
        checkCurrentContext()
        ownerThread = Thread.currentThread().id
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        val ids = IntArray(2)
        GLES30.glGenBuffers(2, ids, 0)
        vertexBuffer = ids[0]
        indexBuffer = ids[1]
        check(vertexBuffer != 0 && indexBuffer != 0) { "Failed to allocate procedural ring buffers." }
        uploadMesh(ProceduralFrameMeshBuilder.build(recipe, 8f / 160f, radialSegments, tubeSegments))
        checkGl("create procedural ring")
    }

    override fun renderMetallicRing(
        timeSeconds: Float,
        thicknessRatio: Float,
        environmentTextureId: Int,
        innerMaskTextureId: Int
    ) {
        checkReady()
        require(environmentTextureId >= 0 && innerMaskTextureId >= 0)
        val thickness = thicknessRatio.coerceIn(3f / 160f, 12f / 160f)

        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, (timeSeconds * 1.8f + recipe.envRotationDeg) % 360f, 0f, 0f, 1f)
        Matrix.rotateM(model, 0, 7f, 1f, 0f, 0f)
        Matrix.orthoM(projection, 0, -1f, 1f, -1f, 1f, .1f, 10f)
        Matrix.setLookAtM(view, 0, 0f, 0f, 3.15f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)

        GLES30.glUseProgram(program)
        uniformMatrix("uMvp", mvp)
        uniformMatrix("uModel", model)
        uniform1f("uMetallic", recipe.metallic)
        uniform1f("uRoughness", recipe.roughness)
        uniform1f("uClearCoat", recipe.clearCoat)
        uniform1f("uCoatRoughness", recipe.clearCoatRoughness)
        uniform1f("uEngravingDepth", recipe.engravingDepth)
        uniform1f("uThicknessRatio", thickness)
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
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 32, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 32, 12)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 32, 24)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glUseProgram(0)
        checkGl("render procedural ring")
    }

    private fun uploadMesh(mesh: ProceduralMesh3D) {
        mesh.validate()
        val interleaved = FloatArray(mesh.vertexCount * 8)
        for (i in 0 until mesh.vertexCount) {
            val p = i * 3
            val uv = i * 2
            val dst = i * 8
            interleaved[dst] = mesh.positions[p]
            interleaved[dst + 1] = mesh.positions[p + 1]
            interleaved[dst + 2] = mesh.positions[p + 2]
            interleaved[dst + 3] = mesh.normals[p]
            interleaved[dst + 4] = mesh.normals[p + 1]
            interleaved[dst + 5] = mesh.normals[p + 2]
            interleaved[dst + 6] = mesh.uvs[uv]
            interleaved[dst + 7] = mesh.uvs[uv + 1]
        }
        val vertices = ByteBuffer.allocateDirect(interleaved.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(interleaved); position(0) }
        val indices = ByteBuffer.allocateDirect(mesh.indices.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer().apply { put(mesh.indices); position(0) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, vertices, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, indices, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        indexCount = mesh.indices.size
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

    private fun uniformPalette() {
        val colors = (paletteArgb.take(4) + List((4 - paletteArgb.size).coerceAtLeast(0)) { paletteArgb.lastOrNull() ?: -1 })
            .take(4)
        val values = FloatArray(12)
        for (i in 0..3) {
            val color = colors[i]
            values[i * 3] = ((color ushr 16) and 255) / 255f
            values[i * 3 + 1] = ((color ushr 8) and 255) / 255f
            values[i * 3 + 2] = (color and 255) / 255f
        }
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uPalette"), 4, values, 0)
    }
    private fun uniformMatrix(name: String, value: FloatArray) =
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, name), 1, false, value, 0)
    private fun uniform1f(name: String, value: Float) =
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, name), value)
    private fun uniform1i(name: String, value: Int) =
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), value)

    private fun checkReady() {
        check(program != 0) { "Procedural ring has not been created." }
        checkCurrentContext()
        check(ownerThread == Thread.currentThread().id) { "Procedural ring used outside its EGL owner thread." }
    }
    private fun checkCurrentContext() {
        check(android.opengl.EGL14.eglGetCurrentContext() != android.opengl.EGL14.EGL_NO_CONTEXT) {
            "A current EGL context is required."
        }
    }
    private fun checkGl(operation: String) {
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
            error("Procedural ring shader compile failed: $log")
        }
        return shader
    }
    private fun linkProgram(vertex: String, fragment: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = try { compileShader(GLES30.GL_FRAGMENT_SHADER, fragment) } catch (error: Throwable) {
            GLES30.glDeleteShader(vs)
            throw error
        }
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
            error("Procedural ring program link failed: $log")
        }
        return linked
    }

    private companion object {
        const val VERTEX_SHADER = """#version 300 es
            precision highp float;
            layout(location=0) in vec3 aPosition;
            layout(location=1) in vec3 aNormal;
            layout(location=2) in vec2 aUv;
            uniform mat4 uMvp;
            uniform mat4 uModel;
            uniform float uThicknessRatio;
            out vec3 vWorld;
            out vec3 vNormal;
            out vec2 vUv;
            void main() {
                // The mesh is uploaded once at the nominal 8px thickness.
                // Reconstruct the torus cross-section in the vertex shader so
                // animated 3-12px thickness changes do not rebuild CPU meshes
                // or reallocate/upload VBO and IBO storage on every frame.
                const float BASE_THICKNESS = 8.0 / 160.0;
                const float BASE_CENTER_RADIUS = 1.0 - BASE_THICKNESS * 0.5;
                float thicknessScale = uThicknessRatio / BASE_THICKNESS;
                float radialLength = length(aPosition.xy);
                vec2 radialDirection = normalize(aPosition.xy);
                float adjustedRadius = 1.0 - uThicknessRatio * 0.5
                    + (radialLength - BASE_CENTER_RADIUS) * thicknessScale;
                vec3 adjustedPosition = vec3(
                    radialDirection * adjustedRadius,
                    aPosition.z * thicknessScale
                );
                vec4 world = uModel * vec4(adjustedPosition, 1.0);
                vWorld = world.xyz;
                vNormal = normalize(mat3(uModel) * aNormal);
                vUv = aUv;
                gl_Position = uMvp * vec4(adjustedPosition, 1.0);
            }
        """
        const val FRAGMENT_SHADER = """#version 300 es
            precision highp float;
            in vec3 vWorld;
            in vec3 vNormal;
            in vec2 vUv;
            uniform sampler2D uEnvironment;
            uniform sampler2D uInnerMask;
            uniform int uHasMask;
            uniform vec3 uPalette[4];
            uniform float uMetallic;
            uniform float uRoughness;
            uniform float uClearCoat;
            uniform float uCoatRoughness;
            uniform float uEngravingDepth;
            uniform float uTime;
            out vec4 outColor;
            const float PI = 3.14159265359;
            void main() {
                vec3 N = normalize(vNormal);
                vec3 V = normalize(vec3(0.0, 0.0, 3.15) - vWorld);
                vec3 L = normalize(vec3(0.35, 0.72, 0.9));
                vec3 H = normalize(L + V);
                float diffuse = max(dot(N, L), 0.0);
                float rough = clamp(uRoughness, 0.02, 1.0);
                vec3 reflected = reflect(-V, N);
                vec2 envUv = vec2(atan(reflected.z, reflected.x) / (2.0 * PI) + 0.5,
                    asin(clamp(reflected.y, -1.0, 1.0)) / PI + 0.5);
                vec3 environment = texture(uEnvironment, envUv).rgb;
                float paletteT = fract(vUv.x * 2.0 + uTime * 0.018);
                vec3 base = mix(uPalette[0], uPalette[1], smoothstep(0.0, 0.42, paletteT));
                base = mix(base, uPalette[2], smoothstep(0.42, 0.78, paletteT));
                base = mix(base, uPalette[3], smoothstep(0.78, 1.0, paletteT) * 0.55);
                float engraving = 1.0 - uEngravingDepth * (0.5 + 0.5 * sin(vUv.x * 6.2831853 * 24.0));
                float fresnel = pow(1.0 - max(dot(N, V), 0.0), 5.0);
                float specular = pow(max(dot(N, H), 0.0), mix(128.0, 8.0, rough));
                float coatSpecular = pow(max(dot(N, H), 0.0), mix(256.0, 24.0, uCoatRoughness));
                vec3 metal = mix(base * (0.18 + diffuse * 0.72), environment, 0.25 + 0.62 * uMetallic);
                metal = metal * engraving + vec3(specular * 0.75 + coatSpecular * uClearCoat * 0.55 + fresnel * 0.18);
                float mask = uHasMask == 1 ? texture(uInnerMask, vUv).r : 1.0;
                metal *= mix(0.88, 1.0, mask);
                outColor = vec4(metal, 1.0);
            }
        """
    }
}
