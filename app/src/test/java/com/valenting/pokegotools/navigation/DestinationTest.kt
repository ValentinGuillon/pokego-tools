package com.valenting.pokegotools.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DestinationTest {
    @Test fun keysAreUnique() {
        assertEquals(Destination.entries.size, Destination.entries.map { it.key }.toSet().size)
    }

    @Test fun allRoutesRoundTrip() {
        Destination.entries.forEach { assertEquals(it, Destination.fromKey(it.key)) }
    }

    @Test fun unknownRouteFallsBackToHome() {
        assertEquals(Destination.HOME, Destination.fromKey("obsolete-route"))
    }

    @Test fun homeContainsFiveTools() {
        assertEquals(5, Destination.tools.size)
        assertFalse(Destination.tools.contains(Destination.HOME))
    }

    @Test fun homeToolsFollowRequestedOrder() {
        assertEquals(listOf(
            Destination.TYPE_RELATIONS,
            Destination.CHARGED_ATTACK_TIME,
            Destination.NAME_GIVER,
            Destination.MOVE_LIBRARY,
            Destination.POKEMON_LIBRARY
        ), Destination.tools)
    }

}
