package org.tvfreedom.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Typing from the phone into this app's own text fields. The words go straight
 * into the field, so the TV's keyboard has nothing to do and stays away. It
 * belongs to whoever is typing: a press on the TV's own remote brings it up.
 */
object PhoneTyping {
    /** A text field that has the highlight. */
    interface Field {
        fun add(text: String)
        fun delete()
        fun done()
    }

    @Volatile private var field: Field? = null

    /** The one who typed or pressed last did it on a phone. */
    var led by mutableStateOf(false)
        private set

    /** A text field got the highlight, through a press on a phone or not. */
    fun open(now: Field, phone: Boolean) {
        led = phone
        field = now
    }

    fun close(now: Field) {
        if (field === now) field = null
    }

    /** A press on the TV's own remote. */
    fun remoteTakesOver() { led = false }

    val open get() = field != null

    /** Each of these answers whether a field took it. If not, it goes the way every other press goes. */
    fun add(text: String) = give { it.add(text) }
    fun delete() = give { it.delete() }
    fun done() = give { it.done() }

    private fun give(what: (Field) -> Unit): Boolean {
        if (field == null) return false
        return runBlocking {
            withContext(Dispatchers.Main) {
                val f = field ?: return@withContext false
                led = true
                what(f)
                true
            }
        }
    }
}
