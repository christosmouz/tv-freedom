package org.tvfreedom.core.home

import org.junit.Assert.assertEquals
import org.junit.Test
import org.tvfreedom.core.home.HomeOrder.Way

class HomeOrderTest {
    private val o = HomeOrder(listOf("a", "b"), listOf("1", "2", "3", "4", "5", "6", "7"))

    @Test fun sideways() {
        assertEquals(listOf("b", "a"), o.move("a", Way.Right, 3).favorites)
        assertEquals(o, o.move("a", Way.Left, 3))
        assertEquals(o, o.move("7", Way.Right, 3))
        assertEquals(listOf("1", "2", "4", "3", "5", "6", "7"), o.move("4", Way.Left, 3).rest)
    }

    @Test fun rows() {
        assertEquals(listOf("1", "2", "3", "5", "4", "6", "7"), HomeOrder(emptyList(), listOf("1", "4", "2", "3", "5", "6", "7")).move("4", Way.Down, 3).rest)
        assertEquals(listOf("1", "5", "2", "3", "4", "6", "7"), o.move("5", Way.Up, 3).rest)
        assertEquals(listOf("1", "2", "3", "4", "5", "7", "6"), o.move("6", Way.Down, 3).rest)
        assertEquals(o, o.move("7", Way.Down, 3))
    }

    @Test fun inAndOutOfFavorites() {
        assertEquals(HomeOrder(listOf("a", "2", "b"), listOf("1", "3", "4", "5", "6", "7")), o.move("2", Way.Up, 3))
        assertEquals(HomeOrder(listOf("a"), listOf("1", "b", "2", "3", "4", "5", "6", "7")), o.move("b", Way.Down, 3))
        assertEquals(HomeOrder(listOf("1"), emptyList()), HomeOrder(emptyList(), listOf("1")).move("1", Way.Up, 5))
    }

    @Test fun neverLosesAnApp() {
        var now = o
        val all = (o.favorites + o.rest).toSet()
        for (i in 0 until 400) {
            now = now.move(all.elementAt(i * 7 % all.size), Way.entries[i * 5 / 3 % 4], 3)
            assertEquals(all.size, now.favorites.size + now.rest.size)
            assertEquals(all, (now.favorites + now.rest).toSet())
        }
    }

    @Test fun newAppsGoLast() {
        assertEquals(listOf("3", "1", "2", "4"), HomeOrder.rest(listOf("1", "2", "3", "4", "a"), listOf("a"), listOf("3", "gone", "1")))
    }
}
