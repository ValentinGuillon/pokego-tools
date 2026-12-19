package com.valenting.pokegotools.ui.namegiver

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchScrollGateTest {
    @Test fun blocksDownwardScrollRemainder() {
        for (dy in listOf(-1f, -32f, -400f, -900f))
            assertEquals(dy.toDouble(), SearchScrollGate.blockedY(dy).toDouble(), 0.0)
    }
    @Test fun blocksUpwardScrollRemainder() {
        for (dy in listOf(1f, 20f, 50f, 900f))
            assertEquals(dy.toDouble(), SearchScrollGate.blockedY(dy).toDouble(), 0.0)
    }
    @Test fun repeatedGesturesAtEitherEdgeRemainBlocked() {
        repeat(5) {
            for (dy in listOf(-50f, 50f))
                assertEquals(dy.toDouble(), SearchScrollGate.blockedY(dy).toDouble(), 0.0)
        }
    }
    @Test fun flingsAreBlockedInBothDirections() {
        for (velocity in listOf(-2500f, -900f, 900f, 2500f))
            assertEquals(velocity.toDouble(), SearchScrollGate.blockedY(velocity).toDouble(), 0.0)
    }
    @Test fun zeroMovementIsUnchanged() {
        assertEquals(0.0, SearchScrollGate.blockedY(0f).toDouble(), 0.0)
    }
}
