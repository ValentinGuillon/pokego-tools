package com.valenting.pokegotools.ui.namegiver

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/** A separate ancestor between the results list and the scrolling form. The
 * list gets first use of the drag; its unused vertical distance and velocity
 * are consumed here, never by the outer form. Gestures elsewhere on the form
 * are unaffected. */
@Composable
internal fun SearchResultsBoundary(modifier: Modifier = Modifier,
                                   content: @Composable () -> Unit) {
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                Offset(0f, SearchScrollGate.blockedY(available.y))

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                Velocity(0f, SearchScrollGate.blockedY(available.y))
        }
    }
    Box(modifier.nestedScroll(connection)) { content() }
}
