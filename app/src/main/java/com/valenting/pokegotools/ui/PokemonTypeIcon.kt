package com.valenting.pokegotools.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R
import com.valenting.pokegotools.data.PokemonType

internal fun PokemonType.iconId(): Int = when (this) {
    PokemonType.NORMAL -> R.drawable.pokemon_type_normal
    PokemonType.FIGHTING -> R.drawable.pokemon_type_combat
    PokemonType.FLYING -> R.drawable.pokemon_type_vol
    PokemonType.POISON -> R.drawable.pokemon_type_poison
    PokemonType.GROUND -> R.drawable.pokemon_type_sol
    PokemonType.ROCK -> R.drawable.pokemon_type_roche
    PokemonType.BUG -> R.drawable.pokemon_type_insecte
    PokemonType.GHOST -> R.drawable.pokemon_type_spectre
    PokemonType.STEEL -> R.drawable.pokemon_type_acier
    PokemonType.FIRE -> R.drawable.pokemon_type_feu
    PokemonType.WATER -> R.drawable.pokemon_type_eau
    PokemonType.GRASS -> R.drawable.pokemon_type_plante
    PokemonType.ELECTRIC -> R.drawable.pokemon_type_electrik
    PokemonType.PSYCHIC -> R.drawable.pokemon_type_psy
    PokemonType.ICE -> R.drawable.pokemon_type_glace
    PokemonType.DRAGON -> R.drawable.pokemon_type_dragon
    PokemonType.DARK -> R.drawable.pokemon_type_tenebres
    PokemonType.FAIRY -> R.drawable.pokemon_type_fee
}

@Composable
internal fun PokemonTypeIcon(type: PokemonType, modifier: Modifier = Modifier) {
    val names = appString(R.string.pokemon_type_names).split('|')
    Image(painterResource(type.iconId()), contentDescription = names[type.ordinal], modifier = modifier.size(25.dp))
}

@Composable
internal fun PokemonTypes(types: List<PokemonType>) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        types.forEach { PokemonTypeIcon(it) }
    }
}
