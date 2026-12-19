package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.*

/** Form identity is preserved even when several forms share the same combat profile. */
data class NamePokemon(
    val key: String, val species: Species, val name: String,
    val formLabel: String?, val baseStats: BaseStats, val types: List<PokemonType>,
    val profileId: String, val temporary: Boolean = false
)

/** Null IVs are intentional: no guess is made before the user selects each value. */
data class NameGiverDraft(
    val pokemonKey: String? = null, val attackIv: Int? = null,
    val defenseIv: Int? = null, val staminaIv: Int? = null,
    val shadow: Boolean = false, val fastId: String? = null, val chargedId: String? = null,
    val pokemonQuery: String = ""
) {
    init { require(listOfNotNull(attackIv, defenseIv, staminaIv).all { it in 0..15 }) }
    val ivs: IndividualValues? get() {
        return IndividualValues(attackIv ?: return null, defenseIv ?: return null, staminaIv ?: return null)
    }
    /** A different combat identity starts a fresh set of inputs. Keep the query
     * for quick searches within the same family. Reselecting the same identity
     * is not a reset. */
    fun selectPokemon(key: String) = if (key == pokemonKey) this else
        NameGiverDraft(pokemonKey = key, pokemonQuery = pokemonQuery)
}

/** The order is also the form's top-to-bottom input order. Shadow is optional. */
enum class NameGiverField { POKEMON, ATTACK, DEFENSE, STAMINA, FAST, CHARGED }

/** Advance only forwards, skipping filled and unavailable fields. Never wrap. */
fun NameGiverDraft.nextMissingAfter(field: NameGiverField, fastAvailable: Boolean,
                                    chargedAvailable: Boolean): NameGiverField? =
    NameGiverField.entries.drop(field.ordinal + 1).firstOrNull {
        when (it) {
            NameGiverField.POKEMON -> pokemonKey == null
            NameGiverField.ATTACK -> attackIv == null
            NameGiverField.DEFENSE -> defenseIv == null
            NameGiverField.STAMINA -> staminaIv == null
            NameGiverField.FAST -> pokemonKey != null && fastAvailable && fastId == null
            NameGiverField.CHARGED -> pokemonKey != null && chargedAvailable && chargedId == null
        }
    }

/** Ordinary circled numbers for move power and time. Only IVs use filled 15. */
internal fun circledNumber(value: Long): String? = when (value) {
    0L -> "⓪"
    in 1L..20L -> (0x2460 + value.toInt() - 1).toChar().toString()
    in 21L..35L -> (0x3251 + value.toInt() - 21).toChar().toString()
    in 36L..50L -> (0x32B1 + value.toInt() - 36).toChar().toString()
    else -> null
}

data class NameGiverResult(val stats: AdjustedStats, val ivs: IndividualValues,
                           val roundedChargeSeconds: Long, val chargedPower: Double,
                           val chargedPowerWithStab: Double, val fastDps: Double,
                           val fastDpsWithStab: Double) {
    /** Attack, IVs, average defense/stamina, seconds, fast DPS, charged power / 10.
     * Truncate damage metrics, and never silently clamp unsupported values.
     * Smaller overall stats naturally produce shorter names. */
    val nickname: String? get() {
        if (!fastDpsWithStab.isFinite() || fastDpsWithStab < 0 ||
            !chargedPowerWithStab.isFinite() || chargedPowerWithStab < 0) return null
        val fast = circledNumber(fastDpsWithStab.toLong()) ?: return null
        val time = circledNumber(roundedChargeSeconds) ?: return null
        val charged = circledNumber((chargedPowerWithStab / 10.0).toLong()) ?: return null
        return "${stats.wholeAttack}${ivs.circled}${stats.wholeAverageDefenseStamina}$time$fast$charged"
            .takeIf { it.length <= 12 }
    }
}

class NameGiver(private val catalog: PokemonCatalog) {
    private val combat = CombatStats(catalog.settings)
    private val charging = Charging(catalog.settings)

    fun pokemon(key: String?): NamePokemon? {
        if (key == null) return null
        if (key.startsWith("form:")) {
            val form = catalog.forms[key.removePrefix("form:")] ?: return null
            val species = catalog.species.getValue(form.pokedexNumber)
            val profile = catalog.profileForForm(form.id) ?: return null
            fun rawLabel(f: PokemonForm): String? = f.labelFr ?: f.formId ?: if (f.category == "base") null else f.id
            val raw = rawLabel(form)
            val duplicate = species.formIds.count { rawLabel(catalog.forms.getValue(it)) == raw } > 1
            // The canonical normal record often represents several identical
            // costumes/aliases. Only label it when another regular combat form
            // is selectable. A separately named Mega/Primal does not require it.
            val label = when {
                form.category == "normal" && species.profileIds.size == 1 -> null
                duplicate -> listOfNotNull(raw, form.id).joinToString(" · ")
                else -> raw
            }
            return NamePokemon(key, species, species.displayName, label, profile.baseStats, profile.types, profile.id)
        }
        if (key.startsWith("temporary:")) {
            val instance = catalog.temporaryInstances[key.removePrefix("temporary:")] ?: return null
            val parent = catalog.forms.getValue(instance.parentFormId)
            val species = catalog.species.getValue(parent.pokedexNumber)
            val variant = catalog.temporaryBySpecies[species.pokedexNumber].orEmpty()
                .map(catalog.temporaryVariants::getValue).firstOrNull { instance.id in it.instanceIds } ?: return null
            val profile = catalog.profileForForm(parent.id) ?: return null
            val label = if (visibleTemporaryIds.getValue(variant.id).size > 1) parent.labelFr ?: parent.formId ?: parent.id else null
            return NamePokemon(key, species, variant.nameFr ?: "${species.displayName} · ${variant.kind}",
                label, instance.baseStats, instance.types, profile.id, temporary = true)
        }
        return null
    }

    // Name Giver is a combat utility, not a collection of visual forms.
    // Select one representative per validated combat profile. All aliases
    // remain searchable through the catalog, and persisted IDs still resolve.
    private val canonicalFormIds = catalog.profiles.values.flatMap { profile ->
        profile.memberFormIds.map { it to profile.representativeFormId }
    }.toMap()

    private data class TemporaryCombatKey(
        val stats: BaseStats, val types: Set<PokemonType>,
        val moves: Map<MoveGroup, Set<String>>
    )

    // Mega/Primal instances may have distinct source parents but identical
    // effective stats, types and inherited attack groups. Deduplicate within
    // each named evolution variant; never merge different variants or species.
    private val visibleTemporaryIds = catalog.temporaryVariants.mapValues { (_, variant) ->
        variant.instanceIds.map(catalog.temporaryInstances::getValue)
            .groupBy { instance ->
                val parent = requireNotNull(catalog.profileForForm(instance.parentFormId))
                TemporaryCombatKey(instance.baseStats, instance.types.toSet(),
                    parent.moves.mapValues { (_, ids) -> ids.toSet() })
            }.values.map { group ->
                group.minWith(compareBy<TemporaryInstance>(
                    { it.parentFormId != canonicalFormIds[it.parentFormId] },
                    { it.id })).id
            }
    }

    /** Direct species hits then family members, with combat-equivalent forms grouped. */
    fun search(query: String): List<NamePokemon> {
        val folded = foldSearch(query)
        if (folded.isEmpty()) return emptyList()
        return catalog.searchSpecies(query).flatMap { match ->
            val species = match.species
            // A plain species search should show the usual base form first.
            // Form-specific queries instead promote the explicitly matched forms.
            val speciesOnly = folded.all { it in '0'..'9' } || folded in foldSearch(species.searchName)
            val formIds = if (speciesOnly) species.formIds else (match.matchingFormIds + species.formIds).distinct()
            val variantIds = (match.matchingTemporaryEvolutionIds + catalog.temporaryBySpecies[species.pokedexNumber].orEmpty()).distinct()
            val forms = formIds.map(canonicalFormIds::getValue).distinct()
                .mapNotNull { pokemon("form:$it") }
            val variants = variantIds.flatMap { visibleTemporaryIds.getValue(it) }
                .mapNotNull { pokemon("temporary:$it") }
            if (!speciesOnly && match.matchingTemporaryEvolutionIds.isNotEmpty()) variants + forms else forms + variants
        }
    }

    fun options(pokemon: NamePokemon?, role: MoveRole, shadow: Boolean): List<MoveOption> {
        if (pokemon == null) return emptyList()
        val groups = setOf(MoveGroup.FAST, MoveGroup.CHARGED, MoveGroup.ELITE_FAST,
            MoveGroup.ELITE_CHARGED, MoveGroup.NON_TM_CHARGED) +
            if (shadow) setOf(MoveGroup.SHADOW) else setOf(MoveGroup.PURIFIED)
        return catalog.moveOptions(pokemon.profileId, BattleMode.PVP, groups).filter { it.move.pvp?.role == role }
    }

    fun validDraft(draft: NameGiverDraft): NameGiverDraft {
        val p = pokemon(draft.pokemonKey)
        return draft.copy(pokemonKey = p?.key,
            fastId = draft.fastId?.takeIf { id -> options(p, MoveRole.FAST, draft.shadow).any { it.move.id == id } },
            chargedId = draft.chargedId?.takeIf { id -> options(p, MoveRole.CHARGED, draft.shadow).any { it.move.id == id } })
    }

    fun nextMissingAfter(draft: NameGiverDraft, field: NameGiverField): NameGiverField? {
        val valid = validDraft(draft)
        val p = pokemon(valid.pokemonKey)
        return valid.nextMissingAfter(field, options(p, MoveRole.FAST, valid.shadow).isNotEmpty(),
            options(p, MoveRole.CHARGED, valid.shadow).isNotEmpty())
    }

    fun result(draft: NameGiverDraft): NameGiverResult? {
        val d = validDraft(draft)
        val p = pokemon(d.pokemonKey) ?: return null
        val ivs = d.ivs ?: return null
        val fast = catalog.moves[d.fastId]?.pvp ?: return null
        val charged = catalog.moves[d.chargedId]?.pvp ?: return null
        val seconds = charging.nameGiverChargeSeconds(fast, charged) ?: return null
        val raw = charged.power ?: return null
        val stab = combat.powerWithStab(charged, p.types) ?: return null
        val fastRaw = fast.power ?: return null
        val fastStab = combat.powerWithStab(fast, p.types) ?: return null
        // Use the full PvP fast-move duration, not the per-turn power or PvE duration.
        val fastDurationMs = fast.durationMs?.takeIf { it > 0 } ?: return null
        val fastDps = fastRaw * 1000.0 / fastDurationMs
        val fastDpsWithStab = fastStab * 1000.0 / fastDurationMs
        return NameGiverResult(combat.adjusted(p.baseStats, ivs, d.shadow), ivs, seconds,
            raw, stab, fastDps, fastDpsWithStab)
    }
}
