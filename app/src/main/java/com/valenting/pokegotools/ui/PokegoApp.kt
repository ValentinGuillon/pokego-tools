package com.valenting.pokegotools.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R
import com.valenting.pokegotools.navigation.Destination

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
