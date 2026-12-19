package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.PokemonType.*
import org.junit.Assert.*
import org.junit.Test

class TypeRelationsTest {
    private val relations = TypeRelations(syntheticCatalog())

    @Test fun dualTypeOrderDoesNotMatter() {
        assertEquals(TypeConfiguration.of(GRASS, STEEL), TypeConfiguration.of(STEEL, GRASS))
        assertEquals(1, setOf(TypeConfiguration.of(GRASS, STEEL), TypeConfiguration.of(STEEL, GRASS)).size)
    }

    @Test fun duplicateTypeRejected() = rejects { TypeConfiguration.of(FIRE, FIRE) }

    @Test fun singleResistanceUsesIncomingDirection() {
        assertEquals(1.6, relations.resistance(TypeConfiguration.of(FIRE)).getValue(WATER), 1e-12)
        assertEquals(0.625, relations.resistance(TypeConfiguration.of(WATER)).getValue(FIRE), 1e-12)
    }

    @Test fun dualResistanceMultipliesBothFactors() {
        assertEquals(2.56, relations.resistance(TypeConfiguration.of(GRASS, STEEL)).getValue(FIRE), 1e-12)
        assertEquals(1.0, relations.resistance(TypeConfiguration.of(GRASS, WATER)).getValue(FIRE), 1e-12)
        assertEquals(0.390625, relations.resistance(TypeConfiguration.of(GRASS, WATER)).getValue(WATER), 1e-12)
        assertEquals(0.625, relations.resistance(TypeConfiguration.of(FLYING, STEEL)).getValue(GROUND), 1e-12)
    }

    @Test fun standaloneAndOverlappingPairsRemainIndependent() {
        val selected = listOf(TypeConfiguration.of(GRASS), TypeConfiguration.of(GRASS, WATER),
            TypeConfiguration.of(GRASS, STEEL), TypeConfiguration.of(STEEL, GRASS))
        assertEquals(3, relations.resistance(selected).size)
        assertEquals(setOf(GRASS, WATER, STEEL), relations.effectiveness(selected).keys)
        assertEquals(18, relations.effectiveness(selected).getValue(GRASS).size)
    }

    @Test fun effectivenessUsesOutgoingDirection() {
        assertEquals(0.625, relations.effectiveness(FIRE).getValue(WATER), 1e-12)
        assertEquals(1.6, relations.effectiveness(WATER).getValue(FIRE), 1e-12)
    }

    @Test fun defensiveCoverageUsesMinimumOfWholeConfigurations() {
        val selected = listOf(TypeConfiguration.of(GRASS, STEEL), TypeConfiguration.of(WATER))
        assertEquals(0.625, relations.defensiveCoverage(selected).getValue(FIRE), 1e-12)
        assertEquals(0.625, relations.defensiveCoverage(selected).getValue(WATER), 1e-12)
        // Cannot combine the best component of one configuration with another configuration.
        assertEquals(2.56, relations.defensiveCoverage(listOf(TypeConfiguration.of(GRASS, STEEL))).getValue(FIRE), 1e-12)
    }

    @Test fun offensiveCoverageUsesMaximumNotProduct() {
        val selected = listOf(TypeConfiguration.of(FIRE, WATER))
        assertEquals(1.6, relations.offensiveCoverage(selected).getValue(GRASS), 1e-12)
        assertEquals(1.6, relations.offensiveCoverage(selected).getValue(FIRE), 1e-12)
        assertEquals(0.625, relations.offensiveCoverage(selected).getValue(WATER), 1e-12)
    }

    @Test fun emptySelectionProducesNoResults() {
        val selected = emptyList<TypeConfiguration>()
        assertTrue(relations.resistance(selected).isEmpty())
        assertTrue(relations.effectiveness(selected).isEmpty())
        assertTrue(relations.defensiveCoverage(selected).isEmpty())
        assertTrue(relations.offensiveCoverage(selected).isEmpty())
    }
}
