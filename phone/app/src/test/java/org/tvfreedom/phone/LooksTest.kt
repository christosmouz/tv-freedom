package org.tvfreedom.phone

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Link
import org.tvfreedom.phone.tv.SavedTv
import org.tvfreedom.phone.tv.TvStatus
import org.tvfreedom.phone.ui.Actions
import org.tvfreedom.phone.ui.App
import org.tvfreedom.phone.ui.Looks

/** Draws every screen, light and dark, to look at. The pictures go to the folder named in app/build.gradle.kts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class LooksTest {
    @get:Rule val compose = createComposeRule()

    private val tv = SavedTv("Living room", "192.168.1.20", "a")
    private val all = setOf(Can.KEYS, Can.TEXT, Can.VOLUME, Can.POWER, Can.LAUNCH)
    private val remote = Ui(screen = Screen.REMOTE, tv = tv, saved = listOf(tv, SavedTv("Bedroom", "192.168.1.21", "b")), status = TvStatus(Link.READY, all, screenOn = true))
    private val actions = object : Actions {}

    private fun draw(name: String, ui: Ui, sheet: Boolean = false, modes: List<Boolean> = listOf(false, true)) {
        val dark = androidx.compose.runtime.mutableStateOf(modes[0])
        compose.mainClock.autoAdvance = false
        compose.setContent { Looks(dark.value) { App(if (sheet) ui.copy(sheet = true) else ui, actions) } }
        for (mode in modes) {
            dark.value = mode
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(1_000)
            compose.onRoot().captureRoboImage("${System.getProperty("shots")}/$name-${if (mode) "dark" else "light"}.png")
        }
    }

    @Test fun remote() = draw("remote", remote)
    @Test fun lost() = draw("remote-no-answer", remote.copy(status = remote.status.copy(link = Link.NO_ANSWER, muted = true)))
    @Test fun missingApp() = draw("remote-app-missing", remote.copy(note = "Netflix is not on this TV. The TV shows where to get it."))
    @Test fun lessAble() = draw("remote-fewer-controls", remote.copy(status = remote.status.copy(can = setOf(Can.KEYS, Can.POWER, Can.VOLUME))))
    @Test fun looking() = draw("find-looking", Ui())
    @Test fun found() = draw("find-found", Ui(found = listOf(FoundTv("Living room", "x"), FoundTv("Bedroom", "y"))))
    @Test fun nothing() = draw("find-nothing", Ui(slow = true))
    @Test fun code() = draw("code", Ui(screen = Screen.CODE, code = CodeState(FoundTv("Living room", "x"), CodeState.Phase.TYPE)))
    @Test fun wrongCode() = draw("code-wrong", Ui(screen = Screen.CODE, code = CodeState(FoundTv("Living room", "x"), CodeState.Phase.TYPE, "That is not the code on the TV. Try again.", 1)))
    @Test fun noAnswer() = draw("code-no-answer", Ui(screen = Screen.CODE, code = CodeState(FoundTv("Living room", "x"), CodeState.Phase.FAILED, "The TV does not answer. Check that it is on, and on the same Wi-Fi as this phone.")))
    @Test fun typing() = draw("typing", remote.copy(typing = Typing("big buck", "YouTube wants text", true)))
    @Test fun digits() = draw("code-digits", Ui(screen = Screen.CODE, code = CodeState(FoundTv("Living room", "x", own = true), CodeState.Phase.TYPE)))
    private val page = Ui(screen = Screen.PAGE, tv = tv, saved = listOf(tv, SavedTv("Bedroom", "192.168.1.21", "b")))
    @Test fun pageComing() = draw("page-connecting", page)
    @Test fun pageAway() = draw("page-no-answer", page.copy(page = PageState(trouble = PageState.Trouble.NO_ANSWER)))
    @Test fun pageForgotten() = draw("page-forgotten", page.copy(page = PageState(trouble = PageState.Trouble.FORGOTTEN)))
    @Test fun pageTvs() = draw("page-tvs", page, sheet = true)
    @Test fun sending() = draw("page-sending", page.copy(sending = 40))
    @Test @Config(qualifiers = "w360dp-h580dp-xhdpi") fun short() = draw("remote-short-phone", remote)
    @Test fun more() = draw("more", remote, sheet = true)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun small() = draw("remote-small-phone", remote)
    @Test @Config(qualifiers = "w844dp-h390dp-land-xhdpi") fun side() = draw("remote-on-its-side", remote)
    @Test @Config(fontScale = 1.6f) fun largeText() = draw("more-large-text", remote, sheet = true)
}

const val PHONE = "w412dp-h915dp-xhdpi"
