package com.valenting.pokegotools.calculation

import org.junit.Assert.*
import org.junit.Test

class NameGiverDraftTest {
    @Test fun noAssumedIvs() {
        val draft = NameGiverDraft()
        assertEquals(null, draft.ivs)
        assertFalse(draft.shadow)
    }
    @Test fun allThreeIvsRequired() {
        val draft = NameGiverDraft(attackIv = 0, defenseIv = 15)
        assertEquals(null, draft.ivs)
        assertEquals(IndividualValues(0, 15, 3), draft.copy(staminaIv = 3).ivs)
    }
    @Test fun switchingPokemonClearsAllInputsExceptSearchQuery() {
        val draft = NameGiverDraft("form:a", 15, 12, 0, true, "fast", "charged", "99001")
        val updated = draft.selectPokemon("form:b")
        assertEquals(NameGiverDraft(pokemonKey = "form:b", pokemonQuery = "99001"), updated)
        assertEquals(NameGiverField.ATTACK, updated.nextMissingAfter(NameGiverField.POKEMON, true, true))
    }
    @Test fun reselectingSamePokemonRetainsAllInputs() {
        val draft = NameGiverDraft("form:a", 15, 12, 0, true, "fast", "charged", "99001")
        assertEquals(draft, draft.selectPokemon("form:a"))
    }
    @Test fun initialSelectionAlsoStartsFresh() {
        val draft = NameGiverDraft(attackIv = 15, defenseIv = 12, staminaIv = 0,
            shadow = true, pokemonQuery = "99001")
        val updated = draft.selectPokemon("form:a")
        assertEquals(NameGiverDraft(pokemonKey = "form:a", pokemonQuery = "99001"), updated)
        assertEquals(NameGiverField.ATTACK, updated.nextMissingAfter(NameGiverField.POKEMON, true, true))
    }
    @Test fun searchQueryPersistsWhenChoosingOrChangingForm() {
        val draft = NameGiverDraft(pokemonQuery = "99001")
        assertEquals("99001", draft.selectPokemon("form:a").selectPokemon("form:b").pokemonQuery)
        assertEquals("", NameGiverDraft().pokemonQuery)
    }
    @Test fun advanceSkipsCompletedFieldsAndStopsAtEnd() {
        val d = NameGiverDraft("form:a", 15, null, 0, false, "fast", null)
        assertEquals(NameGiverField.DEFENSE, d.nextMissingAfter(NameGiverField.POKEMON, true, true))
        assertEquals(NameGiverField.CHARGED, d.copy(defenseIv = 14).nextMissingAfter(NameGiverField.DEFENSE, true, true))
        assertEquals(null, d.nextMissingAfter(NameGiverField.CHARGED, true, true))
        assertEquals(null, d.copy(defenseIv = 14, chargedId = "charged").nextMissingAfter(NameGiverField.POKEMON, true, true))
    }
    @Test fun advanceSkipsUnavailableMovesWithoutWrapping() {
        val d = NameGiverDraft(attackIv = 0, defenseIv = 15, staminaIv = 4)
        assertEquals(null, d.nextMissingAfter(NameGiverField.STAMINA, true, true))
        val p = d.selectPokemon("form:a")
        assertEquals(NameGiverField.CHARGED, p.nextMissingAfter(NameGiverField.STAMINA, false, true))
        assertEquals(null, p.nextMissingAfter(NameGiverField.STAMINA, false, false))
    }
    @Test fun invalidIvsRejected() {
        rejects { NameGiverDraft(attackIv = 16) }
        rejects { NameGiverDraft(staminaIv = -1) }
    }
}
