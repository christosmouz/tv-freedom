package org.tvfreedom.core.dream

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Android only hands out media sessions to an enabled notification listener.
 * This one exists for that and does nothing else: it never looks at a
 * notification.
 */
class MediaListener : NotificationListenerService()

/** What is playing, as the screensaver shows it. */
data class Track(
    val title: String,
    val artist: String?,
    val app: String,
    val art: ImageBitmap?,
    val playing: Boolean,
)

enum class Transport { Previous, Toggle, Next }

/** Follows the TV's active media session and passes transport commands to it. */
class NowPlaying(private val context: Context) {
    var track by mutableStateOf<Track?>(null)
        private set

    /** The last command sent and when, so the screen can acknowledge the press. */
    var lastCommand by mutableStateOf<Pair<Transport, Long>?>(null)
        private set

    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, MediaListener::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { pick(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    fun start() {
        try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, listener, main)
        } catch (e: SecurityException) {
            // Media access was not granted. The screensaver still shows the time.
            track = null
            return
        }
        refresh()
    }

    fun stop() {
        runCatching { manager.removeOnActiveSessionsChangedListener(sessionsChanged) }
        controller?.unregisterCallback(callback)
        controller = null
    }

    private fun refresh() {
        pick(runCatching { manager.getActiveSessions(listener) }.getOrDefault(emptyList()))
    }

    private fun pick(sessions: List<MediaController>) {
        val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.metadata != null }
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = best
            best?.registerCallback(callback, main)
        }
        publish()
    }

    private fun publish() {
        val c = controller
        val m = c?.metadata
        val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        val app = c?.let { appLabel(it.packageName) }
        val title = m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        track = when {
            c == null || app == null -> null
            title.isNullOrBlank() && !playing -> null
            else -> Track(
                title = title?.takeIf { it.isNotBlank() } ?: app,
                artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                    ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                app = app,
                art = (
                    m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                        ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                    )?.asImageBitmap(),
                playing = playing,
            )
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun send(command: Transport) {
        val controls = controller?.transportControls ?: return
        when (command) {
            Transport.Previous -> controls.skipToPrevious()
            Transport.Next -> controls.skipToNext()
            Transport.Toggle -> if (track?.playing == true) controls.pause() else controls.play()
        }
        lastCommand = command to System.currentTimeMillis()
    }
}
