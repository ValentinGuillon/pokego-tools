package com.valenting.pokegotools.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/** Decode explicitly rather than relying on reflection or permissive numeric coercion. */
internal object CatalogJson {
    private fun root(bytes: ByteArray): JSONObject {
        val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        val tokenizer = JSONTokener(text)
        val obj = tokenizer.nextValue() as? JSONObject ?: error("Expected JSON object")
        require(tokenizer.nextClean() == '\u0000') { "Unexpected trailing database content" }
        return obj
    }

    fun manifest(bytes: ByteArray): DatabaseManifest = root(bytes).let { o ->
        val c = o.obj("counts")
        DatabaseManifest(o.int("deliveryVersion"), o.int("schemaVersion"), o.text("status"),
            o.nullText("publishedAt"), o.text("databaseFile"), o.text("encoding"),
            o.text("contentSha256"), o.text("compressedSha256"), o.int("sizeBytes"),
            o.int("compressedSizeBytes"), o.nullLong("gameMasterTimestampMs"),
            o.obj("sourceDates").entries { value -> if (value === JSONObject.NULL) null else value.asText() },
            CatalogCounts(c.int("species"), c.int("forms"), c.int("combatProfiles"), c.int("moves"), c.int("temporaryVariants")))
    }

    fun catalog(bytes: ByteArray): PokemonCatalog {
        val db = root(bytes)
        require(db.int("schemaVersion") == 1) { "Unsupported catalog schema" }
        val s = db.obj("combatSettings")
        val settings = CombatSettings(s.int("maxEnergy"), s.int("turnDurationMs"),
            s.double("sameTypeAttackBonusMultiplier"), s.double("shadowAttackMultiplier"), s.double("shadowDefenseMultiplier"))
        val typeChart = db.obj("typeChart").entries { row ->
            row.asObj().entries { it.asNumber() }.mapKeys { PokemonType.valueOf(it.key) }
        }.mapKeys { PokemonType.valueOf(it.key) }
        val cat = db.obj("pokemonCatalog")
        val species = cat.objects("species").map { o ->
            Species(o.int("pokedexNumber"), o.text("speciesId"), o.nullText("nameFr"), o.optionalText("nameEn"),
                o.strings("familyIds"), o.strings("profileIds"), o.strings("formIds"))
        }.uniqueBy { it.pokedexNumber }
        val forms = db.objects("pokemonForms").map { o ->
            val review = o.obj("formReview")
            PokemonForm(o.text("id"), o.int("pokedexNumber"), o.nullText("formId"), o.nullText("familyId"),
                o.nullBoolean("isCostume"), review.text("category"), review.nullText("labelFr"))
        }.uniqueBy { it.id }
        val profiles = cat.objects("profiles").map { o ->
            val groups = o.obj("moves")
            require(groups.keys().asSequence().toSet() == setOf("fast", "charged", "eliteFast", "eliteCharged", "nonTmCharged"))
            val moves = mapOf(MoveGroup.FAST to groups.strings("fast"), MoveGroup.CHARGED to groups.strings("charged"),
                MoveGroup.ELITE_FAST to groups.strings("eliteFast"), MoveGroup.ELITE_CHARGED to groups.strings("eliteCharged"),
                MoveGroup.NON_TM_CHARGED to groups.strings("nonTmCharged"),
                MoveGroup.SHADOW to o.strings("shadowMoves"), MoveGroup.PURIFIED to o.strings("purifiedMoves"))
            CombatProfile(o.text("id"), o.int("pokedexNumber"), o.text("representativeFormId"),
                o.strings("memberFormIds"), o.types("types"), stats(o.obj("baseStats")), moves)
        }.uniqueBy { it.id }
        val links = cat.obj("formLinks").entries { value ->
            value.asObj().let { FormLink(it.text("profileId"), it.strings("evolvesTo"), it.strings("evolvesFrom")) }
        }
        val families = cat.obj("families").entries { it.asArray().values { value -> value.asInt() } }
        val moves = db.objects("moves").map { o ->
            Move(o.text("id"), o.nullText("nameFr"), o.text("category"),
                o.nullObj("pvp")?.let(::moveMode), o.nullObj("pve")?.let(::moveMode))
        }.uniqueBy { it.id }
        val temporary = db.obj("temporaryEvolutionCatalog")
        val instances = temporary.objects("instances").map { o ->
            TemporaryInstance(o.text("id"), o.text("parentFormId"), o.text("kind"),
                o.types("types"), stats(o.obj("baseStats")))
        }.uniqueBy { it.id }
        val variants = temporary.objects("variants").map { o ->
            TemporaryVariant(o.text("id"), o.text("speciesId"), o.int("pokedexNumber"), o.text("kind"),
                o.nullText("nameFr"), o.strings("instanceIds"), o.strings("parentFormIds"),
                o.nullValue("types")?.asArray()?.values { PokemonType.valueOf(it.asText()) },
                o.nullObj("baseStats")?.let(::stats), o.text("availability"))
        }.uniqueBy { it.id }
        val byParent = temporary.obj("byParentFormId").entries { it.asArray().values { v -> v.asText() } }
        val bySpecies = temporary.obj("byPokedexNumber").entries { it.asArray().values { v -> v.asText() } }
            .mapKeys { (key, _) -> key.toInt().also { require(it.toString() == key) } }
        return PokemonCatalog(settings, typeChart, species, forms, profiles, links, families, moves,
            variants, instances, byParent, bySpecies).also(::validateCatalog)
    }

    private fun stats(o: JSONObject) = BaseStats(o.int("attack"), o.int("defense"), o.int("stamina"))

    private fun moveMode(o: JSONObject): MoveMode {
        val mode = when (o.text("mode")) { "pvp" -> BattleMode.PVP; "pve" -> BattleMode.PVE; else -> error("Unknown mode") }
        val role = when (o.text("role")) { "fast" -> MoveRole.FAST; "charged" -> MoveRole.CHARGED; else -> error("Unknown role") }
        val effects = o.nullObj("effects")?.let { e ->
            MoveEffects(e.nullDouble("probability"), e.objects("changes").map {
                StatChange(it.text("stat"), it.text("target"), it.int("stages"))
            })
        }
        return MoveMode(mode, PokemonType.valueOf(o.text("type")), role, o.text("status"),
            o.nullDouble("power"), o.nullInt("energyGain"), o.nullInt("energyCost"), o.nullInt("energyDelta"),
            o.nullInt("durationMs"), o.nullInt("durationTurns"), effects,
            if (mode == BattleMode.PVE) o.nullInt("damageWindowStartMs") else null,
            if (mode == BattleMode.PVE) o.nullInt("damageWindowEndMs") else null,
            if (mode == BattleMode.PVE) o.nullBoolean("isLocked") else null)
    }
}

private fun Any.asText(): String = this as? String ?: error("Expected string")
private fun Any.asObj(): JSONObject = this as? JSONObject ?: error("Expected object")
private fun Any.asArray(): JSONArray = this as? JSONArray ?: error("Expected array")
private fun Any.asNumber(): Double = (this as? Number)?.toDouble()?.also { require(it.isFinite()) } ?: error("Expected number")
private fun Any.asLong(): Long = when (this) {
    is Int -> toLong()
    is Long -> this
    else -> error("Expected integer")
}
private fun Any.asInt(): Int = asLong().also { require(it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) }.toInt()
private fun JSONObject.nullValue(key: String): Any? = get(key).takeUnless { it === JSONObject.NULL }
private fun JSONObject.text(key: String): String = get(key).asText()
private fun JSONObject.int(key: String): Int = get(key).asInt()
private fun JSONObject.double(key: String): Double = get(key).asNumber()
private fun JSONObject.obj(key: String): JSONObject = get(key).asObj()
private fun JSONObject.nullText(key: String): String? = nullValue(key)?.asText()
private fun JSONObject.optionalText(key: String): String? = if (has(key)) nullText(key) else null
private fun JSONObject.nullObj(key: String): JSONObject? = nullValue(key)?.asObj()
private fun JSONObject.nullInt(key: String): Int? = nullValue(key)?.asInt()
private fun JSONObject.nullLong(key: String): Long? = nullValue(key)?.asLong()
private fun JSONObject.nullDouble(key: String): Double? = nullValue(key)?.asNumber()
private fun JSONObject.nullBoolean(key: String): Boolean? = nullValue(key)?.let { it as? Boolean ?: error("Expected boolean") }
private fun <T> JSONArray.values(convert: (Any) -> T): List<T> = (0 until length()).map { convert(get(it)) }
private fun <T> JSONObject.entries(convert: (Any) -> T): Map<String, T> = keys().asSequence().associateWith { convert(get(it)) }
private fun JSONObject.objects(key: String): List<JSONObject> = get(key).asArray().values { it.asObj() }
private fun JSONObject.strings(key: String): List<String> = get(key).asArray().values { it.asText() }
private fun JSONObject.types(key: String): List<PokemonType> = strings(key).map { PokemonType.valueOf(it) }
private fun <K, T> List<T>.uniqueBy(key: (T) -> K): Map<K, T> = associateBy(key).also {
    require(it.size == size) { "Duplicate database identity" }
}
