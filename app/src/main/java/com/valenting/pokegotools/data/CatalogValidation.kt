package com.valenting.pokegotools.data

/** Consumer-side checks of the schema-1 relationships, independent of Python. */
internal fun validateCatalog(c: PokemonCatalog) {
    fun checkStats(stats: BaseStats, types: List<PokemonType>) {
        require(stats.attack > 0 && stats.defense > 0 && stats.stamina > 0) { "Invalid base stats" }
        require(types.size in 1..2 && types.distinct().size == types.size) { "Invalid Pokemon types" }
    }
    fun <T> exactMembers(values: List<T>, keys: Set<T>) {
        require(values.size == keys.size && values.toSet() == keys) { "Invalid catalog membership" }
    }
    val settings = c.settings
    require(settings.maxEnergy > 0 && settings.turnDurationMs > 0)
    require(listOf(settings.sameTypeAttackBonusMultiplier, settings.shadowAttackMultiplier,
        settings.shadowDefenseMultiplier).all { it.isFinite() && it > 0 })
    val types = PokemonType.values().toSet()
    require(c.typeChart.keys == types)
    for (row in c.typeChart.values) require(row.keys == types && row.values.all { it.isFinite() && it > 0 })
    require(c.species.isNotEmpty() && c.moves.isNotEmpty())
    require(c.forms.keys == c.links.keys)
    exactMembers(c.species.values.flatMap { it.formIds }, c.forms.keys)
    exactMembers(c.species.values.flatMap { it.profileIds }, c.profiles.keys)
    exactMembers(c.profiles.values.flatMap { it.memberFormIds }, c.forms.keys)
    for ((number, s) in c.species) {
        require(number > 0 && s.pokedexNumber == number && s.speciesId.isNotBlank())
        require(s.nameFr == null || s.nameFr.isNotBlank())
        require(s.nameEn == null || (s.nameFr == null && s.nameEn.isNotBlank()))
        require(s.formIds.isNotEmpty() && s.profileIds.isNotEmpty())
        require(s.formIds.all { c.forms[it]?.pokedexNumber == number })
        require(s.profileIds.all { c.profiles[it]?.pokedexNumber == number })
        require(s.familyIds.distinct().size == s.familyIds.size)
        require(s.familyIds.all { number in c.families[it].orEmpty() })
        require(s.familyIds.toSet() == s.formIds.mapNotNull { c.forms.getValue(it).familyId }.toSet())
    }
    for ((id, members) in c.families) {
        require(members.distinct().size == members.size && members.all { id in c.species[it]?.familyIds.orEmpty() })
    }
    for ((id, link) in c.links) {
        require(id in c.profiles[link.profileId]?.memberFormIds.orEmpty()) { "Invalid form profile link" }
        require(link.evolvesTo.all { id in c.links[it]?.evolvesFrom.orEmpty() }) { "Invalid evolution link" }
        require(link.evolvesFrom.all { id in c.links[it]?.evolvesTo.orEmpty() }) { "Invalid evolution link" }
    }
    for (p in c.profiles.values) {
        checkStats(p.baseStats, p.types)
        require(p.representativeFormId in p.memberFormIds)
        require(p.memberFormIds.all { c.forms[it]?.pokedexNumber == p.pokedexNumber && c.links[it]?.profileId == p.id })
        require(p.moves.keys == MoveGroup.values().toSet())
        for ((group, ids) in p.moves) for (id in ids) {
            val move = requireNotNull(c.moves[id]) { "Unresolved move reference: $id" }
            require(listOfNotNull(move.pvp, move.pve).all { it.role == group.role }) { "Move role mismatch: $id" }
        }
    }
    for (move in c.moves.values) {
        require(move.category in setOf("standard", "transform"))
        require(move.nameFr == null || move.nameFr.isNotBlank())
        for (mode in BattleMode.values()) {
            val m = move.forMode(mode) ?: continue
            require(m.mode == mode)
            require(m.power == null || m.power.isFinite())
            val probability = m.effects?.probability
            require(probability == null || probability.isFinite() && probability in 0.0..1.0)
            if (m.status == "ordinary") {
                require(m.power != null && m.power >= 0)
                if (m.role == MoveRole.FAST) {
                    require(m.energyGain != null && m.energyGain >= 0 && m.durationMs != null && m.durationMs > 0)
                    if (mode == BattleMode.PVP) {
                        require(m.durationTurns != null && m.durationTurns > 0 &&
                            m.durationTurns.toLong() * settings.turnDurationMs == m.durationMs.toLong())
                    }
                } else {
                    require(m.energyCost != null && m.energyCost >= 0)
                    if (mode == BattleMode.PVP) require(m.energyCost in 1..settings.maxEnergy)
                }
            }
        }
    }
    exactMembers(c.temporaryVariants.values.flatMap { it.instanceIds }, c.temporaryInstances.keys)
    exactMembers(c.temporaryByParent.values.flatten(), c.temporaryInstances.keys)
    exactMembers(c.temporaryBySpecies.values.flatten(), c.temporaryVariants.keys)
    for ((parent, ids) in c.temporaryByParent) require(parent in c.forms && ids.all { c.temporaryInstances[it]?.parentFormId == parent })
    for ((number, ids) in c.temporaryBySpecies) require(number in c.species && ids.all { c.temporaryVariants[it]?.pokedexNumber == number })
    for (i in c.temporaryInstances.values) checkStats(i.baseStats, i.types)
    for (v in c.temporaryVariants.values) {
        require(v.availability == "unknown" && c.species[v.pokedexNumber]?.speciesId == v.speciesId)
        val members = v.instanceIds.map { c.temporaryInstances.getValue(it) }
        require(members.isNotEmpty() && v.parentFormIds.toSet() == members.map { it.parentFormId }.toSet())
        require(members.all { c.forms[it.parentFormId]?.pokedexNumber == v.pokedexNumber && it.kind == v.kind })
        if (v.baseStats != null) {
            val variantTypes = requireNotNull(v.types)
            checkStats(v.baseStats, variantTypes)
            require(members.all { it.baseStats == v.baseStats && it.types == variantTypes })
        } else require(v.types == null)
    }
}
