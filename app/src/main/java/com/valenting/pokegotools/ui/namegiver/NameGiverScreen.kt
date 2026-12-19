package com.valenting.pokegotools.ui.namegiver

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.valenting.pokegotools.R
import com.valenting.pokegotools.calculation.*
import com.valenting.pokegotools.data.*
import com.valenting.pokegotools.ui.PokemonTypeIcon
import com.valenting.pokegotools.ui.PokemonTypes
import com.valenting.pokegotools.ui.appString

internal val NameGiverDraftSaver = listSaver<NameGiverDraft, String>(
    save = { listOf(it.pokemonKey.orEmpty(), it.attackIv?.toString().orEmpty(),
        it.defenseIv?.toString().orEmpty(), it.staminaIv?.toString().orEmpty(),
        it.shadow.toString(), it.fastId.orEmpty(), it.chargedId.orEmpty(), it.pokemonQuery) },
    restore = { NameGiverDraft(it[0].ifEmpty { null }, it[1].toIntOrNull(),
        it[2].toIntOrNull(), it[3].toIntOrNull(), it[4].toBoolean(),
        it[5].ifEmpty { null }, it[6].ifEmpty { null }, it.getOrElse(7) { "" }) }
)

@Composable
internal fun NameGiverScreen(state: DatabaseState, draft: NameGiverDraft,
                             active: Boolean, header: @Composable () -> Unit = {}, onChange: (NameGiverDraft) -> Unit) {
    val catalog = (state as? DatabaseState.Ready)?.database?.catalog
    val context = LocalContext.current
    var picker by remember(active, catalog) { mutableStateOf<NameGiverField?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var searching by remember(active, catalog) { mutableStateOf(false) }
    fun closeSearch() {
        keyboard?.hide()
        searching = false
        focusManager.clearFocus()
    }
    val regions = remember(catalog) { SearchTapRegions() }
    val dismissSearch by rememberUpdatedState<() -> Unit>({ if (active && searching) closeSearch() })
    BackHandler(enabled = active && catalog != null && searching && picker == null) { closeSearch() }
    Column(Modifier.fillMaxSize()
        .onGloballyPositioned { regions.root = it }
        .pointerInput(regions) {
            // Observe taps without consuming them: buttons, result selection and
            // scrolling must keep their ordinary pointer handling.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (regions.containsSearch(down.position)) return@awaitEachGesture
                var isTap = true
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                        event.changes.count { it.pressed } > 1) isTap = false
                    if (!change.pressed) {
                        if (isTap) dismissSearch()
                        break
                    }
                } while (true)
            }
        }) {
        // Keep the toolbar at a single composition position. A catalog becoming
        // ready must not dispose its open overflow popup or its remembered state.
        header()
        if (catalog == null) {
            val message = when (state) {
                DatabaseState.Loading -> R.string.database_loading
                DatabaseState.Missing -> R.string.database_missing
                else -> R.string.database_invalid
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(appString(message), textAlign = TextAlign.Center)
            }
            return@Column
        }
        val engine = remember(catalog) { NameGiver(catalog) }
        val current = remember(engine, draft) { engine.validDraft(draft) }
        val pokemon = remember(engine, current.pokemonKey) { engine.pokemon(current.pokemonKey) }
        val result = remember(engine, current) { engine.result(current) }
        val fastOptions = remember(engine, pokemon, current.shadow) { engine.options(pokemon, MoveRole.FAST, current.shadow) }
        val chargedOptions = remember(engine, pokemon, current.shadow) { engine.options(pokemon, MoveRole.CHARGED, current.shadow) }
        val fast = fastOptions.firstOrNull { it.move.id == current.fastId }
        val charged = chargedOptions.firstOrNull { it.move.id == current.chargedId }
        val searchResults = remember(engine, searching, current.pokemonQuery) {
            if (searching) engine.search(current.pokemonQuery) else emptyList()
        }
        fun confirm(field: NameGiverField, updated: NameGiverDraft) {
            val valid = engine.validDraft(updated)
            closeSearch()
            onChange(valid)
            picker = engine.nextMissingAfter(valid, field)
        }
        val cannotCharge = pokemon != null && current.ivs != null && fast != null && charged != null && result == null
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val resultScheme = MaterialTheme.colorScheme
            val nicknameReady = result?.nickname != null
            Surface(shape = RoundedCornerShape(20.dp),
                color = if (nicknameReady) resultScheme.primary else resultScheme.surface,
                contentColor = if (nicknameReady) resultScheme.onPrimary else resultScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("ng-result-panel")) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(appString(R.string.ng_result), style = MaterialTheme.typography.labelLarge)
                    CenteredNicknameRow {
                        Text(result?.nickname ?: "—", Modifier.testTag("ng-nickname"),
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
                        val scheme = MaterialTheme.colorScheme
                        Button(onClick = {
                            val nickname = result?.nickname ?: return@Button
                            closeSearch()
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Pokego Tools", nickname))
                        }, enabled = active && nicknameReady, shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = scheme.surfaceVariant,
                                contentColor = scheme.onSurfaceVariant, disabledContainerColor = scheme.surfaceVariant,
                                disabledContentColor = scheme.onSurfaceVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.testTag("ng-copy")) {
                            Text(appString(R.string.ng_copy))
                        }
                    }
                    Text(appString(when {
                        cannotCharge -> R.string.ng_unreachable
                        result == null -> R.string.ng_complete
                        !nicknameReady -> R.string.ng_format_unavailable
                        else -> R.string.ng_nickname_format
                    }),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(appString(R.string.ng_pokemon), style = MaterialTheme.typography.labelLarge)
                        val scheme = MaterialTheme.colorScheme
                        val filled = pokemon != null
                        val fieldColor = if (filled) scheme.surfaceVariant else scheme.primary
                        val textColor = if (filled) scheme.onSurfaceVariant else scheme.onPrimary
                        OutlinedTextField(
                            value = current.pokemonQuery,
                            onValueChange = { query ->
                                searching = true
                                onChange(current.copy(pokemonQuery = query))
                            },
                            enabled = active, singleLine = true,
                            label = { Text(appString(R.string.ng_query)) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = fieldColor, unfocusedContainerColor = fieldColor,
                                focusedTextColor = textColor, unfocusedTextColor = textColor,
                                focusedLabelColor = scheme.onSurface,
                                unfocusedLabelColor = if (current.pokemonQuery.isNotEmpty()) scheme.onSurface else textColor,
                                focusedBorderColor = scheme.primary, unfocusedBorderColor = fieldColor,
                                cursorColor = textColor,
                                disabledContainerColor = fieldColor, disabledTextColor = textColor,
                                disabledLabelColor = if (current.pokemonQuery.isNotEmpty()) scheme.onSurface else textColor,
                                disabledBorderColor = fieldColor
                            ),
                            modifier = Modifier.fillMaxWidth().onGloballyPositioned { regions.input = it }
                                .onFocusChanged { searching = active && it.isFocused }.testTag("ng-search")
                        )
                        if (active && searching && current.pokemonQuery.isNotBlank()) {
                            if (searchResults.isEmpty()) Text(appString(R.string.ng_no_results))
                            else PokemonResults(searchResults, current.pokemonQuery,
                                onPositioned = { regions.results = it }) { item ->
                                confirm(NameGiverField.POKEMON, current.selectPokemon(item.key))
                            }
                        }
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Bottom) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (pokemon != null) {
                                    Text(pokemon.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("ng-selected-pokemon"))
                                    pokemon.formLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    PokemonTypes(pokemon.types)
                                    StatLine(pokemon.baseStats)
                                    if (pokemon.temporary) Text(appString(R.string.ng_temporary), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(appString(R.string.ng_shadow))
                                Switch(checked = current.shadow, onCheckedChange = {
                                    closeSearch()
                                    onChange(engine.validDraft(current.copy(shadow = it)))
                                }, enabled = active,
                                    colors = if (scheme.background.luminance() > 0.5f) {
                                        SwitchDefaults.colors(uncheckedTrackColor = scheme.surfaceVariant)
                                    } else SwitchDefaults.colors(),
                                    modifier = Modifier.testTag("ng-shadow"))
                            }
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(appString(R.string.ng_ivs), style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IvButton(appString(R.string.ng_attack), current.attackIv, active, "ng-iv-attack", Modifier.weight(1f)) { closeSearch(); picker = NameGiverField.ATTACK }
                            IvButton(appString(R.string.ng_defense), current.defenseIv, active, "ng-iv-defense", Modifier.weight(1f)) { closeSearch(); picker = NameGiverField.DEFENSE }
                            IvButton(appString(R.string.ng_stamina), current.staminaIv, active, "ng-iv-stamina", Modifier.weight(1f)) { closeSearch(); picker = NameGiverField.STAMINA }
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MoveButton(appString(R.string.ng_fast), fast, active && pokemon != null && fastOptions.isNotEmpty(), "ng-fast") { closeSearch(); picker = NameGiverField.FAST }
                        MoveButton(appString(R.string.ng_charged), charged, active && pokemon != null && chargedOptions.isNotEmpty(), "ng-charged") { closeSearch(); picker = NameGiverField.CHARGED }
                    }
                }
                if (result != null) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(appString(R.string.ng_calculations), style = MaterialTheme.typography.titleMedium)
                            Text(appString(R.string.ng_adjusted_attack, result.stats.wholeAttack))
                            Text(appString(R.string.ng_average, result.stats.wholeAverageDefenseStamina))
                            Text(appString(R.string.ng_charge_time, result.roundedChargeSeconds))
                            Text(appString(R.string.ng_fast_dps, result.fastDps, result.fastDpsWithStab))
                            Text(appString(R.string.ng_power, result.chargedPower, result.chargedPowerWithStab))
                        }
                    }
                }
                TextButton(onClick = { closeSearch(); picker = null; onChange(NameGiverDraft()) }, enabled = active, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("ng-clear")) {
                    Text(appString(R.string.ng_clear))
                }
            }
        }
        if (!active) return@Column
        when (picker) {
            NameGiverField.POKEMON -> Unit // Pokémon uses the inline field, not a dialog.
            NameGiverField.ATTACK, NameGiverField.DEFENSE, NameGiverField.STAMINA -> {
                val field = picker ?: return@Column
                val title = when (field) { NameGiverField.ATTACK -> R.string.ng_attack; NameGiverField.DEFENSE -> R.string.ng_defense; else -> R.string.ng_stamina }
                val selected = when (field) { NameGiverField.ATTACK -> current.attackIv; NameGiverField.DEFENSE -> current.defenseIv; else -> current.staminaIv }
                IvPicker(appString(title), selected, onDismiss = { picker = null }) { value ->
                    confirm(field, when (field) {
                        NameGiverField.ATTACK -> current.copy(attackIv = value)
                        NameGiverField.DEFENSE -> current.copy(defenseIv = value)
                        else -> current.copy(staminaIv = value)
                    })
                }
            }
            NameGiverField.FAST, NameGiverField.CHARGED -> {
                val choosingFast = picker == NameGiverField.FAST
                MovePicker(appString(if (choosingFast) R.string.ng_fast else R.string.ng_charged),
                    if (choosingFast) fastOptions else chargedOptions,
                    selectedId = if (choosingFast) current.fastId else current.chargedId,
                    onDismiss = { picker = null }) {
                    confirm(if (choosingFast) NameGiverField.FAST else NameGiverField.CHARGED,
                        if (choosingFast) current.copy(fastId = it.move.id) else current.copy(chargedId = it.move.id))
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun IvButton(label: String, value: Int?, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
            colors = fieldButtonColors(value != null),
            modifier = Modifier.fillMaxWidth().testTag(tag), contentPadding = PaddingValues(4.dp)) {
            Text(value?.toString() ?: "—", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Empty required fields use the accent; filled fields settle into the normal panel palette. */
@Composable
private fun fieldButtonColors(filled: Boolean): ButtonColors {
    val scheme = MaterialTheme.colorScheme
    val background = if (filled) scheme.surfaceVariant else scheme.primary
    val foreground = if (filled) scheme.onSurfaceVariant else scheme.onPrimary
    return ButtonDefaults.buttonColors(containerColor = background, contentColor = foreground,
        disabledContainerColor = background.copy(alpha = 0.45f), disabledContentColor = scheme.onSurfaceVariant)
}

@Composable
private fun StatLine(stats: BaseStats) {
    Text(appString(R.string.ng_base_stats, stats.attack, stats.defense, stats.stamina),
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MoveButton(label: String, option: MoveOption?, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = fieldButtonColors(option != null), modifier = Modifier.fillMaxWidth().testTag(tag)) {
        option?.move?.pvp?.let { PokemonTypeIcon(it.type); Spacer(Modifier.width(8.dp)) }
        Text(option?.move?.nameFr ?: appString(R.string.ng_select_move), textAlign = TextAlign.Center)
    }
}

@Composable
private fun PickerPanel(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                content()
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(appString(R.string.nav_close)) }
            }
        }
    }
}

/** Track the two regions in which a tap must not dismiss the keyboard. */
private class SearchTapRegions {
    var root: LayoutCoordinates? = null
    var input: LayoutCoordinates? = null
    var results: LayoutCoordinates? = null

    fun containsSearch(position: Offset): Boolean {
        val parent = root?.takeIf { it.isAttached } ?: return false
        return listOfNotNull(input, results).any { child ->
            child.isAttached && parent.localBoundingBoxOf(child, clipBounds = true).contains(position)
        }
    }
}

@Composable
private fun PokemonResults(results: List<NamePokemon>, query: String,
                           onPositioned: (LayoutCoordinates) -> Unit, onSelect: (NamePokemon) -> Unit) {
    val listState = rememberLazyListState()
    // Reset for every edit, including edits that leave the same set of matches.
    LaunchedEffect(query) { listState.scrollToItem(0) }
    SearchResultsBoundary(Modifier.fillMaxWidth().onGloballyPositioned(onPositioned)) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).testTag("ng-pokemon-results"),
            state = listState, overscrollEffect = null) {
            items(results, key = { it.key }) { item ->
                Column(Modifier.fillMaxWidth().clickable { onSelect(item) }.testTag("ng-pokemon-${item.key}").padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        PokemonTypes(item.types)
                    }
                    item.formLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    StatLine(item.baseStats)
                }
                HorizontalDivider()
            }
        }
    }
}

// Preserve the original result row: Copy stays at the trailing edge, and
// the nickname keeps its typography and vertical alignment. Center the text
// on the whole panel when it fits; otherwise move it only as far as Copy allows.
@Composable
private fun CenteredNicknameRow(content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val rowWidth = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val copy = measurables[1].measure(loose)
        val available = (rowWidth - copy.width).coerceAtLeast(0)
        val nickname = measurables[0].measure(loose.copy(maxWidth = available))
        val rowHeight = maxOf(nickname.height, copy.height)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val nicknameX = ((rowWidth - nickname.width) / 2)
            .coerceIn(0, available - nickname.width)
        layout(rowWidth, rowHeight) {
            nickname.placeRelative(nicknameX, Alignment.CenterVertically.align(nickname.height, rowHeight))
            copy.placeRelative(rowWidth - copy.width, Alignment.CenterVertically.align(copy.height, rowHeight))
        }
    }
}

@Composable
private fun IvPicker(title: String, selected: Int?, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    PickerPanel(title, onDismiss) {
        // Five equal slots in every row keep zero centered and the same size
        // as the other choices. Empty slots are not interactive.
        val rows = listOf(
            listOf(null, null, 0, null, null),
            (1..5).toList(),
            (6..10).toList(),
            (11..15).toList()
        )
        rows.forEach { numbers ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                numbers.forEach { number ->
                    if (number == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ng-iv-$number")
                        if (selected == number) Button(onClick = { onSelect(number) }, modifier = modifier, contentPadding = PaddingValues(0.dp)) {
                            Text(number.toString())
                        } else OutlinedButton(onClick = { onSelect(number) }, modifier = modifier, contentPadding = PaddingValues(0.dp)) {
                            Text(number.toString())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MovePicker(title: String, options: List<MoveOption>, selectedId: String?,
                       onDismiss: () -> Unit, onSelect: (MoveOption) -> Unit) {
    PickerPanel(title, onDismiss) {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 390.dp).testTag("ng-move-results")) {
            items(options, key = { it.move.id }) { option ->
                val move = requireNotNull(option.move.pvp)
                val isSelected = option.move.id == selectedId
                val scheme = MaterialTheme.colorScheme
                Surface(onClick = { onSelect(option) }, shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) scheme.primary else scheme.surface,
                    contentColor = if (isSelected) scheme.onPrimary else scheme.onSurface,
                    modifier = Modifier.fillMaxWidth().testTag("ng-move-${option.move.id}")
                        .semantics { selected = isSelected }) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PokemonTypeIcon(move.type); Spacer(Modifier.width(10.dp))
                            Text(option.move.nameFr.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        }
                        val groups = option.groups.mapNotNull { group -> when (group) {
                            MoveGroup.ELITE_FAST, MoveGroup.ELITE_CHARGED -> appString(R.string.ng_elite)
                            MoveGroup.NON_TM_CHARGED -> appString(R.string.ng_special)
                            MoveGroup.SHADOW -> appString(R.string.ng_shadow)
                            MoveGroup.PURIFIED -> appString(R.string.ng_purified)
                            else -> null
                        } }.distinct()
                        if (groups.isNotEmpty()) Text(groups.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
