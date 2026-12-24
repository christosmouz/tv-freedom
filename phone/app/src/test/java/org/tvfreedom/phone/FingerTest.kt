package org.tvfreedom.phone

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Link
import org.tvfreedom.phone.tv.SavedTv
import org.tvfreedom.phone.tv.TvApp
import org.tvfreedom.phone.tv.TvStatus
import org.tvfreedom.phone.ui.Actions
import org.tvfreedom.phone.ui.App
import org.tvfreedom.phone.ui.Looks

/** Fingers on the screens themselves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = PHONE)
class FingerTest {
    @get:Rule val compose = createComposeRule()
    private val done = mutableListOf<String>()
    private val actions = object : Actions {
        override fun press(key: Key, felt: Boolean) { done += "$key" }
        override fun sheet(open: Boolean) { ui.value = ui.value.copy(sheet = open) }
        override fun hold(key: Key, each: () -> Unit) { done += "hold $key" }
        override fun release() { done += "release" }
        override fun open(app: TvApp) { done += app.name }
        override fun openKeyboard() { done += "keyboard" }
        override fun choose(tv: FoundTv) { done += tv.name }
        override fun submitCode(typed: String) { done += typed }
        override fun setVibrate(on: Boolean) { done += "vibrate $on" }
        override fun forget(tv: SavedTv) { done += "forget ${tv.name}" }
        override fun type(text: String) { done += "type $text" }
    }
    private val ui = mutableStateOf(Ui(screen = Screen.REMOTE, tv = SavedTv("Living room", "h", "a"), saved = listOf(SavedTv("Living room", "h", "a")),
        status = TvStatus(Link.READY, setOf(Can.KEYS, Can.TEXT, Can.VOLUME, Can.POWER, Can.LAUNCH))))

    private fun show() = compose.setContent { Looks(false) { App(ui.value, actions) } }
    private fun tap(name: String) = compose.onNodeWithContentDescription(name).performTouchInput { down(center); up() }

    @Test fun everyKeyOnTheScreenDoesOneThingOnce() {
        show()
        for (name in listOf("Power", "Back", "Home", "Play or pause", "Volume down", "Mute", "Volume up", "Keyboard", "OK")) { tap(name); compose.waitForIdle() }
        assertEquals(listOf("POWER", "BACK", "HOME", "PLAY", "VOLUME_DOWN", "MUTE", "VOLUME_UP", "keyboard", "OK"), done)
    }

    @Test fun aTouchNearAnEdgeIsOkToo() {
        show()
        for (name in listOf("Up", "Left")) { tap(name); compose.waitForIdle() }
        assertEquals(listOf("OK", "OK"), done)
    }

    @Test fun aFingerThatSlipsOffAKeyPressesNothing() {
        show()
        compose.onNodeWithContentDescription("Home").performTouchInput { down(center); moveBy(Offset(16.dpx, 0f)); up() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), done)
    }

    @Test fun theAppsAreInTheSheet() {
        show()
        compose.onNodeWithContentDescription("Open Netflix").assertDoesNotExist()
        tap("Apps and more"); compose.waitForIdle()
        compose.onNodeWithContentDescription("Open Netflix").performClick(); compose.waitForIdle()
        assertEquals(listOf("Netflix"), done); assertTrue(!ui.value.sheet)
    }

    @Test fun aTvWithTvFreedomIsPairedWithDigits() {
        ui.value = Ui(screen = Screen.CODE, code = CodeState(FoundTv("Bedroom", "h", own = true), CodeState.Phase.TYPE))
        show()
        compose.onNodeWithContentDescription("Code from the TV, six digits").performTextInput("12a3456")
        compose.waitForIdle()
        assertEquals(listOf("123456"), done)
    }

    @Test fun aScreenReaderCanPressThemToo() {
        show()
        for (name in listOf("Back", "Up", "OK", "Volume up")) compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("BACK", "UP", "OK", "VOLUME_UP"), done)
    }

    @Test fun aSwipeOnTheSurfaceSteps() {
        show()
        compose.onNodeWithContentDescription("OK").performTouchInput { swipe(center, center + Offset(60.dpx, 0f), 80) }
        compose.waitForIdle()
        assertEquals(listOf("RIGHT"), done)
    }
    private val Int.dpx get() = this * 2f

    @Test fun losingTheScreenMidHoldLetsGo() {
        show()
        compose.onNodeWithContentDescription("OK").performTouchInput { down(center); advanceEventTime(600) }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(listOf("hold OK"), done)
        // The dots on that screen never rest, so time is moved by hand from here.
        compose.mainClock.autoAdvance = false
        ui.value = ui.value.copy(screen = Screen.FIND)
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(200)
        assertEquals(listOf("hold OK", "release"), done)
    }

    @Test fun aFingerTakenBySystemLetsGoAndPressesNothing() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("OK").performTouchInput { down(center) }
        compose.onNodeWithContentDescription("OK").performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), done)
    }

    @Test fun controlsTheTvLacksAreNotThere() {
        ui.value = ui.value.copy(status = ui.value.status.copy(can = setOf(Can.KEYS)))
        show()
        ui.value = ui.value.copy(sheet = true)
        for (name in listOf("Power", "Mute", "Keyboard", "Open Netflix")) compose.onNodeWithContentDescription(name).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
    }

    @Test fun oneTapOnATvAndTheCodeGoesByItself() {
        ui.value = Ui(found = listOf(FoundTv("Bedroom", "h")))
        show()
        compose.onNodeWithText("Bedroom").performClick()
        ui.value = Ui(screen = Screen.CODE, code = CodeState(FoundTv("Bedroom", "h"), CodeState.Phase.TYPE))
        compose.onNodeWithContentDescription("Code from the TV", substring = true).performTextInput("a1b2c3")
        compose.waitForIdle()
        assertEquals(listOf("Bedroom", "A1B2C3"), done)
    }

    @Test fun typingSendsEachChangeAndTakesOverTheTvs() {
        ui.value = ui.value.copy(typing = Typing("a", null, true))
        show()
        compose.onNodeWithContentDescription("Type on the TV").performTextInput("b")
        compose.waitForIdle()
        assertEquals(listOf("type ab"), done)
        ui.value = ui.value.copy(typing = Typing("from the TV", null, true, turn = 1))
        compose.onNodeWithText("from the TV").assertIsDisplayed()
    }

    @Test fun theSheetHasTheRest() {
        show()
        tap("Apps and more"); compose.waitForIdle()
        compose.onNodeWithText("Vibrate").performClick()
        compose.onNodeWithContentDescription("Forget Living room").performClick()
        assertEquals(listOf("vibrate false"), done)
        compose.onNodeWithContentDescription("Yes, forget Living room").performClick()
        assertTrue(done.last() == "forget Living room")
    }
}
