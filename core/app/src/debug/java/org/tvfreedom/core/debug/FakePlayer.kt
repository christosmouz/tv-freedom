package org.tvfreedom.core.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.util.Log

/**
 * A pretend music player, in debug builds only, so the screensaver's
 * now-playing card and remote keys can be tested without a music app.
 *
 *   adb shell am broadcast -n org.tvfreedom.core/.debug.FakePlayer
 *   adb shell am broadcast -n org.tvfreedom.core/.debug.FakePlayer --ez stop true
 *
 * It plays no sound. Every command it receives is logged under "tvf-fake".
 */
class FakePlayer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getBooleanExtra("stop", false)) stop() else start(context.applicationContext)
    }

    companion object {
        private const val TAG = "tvf-fake"
        private val songs = listOf("Night Drive" to "The Midnight Set", "Slow Tide" to "Harbour Lights", "Paper Kites" to "June Avenue")
        private var session: MediaSession? = null
        private var index = 0
        private var playing = true

        private fun start(context: Context) {
            if (session != null) return
            session = MediaSession(context, "tvf-fake").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = change("play") { playing = true }
                    override fun onPause() = change("pause") { playing = false }
                    override fun onSkipToNext() = change("next") { index = (index + 1) % songs.size }
                    override fun onSkipToPrevious() = change("previous") { index = (index + songs.size - 1) % songs.size }
                })
                isActive = true
            }
            publish()
        }

        private fun stop() {
            session?.release()
            session = null
        }

        private fun change(name: String, block: () -> Unit) {
            block()
            Log.i(TAG, "$name -> ${songs[index].first} playing=$playing")
            publish()
        }

        private fun publish() {
            val s = session ?: return
            val (title, artist) = songs[index]
            s.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover(index))
                    .build(),
            )
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                    )
                    .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0L, 1f)
                    .build(),
            )
        }

        private fun cover(i: Int): Bitmap {
            val colors = listOf(0xFFFF7A59.toInt() to 0xFF7B2FF7.toInt(), 0xFF1FA2FF.toInt() to 0xFF12D8A5.toInt(), 0xFFF9D423.toInt() to 0xFFFF4E50.toInt())[i]
            return Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 320f, 320f, colors.first, colors.second, Shader.TileMode.CLAMP) })
            }
        }
    }
}
