package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.BaseStats
import com.valenting.pokegotools.data.CombatSettings
import com.valenting.pokegotools.data.MoveMode
import com.valenting.pokegotools.data.PokemonType

/** GO individual values, in attack / defense / stamina order. */
data class IndividualValues(val attack: Int, val defense: Int, val stamina: Int) {
    init { require(listOf(attack, defense, stamina).all { it in 0..15 }) { "IVs must be between 0 and 15" } }

    val total: Int get() = attack + defense + stamina
    val circled: String get() = listOf(attack, defense, stamina).joinToString("") { symbols[it] }

    companion object {
        private val symbols = listOf("⓪", "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩", "⑪", "⑫", "⑬", "⑭", "⓯")
    }
}

/** IV-adjusted, pre-level stats; stamina is not the in-battle HP displayed in GO. */
data class AdjustedStats(val attack: Double, val defense: Double, val stamina: Double) {
    val averageDefenseStamina: Double get() = (defense + stamina) / 2.0
    // Preserve the truncation used by the legacy nickname, without rounding intermediate stats.
    val wholeAttack: Long get() = attack.toLong()
    val wholeAverageDefenseStamina: Long get() = averageDefenseStamina.toLong()
}

class CombatStats(private val settings: CombatSettings) {
    init {
        require(listOf(settings.shadowAttackMultiplier, settings.shadowDefenseMultiplier,
            settings.sameTypeAttackBonusMultiplier).all { it.isFinite() && it > 0 })
    }

    fun adjusted(base: BaseStats, ivs: IndividualValues, shadow: Boolean = false): AdjustedStats {
        require(base.attack > 0 && base.defense > 0 && base.stamina > 0)
        val attack = base.attack.toDouble() + ivs.attack
        val defense = base.defense.toDouble() + ivs.defense
        val stamina = base.stamina.toDouble() + ivs.stamina
        return AdjustedStats(attack * if (shadow) settings.shadowAttackMultiplier else 1.0,
            defense * if (shadow) settings.shadowDefenseMultiplier else 1.0, stamina)
    }

    /** STAB only modifies move power here, not the actual HP damage to an opponent. */
    fun sameTypeMultiplier(moveType: PokemonType, pokemonTypes: Collection<PokemonType>): Double =
        if (moveType in pokemonTypes) settings.sameTypeAttackBonusMultiplier else 1.0

    /** Missing/nonordinary stats are not treated as zero. Pass no types for raw move power. */
    fun powerWithStab(move: MoveMode, pokemonTypes: Collection<PokemonType>): Double? {
        val power = move.power ?: return null
        if (move.status != "ordinary") return null
        require(power.isFinite() && power >= 0)
        return power * sameTypeMultiplier(move.type, pokemonTypes)
    }
}
