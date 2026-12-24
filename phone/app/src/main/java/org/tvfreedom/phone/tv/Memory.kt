package org.tvfreedom.phone.tv

import org.json.JSONArray
import org.json.JSONObject

/**
 * A TV this phone has paired with. [pin] tells it from every other: the fingerprint of the TV's own key, so that no other
 * TV can pose as it, or, when [own], the name its key goes by in [PhoneKeys].
 */
data class SavedTv(val name: String, val host: String, val pin: String, /** It runs tv-freedom, and is steered through that. */ val own: Boolean = false)

/** What stays between two openings of the app. [read] and [write] keep one line of text under a name. */
class Memory(private val read: (String) -> String?, private val write: (String, String) -> Unit) {

    /** The last one used comes first. */
    var tvs: List<SavedTv>
        get() = runCatching {
            val list = JSONArray(read(TVS) ?: return emptyList())
            List(list.length()) { i -> list.getJSONObject(i).run { SavedTv(getString("name"), getString("host"), getString("pin"), optBoolean("own")) } }
        }.getOrDefault(emptyList())
        set(value) = write(TVS, JSONArray(value.map { JSONObject().put("name", it.name).put("host", it.host).put("pin", it.pin).put("own", it.own) }).toString())

    var vibrate: Boolean
        get() = read(VIBRATE) != "off"
        set(value) = write(VIBRATE, if (value) "on" else "off")

    private companion object {
        const val TVS = "tvs"
        const val VIBRATE = "vibrate"
    }
}
