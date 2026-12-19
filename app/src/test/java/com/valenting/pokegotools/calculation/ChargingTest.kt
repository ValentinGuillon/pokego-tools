package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.BattleMode
import com.valenting.pokegotools.data.MoveGroup
import org.junit.Assert.*
import org.junit.Test

class ChargingTest {
    private val engine = Charging(settings)
    private val pairs = ChargePairs(syntheticCatalog())

    @Test fun rolloutEarthquakeReference() {
        val result = engine.initialCharge(fast(), charged())!!
        assertEquals(ChargeStep(5, 7500L, 0, 65, 0), result)
        assertEquals(7.5, result.chargingTimeSeconds, 0.0)
        assertEquals(8L, engine.nameGiverChargeSeconds(fast(), charged()))
    }

    @Test fun sequencePreservesLeftoverEnergy() {
        val steps = engine.chargeSequence(fast(13, 3), charged(40), 4)!!
        assertEquals(listOf(4, 3, 3, 3), steps.map { it.fastUses })
        assertEquals(listOf(0, 12, 11, 10), steps.map { it.startingEnergy })
        assertEquals(listOf(12, 11, 10, 9), steps.map { it.remainingEnergy })
        assertEquals(listOf(6000L, 4500L, 4500L, 4500L), steps.map { it.chargingTimeMs })
    }

    @Test fun energyIsCappedBeforeSpending() {
        assertEquals(ChargeStep(1, 500, 90, 100, 0), engine.chargeOnce(25, 100, 500, 90))
        assertEquals(ChargeStep(1, 500, 0, 100, 65), engine.chargeOnce(120, 35, 500))
    }

    @Test fun storedEnergyCanChargeWithoutFastMoves() {
        val steps = engine.chargeSequence(fast(0), charged(40), 2, startingEnergy = 80)!!
        assertEquals(listOf(0, 0), steps.map { it.fastUses })
        assertEquals(listOf(40, 0), steps.map { it.remainingEnergy })
    }

    @Test fun zeroGainIsUnreachableWhenEnergyIsInsufficient() {
        assertEquals(null, engine.chargeOnce(0, 40, 500, 39))
        assertEquals(null, engine.chargeSequence(fast(0), charged(40)))
        assertEquals(null, engine.chargeSequence(fast(0), charged(40), 3, startingEnergy = 80))
    }

    @Test fun exactSecondsAreNotRoundedUpAgain() {
        assertEquals(2L, engine.nameGiverChargeSeconds(fast(10, 2), charged(20)))
        assertEquals(1L, engine.nameGiverChargeSeconds(fast(10, 1), charged(10)))
        assertEquals(0L, engine.chargeOnce(10, 10, 500, 10)!!.roundedUpSeconds)
    }

    @Test fun nonordinaryMovesAreNotEstimated() {
        assertEquals(null, engine.initialCharge(fast(status = "transform"), charged()))
        assertEquals(null, engine.initialCharge(fast(), charged(status = "incomplete-stats")))
    }

    @Test fun wrongModeOrRoleRejected() {
        rejects { engine.chargeSequence(fast().copy(mode = BattleMode.PVE), charged()) }
        rejects { engine.chargeSequence(charged(), fast()) }
    }

    @Test fun invalidChargingInputsRejected() {
        rejects { engine.chargeOnce(-1, 50, 500) }
        rejects { engine.chargeOnce(1, 0, 500) }
        rejects { engine.chargeOnce(1, 101, 500) }
        rejects { engine.chargeOnce(1, 50, 0) }
        rejects { engine.chargeOnce(1, 50, 500, -1) }
        rejects { engine.chargeOnce(1, 50, 500, 101) }
        rejects { engine.chargeSequence(fast(), charged(), -1) }
        rejects { engine.chargeSequence(fast().copy(durationMs = 501), charged()) }
    }

    @Test fun largeIntegerInputsDoNotOverflow() {
        val large = Charging(settings.copy(maxEnergy = Int.MAX_VALUE))
        assertEquals(ChargeStep(1, 500, 0, Int.MAX_VALUE, 0), large.chargeOnce(Int.MAX_VALUE, Int.MAX_VALUE, 500))
        assertEquals(Int.MAX_VALUE.toLong() * Int.MAX_VALUE, large.chargeOnce(1, Int.MAX_VALUE, Int.MAX_VALUE)!!.chargingTimeMs)
    }

    @Test fun configurableEnergyCapAndTurnDuration() {
        val configured = Charging(settings.copy(maxEnergy = 50, turnDurationMs = 250))
        val step = configured.initialCharge(fast(20, 2).copy(durationMs = 500), charged(45))!!
        assertEquals(ChargeStep(3, 1500L, 0, 50, 5), step)
    }

    @Test fun zeroRepetitionsProducesEmptySequence() {
        assertEquals(emptyList<ChargeStep>(), engine.chargeSequence(fast(), charged(), 0))
    }

    @Test fun profilePairsAreDeduplicatedAndGroupsRetained() {
        val result = pairs.forProfile("profile", setOf(MoveGroup.FAST, MoveGroup.ELITE_FAST, MoveGroup.CHARGED))
        assertEquals(4, result.size)
        assertEquals(setOf("f1" to "c1", "f1" to "c2", "f2" to "c1", "f2" to "c2"),
            result.map { it.fast.move.id to it.charged.move.id }.toSet())
        assertEquals(setOf(MoveGroup.FAST, MoveGroup.ELITE_FAST), result.first { it.fast.move.id == "f1" }.fast.groups)
        assertTrue(result.all { it.steps?.size == 4 })
    }

    @Test fun explicitShadowGroupsAndEmptyGroups() {
        val result = pairs.forProfile("profile", setOf(MoveGroup.FAST, MoveGroup.SHADOW))
        assertEquals(2, result.size)
        assertTrue(result.all { it.charged.move.id == "c3" && it.charged.groups == setOf(MoveGroup.SHADOW) })
        assertTrue(pairs.forProfile("profile", emptySet()).isEmpty())
        assertTrue(pairs.forProfile("profile", setOf(MoveGroup.FAST)).isEmpty())
    }

    @Test fun customPairsIndependentOfPokemonCompatibility() {
        val result = pairs.custom("f2", "c3", repetitions = 2)
        assertEquals("f2", result.fast.move.id)
        assertEquals("c3", result.charged.move.id)
        assertTrue(result.fast.groups.isEmpty() && result.charged.groups.isEmpty())
        assertEquals(2, result.steps!!.size)
        assertEquals(null, pairs.custom("unreachable", "c1").steps)
    }

    @Test fun invalidCustomPairsRejected() {
        rejects { pairs.custom("c1", "f1") }
        rejects { pairs.custom("special", "c1") }
        rejects { pairs.custom("f1", "c1", 0) }
    }
}
