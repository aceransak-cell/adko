package com.yourapp.gifmaker.engine.procedural

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

enum class MetalFamily {
    SMOOTH_CHROME, LIQUID_MERCURY, BRUSHED_TITANIUM, AGED_BRONZE,
    OBSIDIAN_ALLOY, CHAMFERED_PLATINUM, ENGRAVED_GOLD, WAVE_IRIDIUM
}

enum class ProfileShape {
    TORUS_ROUND, BEVELED_CHAMFER, STEPPED_CROWN, CONCAVE_GROOVE, ASYMMETRIC_LIP
}

data class ProceduralFrameRecipe(
    val id: Int,
    val family: MetalFamily,
    val profile: ProfileShape,
    val innerRadius: Float,
    val outerRadius: Float,
    val depthZ: Float,
    val thicknessVariation: Float,
    val engravingDepth: Float,
    val engravingFrequency: Int,
    val metallic: Float,
    val roughness: Float,
    val clearCoat: Float,
    val clearCoatRoughness: Float,
    val envRotationDeg: Float,
    val paletteWeightHint: Float
) {
    init {
        require(id >= 0)
        require(innerRadius in 0.55f..0.92f && outerRadius == 0.965f)
        require(innerRadius < outerRadius)
        require(depthZ in 0.08f..0.42f)
        require(thicknessVariation in 0f..0.35f)
        require(engravingDepth in 0f..0.65f)
        require(engravingFrequency > 0)
        require(metallic in 0f..1f && roughness in 0.02f..0.65f)
        require(clearCoat in 0f..1f && clearCoatRoughness in 0.02f..1f)
    }
}

/** Deterministic catalog: the first 100 recipes are curated; seed ids extend it. */
class ProceduralFrameCatalog(private val curatedCount: Int = 100) {
    init { require(curatedCount >= 100) }

    fun recipeAt(index: Int): ProceduralFrameRecipe {
        require(index >= 0) { "Recipe index must not be negative." }
        val family = MetalFamily.values()[index % MetalFamily.values().size]
        val profile = ProfileShape.values()[(index / MetalFamily.values().size) % ProfileShape.values().size]
        val wave = abs(sin((index + 1) * 0.61803398875 * PI)).toFloat()
        val (metallic, baseRoughness, coat, coatRoughness) = when (family) {
            MetalFamily.SMOOTH_CHROME -> floatArrayOf(1f, .06f, 1f, .03f)
            MetalFamily.LIQUID_MERCURY -> floatArrayOf(1f, .035f, 1f, .025f)
            MetalFamily.BRUSHED_TITANIUM -> floatArrayOf(.92f, .34f, .25f, .20f)
            MetalFamily.AGED_BRONZE -> floatArrayOf(.88f, .42f, .30f, .28f)
            MetalFamily.OBSIDIAN_ALLOY -> floatArrayOf(.76f, .18f, .85f, .08f)
            MetalFamily.CHAMFERED_PLATINUM -> floatArrayOf(1f, .12f, .70f, .06f)
            MetalFamily.ENGRAVED_GOLD -> floatArrayOf(1f, .16f, .60f, .10f)
            MetalFamily.WAVE_IRIDIUM -> floatArrayOf(.96f, .11f, .95f, .05f)
        }
        val innerBase = when (profile) {
            ProfileShape.TORUS_ROUND -> .80f
            ProfileShape.BEVELED_CHAMFER -> .78f
            ProfileShape.STEPPED_CROWN -> .77f
            ProfileShape.CONCAVE_GROOVE -> .79f
            ProfileShape.ASYMMETRIC_LIP -> .78f
        }
        val roughness = (baseRoughness + ((index % 13) - 6) * .012f).coerceIn(.02f, .65f)
        return ProceduralFrameRecipe(
            id = index,
            family = family,
            profile = profile,
            innerRadius = (innerBase - wave * .035f).coerceIn(.70f, .82f),
            outerRadius = .965f,
            depthZ = .14f + wave * .18f,
            thicknessVariation = .035f + (index % 9) * .032f,
            engravingDepth = (.05f + ((index * 7) % 10) * .045f).coerceIn(0f, .65f),
            engravingFrequency = 12 + (index % 7) * 6,
            metallic = metallic,
            roughness = roughness,
            clearCoat = coat,
            clearCoatRoughness = coatRoughness,
            envRotationDeg = (index * 19.5f) % 360f,
            paletteWeightHint = (.35f + roughness * .85f + wave * .18f).coerceIn(.25f, 1.4f)
        )
    }

    fun firstHundredRecipes(): List<ProceduralFrameRecipe> = (0 until 100).map(::recipeAt)
    fun recipes(count: Int): List<ProceduralFrameRecipe> {
        require(count >= 0)
        return (0 until count).map(::recipeAt)
    }
}
