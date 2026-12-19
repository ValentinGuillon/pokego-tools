package com.valenting.pokegotools.navigation

// Stable route keys are independent of translated screen labels.
enum class Destination(val key: String) {
    HOME("home"),
    NAME_GIVER("name-giver"),
    TYPE_RELATIONS("type-relations"),
    CHARGED_ATTACK_TIME("charged-attack-time"),
    MOVE_LIBRARY("move-library"),
    POKEMON_LIBRARY("pokemon-library");

    companion object {
        // Display order is independent of route keys and enum declaration order.
        val tools: List<Destination> = listOf(
            TYPE_RELATIONS,
            CHARGED_ATTACK_TIME,
            NAME_GIVER,
            MOVE_LIBRARY,
            POKEMON_LIBRARY
        )

        fun fromKey(key: String): Destination = entries.firstOrNull { it.key == key } ?: HOME
    }
}
