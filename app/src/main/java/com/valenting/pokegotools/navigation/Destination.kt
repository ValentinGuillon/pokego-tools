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
        val tools: List<Destination> = entries.filter { it != HOME }

        fun fromKey(key: String): Destination = entries.firstOrNull { it.key == key } ?: HOME
    }
}
