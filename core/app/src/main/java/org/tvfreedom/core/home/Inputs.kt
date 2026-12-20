package org.tvfreedom.core.home

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import org.tvfreedom.core.BuildConfig
import java.io.File

/**
 * What a tile shows for one of the TV's own sockets.
 *
 * [port] is the socket's name ("HDMI 1"). [connected] is false only when the
 * TV says nothing is plugged in; sets that cannot tell report true.
 */
class InputTile(val port: String, val connected: Boolean)

/** Marks a [TvApp] key as an input, so it can never be mistaken for a package name. */
const val INPUT_PREFIX = "input:"

private val INPUT_TINT = Color(0xFF4C6FA8)

/**
 * The TV's sockets (HDMI, AV and the like) as tiles for Home.
 *
 * A replacement home screen takes the place of the one that had the input
 * switcher, so without these the only way to a console or a set-top box is a
 * button on the remote, which many remotes do not have.
 *
 * Android lists a socket and, when the plugged-in device announces itself
 * over HDMI, that device as a second entry under it. One tile per socket is
 * shown, named after the device when it has a name. A socket is left out when
 * nothing on the TV can open it.
 */
fun loadInputs(context: Context): List<TvApp> {
    // Sample sockets exist only in a debug build that asks for them, so the menu can be tried
    // on a device with none. A release build shows what the TV reports and nothing else.
    if (BuildConfig.DEBUG && File(context.filesDir, "fake-inputs").exists()) return sampleInputs()
    val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
    val all = runCatching { manager.tvInputList }.getOrNull().orEmpty()
    val pm = context.packageManager
    return all
        .filter { it.isPassthroughInput && it.parentId == null && !runCatching { it.isHidden(context) }.getOrDefault(false) }
        .mapNotNull { socket ->
            val intent = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(socket.id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pm.resolveActivity(intent, 0) == null) return@mapNotNull null
            val port = socket.loadLabel(context)?.toString()?.trim().orEmpty().ifEmpty { kind(socket.type) }
            // The owner's own name for the socket wins, then the device's, then the socket's.
            val custom = socket.loadCustomLabel(context)?.toString()?.trim().orEmpty()
            val device = all.firstOrNull { it.parentId == socket.id }?.loadLabel(context)?.toString()?.trim().orEmpty()
            val state = runCatching { manager.getInputState(socket.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED)
            inputTile(socket.id, custom.ifEmpty { device }.ifEmpty { port }, port, state != TvInputManager.INPUT_STATE_DISCONNECTED, intent)
        }
        .sortedWith(compareBy({ !it.input!!.connected }, { it.input!!.port.lowercase() }))
}

private fun inputTile(id: String, name: String, port: String, connected: Boolean, intent: Intent) = TvApp(
    packageName = INPUT_PREFIX + id,
    label = name,
    banner = null,
    icon = null,
    launchIntent = intent,
    isTvApp = true,
    tint = INPUT_TINT,
    removable = false,
    input = InputTile(port, connected),
)

private fun kind(type: Int) = when (type) {
    TvInputInfo.TYPE_HDMI -> "HDMI"
    TvInputInfo.TYPE_COMPOSITE -> "AV"
    TvInputInfo.TYPE_COMPONENT -> "Component"
    TvInputInfo.TYPE_SVIDEO -> "S-Video"
    TvInputInfo.TYPE_VGA -> "VGA"
    TvInputInfo.TYPE_DVI -> "DVI"
    TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
    TvInputInfo.TYPE_SCART -> "SCART"
    else -> "Input"
}

/** Tells [onChange] when a device is plugged in, unplugged or renamed. Returns what undoes it. */
fun watchInputs(context: Context, onChange: () -> Unit): () -> Unit {
    val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return {}
    val callback = object : TvInputManager.TvInputCallback() {
        override fun onInputStateChanged(inputId: String, state: Int) = onChange()
        override fun onInputAdded(inputId: String) = onChange()
        override fun onInputRemoved(inputId: String) = onChange()
        override fun onInputUpdated(inputId: String) = onChange()
        override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) = onChange()
    }
    runCatching { manager.registerCallback(callback, Handler(Looper.getMainLooper())) }
    return { runCatching { manager.unregisterCallback(callback) } }
}

/** Sample sockets for a debug test device that has none of its own. */
private fun sampleInputs(): List<TvApp> {
    fun sample(n: Int, name: String, connected: Boolean) =
        inputTile("sample/$n", name.ifEmpty { "HDMI $n" }, "HDMI $n", connected, Intent(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return listOf(sample(1, "", true), sample(2, "", true), sample(3, "", false), sample(4, "", false))
}
