package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.*

internal val settings = CombatSettings(100, 500, 1.2, 1.2, 0.8333333)

internal fun fast(gain: Int = 13, turns: Int = 3, status: String = "ordinary", type: PokemonType = PokemonType.ROCK) =
    MoveMode(BattleMode.PVP, type, MoveRole.FAST, status, 7.0, gain, null, gain,
        turns * 500, turns, null, null, null, null)

internal fun charged(cost: Int = 65, status: String = "ordinary", type: PokemonType = PokemonType.GROUND) =
    MoveMode(BattleMode.PVP, type, MoveRole.CHARGED, status, 120.0, null, cost, -cost,
        null, null, null, null, null, null)

internal fun syntheticCatalog(): PokemonCatalog {
    // Deliberately asymmetric rows to catch transposed chart lookups. Not a full GO chart.
    val relations = mapOf(
        (PokemonType.FIRE to PokemonType.GRASS) to 1.6,
        (PokemonType.FIRE to PokemonType.STEEL) to 1.6,
        (PokemonType.FIRE to PokemonType.WATER) to 0.625,
        (PokemonType.WATER to PokemonType.FIRE) to 1.6,
        (PokemonType.WATER to PokemonType.GRASS) to 0.625,
        (PokemonType.WATER to PokemonType.WATER) to 0.625,
        (PokemonType.GROUND to PokemonType.FLYING) to 0.390625,
        (PokemonType.GROUND to PokemonType.STEEL) to 1.6
    )
    val chart = PokemonType.values().associateWith { a ->
        PokemonType.values().associateWith { d -> relations[a to d] ?: 1.0 }
    }
    val moves = listOf(
        Move("f1", "Alpha", "standard", fast(), null),
        Move("f2", "Beta", "standard", fast(8, 2), null),
        Move("c1", "Gamma", "standard", charged(), null),
        Move("c2", "Delta", "standard", charged(40), null),
        Move("c3", "Epsilon", "standard", charged(35), null),
        Move("special", "Zeta", "transform", fast(status = "transform"), null),
        Move("unreachable", "Eta", "standard", fast(0), null)
    ).associateBy { it.id }
    val groups = MoveGroup.values().associateWith {
        when (it) {
            MoveGroup.FAST -> listOf("f1", "f2", "special")
            MoveGroup.ELITE_FAST -> listOf("f1")
            MoveGroup.CHARGED -> listOf("c1", "c2")
            MoveGroup.SHADOW -> listOf("c3")
            else -> emptyList()
        }
    }
    val profile = CombatProfile("profile", 1, "form", listOf("form"), listOf(PokemonType.ROCK), BaseStats(100, 100, 100), groups)
    // Only the chart, settings, profile and move maps are exercised here.
    return PokemonCatalog(settings, chart, emptyMap(), emptyMap(), mapOf(profile.id to profile), emptyMap(),
        emptyMap(), moves, emptyMap(), emptyMap(), emptyMap(), emptyMap())
}

internal fun rejects(block: () -> Unit) {
    try { block() } catch (_: IllegalArgumentException) { return }
    org.junit.Assert.fail("Expected invalid input to be rejected")
}
