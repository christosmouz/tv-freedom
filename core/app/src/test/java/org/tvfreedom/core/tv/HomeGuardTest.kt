package org.tvfreedom.core.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGuardTest {
    private val google = "com.google.android.apps.tv.launcherx"

    @Test fun `Google's home stays on where TVs crash without it`() {
        assertFalse(Cleanup.homeIsWired(google, 31))
        assertFalse(Cleanup.homeIsWired(google, 33))
        assertTrue(Cleanup.homeIsWired(google, 34))
        assertTrue(Cleanup.homeIsWired("com.google.android.tvlauncher", 34))
        assertFalse(Cleanup.homeIsWired("com.google.android.tvrecommendations", 34))
    }
}
