package org.tvfreedom.phone.tv

/**
 * Where a TV with tv-freedom is: `192.168.1.20`, or `192.168.1.20:8770`. The app opens no other place than one on the
 * owner's own networks, whoever asks for it.
 */
object Address {
    const val PORT = 8770

    /** The page there, as `http://192.168.1.20:8770`, or null when that is not an address at home. It is also its origin. */
    fun page(at: String): String? {
        val host = at.substringBefore(':').lowercase()
        val port = if (':' in at) at.substringAfter(':').toIntOrNull() ?: return null else PORT
        if (port !in 1..65535 || !home(host)) return null
        return "http://$host" + if (port == 80) "" else ":$port"
    }

    /** Kept short: the usual port goes without saying. */
    fun of(host: String, port: Int) = if (port == PORT) host else "$host:$port"

    fun host(at: String) = if (at.count { it == ':' } == 1) at.substringBefore(':') else at

    private val NAME = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$")
    private val ENDINGS = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

    /** The same rule as homePeer in the TV app: the address ranges of homes, and of VPNs into them. */
    fun home(host: String): Boolean {
        if (host.isEmpty() || !NAME.matches(host)) return false
        val parts = host.split('.')
        // Anything that could be read as a number is one, and has to be written out in full.
        if (parts.last().first().isDigit()) {
            val b = parts.map { p -> p.takeIf { it.length <= 3 && it.all(Char::isDigit) && (it == "0" || it[0] != '0') }?.toInt()?.takeIf { it < 256 } ?: return false }
            if (b.size != 4) return false
            return b[0] == 10 || b[0] == 127 || b[0] == 169 && b[1] == 254 || b[0] == 172 && b[1] in 16..31 || b[0] == 192 && b[1] == 168 || b[0] == 100 && b[1] in 64..127
        }
        return parts.size == 1 || ENDINGS.any { host.endsWith(it) }
    }
}
