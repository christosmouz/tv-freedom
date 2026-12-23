package org.tvfreedom.core.store

import java.io.IOException
import java.io.Reader

/**
 * Reads JSON as it arrives. A source's list of apps can be tens of megabytes,
 * more than a TV can hold as one tree, so [members] walks an object one entry
 * at a time and only that entry is ever in memory.
 */
internal class JsonStream(private val input: Reader) {
    private val buf = CharArray(1 shl 15)
    private var at = 0
    private var end = 0
    private var depth = 0

    class Malformed(what: String) : IOException("Not valid JSON: $what")

    private fun peek(): Int {
        if (at == end) {
            end = input.read(buf)
            at = 0
            if (end <= 0) {
                end = 0
                return -1
            }
        }
        return buf[at].code
    }

    private fun take(): Int = peek().also { if (it >= 0) at++ }

    private fun mark(): Int {
        while (true) {
            val c = peek()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) at++ else return c
        }
    }

    private fun expect(c: Char) {
        if (mark() != c.code) throw Malformed("expected $c")
        at++
    }

    /** Calls [each] with every name in the object that comes next. It must read or [skip] the value. */
    fun members(each: (String) -> Unit) = nested('{', '}') {
        val name = string()
        expect(':')
        each(name)
    }

    private fun items(each: () -> Unit) = nested('[', ']', each)

    private fun nested(open: Char, close: Char, each: () -> Unit) {
        expect(open)
        if (++depth > MAX_DEPTH) throw Malformed("nested too deep")
        if (mark() == close.code) at++ else while (true) {
            each()
            val c = mark()
            at++
            if (c == close.code) break
            if (c != ','.code) throw Malformed("expected , or $close")
        }
        depth--
    }

    /** The next value as maps, lists, strings, numbers (Long or Double), booleans or null. */
    fun value(): Any? = when (val c = mark()) {
        '{'.code -> LinkedHashMap<String, Any?>().also { m -> members { m[it] = value() } }
        '['.code -> ArrayList<Any?>().also { l -> items { l += value() } }
        '"'.code -> string()
        -1 -> throw Malformed("it ends too soon")
        else -> word(c)
    }

    /** Passes over the next value without keeping any of it. */
    fun skip() {
        when (val c = mark()) {
            '{'.code -> members { skip() }
            '['.code -> items { skip() }
            '"'.code -> {
                at++
                while (true) when (take()) {
                    '"'.code -> return
                    '\\'.code -> take()
                    -1 -> throw Malformed("it ends too soon")
                }
            }
            -1 -> throw Malformed("it ends too soon")
            else -> word(c)
        }
    }

    private val text = StringBuilder()

    private fun word(first: Int): Any? {
        text.setLength(0)
        while (true) {
            val c = peek()
            if (c < 0 || c <= ' '.code || c == ','.code || c == '}'.code || c == ']'.code) break
            text.append(c.toChar())
            at++
            if (text.length > 64) throw Malformed("a number is too long")
        }
        return when (val w = text.toString()) {
            "true" -> true
            "false" -> false
            "null" -> null
            else -> w.toLongOrNull() ?: w.toDoubleOrNull()?.takeIf { it.isFinite() } ?: throw Malformed("unexpected ${first.toChar()}")
        }
    }

    private fun string(): String {
        expect('"')
        text.setLength(0)
        while (true) {
            when (val c = take()) {
                '"'.code -> return text.toString()
                -1 -> throw Malformed("it ends too soon")
                '\\'.code -> text.append(
                    when (val e = take()) {
                        'n'.code -> '\n'
                        't'.code -> '\t'
                        'r'.code -> '\r'
                        'b'.code -> '\b'
                        'f'.code -> '\u000c'
                        'u'.code -> {
                            var n = 0
                            repeat(4) {
                                val d = Character.digit(take(), 16)
                                if (d < 0) throw Malformed("a broken character")
                                n = n * 16 + d
                            }
                            n.toChar()
                        }
                        -1 -> throw Malformed("it ends too soon")
                        else -> e.toChar()
                    },
                )
                else -> text.append(c.toChar())
            }
            if (text.length > MAX_TEXT) throw Malformed("a text is too long")
        }
    }

    companion object {
        private const val MAX_DEPTH = 40
        private const val MAX_TEXT = 1 shl 20

        fun parse(text: String): Any? = JsonStream(text.reader()).value()

        /** The other way round, for the small files the app keeps for itself. */
        fun write(value: Any?): String = StringBuilder().also { put(it, value) }.toString()

        private fun put(out: StringBuilder, value: Any?) {
            when (value) {
                null, is Boolean, is Number -> out.append(value)
                is Map<*, *> -> value.entries.joinTo(out, ",", "{", "}") { (k, v) -> write(k.toString()) + ":" + write(v) }
                is List<*> -> value.joinTo(out, ",", "[", "]") { write(it) }
                else -> {
                    out.append('"')
                    for (c in value.toString()) when {
                        c == '"' || c == '\\' -> out.append('\\').append(c)
                        c < ' ' -> out.append("\\u%04x".format(c.code))
                        else -> out.append(c)
                    }
                    out.append('"')
                }
            }
        }
    }
}

// Shorthands for reading what [JsonStream.value] returns. Anything of the wrong kind counts as missing.
internal fun Any?.at(key: String): Any? = (this as? Map<*, *>)?.get(key)
internal fun Any?.str(key: String): String = at(key) as? String ?: ""
internal fun Any?.long(key: String): Long = (at(key) as? Number)?.toLong() ?: 0
internal fun Any?.list(key: String): List<Any?> = at(key) as? List<*> ?: emptyList()
