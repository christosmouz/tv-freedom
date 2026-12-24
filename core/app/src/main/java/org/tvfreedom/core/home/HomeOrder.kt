package org.tvfreedom.core.home

/**
 * Where each app stands on Home: the favorites row, then the grid under it.
 * Both are lists of package names. Moving an app is worked out here, away from
 * the screen, and the phone's remote uses the same order.
 */
data class HomeOrder(val favorites: List<String>, val rest: List<String>) {
    enum class Way { Left, Right, Up, Down }

    /** One step of [app] on a grid of [columns], or the same order when it cannot go that way. */
    fun move(app: String, way: Way, columns: Int): HomeOrder {
        val f = favorites.indexOf(app)
        val r = rest.indexOf(app)
        return when {
            f >= 0 -> when (way) {
                Way.Left -> copy(favorites = favorites.swap(f, f - 1))
                Way.Right -> copy(favorites = favorites.swap(f, f + 1))
                Way.Up -> this
                Way.Down -> HomeOrder(favorites - app, rest.put(app, minOf(f, columns - 1)))
            }
            r >= 0 -> when (way) {
                Way.Left -> copy(rest = rest.swap(r, r - 1))
                Way.Right -> copy(rest = rest.swap(r, r + 1))
                Way.Up -> if (r < columns) HomeOrder(favorites.put(app, r), rest - app) else copy(rest = (rest - app).put(app, r - columns))
                // From a full row into a shorter last one it goes to the end.
                Way.Down -> if (r / columns == rest.lastIndex / columns) this else copy(rest = (rest - app).put(app, r + columns))
            }
            else -> this
        }
    }

    companion object {
        /** The apps under the favorites: the ones the owner put in order first, and any other after them, as they come. */
        fun rest(shown: List<String>, favorites: List<String>, order: List<String>): List<String> {
            val others = shown - favorites.toSet()
            return order.filter { it in others } + (others - order.toSet())
        }

        private fun List<String>.swap(a: Int, b: Int) = if (b !in indices) this else toMutableList().apply { this[a] = this[b].also { this[b] = this@swap[a] } }
        private fun List<String>.put(app: String, at: Int) = toMutableList().apply { add(at.coerceIn(0, size), app) }
    }
}
