package org.tvfreedom.core.home

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the extra buttons on the TV's own remote open.
 *
 * Makers send those buttons to their own home screen or to the official app of
 * a service. With those switched off the button does nothing. Android can say
 * the name the maker gave a button, so a YouTube button finds the YouTube on
 * this TV and a Settings button the settings, whatever the brand. Any other
 * button does what the owner picks for it. Buttons nobody picked and nothing
 * here knows stay with the TV.
 */
object Buttons {
    const val SETTINGS = "settings"
    const val TV = "tv"

    /** A button as it was pressed. [id] is what the choice is saved under. */
    data class Pressed(val id: String, val name: String)

    /** The owner's choices: a button's id to the name it is shown by and what it opens. */
    var chosen by mutableStateOf<Map<String, Pair<String, String>>>(emptyMap())
        private set

    /** Set while the page for choosing waits for a press. It then gets the button, and nothing opens. */
    @Volatile var waiting: ((Pressed) -> Unit)? = null

    /** Whether this app is on screen. The page stays open behind another app, and must not take that app's buttons. */
    @Volatile internal var inFront = false

    /** Who gets the next press instead of an app opening, or null. */
    internal fun asking() = waiting.takeIf { inFront }

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        chosen = store(context).all.mapNotNull { (id, v) ->
            val parts = (v as? String)?.split('\n') ?: return@mapNotNull null
            if (parts.size == 2) id to (parts[0] to parts[1]) else null
        }.toMap()
    }

    fun choose(context: Context, button: Pressed, opens: String?) {
        chosen = if (opens == null) chosen - button.id else chosen + (button.id to (button.name to opens))
        store(context).edit().apply { if (opens == null) remove(button.id) else putString(button.id, "${button.name}\n$opens") }.apply()
    }

    private fun store(context: Context) = context.applicationContext.getSharedPreferences("buttons", Context.MODE_PRIVATE)

    fun of(event: KeyEvent): Pressed {
        val unknown = event.keyCode == KeyEvent.KEYCODE_UNKNOWN
        val number = if (unknown) event.scanCode else event.keyCode
        return Pressed(if (unknown) "s$number" else "k$number", numbered(event) ?: nameOf(KeyEvent.keyCodeToString(event.keyCode), number))
    }

    /**
     * Remotes built to Google's own pattern call these two buttons by a number only. What they stand for is noted in
     * Android's own files for them, /system/usr/keylayout/Vendor_0957_Product_0001.kl and the two others.
     */
    internal fun numbered(maker: Int, product: Int, code: Int): String? = when {
        (maker to product) !in GOOGLES -> null
        code == KeyEvent.KEYCODE_BUTTON_3 -> "YouTube"
        code == KeyEvent.KEYCODE_BUTTON_4 -> "Netflix"
        else -> null
    }

    /** Buttons that have a number and nothing else. A game controller's A and B are not among them. */
    internal fun onlyNumbered(code: Int) = code in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16

    private val GOOGLES = setOf(0x0957 to 0x0001, 0x0957 to 0x0031, 0x18d1 to 0x9451)

    private fun numbered(event: KeyEvent): String? = event.device?.let { numbered(it.vendorId, it.productId, event.keyCode) }

    private val SERVICES = linkedMapOf(
        "YOUTUBE" to "YouTube", "NETFLIX" to "Netflix", "PRIMEVIDEO" to "Prime Video", "PRIME_VIDEO" to "Prime Video", "AMAZON" to "Prime Video",
        "DISNEY" to "Disney+", "DISNEY_PLUS" to "Disney+", "SPOTIFY" to "Spotify", "APPLETV" to "Apple TV", "APPLE_TV" to "Apple TV",
        "PLUTOTV" to "Pluto TV", "TUBI" to "Tubi", "HULU" to "Hulu", "STAN" to "Stan", "IQIYI" to "iQIYI",
    )
    private val SETTINGS_NAMES = Regex("(^|_)(SETTINGS|SETTING|SET|SETUP|DASHBOARD)$")

    /** The service or "settings" a button stands for by its name, or null when the name does not say. */
    internal fun meaning(keyName: String): String? {
        val name = keyName.removePrefix("KEYCODE_")
        if (name.isEmpty() || name.all(Char::isDigit)) return null
        if (SETTINGS_NAMES.containsMatchIn(name)) return SETTINGS
        return SERVICES.entries.firstOrNull { (k, _) -> name == k || name.endsWith("_$k") }?.value
    }

    internal fun nameOf(keyName: String, number: Int): String {
        meaning(keyName)?.let { return if (it == SETTINGS) "Settings" else it }
        val plain = keyName.removePrefix("KEYCODE_")
        if (plain.isEmpty() || plain == "UNKNOWN" || plain.all(Char::isDigit)) return "Button $number"
        return plain.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    }

    /** Buttons that must always do what they say, so they can never be given away. */
    internal fun fixed(code: Int) = code in FIXED

    private val FIXED: Set<Int> = (KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER).toSet() + (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) + setOf(
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_SEARCH,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
    )

    /** What pressing [event] opens, or null when the button is the TV's business. */
    fun target(context: Context, event: KeyEvent): Intent? {
        if (fixed(event.keyCode)) return null
        load(context)
        val picked = chosen[of(event).id]?.second
        if (picked == TV) return null
        if (picked != null && picked != SETTINGS) return launch(context, picked)
        val means = picked ?: numbered(event) ?: meaning(KeyEvent.keyCodeToString(event.keyCode)) ?: return null
        if (means == SETTINGS) return settingsIntent()
        return appFor(context, means)?.let { launch(context, it) }
    }

    private fun launch(context: Context, pkg: String): Intent? = context.packageManager.run {
        (getLeanbackLaunchIntentForPackage(pkg) ?: getLaunchIntentForPackage(pkg))?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private val OFFICIAL = mapOf(
        "YouTube" to listOf("com.google.android.youtube.tv", "com.google.android.youtube"), "Netflix" to listOf("com.netflix.ninja"),
        "Prime Video" to listOf("com.amazon.amazonvideo.livingroom"), "Disney+" to listOf("com.disney.disneyplus"), "Spotify" to listOf("com.spotify.tv.android"),
        "Apple TV" to listOf("com.apple.atve.androidtv.appletv"), "Pluto TV" to listOf("tv.pluto.android"), "Tubi" to listOf("com.tubitv"),
        "Hulu" to listOf("com.hulu.livingroomplus"), "Stan" to listOf("au.com.stan.and"), "iQIYI" to listOf("com.iqiyi.i18n.tv"),
    )

    /** The app that stands in for the service comes first: whoever put it here wants it, not the official one. */
    private fun appFor(context: Context, service: String): String? =
        (aliases.filterValues { it.name == service }.keys + OFFICIAL[service].orEmpty()).firstOrNull { launch(context, it) != null }
}
