package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.BaseStats
import com.valenting.pokegotools.data.PokemonType.*
import org.junit.Assert.*
import org.junit.Test

class CombatStatsTest {
    private val engine = CombatStats(settings)

    @Test fun ivsAddedInAttackDefenseStaminaOrder() {
        val stats = engine.adjusted(BaseStats(100, 200, 300), IndividualValues(15, 7, 0))
        assertEquals(AdjustedStats(115.0, 207.0, 300.0), stats)
        assertEquals(253.5, stats.averageDefenseStamina, 0.0)
        assertEquals(253L, stats.wholeAverageDefenseStamina)
    }

    @Test fun shadowUsesCatalogFactorsAndDoesNotChangeStamina() {
        val stats = engine.adjusted(BaseStats(100, 200, 300), IndividualValues(15, 7, 0), shadow = true)
        assertEquals(138.0, stats.attack, 1e-12)
        assertEquals(172.4999931, stats.defense, 1e-9)
        assertEquals(300.0, stats.stamina, 0.0)
        assertEquals(236L, stats.wholeAverageDefenseStamina)
    }

    @Test fun legacyTruncationIsAppliedOnlyAtEnd() {
        val stats = engine.adjusted(BaseStats(101, 101, 101), IndividualValues(0, 0, 0), true)
        assertEquals(121.2, stats.attack, 1e-12)
        assertEquals(121L, stats.wholeAttack)
        assertEquals(92L, stats.wholeAverageDefenseStamina)
    }

    @Test fun circledIvSymbolsAndTotal() {
        val values = IndividualValues(0, 9, 15)
        assertEquals("⓪⑨⓯", values.circled)
        assertEquals(24, values.total)
        assertEquals(45, IndividualValues(15, 15, 15).total)
        assertEquals("①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⓯", (1..15).joinToString("") { IndividualValues(it, 0, 0).circled.first().toString() })
    }

    @Test fun invalidIvAndBaseStatsRejected() {
        rejects { IndividualValues(-1, 0, 0) }
        rejects { IndividualValues(0, 16, 0) }
        rejects { IndividualValues(0, 0, 16) }
        rejects { engine.adjusted(BaseStats(0, 100, 100), IndividualValues(0, 0, 0)) }
    }

    @Test fun stabAppliedOnlyOnceToMatchingType() {
        val move = charged(type = FIRE)
        assertEquals(144.0, engine.powerWithStab(move, listOf(FIRE, FLYING))!!, 1e-12)
        assertEquals(144.0, engine.powerWithStab(move, listOf(FIRE, FIRE))!!, 1e-12)
        assertEquals(120.0, engine.powerWithStab(move, listOf(WATER))!!, 0.0)
        assertEquals(120.0, engine.powerWithStab(move, emptyList())!!, 0.0)
    }

    @Test fun missingOrSpecialPowerIsNotInvented() {
        assertEquals(null, engine.powerWithStab(charged().copy(power = null), listOf(GROUND)))
        assertEquals(null, engine.powerWithStab(charged(status = "transform"), listOf(GROUND)))
        assertEquals(0.0, engine.powerWithStab(fast().copy(power = 0.0), listOf(ROCK))!!, 0.0)
    }

    @Test fun modifiersComeFromDatabaseRatherThanConstants() {
        val custom = CombatStats(settings.copy(shadowAttackMultiplier = 1.5, shadowDefenseMultiplier = 0.5,
            sameTypeAttackBonusMultiplier = 1.3))
        assertEquals(AdjustedStats(150.0, 50.0, 100.0), custom.adjusted(BaseStats(100, 100, 100), IndividualValues(0, 0, 0), true))
        assertEquals(156.0, custom.powerWithStab(charged(), listOf(GROUND))!!, 1e-12)
    }
}
