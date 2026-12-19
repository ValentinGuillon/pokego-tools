package com.valenting.pokegotools.calculation

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.valenting.pokegotools.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NameGiverCatalogTest {
    private fun engine(): NameGiver {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return NameGiver(CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true).catalog)
    }
    private fun draft() = NameGiverDraft("form:TEST_A", 15, 14, 13, false, "TEST_FAST", "TEST_CHARGED")

    @Test fun searchDeduplicatesCombatProfilesAndPreservesFamily() {
        val engine = engine()
        for (q in listOf("ÉCŒUR", "ecoeur", "099001")) {
            assertEquals(listOf("form:TEST_A", "temporary:TEST_TEMP_INSTANCE", "form:TEST_B"),
                engine.search(q).map { it.key })
        }
        // Searching a hidden alias still finds its canonical combat entry.
        assertEquals(listOf("form:TEST_A", "temporary:TEST_TEMP_INSTANCE", "form:TEST_B"),
            engine.search("ecoeur boreale").map { it.key })
        assertEquals("PROFILE_A", engine.pokemon("form:TEST_A_FORM")?.profileId)
        assertEquals("Forme Boréale", engine.pokemon("form:TEST_A_FORM")?.formLabel)
        assertTrue(engine.search("").isEmpty())
    }
    @Test fun englishFallbackAndTemporaryEvolution() {
        val engine = engine()
        assertEquals("N°99003 Testling", engine.search("testling").single().name)
        val variant = requireNotNull(engine.pokemon("temporary:TEST_TEMP_INSTANCE"))
        assertEquals("Méga-Écœur", variant.name)
        assertTrue(variant.temporary)
        assertEquals("PROFILE_A", variant.profileId)
        assertEquals(listOf("TEST_FAST"), engine.options(variant, MoveRole.FAST, false).map { it.move.id })
    }
    @Test fun compatibleMovesAndShadowGroups() {
        val engine = engine()
        val pokemon = engine.pokemon("form:TEST_A")
        assertEquals(listOf("TEST_FAST"), engine.options(pokemon, MoveRole.FAST, false).map { it.move.id })
        assertEquals(listOf("TEST_CHARGED"), engine.options(pokemon, MoveRole.CHARGED, false).map { it.move.id })
        assertEquals(setOf("TEST_CHARGED", "TEST_SHADOW"), engine.options(pokemon, MoveRole.CHARGED, true).map { it.move.id }.toSet())
        assertTrue(engine.options(null, MoveRole.FAST, true).isEmpty())
    }
    @Test fun resultRequiresAllInputsAndValidMoves() {
        val engine = engine(); val draft = draft()
        for (incomplete in listOf(draft.copy(pokemonKey = null), draft.copy(attackIv = null),
            draft.copy(fastId = null), draft.copy(chargedId = null), draft.copy(fastId = "TEST_SPECIAL"),
            draft.copy(chargedId = "TEST_SHADOW"), draft.copy(pokemonKey = "form:UNKNOWN"))) {
            assertEquals(null, engine.result(incomplete))
        }
        assertEquals(null, engine.validDraft(draft.copy(chargedId = "TEST_SHADOW")).chargedId)
    }
    @Test fun computesFinalNicknameWithStab() {
        val result = requireNotNull(engine().result(draft()))
        assertEquals("115⓯⑭⑬128⑤⑥⓪", result.nickname)
        assertEquals(5L, result.roundedChargeSeconds)
        assertEquals(5.0, result.fastDps, 0.0)
        assertEquals(6.0, result.fastDpsWithStab, 1e-10)
        assertEquals(5.0, result.chargedPower, 0.0)
        assertEquals(6.0, result.chargedPowerWithStab, 1e-10)
        val shadow = requireNotNull(engine().result(draft().copy(shadow = true)))
        assertEquals(138L, shadow.stats.wholeAttack)
        assertEquals(118L, shadow.stats.wholeAverageDefenseStamina)
        assertEquals("138⓯⑭⑬118⑤⑥⓪", shadow.nickname)
    }
}
