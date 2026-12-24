package org.tvfreedom.phone.tv

import kotlinx.coroutines.flow.StateFlow

/** What a remote may be able to do with a TV. The screen shows a control only when the TV can do it. */
enum class Can { KEYS, TEXT, VOLUME, POWER, LAUNCH, APP_LIST, POINTER, PICTURE, SETTINGS }

enum class Key { UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, PLAY, VOLUME_UP, VOLUME_DOWN, MUTE, POWER }

/** How the connection stands. */
enum class Link {
    /** Not connected, and not trying: the app is not on screen. */
    OFF,
    /** On its way, for the first time or again after a drop. */
    CONNECTING,
    READY,
    /** Several tries went unanswered. Still trying. */
    NO_ANSWER,
    /** The TV does not know this phone, or it is not the TV this phone knows. It takes a new code to go on. */
    PAIR_AGAIN,
}

/** A box on the TV that waits for text. [id] is new each time another box is picked. */
data class TextBox(val id: Int, val text: String, val hint: String?)

data class TvStatus(
    val link: Link = Link.OFF,
    val can: Set<Can> = emptySet(),
    /** What the TV calls itself, once it has said so. */
    val model: String? = null,
    /** Null until the TV says. */
    val screenOn: Boolean? = null,
    val muted: Boolean = false,
    /** From 0 to 1, or null when the TV does not say. */
    val loud: Float? = null,
    /** The box the TV wants filled right now, if there is one. */
    val box: TextBox? = null,
    /** Android package, or whatever names the app in front on this kind of TV. */
    val front: String? = null,
)

/** What came of asking the TV to open an app. */
enum class Opened { YES, NOT_INSTALLED, NO, NOT_CONNECTED }

/**
 * A TV this phone can steer. The screens know only this, so another make of TV is one more class like [AndroidTv].
 * No call waits for the TV, except [open]. Presses made while the link is not [Link.READY] are dropped, never kept
 * for later: a key that arrives seconds after it was pressed does something nobody asked for.
 *
 * How the makes that are not written yet would fit:
 *
 * - Samsung (2016 and later): a secure WebSocket on port 8002. The TV asks "Allow?" on its own screen and hands out
 *   a token, so pairing has no code to type. KEYS, VOLUME, POWER, TEXT and POINTER over that socket, LAUNCH and
 *   APP_LIST over it or over the TV's local web address. Waking it from standby takes a Wake-on-LAN packet.
 * - LG (webOS): a WebSocket on port 3000 or 3001. Same kind of question on the TV, answered by a stored client key.
 *   VOLUME, POWER, TEXT, LAUNCH and APP_LIST as requests; KEYS and POINTER over a second socket the TV gives out.
 * - Roku: plain web requests on port 8060, with no pairing. KEYS (with separate down and up), VOLUME and POWER on
 *   Roku TVs, TEXT one letter at a time, LAUNCH, and APP_LIST with icons. No POINTER.
 *
 * A TV with tv-freedom is not one of these: it serves its whole remote as a page, and the app shows that, see
 * web/PageView.kt. When a TV can be reached both ways, tv-freedom is the one.
 */
interface Tv {
    val status: StateFlow<TvStatus>

    /** Connects and stays connected, trying again after every drop, until [disconnect]. */
    fun connect()

    /** Lets go of every key that is down, then ends the connection. */
    fun disconnect()

    /** The TV has a new address on the home network. */
    fun moved(to: String)

    /** One press: down and up. */
    fun press(key: Key)

    /** Down, until [up]. For a long press on OK. */
    fun down(key: Key)

    fun up(key: Key)

    /** Makes the TV's text box hold [text]. With no box known, types and deletes where the TV's cursor is. */
    fun type(text: String)

    /** Typing starts afresh: what was typed before with no box known stays as it is. */
    fun startTyping()

    /** The keyboard's own Enter, Search or Go. */
    fun enter()

    suspend fun open(app: TvApp): Opened
}
