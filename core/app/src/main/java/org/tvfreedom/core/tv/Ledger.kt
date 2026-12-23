package org.tvfreedom.core.tv

/**
 * One thing the lock-down page changed, with what it was before.
 *
 * The rules in this file are the same as in installer/internal/lockdown, where
 * they are tested: the computer tool reads the same record and can put
 * everything back without the app. Change them together.
 */
data class Change(
    /** The row on the page it belongs to. */
    val item: String,
    val kind: String,
    /** The settings namespace, or the package. */
    val target: String,
    /** The setting, app-op, permission or component. */
    val name: String,
    val before: String,
    val after: String,
) {
    val valid: Boolean
        get() {
            if (listOf(item, before, after).any { s -> s.isEmpty() || s.any { it in "\t\r\n" } }) return false
            return when (kind) {
                SETTING, LIST -> target in NAMESPACES && WORD.matches(name)
                OP -> WORD.matches(target) && WORD.matches(name) && before in MODES && after in MODES
                PERMISSION -> WORD.matches(target) && WORD.matches(name)
                LISTENER -> WORD.matches(target) && COMPONENT.matches(name)
                else -> false
            }
        }

    /** One line of the record. */
    fun line() = listOf("1", item, kind, target, name, before, after).joinToString("\t")

    /** The command that makes the change. */
    fun apply(): String = when (kind) {
        SETTING, LIST -> put(after)
        OP -> "appops set $target $name $after"
        PERMISSION -> "pm revoke $target $name"
        else -> "cmd notification disallow_listener ${quote(name)}"
    }

    /**
     * The command that puts it back, or null when nothing is left to do. Only
     * a list looks at the value as it is [now]: other entries may have come or
     * gone since, and those stay.
     */
    fun undo(now: String): String? = when (kind) {
        SETTING -> put(before)
        LIST -> {
            val present = now.trim().ifEmpty { UNSET }
            if (present == after) put(before) else {
                var value = present
                for (e in entries(before) - entries(after).toSet()) {
                    if (value == UNSET) value = e else if (e !in value.split(':')) value += ":$e"
                }
                if (value == present) null else put(value)
            }
        }
        OP -> "appops set $target $name $before"
        PERMISSION -> "pm grant $target $name"
        else -> "cmd notification allow_listener ${quote(name)}"
    }

    private fun put(value: String) =
        if (value == UNSET) "settings delete $target $name" else "settings put $target $name ${quote(value)}"

    companion object {
        const val SETTING = "setting"
        const val LIST = "list"
        const val OP = "op"
        const val PERMISSION = "permission"
        const val LISTENER = "listener"

        /** How a setting without a value is written. */
        const val UNSET = "null"

        private val WORD = Regex("^[A-Za-z0-9_.]+$")
        private val COMPONENT = Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$")
        private val NAMESPACES = setOf("global", "secure", "system")
        private val MODES = setOf("allow", "ignore", "deny", "default", "foreground")

        /** Makes [s] one word for the TV's shell. */
        fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

        fun entries(list: String): List<String> = list.trim().split(':').filter { it.isNotEmpty() && it != UNSET }

        /** Reads the record. Null when a line makes no sense: guessing could lose a change. */
        fun parse(text: String): List<Change>? = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.map { line ->
            val f = line.split('\t')
            if (f.size != 7 || f[0] != "1") return null
            Change(f[1], f[2], f[3], f[4], f[5], f[6]).also { if (!it.valid) return null }
        }

        /** The mode one app-op has for a package, from `appops get`. Null when it cannot be read. */
        fun mode(out: String, op: String): String? {
            // "Uid mode" lines are about the whole identity, not the package.
            val line = out.lines().map { it.trim() }.firstOrNull { it.startsWith("$op:") }
            return when {
                line != null -> line.substringAfter(':').trim().takeWhile { it.isLetter() }.takeIf { it in MODES }
                out.contains("No operations") -> "default"
                else -> null
            }
        }
    }
}
