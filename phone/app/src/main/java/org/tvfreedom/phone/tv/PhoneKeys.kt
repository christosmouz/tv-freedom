package org.tvfreedom.phone.tv

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * What a TV with tv-freedom knows this phone by. It has two halves, see KeyRing in the TV app: [key], which the TV gave
 * and a browser would keep as a cookie, and [half], made here. Each request needs both.
 */
class PhoneKey(val key: String, val half: String) {
    init { require(KEY.matches(key) && HALF.matches(half)) }

    /** What the TV keeps of the two. */
    private val word get() = sha(key) + ":" + sha(half)

    /** Names the TV in the list on this phone. */
    val id get() = "tvf-" + sha("name:$word").take(24)

    /** How the TV is asked for proof that it is the one, and the answer only that TV can give. */
    val asks get() = sha("id:$word").take(32)
    fun proof(once: String) = sha("proof:$word:$once")

    companion object {
        val KEY = Regex("^[0-9a-f]{32,128}$")
        val HALF = Regex("^[0-9a-f]{32}$")
        private val random = SecureRandom()

        fun word() = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** The keys of the TVs with tv-freedom, by [PhoneKey.id]. [read] and [write] keep one text, encrypted in the app. */
class PhoneKeys(private val read: () -> String?, private val write: (String) -> Unit) {
    private val all: LinkedHashMap<String, PhoneKey> by lazy {
        val kept = LinkedHashMap<String, PhoneKey>()
        runCatching {
            val o = JSONObject(read() ?: "{}")
            o.keys().forEach { id -> o.getJSONObject(id).run { kept[id] = PhoneKey(getString("key"), getString("half")) } }
        }
        kept
    }

    @Synchronized operator fun get(id: String): PhoneKey? = all[id]

    @Synchronized fun add(key: PhoneKey) { all[key.id] = key; keep() }

    /** Every key whose TV is not in the list any more goes. */
    @Synchronized fun only(ids: Set<String>) { if (all.keys.retainAll(ids)) keep() }

    private fun keep() {
        write(JSONObject().apply { all.forEach { (id, k) -> put(id, JSONObject().put("key", k.key).put("half", k.half)) } }.toString())
    }
}
