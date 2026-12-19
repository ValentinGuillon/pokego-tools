package com.valenting.pokegotools.calculation

import com.valenting.pokegotools.data.BattleMode
import com.valenting.pokegotools.data.CombatSettings
import com.valenting.pokegotools.data.MoveGroup
import com.valenting.pokegotools.data.MoveMode
import com.valenting.pokegotools.data.MoveOption
import com.valenting.pokegotools.data.MoveRole
import com.valenting.pokegotools.data.PokemonCatalog

data class ChargeStep(
    val fastUses: Int,
    val chargingTimeMs: Long,
    val startingEnergy: Int,
    val energyBeforeCharge: Int,
    val remainingEnergy: Int
) {
    val chargingTimeSeconds: Double get() = chargingTimeMs / 1000.0
    /** Used by Name Giver only; the charging tool retains exact milliseconds. */
    val roundedUpSeconds: Long get() = chargingTimeMs / 1000 + if (chargingTimeMs % 1000 == 0L) 0 else 1
}

/** Uninterrupted PvP / Rocket fast-move charging. Not a complete battle simulation. */
class Charging(private val settings: CombatSettings) {
    init { require(settings.maxEnergy > 0 && settings.turnDurationMs > 0) }

    fun chargeOnce(gain: Int, cost: Int, fastDurationMs: Int, startingEnergy: Int = 0): ChargeStep? {
        val cap = settings.maxEnergy
        require(gain >= 0 && cost in 1..cap && fastDurationMs > 0 && startingEnergy in 0..cap)
        val needed = maxOf(0, cost - startingEnergy)
        if (needed > 0 && gain == 0) return null
        // Long arithmetic prevents overflow in the ceiling, cap and time calculations.
        val uses = if (needed == 0) 0 else ((needed.toLong() + gain - 1) / gain).toInt()
        val filled = minOf(cap.toLong(), startingEnergy.toLong() + uses.toLong() * gain).toInt()
        return ChargeStep(uses, uses.toLong() * fastDurationMs, startingEnergy, filled, filled - cost)
    }

    /** Return null for nonordinary or unreachable sequences, matching mechanics.py. */
    fun chargeSequence(fast: MoveMode, charged: MoveMode, repetitions: Int = 4, startingEnergy: Int = 0): List<ChargeStep>? {
        require(repetitions >= 0 && startingEnergy in 0..settings.maxEnergy)
        require(fast.mode == BattleMode.PVP && charged.mode == BattleMode.PVP) { "Expected PvP moves" }
        require(fast.role == MoveRole.FAST && charged.role == MoveRole.CHARGED) { "Incorrect move roles" }
        if (fast.status != "ordinary" || charged.status != "ordinary") return null
        val gain = requireNotNull(fast.energyGain)
        val cost = requireNotNull(charged.energyCost)
        val duration = requireNotNull(fast.durationMs)
        require(gain >= 0 && cost in 1..settings.maxEnergy && duration > 0)
        require(fast.durationTurns != null && fast.durationTurns > 0 &&
            fast.durationTurns.toLong() * settings.turnDurationMs == duration.toLong()) { "Invalid PvP duration" }
        var energy = startingEnergy
        val steps = mutableListOf<ChargeStep>()
        repeat(repetitions) {
            val step = chargeOnce(gain, cost, duration, energy) ?: return null
            steps += step
            energy = step.remainingEnergy
        }
        return steps
    }

    fun initialCharge(fast: MoveMode, charged: MoveMode): ChargeStep? =
        chargeSequence(fast, charged, repetitions = 1)?.single()

    fun nameGiverChargeSeconds(fast: MoveMode, charged: MoveMode): Long? = initialCharge(fast, charged)?.roundedUpSeconds
}

/** Move pair keeps the catalog's explicit move groups, including elite/special groups. */
data class ChargePair(val fast: MoveOption, val charged: MoveOption, val steps: List<ChargeStep>?) {
    val initialCharge: ChargeStep? get() = steps?.firstOrNull()
}

class ChargePairs(private val catalog: PokemonCatalog) {
    private val charging = Charging(catalog.settings)

    private fun pair(fast: MoveOption, charged: MoveOption, repetitions: Int): ChargePair {
        require(repetitions > 0)
        require(fast.move.isSelectable(BattleMode.PVP) && charged.move.isSelectable(BattleMode.PVP))
        return ChargePair(fast, charged, charging.chargeSequence(requireNotNull(fast.move.pvp),
            requireNotNull(charged.move.pvp), repetitions))
    }

    /** Custom mode uses independent selectable moves, not a Pokemon's compatibility list. */
    fun custom(fastId: String, chargedId: String, repetitions: Int = 4): ChargePair = pair(
        MoveOption(catalog.moves.getValue(fastId), emptySet()),
        MoveOption(catalog.moves.getValue(chargedId), emptySet()), repetitions
    )

    /** Cartesian product of distinct fast and charged moves from explicitly requested groups. */
    fun forProfile(profileId: String, groups: Set<MoveGroup>, repetitions: Int = 4): List<ChargePair> {
        require(repetitions > 0)
        val options = catalog.moveOptions(profileId, BattleMode.PVP, groups)
        val fast = options.filter { it.move.pvp?.role == MoveRole.FAST }
        val charged = options.filter { it.move.pvp?.role == MoveRole.CHARGED }
        return fast.flatMap { f -> charged.map { c -> pair(f, c, repetitions) } }
    }
}
