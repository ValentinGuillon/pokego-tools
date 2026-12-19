package com.valenting.pokegotools.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationHistoryTest {
    @Test fun startsAtHomeAndCannotGoBack() {
        val history = NavigationHistory.home()
        assertEquals(Destination.HOME, history.current)
        assertFalse(history.canGoBack)
        assertEquals(history, history.back())
    }
    @Test fun backReturnsToPreviousTool() {
        val history = NavigationHistory.home().open(Destination.NAME_GIVER).open(Destination.MOVE_LIBRARY)
        assertTrue(history.canGoBack)
        assertEquals(Destination.NAME_GIVER, history.back().current)
        assertEquals(Destination.HOME, history.back().back().current)
    }
    @Test fun homeClearsEntireHistory() {
        assertEquals(NavigationHistory.home(), NavigationHistory.home().open(Destination.TYPE_RELATIONS)
            .open(Destination.POKEMON_LIBRARY).open(Destination.HOME))
    }
    @Test fun duplicateCurrentRouteDoesNotGrowHistory() {
        val history = NavigationHistory.home().open(Destination.NAME_GIVER)
        assertEquals(history, history.open(Destination.NAME_GIVER))
    }
    @Test fun savedStackRoundTrips() {
        val history = NavigationHistory.home().open(Destination.CHARGED_ATTACK_TIME).open(Destination.NAME_GIVER)
        assertEquals(history, NavigationHistory.restore(history.keys()))
    }
    @Test fun staleRouteTruncatesHistoryAndInvalidRootFallsBack() {
        assertEquals(NavigationHistory.home(), NavigationHistory.restore(emptyList()))
        assertEquals(NavigationHistory.home(), NavigationHistory.restore(listOf("obsolete")))
        assertEquals(Destination.NAME_GIVER,
            NavigationHistory.restore(listOf("home", "name-giver", "obsolete", "move-library")).current)
    }
}
