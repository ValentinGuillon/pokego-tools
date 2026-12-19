package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.PokemonCatalog
import com.valenting.pokegotools.data.PokemonType

/** An unordered single or dual defensive type; a type may belong to several configurations. */
data class TypeConfiguration private constructor(val first: PokemonType, val second: PokemonType?) {
    init { require(second == null || first.ordinal < second.ordinal) { "Expected distinct canonical types" } }

    val types: List<PokemonType> get() = listOfNotNull(first, second)

    companion object {
        fun of(first: PokemonType, second: PokemonType? = null): TypeConfiguration {
            require(first != second) { "A dual type must contain two distinct types" }
            return if (second != null && second.ordinal < first.ordinal) TypeConfiguration(second, first)
            else TypeConfiguration(first, second)
        }
    }
}

/** Multipliers from the supplied catalog, not a separately maintained type chart. */
class TypeRelations(private val catalog: PokemonCatalog) {
    private val types = PokemonType.values().toList()

    /** Incoming damage for each attack type, multiplying both defensive types if present. */
    fun resistance(configuration: TypeConfiguration): Map<PokemonType, Double> = types.associateWith { attack ->
        configuration.types.fold(1.0) { factor, defense -> factor * catalog.multiplier(attack, defense) }
    }

    fun resistance(configurations: Collection<TypeConfiguration>): Map<TypeConfiguration, Map<PokemonType, Double>> =
        configurations.distinct().associateWith { resistance(it) }

    /** Outgoing damage against each single defending type. */
    fun effectiveness(attack: PokemonType): Map<PokemonType, Double> = types.associateWith { defense ->
        catalog.multiplier(attack, defense)
    }

    /** A type shared between configurations is still only one attack type. */
    fun attackTypes(configurations: Collection<TypeConfiguration>): List<PokemonType> =
        configurations.flatMap { it.types }.distinct().sortedBy { it.ordinal }

    fun effectiveness(configurations: Collection<TypeConfiguration>): Map<PokemonType, Map<PokemonType, Double>> =
        attackTypes(configurations).associateWith { effectiveness(it) }

    /** Best resistance available among the selected configurations for each incoming type. */
    fun defensiveCoverage(configurations: Collection<TypeConfiguration>): Map<PokemonType, Double> {
        val rows = resistance(configurations).values
        if (rows.isEmpty()) return emptyMap()
        return types.associateWith { attack -> rows.minOf { it.getValue(attack) } }
    }

    /** Best attack type available against each single defending type. */
    fun offensiveCoverage(configurations: Collection<TypeConfiguration>): Map<PokemonType, Double> {
        val rows = effectiveness(configurations).values
        if (rows.isEmpty()) return emptyMap()
        return types.associateWith { defense -> rows.maxOf { it.getValue(defense) } }
    }
}
