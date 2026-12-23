package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerClocksTest {
    @Test fun `a player with the right clock is left alone`() = assertEquals(0L, PlayerClocks.behind(said = 580_000_000, now = 580_000_900))

    @Test fun `a clock that slept with the TV is put right`() = assertEquals(23_800_000L, PlayerClocks.behind(said = 556_900_000, now = 580_700_000))
}
