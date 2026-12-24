package org.tvfreedom.phone.tv

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.protocol.ClientInfo
import org.tvfreedom.phone.protocol.Features
import org.tvfreedom.phone.protocol.KeyCodes
import org.tvfreedom.phone.protocol.NotPairedException
import org.tvfreedom.phone.protocol.REMOTE_PORT
import org.tvfreedom.phone.protocol.RemoteConnection
import org.tvfreedom.phone.protocol.TvIdentityChangedException
import org.tvfreedom.phone.protocol.TvInfo
import org.tvfreedom.phone.protocol.TvTextField
import org.tvfreedom.phone.protocol.VolumeState

/**
 * An Android TV or Google TV, over Google's Android TV Remote protocol, version 2. The TV needs no developer
 * options and no app of ours. The protocol has no app list, no pointer and no picture of the screen.
 */
class AndroidTv(
    host: String,
    private val pin: String,
    private val scope: CoroutineScope,
    private val port: Int = REMOTE_PORT,
    private val timing: Timing = Timing(),
    /** Called on a background thread: making the identity takes a moment. */
    private val identity: () -> ClientIdentity,
) : Tv {
    data class Timing(
        val firstRetryMs: Long = 300,
        val lastRetryMs: Long = 5_000,
        /** How long the TV gets to show the app after it took a link. */
        val settleMs: Long = 2_500,
        val reconnectMs: Long = 8_000,
    )

    private val _status = MutableStateFlow(TvStatus(can = EXPECTED))
    override val status: StateFlow<TvStatus> = _status.asStateFlow()

    @Volatile private var host = host
    @Volatile private var live: Session? = null
    private var job: Job? = null

    /** Ends the wait before the next try. */
    private val hurry = Channel<Unit>(Channel.CONFLATED)

    /** What the TV does after a link: an app comes to the front (its name), or the connection drops (null). */
    @Volatile private var afterLink: Channel<String?>? = null

    @Synchronized
    override fun connect() {
        if (job?.isActive == true) return
        _status.update { it.copy(link = Link.CONNECTING) }
        job = scope.launch(Dispatchers.IO) { stayConnected() }
    }

    @Synchronized
    override fun disconnect() {
        job?.cancel()
        job = null
        live?.end()
        live = null
        _status.update { it.copy(link = Link.OFF, box = null) }
    }

    override fun moved(to: String) {
        if (to == host) return
        host = to
        hurry.trySend(Unit)
    }

    private suspend fun stayConnected() {
        var misses = 0
        var refusals = 0
        var since = System.nanoTime()
        while (true) {
            val session = Session()
            val active = currentCoroutineContext().isActive
            synchronized(this) { if (!active || job?.isActive != true) return; live = session }
            // Leaves when the connection ends, or when disconnect() closes it.
            session.start(host, identity())
            session.connection.run()
            if (session.wasReady) { misses = 0; refusals = 0; since = System.nanoTime() } else misses++
            when (session.error) {
                // A bad moment on the network can look like a refusal, so the TV is asked three times.
                is NotPairedException, is TvIdentityChangedException -> refusals++
                // Nobody is there: a TV that was off starts afresh.
                is ConnectException, is NoRouteToHostException, is SocketTimeoutException, is UnknownHostException -> refusals = 0
                // Any other break says nothing. A TV that refuses often hangs up before its no is read.
                else -> {}
            }
            val link = when {
                refusals >= REFUSALS -> Link.PAIR_AGAIN
                misses >= MISSES || misses > 0 && System.nanoTime() - since > SILENCE_NS -> Link.NO_ANSWER
                else -> Link.CONNECTING
            }
            synchronized(this) {
                if (live !== session) return
                _status.update { it.copy(link = link, box = null) }
            }
            val wait = (timing.firstRetryMs shl misses.coerceIn(0, 5)).coerceAtMost(timing.lastRetryMs)
            withTimeoutOrNull(wait) { hurry.receive() }
        }
    }

    /** One connection. What an older one still has to say is not listened to. */
    private inner class Session : RemoteConnection.Listener {
        lateinit var connection: RemoteConnection
        @Volatile var error: Throwable? = null
        @Volatile var wasReady = false
        private val isDown = LinkedHashSet<Key>()
        @Volatile private var ended = false
        @Volatile private var field: TvTextField? = null

        fun start(host: String, identity: ClientIdentity) {
            connection = RemoteConnection(host, pin, identity, ABOUT_THIS_PHONE, this, port)
            if (ended) connection.close()
        }

        fun end() {
            ended = true
            if (!::connection.isInitialized) return
            synchronized(isDown) {
                isDown.forEach { connection.release(it.code) }
                isDown.clear()
            }
            connection.close()
        }

        fun down(key: Key) = synchronized(isDown) { if (isDown.add(key)) connection.hold(key.code) }

        fun up(key: Key) = synchronized(isDown) { if (isDown.remove(key)) connection.release(key.code) }

        private fun change(with: (TvStatus) -> TvStatus) {
            if (live === this && !ended) _status.update(with)
        }

        override fun onReady(tv: TvInfo, features: Int) {
            wasReady = true
            change { it.copy(link = Link.READY, can = able(features), model = tv.model ?: it.model) }
        }

        override fun onPower(on: Boolean) = change { it.copy(screenOn = on) }

        override fun onVolume(volume: VolumeState) = change { it.copy(muted = volume.muted, loud = if (volume.max > 0) (volume.level.toFloat() / volume.max).coerceIn(0f, 1f) else null) }

        override fun onTextField(field: TvTextField, newField: Boolean) {
            field.packageName?.let { afterLink?.trySend(it) }
            this.field = field
            change { it.copy(front = field.packageName ?: it.front, box = box()) }
        }

        private fun box() = field?.takeIf { it.isEditable }?.let { TextBox(it.fieldId, it.text, it.hint ?: it.label) }

        override fun onKeyboardRequest(show: Boolean) {
            change { it.copy(box = if (show) box() else null) }
        }

        override fun onClosed(error: Throwable?) {
            this.error = error
            afterLink?.trySend(null)
        }
    }

    private fun ready(): Session? = live?.takeIf { _status.value.link == Link.READY }

    override fun press(key: Key) {
        val connection = ready()?.connection ?: return hurry.trySend(Unit).let { }
        when (key) {
            Key.VOLUME_UP -> connection.volumeUp()
            Key.VOLUME_DOWN -> connection.volumeDown()
            Key.MUTE -> connection.toggleMute()
            else -> connection.press(key.code)
        }
    }

    override fun down(key: Key) { ready()?.down(key) }

    override fun up(key: Key) { live?.up(key) }

    override fun type(text: String) {
        val connection = ready()?.connection ?: return
        connection.setText(text)
        // The TV does not repeat what it was sent.
        _status.update { it.copy(box = it.box?.copy(text = text)) }
    }

    override fun startTyping() { ready()?.connection?.forgetTyped() }

    override fun enter() { ready()?.connection?.submitText() }

    /**
     * Tries the app's own link, then the TV's app store, which opens the app or shows its page when it is not there.
     * A link that nothing on the TV answers to makes the TV end the connection; it comes back by itself, and the
     * next way is tried.
     */
    override suspend fun open(app: TvApp): Opened {
        val told = Channel<String?>(Channel.UNLIMITED)
        afterLink = told
        try {
            for (way in listOfNotNull(app.ownLink, STORE)) {
                withTimeoutOrNull(timing.reconnectMs) { status.first { it.link == Link.READY } } ?: return Opened.NOT_CONNECTED
                val connection = ready()?.connection ?: return Opened.NOT_CONNECTED
                if (connection.features and Features.APP_LINKS == 0) return Opened.NO
                while (told.tryReceive().isSuccess) Unit
                if (way === STORE) connection.openLink("https://play.google.com/apps/launch?id=${app.id}", STORE, storePageIfMissing = true)
                else connection.openLink(way)
                var dropped = false
                var storeInFront = false
                val end = withTimeoutOrNull(timing.settleMs) {
                    var outcome: Opened? = null
                    while (outcome == null && !dropped) when (told.receive()) {
                        null -> dropped = true
                        app.id -> outcome = Opened.YES
                        STORE -> storeInFront = true
                    }
                    outcome
                }
                if (end != null) return end
                // The store may show for a moment on the way to the app. Here it stayed, on the app's page.
                if (storeInFront && !dropped) return Opened.NOT_INSTALLED
                // The TV took the link and said nothing more. Not every TV names the app in front.
                if (!dropped) return Opened.YES
                // The status may not have heard of the drop yet.
                withTimeoutOrNull(1_000) { status.first { it.link != Link.READY } }
            }
            return Opened.NO
        } finally {
            if (afterLink === told) afterLink = null
        }
    }

    private companion object {
        const val STORE = "com.android.vending"
        const val REFUSALS = 3
        const val MISSES = 5
        /** This long without an answer is worth telling. */
        const val SILENCE_NS = 5_000_000_000L

        /** Shown until the TV has said what it can do, so the screen does not jump when it does. */
        val EXPECTED = setOf(Can.KEYS, Can.POWER, Can.VOLUME, Can.TEXT, Can.LAUNCH)

        /** The TV writes this in its own log. It says nothing about whose phone it is. */
        val ABOUT_THIS_PHONE = ClientInfo("Phone", "Phone", "1", "org.tvfreedom.phone", "1")

        fun able(features: Int) = buildSet {
            // Volume has messages of its own, and keys to fall back on.
            if (features and Features.KEYS != 0) { add(Can.KEYS); add(Can.POWER); add(Can.VOLUME) }
            if (features and Features.VOLUME != 0) add(Can.VOLUME)
            if (features and Features.IME != 0) add(Can.TEXT)
            if (features and Features.APP_LINKS != 0) add(Can.LAUNCH)
        }

        val Key.code: Int
            get() = when (this) {
                Key.UP -> KeyCodes.DPAD_UP
                Key.DOWN -> KeyCodes.DPAD_DOWN
                Key.LEFT -> KeyCodes.DPAD_LEFT
                Key.RIGHT -> KeyCodes.DPAD_RIGHT
                Key.OK -> KeyCodes.DPAD_CENTER
                Key.BACK -> KeyCodes.BACK
                Key.HOME -> KeyCodes.HOME
                Key.PLAY -> KeyCodes.MEDIA_PLAY_PAUSE
                Key.VOLUME_UP -> KeyCodes.VOLUME_UP
                Key.VOLUME_DOWN -> KeyCodes.VOLUME_DOWN
                Key.MUTE -> KeyCodes.VOLUME_MUTE
                Key.POWER -> KeyCodes.POWER
            }
    }
}
