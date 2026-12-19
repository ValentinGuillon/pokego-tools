package com.valenting.pokegotools.navigation

/** Route-only history. Tool-specific state will be added with the tool screens. */
data class NavigationHistory private constructor(val stack: List<Destination>) {
    val current: Destination get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    fun open(destination: Destination): NavigationHistory = when {
        destination == Destination.HOME -> home()
        destination == current -> this
        else -> NavigationHistory(stack + destination)
    }
    fun back(): NavigationHistory = if (canGoBack) NavigationHistory(stack.dropLast(1)) else this
    fun keys(): List<String> = stack.map { it.key }

    companion object {
        fun home(): NavigationHistory = NavigationHistory(listOf(Destination.HOME))
        fun restore(keys: List<String>): NavigationHistory {
            if (keys.firstOrNull() != Destination.HOME.key) return home()
            val result = mutableListOf(Destination.HOME)
            for (key in keys.drop(1)) {
                val destination = Destination.fromKey(key)
                if (destination == Destination.HOME) break
                if (destination != result.last()) result.add(destination)
            }
            return NavigationHistory(result.toList())
        }
    }
}
