package com.valenting.pokegotools.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@RunWith(AndroidJUnit4::class)
class CatalogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun fixture(path: String): InputStream = instrumentation.context.assets.open("catalog-fixture/${packagedAssetPath(path)}")
    private fun catalog(): PokemonCatalog = CatalogLoader.load(::fixture, true).catalog
    private fun rejects(block: () -> Unit) {
        try { block() } catch (_: Exception) { return }
        fail("Expected rejected database")
    }

    @Test fun packagedSnapshotPreservesGzipBytes() {
        val manifest = fixture("manifest.json").use { CatalogJson.manifest(readBounded(it, MAX_MANIFEST_BYTES)) }
        val name = packagedAssetPath(manifest.databaseFile).substringAfterLast('/')
        val files = instrumentation.context.assets.list("catalog-fixture/snapshots").orEmpty().toList()
        assertEquals(listOf(name), files)
        val compressed = fixture(manifest.databaseFile).use { readBounded(it, manifest.compressedSizeBytes) }
        assertEquals(manifest.compressedSizeBytes, compressed.size)
        assertEquals(manifest.compressedSha256, sha256(compressed))
    }

    @Test fun fixtureRoundTrip() {
        val c = catalog()
        assertEquals(CatalogCounts(3, 4, 3, 4, 1), c.counts)
        assertEquals(1.0, c.multiplier(PokemonType.NORMAL, PokemonType.FIRE), 0.0)
        assertEquals(500, c.settings.turnDurationMs)
        assertEquals(100, c.profileForForm("TEST_A")!!.baseStats.attack)
    }

    @Test fun frenchSearchAndFamilyOrder() {
        val c = catalog()
        for (q in listOf("ÉCŒUR", "ecoeur", "099001")) {
            val hits = c.searchSpecies(q)
            assertEquals(listOf(99001, 99002), hits.map { it.species.pokedexNumber })
            assertEquals(listOf(true, false), hits.map { it.direct })
        }
        assertTrue(c.searchSpecies("#99001").isEmpty())
        assertTrue(c.searchSpecies("9".repeat(5000)).isEmpty())
        assertEquals(3, c.searchSpecies("").size)
    }

    @Test fun fallbackAndReviewedLabels() {
        val c = catalog()
        assertEquals("N°99003 Testling", c.searchSpecies("testling").single().species.displayName)
        assertEquals(listOf("TEST_A_FORM"), c.searchSpecies("ecoeur boreale").first().matchingFormIds)
        assertEquals(listOf("TEST_TEMP_VARIANT"), c.searchSpecies("mega ecoeur").first().matchingTemporaryEvolutionIds)
        assertEquals("unknown", c.temporaryVariants.getValue("TEST_TEMP_VARIANT").availability)
    }

    @Test fun profilesAndEvolutionIdentity() {
        val c = catalog()
        assertEquals(c.profileForForm("TEST_A"), c.profileForForm("TEST_A_FORM"))
        assertEquals(listOf("TEST_B"), c.links.getValue("TEST_A").evolvesTo)
        assertTrue(c.links.getValue("TEST_A_FORM").evolvesTo.isEmpty())
    }

    @Test fun selectableMovesAndExplicitGroups() {
        val c = catalog()
        val options = c.moveOptions("PROFILE_A", BattleMode.PVP, setOf(MoveGroup.FAST, MoveGroup.ELITE_FAST, MoveGroup.CHARGED))
        assertEquals(setOf("TEST_FAST", "TEST_CHARGED"), options.map { it.move.id }.toSet())
        assertEquals(setOf(MoveGroup.FAST, MoveGroup.ELITE_FAST), options.first { it.move.id == "TEST_FAST" }.groups)
        assertEquals("TEST_SHADOW", c.moveOptions("PROFILE_A", BattleMode.PVE, setOf(MoveGroup.SHADOW)).single().move.id)
        assertEquals("TEST_FAST", c.searchMoves("elan", BattleMode.PVP, MoveRole.FAST, setOf(PokemonType.NORMAL), true).single().id)
        assertFalse(c.moves.getValue("TEST_SPECIAL").isSelectable(BattleMode.PVP))
        assertEquals("opponent", c.moves.getValue("TEST_CHARGED").pvp!!.effects!!.changes.single().target)
        assertEquals(0.3, c.moves.getValue("TEST_CHARGED").pvp!!.effects!!.probability!!, 0.0)
    }

    @Test fun previewRejectedByProductionReader() = rejects { CatalogLoader.load(::fixture) }

    @Test fun badSnapshotRejected() = rejects {
        CatalogLoader.load({ path -> if (path == "manifest.json") fixture(path) else byteArrayOf(1, 2, 3).inputStream() }, true)
    }

    @Test fun brokenRelationshipRejectedEvenWithMatchingHashes() {
        val m = JSONObject(fixture("manifest.json").bufferedReader().use { it.readText() })
        val raw = GZIPInputStream(fixture(m.getString("databaseFile"))).bufferedReader().use { it.readText() }
        val db = JSONObject(raw)
        db.getJSONObject("pokemonCatalog").getJSONObject("formLinks").getJSONObject("TEST_A").put("profileId", "UNKNOWN")
        val changed = db.toString().toByteArray()
        val compressed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(changed) } }.toByteArray()
        val hash = sha256(changed)
        m.put("contentSha256", hash).put("compressedSha256", sha256(compressed)).put("sizeBytes", changed.size)
            .put("compressedSizeBytes", compressed.size).put("databaseFile", "snapshots/$hash.json.gz")
        rejects { CatalogLoader.load({ path -> if (path == "manifest.json") m.toString().byteInputStream() else compressed.inputStream() }, true) }
    }

    @Test fun realPreviewIfGenerated() {
        val assets = instrumentation.targetContext.assets
        val state = CatalogRepository(assets, true).load()
        if ("manifest.json" !in assets.list("pokego-db").orEmpty()) {
            assertEquals(DatabaseState.Missing, state)
            return
        }
        assertTrue("Actual debug preview must load: $state", state is DatabaseState.Ready)
        val c = (state as DatabaseState.Ready).database.catalog
        assertEquals(c.counts, state.database.manifest.counts)
        assertTrue(c.counts.species > 0)
        val first = c.species.values.minByOrNull { it.pokedexNumber }!!
        assertEquals(first, c.searchSpecies(first.pokedexNumber.toString()).first().species)
    }
}
