package org.tvfreedom.core.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Says on the home network that this TV has a phone remote, so that the phone app finds it by itself. It says the TV's
 * name and the port, as the TV does for Google's own remote. Only while the phone remote is on.
 */
internal object Announce {
    /** The phone app looks for this name, see phone/app/src/main/java/org/tvfreedom/phone/tv/Finder.kt. */
    const val TYPE = "_tvfreedom._tcp"

    private var said: NsdManager.RegistrationListener? = null

    @Synchronized
    fun start(context: Context) {
        if (said != null) return
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = name(Settings.Global.getString(context.contentResolver, "device_name"), Build.MODEL)
            serviceType = TYPE
            port = RemoteServer.PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {
                Log.w("tvf-remote", "phones cannot find this TV by themselves: $error")
                synchronized(this@Announce) { if (said === this) said = null }
            }
        }
        said = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { said = null }
    }

    @Synchronized
    fun stop(context: Context) {
        val listener = said ?: return
        said = null
        runCatching { context.getSystemService(NsdManager::class.java).unregisterService(listener) }
    }

    /** The network takes 63 bytes for a name, and a letter may be several. */
    internal fun name(given: String?, model: String): String {
        val name = given?.trim()?.ifEmpty { null } ?: model
        var end = name.length
        while (name.substring(0, end).toByteArray().size > 63) end = name.offsetByCodePoints(end, -1)
        return name.substring(0, end)
    }
}
