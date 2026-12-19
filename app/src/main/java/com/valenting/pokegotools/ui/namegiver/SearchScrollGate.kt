package com.valenting.pokegotools.ui.namegiver

/** Search results never hand unused vertical scroll or fling movement to the
 * surrounding form, even when a new gesture begins at an edge. */
internal object SearchScrollGate {
    fun blockedY(availableY: Float): Float = availableY
}
