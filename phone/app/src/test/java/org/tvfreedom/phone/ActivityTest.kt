package org.tvfreedom.phone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The app as Android opens it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 34], qualifiers = PHONE)
class ActivityTest {
    private fun volume(action: Int) = KeyEvent(action, KeyEvent.KEYCODE_VOLUME_UP)

    /** androidx keeps the first Application of a process for its models. Here each test has a new one, so it is named. */
    private fun open(): MainActivity {
        val made = Robolectric.buildActivity(MainActivity::class.java)
        ViewModelProvider(made.get().viewModelStore, ViewModelProvider.AndroidViewModelFactory(made.get().application))[PhoneModel::class.java]
        return made.create().get()
    }

    @Test fun opensPausesAndCloses() {
        // Not attached to a window: the dots of the first screen would keep the pretend phone drawing for ever.
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().pause().stop().start().resume().pause().stop().destroy()
    }

    @Test fun withNoTvTheVolumeKeysStayThePhones() {
        val activity = open()
        assertFalse(activity.dispatchKeyEvent(volume(KeyEvent.ACTION_DOWN)))
    }

    private fun tvs(json: String) = RuntimeEnvironment.getApplication().getSharedPreferences("remote", Context.MODE_PRIVATE).edit().putString("tvs", json).commit()

    @Test fun opensOnATvWithTvFreedomThatIsAway() {
        tvs("""[{"name":"Living room","host":"127.0.0.1:1","pin":"tvf-a","own":true}]""")
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().pause().stop().destroy()
        assertFalse(open().dispatchKeyEvent(volume(KeyEvent.ACTION_DOWN))) // the phone's own until the TV is there
    }

    private fun handed(intent: Intent) = Handed.of(RuntimeEnvironment.getApplication(), intent)

    @Test fun whatOtherAppsHandOver() {
        assertEquals(Handed.ToShow(Shared.Link("https://a.b/c")), handed(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "See https://a.b/c")))
        assertEquals(Handed.ToShow(Shared.Nothing), handed(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Hello")))
        val photo = handed(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/1")))
        assertEquals("image/jpeg", ((photo as Handed.ToShow).what as Shared.File).type)
        // Never one of this app's own files, and nothing a TV cannot show.
        assertEquals(Handed.ToShow(Shared.Nothing), handed(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/org.tvfreedom.phone/no_backup/keys.bin"))))
        assertEquals(Handed.ToShow(Shared.Nothing), handed(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/1"))))
        assertEquals(Handed.Join(Invitation("192.168.1.20:8770", null)), handed(Intent(Intent.ACTION_VIEW, Uri.parse("tvfremote://join?at=192.168.1.20:8770"))))
    }

    @Test fun onlyThisAppsOwnIconsStartAppsOnTheTv() {
        val start = Intent(Intent.ACTION_MAIN).putExtra("tv", "tvf-a").putExtra("app", "x")
        assertEquals(Handed.StartApp("tvf-a", "x"), handed(Intent(start).setClassName("org.tvfreedom.phone", Handed.ICONS)))
        assertNull(handed(Intent(start).setClassName("org.tvfreedom.phone", "org.tvfreedom.phone.MainActivity")))
        assertNull(handed(Intent(start).setClassName("org.tvfreedom.phone", Handed.ICONS).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        val app = RuntimeEnvironment.getApplication()
        assertFalse(app.packageManager.getActivityInfo(ComponentName(app, Handed.ICONS), 0).exported)
    }

    @Test fun withATvTheVolumeKeysAreTheTvs() {
        tvs("""[{"name":"Living room","host":"127.0.0.1","pin":"a"}]""")
        val activity = open()
        assertTrue(activity.dispatchKeyEvent(volume(KeyEvent.ACTION_DOWN)))
        assertTrue(activity.dispatchKeyEvent(volume(KeyEvent.ACTION_UP)))
        assertFalse(activity.dispatchKeyEvent(volume(KeyEvent.ACTION_UP)))
    }
}
