package com.yourapp.gifmaker.engine.procedural

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class ProceduralMesh3D(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun validate() {
        require(positions.isNotEmpty() && positions.size % 3 == 0)
        require(normals.size == positions.size)
        require(uvs.size == vertexCount * 2)
        require(indices.isNotEmpty() && indices.size % 3 == 0)
        require(indices.all { it in 0 until vertexCount })
        require(positions.all { it.isFinite() } && normals.all { it.isFinite() } && uvs.all { it.isFinite() })
    }
}

/** Builds a closed, indexed toroidal bezel with profile and engraving modulation. */
object ProceduralFrameMeshBuilder {
    fun build(recipe: ProceduralFrameRecipe, ringThicknessRatio: Float = 8f / 160f, radialSegments: Int = 160, tubeSegments: Int = 32): ProceduralMesh3D {
        require(radialSegments in 32..512 && tubeSegments in 12..96)
        val stride = tubeSegments + 1
        val vertexCount = (radialSegments + 1) * stride
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        val safeThickness = ringThicknessRatio.coerceIn(3f / 160f, 12f / 160f)
        val meshOuterRadius = 1f // fixed 160px outer radius in the 320x320 output
        val meshInnerRadius = meshOuterRadius - safeThickness
        val centerRadius = (meshInnerRadius + meshOuterRadius) * .5f
        val tubeRadius = (meshOuterRadius - meshInnerRadius) * .5f

        for (i in 0..radialSegments) {
            val u = i.toFloat() / radialSegments
            val theta = (u * 2.0 * PI).toFloat()
            val ct = cos(theta)
            val st = sin(theta)
            val thickness = 1f + recipe.thicknessVariation * sin(theta * 2f)
            val engraving = 1f - recipe.engravingDepth * .22f *
                (.5f + .5f * sin(theta * recipe.engravingFrequency))
            for (j in 0..tubeSegments) {
                val v = j.toFloat() / tubeSegments
                val phi = (v * 2.0 * PI).toFloat()
                val profileZ = when (recipe.profile) {
                    ProfileShape.TORUS_ROUND -> 1f
                    ProfileShape.BEVELED_CHAMFER -> .82f + .18f * cos(phi * 2f)
                    ProfileShape.STEPPED_CROWN -> .78f + .22f * sin(phi * 3f)
                    ProfileShape.CONCAVE_GROOVE -> 1f - .20f * cos(phi)
                    ProfileShape.ASYMMETRIC_LIP -> .86f + .14f * cos(phi + theta * .5f)
                }
                val minor = (tubeRadius * thickness * engraving).coerceAtLeast(.012f)
                val radial = centerRadius + minor * cos(phi)
                val p = (i * stride + j) * 3
                positions[p] = radial * ct
                positions[p + 1] = radial * st
                positions[p + 2] = minor * sin(phi) * recipe.depthZ * 5.5f * profileZ

                // Analytic torus normal, adjusted for the sculpted profile and normalized.
                val nx = cos(phi) * ct
                val ny = cos(phi) * st
                val nz = sin(phi) / profileZ.coerceAtLeast(.35f)
                val length = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(.00001f)
                normals[p] = nx / length
                normals[p + 1] = ny / length
                normals[p + 2] = nz / length
                val uv = (i * stride + j) * 2
                uvs[uv] = u
                uvs[uv + 1] = v
            }
        }

        val indices = IntArray(radialSegments * tubeSegments * 6)
        var cursor = 0
        for (i in 0 until radialSegments) for (j in 0 until tubeSegments) {
            val a = i * stride + j
            val b = a + stride
            val c = b + 1
            val d = a + 1
            indices[cursor++] = a
            indices[cursor++] = b
            indices[cursor++] = d
            indices[cursor++] = b
            indices[cursor++] = c
            indices[cursor++] = d
        }
        return ProceduralMesh3D(positions, normals, uvs, indices).also { it.validate() }
    }
}
