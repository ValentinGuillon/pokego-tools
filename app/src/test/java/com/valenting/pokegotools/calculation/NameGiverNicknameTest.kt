package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.*
import com.valenting.pokegotools.data.PokemonType.*
import org.junit.Assert.*
import org.junit.Test

class NameGiverNicknameTest {
    private val example = NameGiverResult(AdjustedStats(235.9, 172.0, 201.0),
        IndividualValues(15, 14, 13), 8, 259.0, 259.0, 7.0, 7.0)

    @Test fun exactAgreedOrderAndLength() {
        assertEquals("235⓯⑭⑬186⑧⑦㉕", example.nickname)
        assertEquals(12, example.nickname!!.length)
    }

    @Test fun onlyPerfectIvsUseFilledCircle() {
        assertEquals("235⓯⓯⓯186⑮⑮⑮", example.copy(ivs = IndividualValues(15,15,15),
            fastDpsWithStab = 15.0, roundedChargeSeconds = 15, chargedPowerWithStab = 150.0).nickname)
    }

    @Test fun ordinarySymbolsCoverZeroThroughFifty() {
        val expected = "⓪①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳㉑㉒㉓㉔㉕㉖㉗㉘㉙㉚㉛㉜㉝㉞㉟㊱㊲㊳㊴㊵㊶㊷㊸㊹㊺㊻㊼㊽㊾㊿"
        assertEquals(expected, (0L..50L).joinToString("") { circledNumber(it)!! })
        assertNull(circledNumber(-1))
        assertNull(circledNumber(51))
    }

    @Test fun truncationAndZeroAreExplicit() {
        assertEquals("235⓯⑭⑬186⑧⑧⑪", example.copy(fastDpsWithStab = 8.4, chargedPowerWithStab = 119.9).nickname)
        assertEquals("235⓯⑭⑬186⑧⓪⓪", example.copy(fastDpsWithStab = 0.0, chargedPowerWithStab = 9.99).nickname)
    }

    @Test fun damageRoundsDownAndFractionalChargeTimeRoundsUp() {
        val step = Charging(settings).initialCharge(fast(gain = 2, turns = 1), charged(cost = 37))!!
        assertEquals(9.5, step.chargingTimeSeconds, 0.0)
        assertEquals(10L, step.roundedUpSeconds)
        assertEquals("235⓯⑭⑬186⑩⑨㉕", example.copy(
            roundedChargeSeconds = step.roundedUpSeconds, fastDpsWithStab = 9.6,
            chargedPowerWithStab = 259.0).nickname)
    }

    @Test fun smallStatsNotPaddedAndOversizeNotSilentlyChanged() {
        assertEquals("95⓯⑭⑬86⑧⑦㉕", example.copy(stats = AdjustedStats(95.0, 86.0, 86.0)).nickname)
        assertNull(example.copy(stats = AdjustedStats(1000.0, 172.0, 201.0)).nickname)
        assertNull(example.copy(fastDpsWithStab = 51.0).nickname)
        assertNull(example.copy(roundedChargeSeconds = 51).nickname)
        assertNull(example.copy(chargedPowerWithStab = 510.0).nickname)
        assertNull(example.copy(fastDpsWithStab = Double.NaN).nickname)
    }

    private fun engine(types: List<PokemonType>): NameGiver {
        val source = syntheticCatalog()
        val profile = source.profiles.getValue("profile").copy(types = types)
        val species = Species(1, "TEST", "Test", null, emptyList(), listOf(profile.id), listOf("form"))
        return NameGiver(PokemonCatalog(source.settings, source.typeChart, mapOf(1 to species),
            mapOf("form" to PokemonForm("form", 1, null, null, false, "base", null)),
            mapOf(profile.id to profile), mapOf("form" to FormLink(profile.id, emptyList(), emptyList())),
            emptyMap(), source.moves, emptyMap(), emptyMap(), emptyMap(), emptyMap()))
    }
    private val draft = NameGiverDraft("form:form", 15, 14, 13, false, "f1", "c1")

    @Test fun actualEngineAppliesStabAndUsesFastPowerPerSecond() {
        val result = engine(listOf(ROCK, GROUND)).result(draft)!!
        assertEquals(7.0 / 1.5, result.fastDps, 1e-10)
        assertEquals(5.6, result.fastDpsWithStab, 1e-10)
        assertEquals(120.0, result.chargedPower, 0.0)
        assertEquals(144.0, result.chargedPowerWithStab, 1e-10)
        assertEquals(8L, result.roundedChargeSeconds)
        assertEquals("115⓯⑭⑬113⑧⑤⑭", result.nickname)
    }

    @Test fun nonMatchingTypeHasNoStabAndShadowOnlyChangesStats() {
        val result = engine(listOf(WATER)).result(draft)!!
        assertEquals("115⓯⑭⑬113⑧④⑫", result.nickname)
        val shadow = engine(listOf(ROCK, GROUND)).result(draft.copy(shadow = true))!!
        assertEquals("138⓯⑭⑬103⑧⑤⑭", shadow.nickname)
    }
}
