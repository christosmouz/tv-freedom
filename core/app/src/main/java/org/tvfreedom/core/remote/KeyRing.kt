package org.tvfreedom.core.remote

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Which keys open the remote. Only hashes are kept, so a copy of the TV's storage opens nothing.
 *
 * A phone's page has a key in two halves. One is a cookie. A browser sends that to everything at the TV's address, so to
 * other apps on this TV that serve pages too. The other is made by the page and kept in the page's own storage, which a
 * browser does separate by port. Each request needs both. How the second gets here:
 *
 *  - in a header, with everything the page asks for itself;
 *  - among the protocols it offers, when it opens the touch pad's line, where a page can set no header;
 *  - not at all with an app's picture, which the browser fetches by itself. The address of a picture carries a word made
 *    from both halves instead. It opens pictures only, and nothing can be worked out from it.
 *
 * Phones that were paired before there was a second half are carried over. Their cookie still works alone, until the
 * first request that has a second half with it: from then on the two belong together. The page sends one with its first
 * request, so this is over as soon as the phone opens the remote again. Nothing is given away by it: whoever had copied
 * such a cookie could do all this before, and stops being able to once the phone was there. Had they come first, the
 * phone would be asked for a code, so it does not go unseen, and Forget all phones ends it. No new cookie works alone.
 *
 * A key for a shortcut or for the assistant is one piece. It is sent in a header on purpose, never by a browser by itself.
 */
internal class KeyRing(private val store: Store) {
    /** Named sets of words that outlive the app. */
    interface Store {
        fun get(name: String): Set<String>
        fun put(name: String, words: Set<String>)
    }

    private fun add(name: String, word: String) = store.put(name, store.get(name) + word)

    val phones: Int @Synchronized get() = store.get(OLD).size + store.get(SHORTCUTS).size + store.get(PAGES).distinctBy { it.substringBefore(':') }.size
    val hasAssistant: Boolean @Synchronized get() = store.get(ASSISTANTS).isNotEmpty()

    /** Who is asking, or null for a stranger. */
    @Synchronized
    fun who(headers: Map<String, String>): Who? {
        val key = sha(presented(headers) ?: return null)
        val second = second(headers)?.let(::sha)
        val header = "x-tvf-key" in headers
        return when {
            key in store.get(ASSISTANTS) -> Who.Assistant
            header && key in store.get(SHORTCUTS) -> Who.Phone
            key in store.get(OLD) -> {
                if (!header && second != null) {
                    store.put(OLD, store.get(OLD) - key)
                    add(PAGES, "$key:$second")
                    add(CARRIED, key)
                }
                Who.Phone
            }
            second != null && "$key:$second" in store.get(PAGES) -> Who.Phone
            else -> null
        }
    }

    /** Whether the first half is one of ours. Enough to keep a connection open, and for nothing else. */
    @Synchronized
    fun familiar(headers: Map<String, String>): Boolean {
        val key = sha(presented(headers) ?: return false)
        return key in store.get(OLD) || store.get(PAGES).any { it.startsWith("$key:") } || who(headers) != null
    }

    /** The word that opens pictures for this page, or null when it has no second half. */
    fun pictures(headers: Map<String, String>): String? {
        val key = sha(presented(headers) ?: return null)
        return second(headers)?.let { picturesOf("$key:${sha(it)}") }
    }

    private fun picturesOf(page: String) = sha("pictures:$page").take(32)

    @Synchronized
    fun mayHavePicture(headers: Map<String, String>, word: String): Boolean {
        val key = sha(presented(headers) ?: return false)
        return store.get(PAGES).any { it.startsWith("$key:") && same(picturesOf(it), word) }
    }

    /**
     * Proof that a link was made on this phone's own remote page: other sites cannot read it, so they cannot forge one.
     * Phones carried over keep the one they had, because it is in the links they saved.
     */
    @Synchronized
    fun proof(headers: Map<String, String>): String {
        val key = presented(headers).orEmpty()
        val second = second(headers).takeIf { sha(key) !in store.get(CARRIED) }.orEmpty()
        return sha("shortcut:$key$second").take(24)
    }

    /**
     * Pairs the page that sent these headers and returns the cookie for it, or null when it has no second half.
     *
     * A browser has one cookie for an address, whatever the port and with https or without, but storage for each. So a
     * page that comes with a cookie of ours keeps it and only adds its second half. A new cookie would lock the others out.
     */
    @Synchronized
    fun addPage(headers: Map<String, String>): String? {
        val second = sha(second(headers) ?: return null)
        val mine = presented(headers - "x-tvf-key")?.takeIf { k -> sha(k).let { key -> key in store.get(OLD) || store.get(PAGES).any { it.startsWith("$key:") } } }
        val key = mine ?: newKey()
        if (sha(key) in store.get(OLD)) {
            store.put(OLD, store.get(OLD) - sha(key))
            add(CARRIED, sha(key))
        }
        add(PAGES, "${sha(key)}:$second")
        return key
    }

    /**
     * Shows the phone app that this is the TV it was paired with, before it sends its key here: `id=<which page>&n=<a new
     * random word>`. The answer is made from what is kept of the key, and neither the key nor that can be worked out from it.
     */
    @Synchronized
    fun prove(query: String): String? {
        val (id, once) = PROOF.matchEntire(query)?.destructured ?: return null
        return store.get(PAGES).firstOrNull { same(sha("id:$it").take(32), id) }?.let { sha("proof:$it:$once") }
    }

    /** A key for a shortcut on a phone. It counts as one more phone. */
    @Synchronized
    fun addShortcut(): String = newKey().also { add(SHORTCUTS, sha(it)) }

    /** Hands something out to a phone, but only if it is still one of ours at that moment and not just forgotten. */
    @Synchronized
    fun <T> give(headers: Map<String, String>, what: () -> T): T? = if (who(headers) == Who.Phone) what() else null

    /** A new key for the assistant. The one before it stops working. */
    @Synchronized
    fun newAssistant(): String = newKey().also { store.put(ASSISTANTS, setOf(sha(it))) }

    @Synchronized
    fun dropAssistant() = store.put(ASSISTANTS, emptySet())

    /** Forgets every key, and [more] that must go in the same moment. */
    @Synchronized
    fun clear(more: () -> Unit = {}) {
        listOf(OLD, PAGES, CARRIED, SHORTCUTS, ASSISTANTS).forEach { store.put(it, emptySet()) }
        more()
    }

    companion object {
        const val COOKIE = "tvf"
        const val OLD = "phones" // paired before there was a second half
        private const val PAGES = "pages" // both halves, as key:second
        private const val CARRIED = "carried" // those of them that were in OLD
        private const val SHORTCUTS = "shortcuts"
        private const val ASSISTANTS = "assistants"
        private val SECOND = Regex("^[0-9a-f]{32}$")
        private val PROOF = Regex("^id=([0-9a-f]{32})&n=([0-9a-f]{32})$")
        private val random = SecureRandom()

        fun newKey() = ByteArray(32).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        /** A paired phone shows its key in a cookie; a shortcut on the phone, or the assistant, sends its key in a header. */
        fun presented(headers: Map<String, String>): String? =
            (headers["x-tvf-key"] ?: headers["cookie"].orEmpty().split(';').map { it.trim() }
                .firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('='))?.takeIf { it.length >= 32 }

        fun second(headers: Map<String, String>): String? =
            (headers["x-tvf-page"] ?: headers["sec-websocket-protocol"].orEmpty().split(',').map { it.trim() }
                .firstOrNull { it.startsWith("$COOKIE.") }?.substringAfter('.'))?.takeIf { SECOND.matches(it) }
    }
}
