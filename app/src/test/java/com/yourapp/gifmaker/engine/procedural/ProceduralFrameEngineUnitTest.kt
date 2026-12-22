package com.yourapp.gifmaker.engine.procedural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProceduralFrameEngineUnitTest {
    @Test fun catalogContainsOneHundredDistinctStableRecipes() {
        val catalog = ProceduralFrameCatalog()
        val recipes = catalog.firstHundredRecipes()
        assertEquals(100, recipes.size)
        assertEquals(100, recipes.map { it.id }.toSet().size)
        assertTrue(recipes.all { it.innerRadius < it.outerRadius })
        assertEquals(catalog.recipeAt(37), catalog.recipeAt(37))
        assertTrue(catalog.recipeAt(1000).id == 1000)
    }

    @Test fun meshHasValidTopologyAndFiniteAttributes() {
        val mesh = ProceduralFrameMeshBuilder.build(ProceduralFrameCatalog().recipeAt(42))
        assertEquals((160 + 1) * (32 + 1), mesh.vertexCount)
        assertEquals(160 * 32 * 2, mesh.triangleCount)
        mesh.validate()
        assertTrue(mesh.indices.maxOrNull()!! < mesh.vertexCount)
    }

    @Test fun allFamiliesAndProfilesAreRepresentedInCuratedCatalog() {
        val recipes = ProceduralFrameCatalog().firstHundredRecipes()
        assertEquals(MetalFamily.values().toSet(), recipes.map { it.family }.toSet())
        assertEquals(ProfileShape.values().toSet(), recipes.map { it.profile }.toSet())
    }
}
