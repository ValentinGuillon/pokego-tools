package com.valenting.pokegotools.data

import java.text.Normalizer
import java.util.Locale

enum class PokemonType {
    NORMAL, FIGHTING, FLYING, POISON, GROUND, ROCK, BUG, GHOST, STEEL,
    FIRE, WATER, GRASS, ELECTRIC, PSYCHIC, ICE, DRAGON, DARK, FAIRY
}
enum class BattleMode { PVP, PVE }
enum class MoveRole { FAST, CHARGED }
enum class MoveGroup(val role: MoveRole) {
    FAST(MoveRole.FAST), CHARGED(MoveRole.CHARGED), ELITE_FAST(MoveRole.FAST),
    ELITE_CHARGED(MoveRole.CHARGED), NON_TM_CHARGED(MoveRole.CHARGED),
    SHADOW(MoveRole.CHARGED), PURIFIED(MoveRole.CHARGED)
}

data class CombatSettings(
    val maxEnergy: Int, val turnDurationMs: Int,
    val sameTypeAttackBonusMultiplier: Double, val shadowAttackMultiplier: Double,
    val shadowDefenseMultiplier: Double
)
data class BaseStats(val attack: Int, val defense: Int, val stamina: Int)
data class Species(
    val pokedexNumber: Int, val speciesId: String, val nameFr: String?, val nameEn: String?,
    val familyIds: List<String>, val profileIds: List<String>, val formIds: List<String>
) {
    val searchName: String get() = nameFr ?: nameEn ?: speciesId.lowercase(Locale.ROOT)
        .split('_').joinToString(" ") { it.replaceFirstChar { c -> c.titlecase(Locale.ROOT) } }
    val displayName: String get() = nameFr ?: "N°${pokedexNumber.toString().padStart(3, '0')} $searchName"
}
data class PokemonForm(
    val id: String, val pokedexNumber: Int, val formId: String?, val familyId: String?,
    val isCostume: Boolean?, val category: String, val labelFr: String?
)
data class FormLink(val profileId: String, val evolvesTo: List<String>, val evolvesFrom: List<String>)
data class CombatProfile(
    val id: String, val pokedexNumber: Int, val representativeFormId: String,
    val memberFormIds: List<String>, val types: List<PokemonType>, val baseStats: BaseStats,
    val moves: Map<MoveGroup, List<String>>
)
data class StatChange(val stat: String, val target: String, val stages: Int)
data class MoveEffects(val probability: Double?, val changes: List<StatChange>)
data class MoveMode(
    val mode: BattleMode, val type: PokemonType, val role: MoveRole, val status: String,
    val power: Double?, val energyGain: Int?, val energyCost: Int?, val energyDelta: Int?,
    val durationMs: Int?, val durationTurns: Int?, val effects: MoveEffects?,
    val damageWindowStartMs: Int?, val damageWindowEndMs: Int?, val isLocked: Boolean?
)
data class Move(val id: String, val nameFr: String?, val category: String, val pvp: MoveMode?, val pve: MoveMode?) {
    fun forMode(mode: BattleMode): MoveMode? = if (mode == BattleMode.PVP) pvp else pve
    fun isSelectable(mode: BattleMode): Boolean = !nameFr.isNullOrBlank() && forMode(mode)?.status == "ordinary"
}
data class TemporaryInstance(
    val id: String, val parentFormId: String, val kind: String,
    val types: List<PokemonType>, val baseStats: BaseStats
)
data class TemporaryVariant(
    val id: String, val speciesId: String, val pokedexNumber: Int, val kind: String,
    val nameFr: String?, val instanceIds: List<String>, val parentFormIds: List<String>,
    val types: List<PokemonType>?, val baseStats: BaseStats?, val availability: String
)
data class CatalogCounts(val species: Int, val forms: Int, val combatProfiles: Int, val moves: Int, val temporaryVariants: Int)
data class SpeciesMatch(
    val species: Species, val direct: Boolean, val matchingFormIds: List<String> = emptyList(),
    val matchingTemporaryEvolutionIds: List<String> = emptyList()
)
data class MoveOption(val move: Move, val groups: Set<MoveGroup>)

/** Validated snapshot; form identity is distinct from a shared combat profile. */
class PokemonCatalog(
    val settings: CombatSettings,
    val typeChart: Map<PokemonType, Map<PokemonType, Double>>,
    val species: Map<Int, Species>, val forms: Map<String, PokemonForm>,
    val profiles: Map<String, CombatProfile>, val links: Map<String, FormLink>,
    val families: Map<String, List<Int>>, val moves: Map<String, Move>,
    val temporaryVariants: Map<String, TemporaryVariant>, val temporaryInstances: Map<String, TemporaryInstance>,
    val temporaryByParent: Map<String, List<String>>, val temporaryBySpecies: Map<Int, List<String>>
) {
    val counts: CatalogCounts get() = CatalogCounts(species.size, forms.size, profiles.size, moves.size, temporaryVariants.size)

    fun profileForForm(formId: String): CombatProfile? = links[formId]?.let { profiles[it.profileId] }
    fun multiplier(attack: PokemonType, defense: PokemonType): Double = typeChart.getValue(attack).getValue(defense)

    /** Keep special/elite/shadow/purified groups explicit; never infer availability. */
    fun moveOptions(profileId: String, mode: BattleMode, groups: Set<MoveGroup>): List<MoveOption> {
        val profile = profiles.getValue(profileId)
        val result = linkedMapOf<String, MutableSet<MoveGroup>>()
        for (group in MoveGroup.values()) if (group in groups) {
            for (id in profile.moves.getValue(group)) {
                if (moves.getValue(id).isSelectable(mode)) result.getOrPut(id) { linkedSetOf() }.add(group)
            }
        }
        return result.map { (id, roles) -> MoveOption(moves.getValue(id), roles.toSet()) }
            .sortedWith(compareBy({ foldSearch(it.move.nameFr.orEmpty()) }, { it.move.id }))
    }

    private val speciesNames = species.mapValues { foldSearch(it.value.searchName) }
    private val formLabels = forms.mapValues { it.value.labelFr?.let(::foldSearch) }
    private val temporaryLabels = temporaryVariants.mapValues { it.value.nameFr?.let(::foldSearch) }

    /** Same ranking as the Python contract: direct matches, then family members. */
    fun searchSpecies(query: String): List<SpeciesMatch> {
        val q = foldSearch(query)
        if (q.isEmpty()) return species.values.sortedBy { it.pokedexNumber }.map { SpeciesMatch(it, true) }
        val dex = if (q.all { it in '0'..'9' }) q.trimStart('0').ifEmpty { "0" } else null
        val direct = mutableListOf<Pair<Int, SpeciesMatch>>()
        val tokens = q.split(' ')
        for (s in species.values) {
            val name = speciesNames.getValue(s.pokedexNumber)
            if (dex != null) {
                if (s.pokedexNumber.toString() == dex) direct += 0 to SpeciesMatch(s, true)
                continue
            }
            val rank = when {
                q == name -> 0
                name.startsWith(q) -> 1
                q in name -> 2
                else -> 3
            }
            val matchedForms = s.formIds.filter { id ->
                formLabels[id]?.let { label ->
                    val combined = "$name $label"
                    q in combined || tokens.all { it in combined }
                } ?: false
            }.sorted()
            val matchedTemporary = temporaryBySpecies[s.pokedexNumber].orEmpty().filter { id ->
                temporaryLabels[id]?.let { q.replace('-', ' ') in it.replace('-', ' ') } ?: false
            }.sorted()
            if (rank < 3 || matchedForms.isNotEmpty() || matchedTemporary.isNotEmpty()) {
                direct += rank to SpeciesMatch(s, true, matchedForms, matchedTemporary)
            }
        }
        val matches = direct.sortedWith(compareBy({ it.first }, { it.second.species.pokedexNumber })).map { it.second }
        val numbers = matches.map { it.species.pokedexNumber }.toSet()
        val relatives = matches.flatMap { it.species.familyIds }.flatMap { families.getValue(it) }
            .toSet().minus(numbers).sorted().map { SpeciesMatch(species.getValue(it), false) }
        return matches + relatives
    }

    fun searchMoves(query: String, mode: BattleMode, role: MoveRole? = null,
                    types: Set<PokemonType> = emptySet(), selectableOnly: Boolean = false): List<Move> {
        val q = foldSearch(query)
        return moves.values.filter { move ->
            val stats = move.forMode(mode) ?: return@filter false
            (role == null || role == stats.role) && (types.isEmpty() || stats.type in types) &&
                (!selectableOnly || move.isSelectable(mode)) && q in foldSearch(move.nameFr.orEmpty())
        }.sortedWith(compareBy({ foldSearch(it.nameFr.orEmpty()) }, { it.id }))
    }
}

fun foldSearch(value: String): String = Normalizer.normalize(
    value.lowercase(Locale.ROOT).replace("œ", "oe").replace("æ", "ae").replace('’', '\''),
    Normalizer.Form.NFKD
).replace(Regex("\\p{M}+"), "").replace(Regex("[\\s\\p{Z}]+"), " ").trim()
