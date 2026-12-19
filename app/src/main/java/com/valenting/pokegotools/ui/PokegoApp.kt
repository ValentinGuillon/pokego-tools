package com.valenting.pokegotools.ui

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R
import com.valenting.pokegotools.calculation.NameGiverDraft
import com.valenting.pokegotools.ui.namegiver.NameGiverDraftSaver
import com.valenting.pokegotools.ui.namegiver.NameGiverScreen
import com.valenting.pokegotools.data.CatalogRepository
import com.valenting.pokegotools.data.DatabaseState
import com.valenting.pokegotools.navigation.Destination
import com.valenting.pokegotools.navigation.NavigationHistory
import com.valenting.pokegotools.settings.SettingsStore
import com.valenting.pokegotools.settings.UiLanguage
import com.valenting.pokegotools.settings.UiSettings
import com.valenting.pokegotools.ui.theme.LightOverflowMenuColor
import com.valenting.pokegotools.ui.theme.PokegoTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SCREEN_SLIDE_MILLIS = 280

private fun Destination.titleId(): Int = when (this) {
    Destination.HOME -> R.string.app_name
    Destination.NAME_GIVER -> R.string.name_giver
    Destination.TYPE_RELATIONS -> R.string.type_relations
    Destination.CHARGED_ATTACK_TIME -> R.string.charged_attack_time
    Destination.MOVE_LIBRARY -> R.string.move_library
    Destination.POKEMON_LIBRARY -> R.string.pokemon_library
}

@Composable
fun PokegoApp(onDarkThemeChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val configuration = LocalConfiguration.current
    val store = remember(context) { SettingsStore.from(context) }
    var settings by remember(store) { mutableStateOf(store.read(SettingsStore.defaults(configuration))) }
    fun updateSettings(value: UiSettings) { store.write(value); settings = value }

    val repository = remember(context) {
        CatalogRepository(context.assets, context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    }
    var databaseState by remember(repository) { mutableStateOf<DatabaseState>(DatabaseState.Loading) }
    LaunchedEffect(repository) {
        databaseState = withContext(Dispatchers.IO) { repository.load() }
    }
    var nameGiverDraft by rememberSaveable(stateSaver = NameGiverDraftSaver) { mutableStateOf(NameGiverDraft()) }
    var routeKeys by rememberSaveable { mutableStateOf(arrayListOf(Destination.HOME.key)) }
    val history = NavigationHistory.restore(routeKeys)
    val destination = history.current
    // A Home visit changes only on return, never when starting a forward slide.
    // The outgoing Home must retain its visual state while another page covers it.
    var homeVisit by remember { mutableIntStateOf(0) }
    fun navigate(next: NavigationHistory) {
        if (destination != Destination.HOME && next.current == Destination.HOME) homeVisit++
        routeKeys = ArrayList(next.keys())
    }
    var databaseInfo by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = history.canGoBack && !databaseInfo) { navigate(history.back()) }

    SideEffect { onDarkThemeChanged(settings.theme.isDark) }
    AppStrings(settings.language) {
        PokegoTheme(darkTheme = settings.theme.isDark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground) {
                AnimatedContent(
                    targetState = history,
                    modifier = Modifier.fillMaxSize().safeDrawingPadding().clipToBounds(),
                    transitionSpec = {
                        val forward = targetState.stack.size > initialState.stack.size
                        (if (forward) {
                            // Push: the new page covers the stationary previous page.
                            slideInHorizontally(animationSpec = tween(SCREEN_SLIDE_MILLIS)) { it } togetherWith
                                ExitTransition.KeepUntilTransitionsFinished
                        } else {
                            // Pop (including Return to Home): uncover the stationary target.
                            EnterTransition.None togetherWith
                                slideOutHorizontally(animationSpec = tween(SCREEN_SLIDE_MILLIS)) { it }
                        }).apply {
                            // A deeper page must remain above its parent in both directions.
                            targetContentZIndex = targetState.stack.size.toFloat()
                        }
                    },
                    label = "screen-navigation"
                ) { screenHistory ->
                    // AnimatedContent keeps both pages composed during a slide. Bind
                    // all screen content to its own route, not the latest route.
                    val screenDestination = screenHistory.current
                    val active = screenHistory == history
                    Column(Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .testTag("page-${screenDestination.key}")) {
                        val screenBar: @Composable () -> Unit = {
                            ScreenBar(
                                destination = screenDestination,
                                active = active,
                                settings = settings,
                                loading = databaseState == DatabaseState.Loading,
                                databaseReady = databaseState is DatabaseState.Ready,
                                onBack = { if (active) navigate(screenHistory.back()) },
                                onHome = { if (active) navigate(NavigationHistory.home()) },
                                onTheme = { if (active) updateSettings(settings.copy(theme = settings.theme.other())) },
                                onLanguage = { if (active) updateSettings(settings.copy(language = settings.language.other())) },
                                onDatabaseInfo = { if (active) databaseInfo = true }
                            )
                        }
                        if (screenDestination == Destination.HOME) {
                            screenBar()
                            HomeScreen(databaseState, active = active, homeVisit = homeVisit,
                                onOpen = { if (active) navigate(screenHistory.open(it)) })
                        } else if (screenDestination == Destination.NAME_GIVER) {
                            NameGiverScreen(databaseState, nameGiverDraft, active, header = screenBar) { if (active) nameGiverDraft = it }
                        } else {
                            screenBar()
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(appString(R.string.tool_placeholder), textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            if (destination == Destination.HOME && databaseInfo) DatabaseInfoDialog(databaseState, settings.language) { databaseInfo = false }
        }
    }
}

@Composable
internal fun ScreenBar(destination: Destination, active: Boolean, settings: UiSettings, loading: Boolean, databaseReady: Boolean,
                      onBack: () -> Unit, onHome: () -> Unit, onTheme: () -> Unit,
                      onLanguage: () -> Unit, onDatabaseInfo: () -> Unit) {
    // Do not retain an open popup when this page becomes inactive or returns.
    var expanded by remember(destination, active) { mutableStateOf(false) }
    val iconColor = MaterialTheme.colorScheme.onBackground
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (destination != Destination.HOME) {
            val backLabel = appString(R.string.nav_back)
            IconButton(onClick = onBack, modifier = Modifier.testTag("navigate-back")
                .semantics { contentDescription = backLabel }) {
                Canvas(Modifier.size(24.dp)) {
                    val w = size.width; val h = size.height; val stroke = 2.dp.toPx()
                    drawLine(iconColor, Offset(w * .2f, h * .5f), Offset(w * .8f, h * .5f), stroke, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .2f, h * .5f), Offset(w * .5f, h * .2f), stroke, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .2f, h * .5f), Offset(w * .5f, h * .8f), stroke, StrokeCap.Round)
                }
            }
            Text(appString(destination.titleId()), modifier = Modifier.weight(1f).testTag("screen-${destination.key}"),
                style = MaterialTheme.typography.titleLarge)
        } else {
            Spacer(Modifier.weight(1f))
            DatabaseLoadingLogo(loading = loading, ready = databaseReady)
        }
        Box {
            val menuLabel = appString(R.string.nav_menu)
            IconButton(onClick = { if (active) expanded = true }, modifier = Modifier.testTag("overflow-menu")
                .semantics { contentDescription = menuLabel }) {
                Canvas(Modifier.size(24.dp)) {
                    for (fraction in listOf(.25f, .5f, .75f)) {
                        drawCircle(iconColor, radius = 1.8.dp.toPx(), center = Offset(size.width / 2, size.height * fraction))
                    }
                }
            }
            // A DropdownMenu is a separate popup window: remove it outright
            // on navigation instead of letting its exit animation outlive the page.
            if (active) {
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = if (settings.theme.isDark) MenuDefaults.containerColor else LightOverflowMenuColor
                ) {
                    if (destination == Destination.HOME) {
                        DropdownMenuItem(
                            text = { Text(appString(if (settings.theme.isDark) R.string.theme_switch_light else R.string.theme_switch_dark)) },
                            leadingIcon = { MenuSymbol(if (settings.theme.isDark) R.drawable.ic_menu_light else R.drawable.ic_menu_dark) },
                            onClick = { expanded = false; onTheme() },
                            modifier = Modifier.testTag("toggle-theme")
                        )
                        DropdownMenuItem(
                            text = { Text(appString(R.string.language_switch, settings.language.other().code.uppercase(java.util.Locale.ROOT))) },
                            leadingIcon = { MenuSymbol(R.drawable.ic_menu_language) },
                            onClick = { expanded = false; onLanguage() },
                            modifier = Modifier.testTag("toggle-language")
                        )
                        DropdownMenuItem(
                            text = { Text(appString(R.string.database_information)) },
                            leadingIcon = { MenuSymbol(R.drawable.ic_menu_database) },
                            onClick = { expanded = false; onDatabaseInfo() },
                            modifier = Modifier.testTag("database-info")
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(appString(R.string.nav_return_home)) },
                            leadingIcon = { MenuSymbol(R.drawable.ic_menu_home) },
                            onClick = { expanded = false; onHome() },
                            modifier = Modifier.testTag("return-home")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuSymbol(resourceId: Int) {
    // The associated menu label supplies the accessible description.
    Icon(painter = painterResource(resourceId), contentDescription = null, modifier = Modifier.size(24.dp))
}

@Composable
private fun HomeScreen(state: DatabaseState, active: Boolean, homeVisit: Int, onOpen: (Destination) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportHeight = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            // Reset on a new visit even if a rapid return interrupts the
            // outgoing animation before AnimatedContent can dispose of Home.
            key(homeVisit) { HomeLogo(active = active) }
            Spacer(Modifier.height(8.dp))
            HomeToolButtons(onOpen)
            Spacer(Modifier.height(16.dp))
            // Successful loading is shown by the Pokeball animation. Keep only
            // actionable status messages here; catalog counts remain in Database information.
            if (state == DatabaseState.Missing || state is DatabaseState.Invalid) {
                Text(databaseStatus(state), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("database-status"))
            }
        }
    }
}

// All tools share the same width, regardless of the current UI language.
// Measure the longest wrapped label so they also share a minimum height on
// narrow screens or with accessibility font scaling, without truncating text.
@Composable
private fun HomeToolButtons(onOpen: (Destination) -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
        val style = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center)
        val labels = Destination.tools.map { appString(it.titleId()) }
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val labelWidth = with(density) {
            (maxWidth.roundToPx() - 2 * 24.dp.roundToPx()).coerceAtLeast(1)
        }
        val tallestLabel = labels.maxOf { label ->
            textMeasurer.measure(text = label, style = style,
                constraints = Constraints(maxWidth = labelWidth)).size.height
        }
        val buttonHeight = maxOf(48.dp, with(density) { tallestLabel.toDp() } + 20.dp)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            for ((index, tool) in Destination.tools.withIndex()) {
                if (index > 0) {
                    // Visually separate the three calculation tools from the two libraries.
                    Spacer(Modifier.height(if (tool == Destination.MOVE_LIBRARY) 24.dp else 14.dp))
                }
                Button(onClick = { onOpen(tool) }, shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = buttonHeight).testTag("open-${tool.key}")) {
                    Text(labels[index], style = style)
                }
            }
        }
    }
}

@Composable
private fun databaseStatus(state: DatabaseState): String = when (state) {
    DatabaseState.Loading -> appString(R.string.database_loading)
    DatabaseState.Missing -> appString(R.string.database_missing)
    is DatabaseState.Invalid -> appString(R.string.database_invalid)
    is DatabaseState.Ready -> {
        val counts = state.database.catalog.counts
        appString(R.string.database_ready, counts.species, counts.forms, counts.moves)
    }
}

@Composable
private fun DatabaseInfoDialog(state: DatabaseState, language: UiLanguage, onDismiss: () -> Unit) {
    val formatter = remember(language) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(language.locale).withZone(ZoneId.systemDefault()) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(appString(R.string.database_information), modifier = Modifier.testTag("database-info-title")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(databaseStatus(state))
                if (state is DatabaseState.Ready) {
                    val manifest = state.database.manifest
                    val date = manifest.gameMasterTimestampMs?.let { formatter.format(Instant.ofEpochMilli(it)) }
                        ?: appString(R.string.database_date_unknown)
                    Text(appString(R.string.database_game_master_date, date))
                    Text(appString(R.string.database_schema, manifest.schemaVersion))
                    if (manifest.publishedAt == null) {
                        Text(appString(R.string.database_preview_only))
                    } else {
                        Text(appString(R.string.database_publication_date, formatter.format(Instant.parse(manifest.publishedAt))))
                    }
                }
                Text(appString(R.string.database_updates_later), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("close-database-info")) { Text(appString(R.string.nav_close)) } })
}
