package com.valenting.pokegotools.ui

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R
import com.valenting.pokegotools.navigation.Destination
import com.valenting.pokegotools.data.CatalogRepository
import com.valenting.pokegotools.data.DatabaseState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun Destination.titleId(): Int = when (this) {
    Destination.HOME -> R.string.app_name
    Destination.NAME_GIVER -> R.string.name_giver
    Destination.TYPE_RELATIONS -> R.string.type_relations
    Destination.CHARGED_ATTACK_TIME -> R.string.charged_attack_time
    Destination.MOVE_LIBRARY -> R.string.move_library
    Destination.POKEMON_LIBRARY -> R.string.pokemon_library
}

// A deliberately small smoke-test shell, not the final navigation implementation.
@Composable
fun PokegoApp() {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        CatalogRepository(context.assets, context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    }
    var databaseState by remember(repository) { mutableStateOf<DatabaseState>(DatabaseState.Loading) }
    LaunchedEffect(repository) {
        databaseState = withContext(Dispatchers.IO) { repository.load() }
    }
    var route by rememberSaveable { mutableStateOf(Destination.HOME.key) }
    val destination = Destination.fromKey(route)
    BackHandler(enabled = destination != Destination.HOME) { route = Destination.HOME.key }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (destination == Destination.HOME) {
                Image(
                    painter = painterResource(R.drawable.logo_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(112.dp)
                )
            }
            Text(
                text = stringResource(destination.titleId()),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("screen-${destination.key}")
            )
            if (destination == Destination.HOME) {
                Text(
                    text = stringResource(R.string.foundation_ready),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                DatabaseStatus(databaseState)
                for (tool in Destination.tools) {
                    Button(
                        onClick = { route = tool.key },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("open-${tool.key}")
                    ) {
                        Text(stringResource(tool.titleId()), textAlign = TextAlign.Center)
                    }
                }
            } else {
                Text(stringResource(R.string.tool_placeholder), textAlign = TextAlign.Center)
                Button(
                    onClick = { route = Destination.HOME.key },
                    modifier = Modifier.testTag("return-home")
                ) {
                    Text(stringResource(R.string.home))
                }
            }
        }
    }
}

/** Temporary development status, replaced by the final database UI in a later stage. */
@Composable
private fun DatabaseStatus(state: DatabaseState) {
    val text = when (state) {
        DatabaseState.Loading -> stringResource(R.string.database_loading)
        DatabaseState.Missing -> stringResource(R.string.database_missing)
        is DatabaseState.Invalid -> stringResource(R.string.database_invalid)
        is DatabaseState.Ready -> {
            val c = state.database.catalog.counts
            stringResource(R.string.database_ready, c.species, c.forms, c.moves)
        }
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        modifier = Modifier.testTag("database-status"))
}
