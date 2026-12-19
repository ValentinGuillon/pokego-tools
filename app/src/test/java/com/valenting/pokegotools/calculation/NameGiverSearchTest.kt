package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.*
import org.junit.Assert.*
import org.junit.Test

class NameGiverSearchTest {
    private fun catalog(withTemporary: Boolean = false): PokemonCatalog {
        val source = syntheticCatalog()
        val template = source.profiles.getValue("profile")
        val groups = listOf(
            template.copy(id = "base", representativeFormId = "a", memberFormIds = listOf("a", "normal", "regional", "party", "clone")),
            template.copy(id = "stat", representativeFormId = "costume-stat", memberFormIds = listOf("costume-stat", "costume-stat-2"),
                baseStats = template.baseStats.copy(attack = 101)),
            template.copy(id = "type", representativeFormId = "costume-type", memberFormIds = listOf("costume-type"),
                types = listOf(PokemonType.FIRE)),
            template.copy(id = "move", representativeFormId = "costume-move", memberFormIds = listOf("costume-move"),
                moves = template.moves + (MoveGroup.SHADOW to emptyList()))
        )
        val ids = groups.flatMap { it.memberFormIds }
        val species = Species(1, "TEST", "Épreuve", null, emptyList(), groups.map { it.id }, ids)
        val forms = ids.associateWith { id ->
            PokemonForm(id, 1, if (id == "clone") "PIKACHU_COPY_2019" else id.takeUnless { it == "a" }, null, id == "party" || id.startsWith("costume"),
                when (id) { "a" -> "base"; "normal" -> "normal"; "regional" -> "regional"; "clone" -> "unreviewed"; else -> "costume" },
                when (id) { "a" -> null; "party" -> "Fête"; else -> id })
        }
        val links = groups.flatMap { p -> p.memberFormIds.map { it to FormLink(p.id, emptyList(), emptyList()) } }.toMap()
        // Five equivalent/different instances of a single named Mega variant:
        // a and normal share a parent profile; costume-stat differs only in the
        // parent's base stats, which the Mega stats replace; costume-move has
        // a different inherited Shadow move pool. Party has different Mega stats.
        val megaStats = BaseStats(210, 220, 230)
        val megaTypes = listOf(PokemonType.ROCK)
        val instances = if (withTemporary) listOf(
            TemporaryInstance("mega-a", "a", "MEGA", megaTypes, megaStats),
            TemporaryInstance("mega-normal", "normal", "MEGA", megaTypes, megaStats),
            TemporaryInstance("mega-stat", "costume-stat", "MEGA", megaTypes, megaStats),
            TemporaryInstance("mega-move", "costume-move", "MEGA", megaTypes, megaStats),
            TemporaryInstance("mega-party", "party", "MEGA", megaTypes, megaStats.copy(attack = 211))
        ).associateBy { it.id } else emptyMap()
        val variants = if (withTemporary) mapOf("mega" to TemporaryVariant(
            "mega", "TEST", 1, "MEGA", "Méga-Épreuve", instances.keys.toList(),
            instances.values.map { it.parentFormId }, null, null, "unknown")) else emptyMap()
        return PokemonCatalog(source.settings, source.typeChart, mapOf(1 to species), forms,
            groups.associateBy { it.id }, links, emptyMap(), source.moves, variants, instances,
            instances.values.groupBy { it.parentFormId }.mapValues { (_, rows) -> rows.map { it.id } },
            if (withTemporary) mapOf(1 to listOf("mega")) else emptyMap())
    }

    private fun normalLabelCatalog(hasAlternate: Boolean): PokemonCatalog {
        val source = syntheticCatalog()
        val template = source.profiles.getValue("profile")
        val normal = template.copy(id = "normal-profile", representativeFormId = "normal",
            memberFormIds = listOf("normal", "base", "costume"))
        val alternate = template.copy(id = "alternate-profile", representativeFormId = "alternate",
            memberFormIds = listOf("alternate"), types = listOf(PokemonType.FIRE))
        val profiles = if (hasAlternate) listOf(normal, alternate) else listOf(normal)
        val forms = listOf(
            PokemonForm("normal", 1, "TEST_NORMAL", null, false, "normal", "Forme normale"),
            PokemonForm("base", 1, null, null, false, "base", null),
            PokemonForm("costume", 1, "TEST_COSTUME", null, true, "costume", "Fête"),
            PokemonForm("alternate", 1, "TEST_ALTERNATE", null, false, "regional", "Forme régionale")
        ).filter { hasAlternate || it.id != "alternate" }.associateBy { it.id }
        val species = Species(1, "TEST", "Épreuve", null, emptyList(), profiles.map { it.id }, forms.keys.toList())
        val links = profiles.flatMap { profile -> profile.memberFormIds.map { it to FormLink(profile.id, emptyList(), emptyList()) } }.toMap()
        // A named Mega should not force the ordinary form to show a label.
        val instance = TemporaryInstance("mega-instance", "normal", "MEGA", normal.types, BaseStats(200, 200, 200))
        val variant = TemporaryVariant("mega", "TEST", 1, "MEGA", "Méga-Épreuve",
            listOf(instance.id), listOf("normal"), instance.types, instance.baseStats, "unknown")
        return PokemonCatalog(source.settings, source.typeChart, mapOf(1 to species), forms,
            profiles.associateBy { it.id }, links, emptyMap(), source.moves, mapOf(variant.id to variant),
            mapOf(instance.id to instance), mapOf("normal" to listOf(variant.id)), mapOf(1 to listOf(variant.id)))
    }

    @Test fun normalLabelHiddenForOneRegularCombatProfileEvenWithMegaAndCostumes() {
        val engine = NameGiver(normalLabelCatalog(false))
        val hits = engine.search("epreuve")
        assertEquals(listOf("form:normal", "temporary:mega-instance"), hits.map { it.key })
        assertNull(hits.first().formLabel)
        assertNull(engine.pokemon("form:normal")?.formLabel)
        assertEquals("form:normal", engine.search("epreuve normale").first().key)
        assertEquals("Fête", engine.pokemon("form:costume")?.formLabel)
    }

    @Test fun normalLabelRemainsWhenADifferentRegularFormIsSelectable() {
        val engine = NameGiver(normalLabelCatalog(true))
        val hits = engine.search("epreuve")
        assertEquals("Forme normale", hits.first { it.key == "form:normal" }.formLabel)
        assertEquals("Forme régionale", hits.first { it.key == "form:alternate" }.formLabel)
    }

    @Test fun oneEntryPerCombatProfilePreservesDistinctStatsTypesAndMoves() {
        val engine = NameGiver(catalog())
        assertEquals(setOf("form:a", "form:costume-stat", "form:costume-type", "form:costume-move"),
            engine.search("epreuve").map { it.key }.toSet())
        assertEquals("Fête", engine.pokemon("form:party")?.formLabel) // catalog still retains identity
        assertEquals("base", engine.pokemon("form:normal")?.profileId)
        assertEquals("base", engine.pokemon("form:regional")?.profileId)
        assertEquals("form:party", engine.validDraft(NameGiverDraft(pokemonKey = "form:party")).pokemonKey)
    }
    @Test fun searchingCostumeNameStillFindsItsSpecies() {
        val engine = NameGiver(catalog())
        val result = engine.search("epreuve fete")
        assertTrue(result.any { it.key == "form:a" })
        assertFalse(result.any { it.key == "form:party" })
    }
    @Test fun temporaryInstancesGroupedByEffectiveStatsAndInheritedMovePools() {
        val engine = NameGiver(catalog(withTemporary = true))
        val results = engine.search("epreuve").filter { it.temporary }
        assertEquals(setOf("temporary:mega-a", "temporary:mega-move", "temporary:mega-party"),
            results.map { it.key }.toSet())
        assertEquals(3, results.size)
        assertEquals("Méga-Épreuve", engine.pokemon("temporary:mega-normal")?.name)
        assertTrue(engine.search("mega epreuve").first().temporary)
    }
    @Test fun searchingNormalAliasPromotesCanonicalEntry() {
        val engine = NameGiver(catalog())
        assertEquals("form:a", engine.search("epreuve normal").first().key)
        assertFalse(engine.search("epreuve normal").any { it.key == "form:normal" })
    }
    @Test fun shadowOnlyMoveDisappearsWhenToggledOff() {
        val engine = NameGiver(catalog())
        val p = engine.pokemon("form:a")
        assertTrue(engine.options(p, MoveRole.CHARGED, true).any { it.move.id == "c3" })
        assertFalse(engine.options(p, MoveRole.CHARGED, false).any { it.move.id == "c3" })
        val d = NameGiverDraft("form:a", 15, 14, 13, true, "f1", "c3", "epreuve")
        assertEquals("c3", engine.validDraft(d).chargedId)
        val normal = engine.validDraft(d.copy(shadow = false))
        assertNull(normal.chargedId)
        assertEquals("f1", normal.fastId)
        assertEquals("epreuve", normal.pokemonQuery)
        assertEquals(NameGiverField.CHARGED, engine.nextMissingAfter(normal, NameGiverField.FAST))
    }
}
