package org.tvfreedom.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.protocol.PAIRING_PORT
import org.tvfreedom.phone.protocol.PairingCode
import org.tvfreedom.phone.protocol.PairingSession
import org.tvfreedom.phone.protocol.REMOTE_PORT
import org.tvfreedom.phone.tv.Address
import org.tvfreedom.phone.tv.AndroidTv
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.Door
import org.tvfreedom.phone.tv.Finder
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Link
import org.tvfreedom.phone.tv.Memory
import org.tvfreedom.phone.tv.Opened
import org.tvfreedom.phone.tv.PhoneKey
import org.tvfreedom.phone.tv.PhoneKeys
import org.tvfreedom.phone.tv.Refused
import org.tvfreedom.phone.tv.SavedTv
import org.tvfreedom.phone.tv.Tv
import org.tvfreedom.phone.tv.TvApp
import org.tvfreedom.phone.tv.TvStatus
import java.io.IOException

enum class Screen {
    FIND, CODE,
    /** This app's own remote, for any TV that speaks Google's language. */
    REMOTE,
    /** The TV's own page, for a TV with tv-freedom. */
    PAGE,
}

/** The page of a TV with tv-freedom. */
data class PageState(
    /** Where it is, once the TV has proved that it is the one. */
    val address: String? = null,
    /** The TV is there and knows this phone, and the app is on the screen. */
    val live: Boolean = false,
    val trouble: Trouble? = null,
) {
    enum class Trouble { NO_ANSWER, FORGOTTEN }
}

/** Pairing with [tv]. */
data class CodeState(val tv: FoundTv, val phase: Phase = Phase.ASKING, val message: String? = null, val wrong: Int = 0) {
    enum class Phase {
        /** The TV has been asked to show a code. */
        ASKING,
        /** The TV shows a code. */
        TYPE,
        CHECKING,
        /** The TV did not answer. */
        FAILED,
    }
}

/** What the app asks of the page on the screen. */
interface PageHands {
    /** Presses a key on the page. A page that cannot do that lets [otherwise] do it. */
    fun key(key: Key, otherwise: () -> Unit)
}

/**
 * The keyboard is open. [label] says who wants the text, when the TV told. [turn] goes up when [text] changed by any
 * other hand than the one typing here, so the screen knows to take it over.
 */
data class Typing(val text: String, val label: String?, val byTv: Boolean, val turn: Int = 0)

data class Ui(
    val screen: Screen = Screen.FIND,
    val found: List<FoundTv> = emptyList(),
    /** Nothing has turned up for a while. */
    val slow: Boolean = false,
    val saved: List<SavedTv> = emptyList(),
    val tv: SavedTv? = null,
    val status: TvStatus = TvStatus(),
    val code: CodeState? = null,
    val typing: Typing? = null,
    val opening: String? = null,
    val vibrate: Boolean = true,
    val note: String? = null,
    val page: PageState = PageState(),
    /** The list of TVs and the rest are open. */
    val sheet: Boolean = false,
    /** How much of a photo or a video has gone to the TV, from 0 to 100. */
    val sending: Int? = null,
)

/**
 * Everything the app does, without a screen. All of it runs on [scope]'s one thread, the main one in the app; only
 * the talking to the TV happens elsewhere.
 */
class AppModel(
    private val scope: CoroutineScope,
    private val memory: Memory,
    private val finder: Finder,
    private val tick: () -> Unit = {},
    private val pairingPort: Int = PAIRING_PORT,
    private val remotePort: Int = REMOTE_PORT,
    private val timing: AndroidTv.Timing = AndroidTv.Timing(),
    private val keys: PhoneKeys = PhoneKeys({ null }, {}),
    private val door: Door = Door(),
    private val identity: () -> ClientIdentity,
) {
    private val _ui = MutableStateFlow(Ui(saved = memory.tvs, vibrate = memory.vibrate))
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    private var tv: Tv? = null
    private var following: Job? = null
    private var onScreen = false
    private var searching = false
    private var slowly: Job? = null
    private var late: Job? = null
    private var noting: Job? = null

    private var session: PairingSession? = null
    /** Counts pairing attempts, so an answer to one that was given up is not taken for the current one. */
    private var attempt = 0

    /** The TV's text box the keyboard was last opened for, or closed on by hand. */
    private var seenBox: Int? = null

    private val holder = Holder(scope, ::send, { tv?.down(it) }, { tv?.up(it) })

    /** The page on the screen, while there is one. */
    var hands: PageHands? = null
    private var looking: Job? = null

    init {
        memory.tvs.firstOrNull()?.let(::use)
    }

    // The app comes and goes

    fun start() {
        onScreen = true
        when (_ui.value.screen) {
            Screen.REMOTE -> tv?.connect()
            Screen.PAGE -> look()
            Screen.FIND -> search(true)
            Screen.CODE -> {}
        }
    }

    /** Off the screen: nothing stays pressed, and nothing stays connected. */
    fun stop() {
        onScreen = false
        volumeKey(null)
        search(false)
        tv?.disconnect()
        looking?.cancel()
        _ui.update { it.copy(typing = null, page = it.page.copy(live = false)) }
    }

    // Finding a TV

    private fun search(on: Boolean) {
        if (on == searching) return
        searching = on
        slowly?.cancel()
        if (!on) return finder.stop()
        _ui.update { it.copy(slow = false) }
        slowly = scope.launch { delay(SLOW_MS); _ui.update { it.copy(slow = true) } }
        finder.start { found ->
            _ui.update { it.copy(found = found) }
            // The router gave the TV another address. Its key still proves which TV it is.
            val mine = _ui.value.tv ?: return@start
            if (mine.own) return@start moved(mine, found)
            found.firstOrNull { it.name == mine.name && it.host != mine.host }?.let {
                remember(mine.copy(host = it.host))
                tv?.moved(it.host)
            }
        }
    }

    fun findAnother() {
        holder.stop()
        tv?.disconnect()
        looking?.cancel()
        _ui.update { it.copy(screen = Screen.FIND, typing = null, sheet = false, page = PageState()) }
        if (onScreen) search(true)
    }

    /** Back from looking for a TV or typing its code. False when there is nowhere to go back to. */
    fun back(): Boolean {
        val now = _ui.value
        return when {
            now.typing != null -> { closeKeyboard(); true }
            now.screen == Screen.CODE -> {
                endPairing()
                _ui.update { it.copy(screen = Screen.FIND, code = null) }
                if (onScreen) search(true)
                true
            }
            now.screen == Screen.FIND && now.tv != null -> { use(now.tv); true }
            else -> false
        }
    }

    fun choose(found: FoundTv) {
        val known = memory.tvs.firstOrNull { it.own && Address.host(it.host) == Address.host(found.host) }
            ?: memory.tvs.firstOrNull { it.name == found.name && it.name != UNNAMED && (it.own || !found.own) }
        val refused = _ui.value.run { (status.link == Link.PAIR_AGAIN || page.trouble == PageState.Trouble.FORGOTTEN) && tv?.pin == known?.pin }
        when {
            known == null || refused -> pair(found)
            known.own -> use(known, at = if (found.own) found.host else known.host)
            else -> use(known.copy(host = found.host))
        }
    }

    /** An address typed by hand. False when it cannot be one. */
    fun chooseAddress(typed: String): Boolean {
        val host = typed.trim()
        if (host.isEmpty() || host.any { !(it.isLetterOrDigit() || it in ".-:%") }) return false
        // With a port it can only be a tv-freedom.
        pair(FoundTv(UNNAMED, host, own = host.count { it == ':' } == 1))
        return true
    }

    // Pairing

    fun pairAgain() { _ui.value.tv?.let { tv?.disconnect(); pair(FoundTv(it.name, it.host, it.own)) } }

    fun retryPairing() { _ui.value.code?.let { pair(it.tv) } }

    private fun pair(with: FoundTv, message: String? = null, wrong: Int = 0) {
        endPairing()
        search(false)
        looking?.cancel()
        val mine = attempt
        _ui.update { it.copy(screen = Screen.CODE, sheet = false, page = PageState(), code = CodeState(with, message = message, wrong = wrong)) }
        // tv-freedom shows its code on a page of its own, so there is nothing to ask the TV for.
        if (with.own) return code { it.copy(phase = CodeState.Phase.TYPE) }
        val patience = scope.launch {
            delay(PATIENCE_MS)
            if (mine == attempt) code { it.copy(message = "The TV has not answered yet. After a few wrong codes it makes you wait half a minute.") }
        }
        scope.launch {
            // It may run tv-freedom without having said so yet.
            if (withContext(Dispatchers.IO) { door.there(with.host) }) {
                patience.cancel()
                if (mine == attempt) pair(with.copy(own = true))
                return@launch
            }
            if (mine != attempt) return@launch patience.cancel()
            val result = withContext(Dispatchers.IO) { runCatching { PairingSession.start(with.host, identity(), NAME_ON_TV, pairingPort) } }
            patience.cancel()
            if (mine != attempt) { result.getOrNull()?.let { late -> withContext(Dispatchers.IO) { runCatching { late.close() } } }; return@launch }
            result.onSuccess { session = it; code { c -> c.copy(phase = CodeState.Phase.TYPE, message = message) } }
                .onFailure { code { c -> c.copy(phase = CodeState.Phase.FAILED, message = NO_ANSWER) } }
        }
    }

    fun submitCode(typed: String) {
        if (_ui.value.code?.tv?.own == true) return submitDigits(typed)
        val code = PairingCode.normalize(typed)
        val talking = session ?: return
        val now = _ui.value.code ?: return
        if (code.length < PairingCode.LENGTH || now.phase != CodeState.Phase.TYPE) return
        val mine = attempt
        code { it.copy(phase = CodeState.Phase.CHECKING, message = null) }
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { talking.submit(code) } }
            if (mine != attempt) return@launch
            when {
                result.getOrNull() == true -> {
                    endPairing()
                    val name = talking.tvName?.takeIf { now.tv.name == UNNAMED } ?: now.tv.name
                    _ui.update { it.copy(code = null) }
                    use(SavedTv(name, now.tv.host, talking.tvPin))
                }
                // A slip of the finger, noticed on the phone. The TV still shows the same code.
                result.isSuccess -> code { it.copy(phase = CodeState.Phase.TYPE, message = "That is not the code on the TV. Try again.", wrong = it.wrong + 1) }
                result.exceptionOrNull() is IOException -> pair(now.tv, "That did not work. The TV shows a new code now.", now.wrong + 1)
                else -> code { it.copy(phase = CodeState.Phase.FAILED, message = "Something went wrong. Try again.") }
            }
        }
    }

    private fun submitDigits(typed: String) {
        val digits = typed.filter { it in '0'..'9' }
        val now = _ui.value.code ?: return
        if (digits.length != DIGITS || now.phase != CodeState.Phase.TYPE) return
        val mine = attempt
        code { it.copy(phase = CodeState.Phase.CHECKING, message = null) }
        scope.launch { join(now.tv, mine) { door.pair(now.tv.host, code = digits) } }
    }

    /** The TV's page handed this phone over to the app, see [Invitation]. */
    fun accept(invitation: Invitation) {
        val host = invitation.at.removeSuffix(":${Address.PORT}")
        val known = memory.tvs.firstOrNull { it.own && it.host == host }
        val at = FoundTv(known?.name ?: UNNAMED, host, own = true)
        endPairing()
        val mine = attempt
        scope.launch {
            // Paired already, and it still is.
            val key = known?.let { keys[it.pin] }
            if (known != null && key != null && withContext(Dispatchers.IO) { runCatching { door.proves(known.host, key) }.getOrNull() } == Door.Proof.YES) {
                if (mine == attempt) use(known)
                return@launch
            }
            if (mine != attempt) return@launch
            pair(at)
            if (invitation.pass == null) return@launch
            code { it.copy(phase = CodeState.Phase.CHECKING) }
            join(at, attempt) { door.pair(at.host, pass = invitation.pass) }
        }
    }

    private suspend fun join(with: FoundTv, mine: Int, how: () -> PhoneKey) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val key = how()
                key to (if (with.name == UNNAMED) runCatching { door.name(with.host, key) }.getOrNull() else null)
            }
        }
        if (mine != attempt) return
        result.onSuccess { (key, name) ->
            endPairing()
            withContext(Dispatchers.IO) { keys.add(key) }
            _ui.update { it.copy(code = null) }
            use(SavedTv(name ?: with.name, with.host, key.id, own = true))
        }.onFailure { e ->
            if (e is Refused) code { it.copy(phase = CodeState.Phase.TYPE, message = e.message!!.trimEnd('.') + ".", wrong = it.wrong + 1) }
            else code { it.copy(phase = CodeState.Phase.FAILED, message = NO_ANSWER) }
        }
    }

    private fun code(with: (CodeState) -> CodeState) = _ui.update { it.copy(code = it.code?.let(with)) }

    private fun endPairing() {
        attempt++
        val old = session ?: return
        session = null
        // Not on the main thread, and also when the scope has just ended.
        Thread { runCatching { old.close() } }.start()
    }

    // The TV in use

    fun use(saved: SavedTv) = use(saved, saved.host)

    /** [at] is where a TV with tv-freedom seems to be now. It is remembered once the TV has proved that it is. */
    private fun use(saved: SavedTv, at: String) {
        endPairing()
        search(false)
        holder.stop()
        following?.cancel()
        tv?.disconnect()
        seenBox = null
        remember(saved)
        if (saved.own) {
            following = null
            tv = null
            _ui.update { it.copy(screen = Screen.PAGE, code = null, typing = null, opening = null, sheet = false, status = TvStatus(), page = PageState()) }
            if (onScreen) look(at)
            return
        }
        looking?.cancel()
        val next = AndroidTv(saved.host, saved.pin, scope, remotePort, timing, identity)
        tv = next
        _ui.update { it.copy(screen = Screen.REMOTE, code = null, typing = null, opening = null, sheet = false, page = PageState(), status = next.status.value) }
        following = scope.launch { next.status.collect(::follow) }
        if (onScreen) next.connect()
    }

    /**
     * Makes sure the TV with tv-freedom is there and is the one, before its page is opened and this phone's key goes to
     * it. Goes on until it is, as the TV may be off or may have moved to another address.
     */
    private fun look(at: String? = null) {
        looking?.cancel()
        looking = scope.launch {
            var guess = at
            var misses = 0
            while (true) {
                val mine = _ui.value.tv ?: return@launch
                val key = keys[mine.pin]
                val host = guess ?: mine.host
                val said = if (key == null) Door.Proof.NO else withContext(Dispatchers.IO) { runCatching { door.proves(host, key) } }.getOrNull()
                if (said == Door.Proof.YES || said == Door.Proof.CANNOT_SAY && host == mine.host) {
                    if (host != mine.host) remember(mine.copy(host = host))
                    search(false)
                    _ui.update { it.copy(page = PageState(Address.page(host), live = onScreen)) }
                    return@launch
                }
                // Not at the new address: back to the one that is known.
                if (host != mine.host) { guess = null; continue }
                guess = elsewhere(mine, _ui.value.found)
                search(onScreen)
                if (said != null) {
                    _ui.update { it.copy(page = PageState(trouble = PageState.Trouble.FORGOTTEN)) }
                    return@launch
                }
                if (++misses >= MISSES) _ui.update { it.copy(page = PageState(trouble = PageState.Trouble.NO_ANSWER)) }
                delay(AGAIN_MS)
            }
        }
    }

    private fun moved(mine: SavedTv, found: List<FoundTv>) {
        if (_ui.value.screen != Screen.PAGE) return
        look(elsewhere(mine, found) ?: return)
    }

    private fun elsewhere(mine: SavedTv, found: List<FoundTv>) = found.firstOrNull { it.own && it.name == mine.name && it.host != mine.host }?.host

    /** From the page: the TV does not know this phone's key any more. */
    fun pageRefused() {
        if (_ui.value.screen != Screen.PAGE || !_ui.value.page.live) return
        _ui.update { it.copy(page = PageState(trouble = PageState.Trouble.FORGOTTEN)) }
    }

    /** From the page: the TV has been silent for a while, or is back. The page says so itself; here it may be found elsewhere. */
    fun pageLost(lost: Boolean) { if (_ui.value.screen == Screen.PAGE && _ui.value.page.live) search(lost && onScreen) }

    /** The page did not open at all. */
    fun pageFailed() {
        if (_ui.value.screen != Screen.PAGE) return
        _ui.update { it.copy(page = PageState(trouble = PageState.Trouble.NO_ANSWER)) }
        if (onScreen) looking = scope.launch { delay(AGAIN_MS); look() }
    }

    /** What the page needs to be let in. */
    fun pageKey(): PhoneKey? = _ui.value.tv?.takeIf { it.own }?.let { keys[it.pin] }

    fun sheet(open: Boolean) = _ui.update { it.copy(sheet = open) }

    /** Puts [saved] first in the list. It takes the place of the same TV under an older name, address or key. */
    private fun remember(saved: SavedTv) {
        val place = Address.host(saved.host)
        memory.tvs = listOf(saved) + memory.tvs.filter { it.pin != saved.pin && (it.name != saved.name || it.name == UNNAMED) && !((it.own || saved.own) && Address.host(it.host) == place) }
        keepKeys()
        _ui.update { it.copy(tv = saved, saved = memory.tvs) }
    }

    fun forget(saved: SavedTv) {
        memory.tvs = memory.tvs.filter { it.pin != saved.pin }
        keepKeys()
        _ui.update { it.copy(saved = memory.tvs) }
        if (_ui.value.tv?.pin != saved.pin) return
        val other = memory.tvs.firstOrNull()
        if (other != null) return use(other)
        following?.cancel()
        tv?.disconnect()
        tv = null
        _ui.update { it.copy(tv = null, status = TvStatus()) }
        findAnother()
    }

    private fun keepKeys() { val ids = memory.tvs.filter { it.own }.map { it.pin }.toSet(); scope.launch(Dispatchers.IO) { keys.only(ids) } }

    private fun follow(status: TvStatus) {
        val box = status.box
        _ui.update { now ->
            val typing = when {
                box == null -> now.typing?.takeUnless { it.byTv }
                box.id != seenBox -> Typing(box.text, label(status), byTv = true, turn = (now.typing?.turn ?: 0) + 1)
                now.typing != null && box.text != now.typing.text ->
                    now.typing.copy(text = box.text, label = label(status), byTv = true, turn = now.typing.turn + 1)
                else -> now.typing
            }
            now.copy(status = status, typing = typing)
        }
        // A box that went away and comes back asks again.
        seenBox = box?.id
        val saved = _ui.value.tv ?: return
        if (status.model != null && saved.name == UNNAMED) remember(saved.copy(name = status.model))
        if (_ui.value.screen != Screen.REMOTE) return
        when (status.link) {
            Link.READY, Link.OFF -> { late?.cancel(); late = null; search(false) }
            Link.NO_ANSWER, Link.PAIR_AGAIN -> search(onScreen)
            // It usually takes less than a second. If not, the TV may be at another address by now.
            Link.CONNECTING -> if (late?.isActive != true) late = scope.launch { delay(LATE_MS); if (onScreen && _ui.value.screen == Screen.REMOTE) search(true) }
        }
    }

    private fun label(status: TvStatus) = TvApp.known.firstOrNull { it.id == status.front }?.let { "${it.name} wants text" }
        ?: status.box?.hint?.takeIf { it.isNotBlank() }

    /** [felt]: the finger has had its tick already, when it came down. */
    fun press(key: Key, felt: Boolean = false) {
        if (!felt) feel()
        if (key != Key.VOLUME_UP && key != Key.VOLUME_DOWN && key != Key.MUTE && key != Key.PLAY) leaveText()
        send(key)
    }

    private fun send(key: Key) {
        if (_ui.value.screen != Screen.PAGE) { tv?.press(key); return }
        if (!_ui.value.page.live) return
        val mine = _ui.value.tv ?: return
        val name = when (key) { Key.VOLUME_UP -> "volup"; Key.VOLUME_DOWN -> "voldown"; else -> key.name.lowercase() }
        // The page shows how loud it is by that. One from before this app was made does not know how.
        hands?.key(key) {
            val mineKey = keys[mine.pin] ?: return@key
            scope.launch(Dispatchers.IO) { runCatching { door.send(mine.host, mineKey, "/api/key", JSONObject().put("key", name)) } }
        }
    }

    fun hold(key: Key, each: () -> Unit = {}) {
        if (key == Key.OK) feel()
        holder.start(key) { feel(); each() }
    }

    fun release() = holder.stop()

    /** Whether the phone's own volume keys belong to the TV right now. */
    val steersVolume get() = _ui.value.run { screen == Screen.REMOTE && Can.VOLUME in status.can || screen == Screen.PAGE && page.live }

    private var volumeHeld: Job? = null

    /** One of the phone's volume keys went down, or, with null, came up. */
    fun volumeKey(key: Key?) {
        volumeHeld?.cancel()
        volumeHeld = null
        if (key == null) return holder.stop()
        press(key)
        if (key != Key.MUTE) volumeHeld = scope.launch { delay(Holder.AFTER_MS); hold(key) }
    }

    fun feel() { if (_ui.value.vibrate) tick() }

    fun setVibrate(on: Boolean) {
        memory.vibrate = on
        _ui.update { it.copy(vibrate = on) }
        feel()
    }

    // Typing

    fun openKeyboard() {
        tv?.startTyping()
        _ui.update { it.copy(typing = Typing(it.status.box?.text ?: "", label(it.status), byTv = it.status.box != null)) }
    }

    fun type(text: String) {
        if (_ui.value.typing == null) return
        _ui.update { it.copy(typing = it.typing?.copy(text = text)) }
        tv?.type(text)
    }

    fun enter() {
        feel()
        tv?.enter()
        closeKeyboard()
    }

    fun closeKeyboard() {
        tv?.startTyping()
        _ui.update { it.copy(typing = null) }
    }

    /** Moving about on the TV leaves the place where the text went, so it is not to be corrected any more. */
    private fun leaveText() {
        val now = _ui.value
        if (now.typing == null || now.status.box != null) return
        tv?.startTyping()
        _ui.update { it.copy(typing = it.typing?.copy(text = "", turn = it.typing.turn + 1)) }
    }

    // Apps

    fun open(app: TvApp) {
        val on = tv ?: return
        if (_ui.value.opening != null) return
        feel()
        _ui.update { it.copy(opening = app.id) }
        scope.launch {
            val opened = on.open(app)
            if (tv !== on) return@launch
            _ui.update { it.copy(opening = null) }
            when (opened) {
                Opened.YES -> {}
                Opened.NOT_INSTALLED -> note("${app.name} is not on this TV. The TV shows where to get it.")
                Opened.NO -> note("The TV did not open ${app.name}. It may not be installed.")
                Opened.NOT_CONNECTED -> note("The TV is not connected, so ${app.name} did not open.")
            }
        }
    }

    // What other apps hand over

    /** To the TV in use if it runs tv-freedom, else to the one used last that does. */
    private fun ownTv(): SavedTv? = memory.tvs.firstOrNull { it.own }

    /** Waits until [ownTv] is there, and gives its address and key. Null, and said so, when it is not. */
    private suspend fun ready(what: String): Pair<SavedTv, PhoneKey>? {
        val to = ownTv()
        if (to == null) { note("This needs a TV with tv-freedom. Add yours first."); return null }
        if (_ui.value.tv?.pin != to.pin || _ui.value.screen != Screen.PAGE) use(to)
        val there = withTimeoutOrNull(READY_MS) { ui.first { it.page.live && it.tv?.pin == to.pin } }
        val key = keys[to.pin]
        if (there == null || key == null) { note("The TV does not answer, so $what."); return null }
        return there.tv!! to key
    }

    fun share(what: Shared) {
        if (what == Shared.Nothing) return note("There is no link, photo or video in that.")
        if (_ui.value.sending != null) return note("One at a time. The last one is still on its way.")
        scope.launch {
            val (to, key) = ready("nothing was sent") ?: return@launch
            if (what is Shared.File) _ui.update { it.copy(sending = 0) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (what) {
                        is Shared.Link -> door.send(to.host, key, "/api/open", JSONObject().put("url", what.url))
                        is Shared.File -> what.open().let { (size, from) -> from.use { door.show(to.host, key, what.type, size, it) { p -> _ui.update { ui -> if (ui.sending == p) ui else ui.copy(sending = p) } } } }
                        Shared.Nothing -> {}
                    }
                }
            }
            _ui.update { it.copy(sending = null) }
            val e = result.exceptionOrNull()
            note(if (e == null) "It is on the TV now." else if (e is Refused) e.message!!.trimEnd('.') + "." else "It did not reach the TV. Try again.")
        }
    }

    /** From an icon on the phone's home screen: starts that app on the TV. */
    fun startApp(pin: String, id: String) {
        memory.tvs.firstOrNull { it.own && it.pin == pin }?.let { if (_ui.value.tv?.pin != pin || _ui.value.screen != Screen.PAGE) use(it) } ?: return note("That TV is not on this phone any more.")
        scope.launch {
            val (to, key) = ready("the app did not start") ?: return@launch
            withContext(Dispatchers.IO) { runCatching { door.send(to.host, key, "/api/launch", JSONObject().put("id", id)) } }
                .onFailure { note(if (it is Refused) it.message!!.trimEnd('.') + "." else "The TV does not answer, so the app did not start.") }
        }
    }

    /** The name and picture of an app on the TV, for an icon on the phone's home screen. */
    fun appIcon(id: String, take: (pin: String, name: String, picture: ByteArray?) -> Unit) {
        val on = _ui.value.tv?.takeIf { it.own } ?: return
        val key = keys[on.pin] ?: return
        scope.launch {
            val app = withContext(Dispatchers.IO) { runCatching { door.app(on.host, key, id) } }.getOrNull() ?: return@launch note("The TV does not answer.")
            take(on.pin, app.first, app.second)
        }
    }

    fun note(text: String) {
        noting?.cancel()
        _ui.update { it.copy(note = text) }
        noting = scope.launch { delay(NOTE_MS); _ui.update { it.copy(note = null) } }
    }

    fun close() {
        stop()
        endPairing()
    }

    companion object {
        /** For a TV whose address was typed, until it says what it is. */
        const val UNNAMED = "TV"
        /** The TV shows this next to the code. */
        private const val NAME_ON_TV = "Phone remote"
        private const val LATE_MS = 1_500L
        private const val SLOW_MS = 8_000L
        private const val PATIENCE_MS = 8_000L
        private const val NOTE_MS = 5_000L
        /** The code of tv-freedom. */
        const val DIGITS = 6
        private const val MISSES = 2
        private const val AGAIN_MS = 1_500L
        private const val READY_MS = 12_000L
        private const val NO_ANSWER = "The TV does not answer. Check that it is on, and on the same Wi-Fi as this phone."
    }
}
