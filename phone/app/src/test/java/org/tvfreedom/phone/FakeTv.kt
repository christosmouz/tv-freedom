package org.tvfreedom.phone

import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.protocol.ProtoMessage
import org.tvfreedom.phone.protocol.ProtoWriter
import org.tvfreedom.phone.protocol.readDelimited
import org.tvfreedom.phone.protocol.writeDelimited
import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * A TV made of nothing but the two ports, as strict as the real service is described: it wants a certificate, shows
 * a code, trusts only phones that typed it, and hangs up on anything it did not offer or does not understand. It
 * keeps what a TV would show: the keys that arrived, the volume, and the text in its box.
 *
 * The field numbers are written out here on purpose, not taken from the app, so a wrong number in the app shows.
 */
class FakeTv(private val features: Int = 1 or 2 or 4 or 8 or 32 or 64 or 512, private val volumeControl: Int = 2) : Closeable {
    private val identity = ClientIdentity.generate("fake tv")
    val certificate: X509Certificate get() = identity.certificate

    val codes = LinkedBlockingQueue<String>()
    /** "3 press", "23 down", "23 up". */
    val keys = LinkedBlockingQueue<String>()
    val links = LinkedBlockingQueue<String>()
    val pairingNames = LinkedBlockingQueue<String>()
    @Volatile var text = ""
    @Volatile var volume = 20
    @Volatile var muted = false
    @Volatile var pings = 0
    @Volatile var connections = 0
    @Volatile var actionDone = 0
    /** Why the TV hung up, for the tests that expect it never does. */
    val complaints = CopyOnWriteArrayList<String>()

    /** What opening a link does: the package that comes to the front, or null for a link nothing answers to. */
    @Volatile var answer: (url: String, app: String?) -> List<String>? = { _, _ -> emptyList() }

    /** Phones that typed the right code. */
    val trusted = CopyOnWriteArrayList<X509Certificate>()
    private var box = 0
    private var counter = 1
    @Volatile private var phone: SSLSocket? = null
    /** Refuses connections, like a TV that is off. */
    @Volatile var asleep = false
    /** Hangs up on every other connection, as when its no is lost on the way. */
    @Volatile var shaky = false
    private var calls = 0

    private val pairing = listen(everyone = true)
    private val remote = listen(everyone = false)
    val pairingPort get() = pairing.localPort
    val remotePort get() = remote.localPort

    init {
        serve(pairing) { pair(it) }
        serve(remote) { talk(it) }
    }

    override fun close() { pairing.close(); remote.close(); phone?.close() }

    fun nextCode(): String = codes.poll(10, TimeUnit.SECONDS) ?: error("the TV showed no code")
    fun nextKey(): String = keys.poll(5, TimeUnit.SECONDS) ?: error("no key arrived. ${complaints.toList()}")

    // What happens on the TV

    fun drop() { phone?.close() }

    fun say(type: Int, body: ProtoWriter) { phone!!.outputStream.let { synchronized(this) { it.writeDelimited(ProtoWriter().message(type, body).toByteArray()) } } }

    fun power(on: Boolean) = say(40, ProtoWriter().bool(1, on))

    fun sayVolume() = say(50, ProtoWriter().int(1, 7).int(2, 2).string(3, "Speaker").int(4, volumeControl).int(5, 0).int(6, 100).int(7, volume).bool(8, muted))

    /** Someone opened a search box on the TV. */
    fun askForText(app: String, holding: String = "", hint: String = "Search") {
        box++; text = holding; counter++
        say(20, ProtoWriter()
            .message(1, ProtoWriter().int(1, box).int(2, 1).int(3, 3).string(10, hint).string(12, app))
            .message(2, status()))
        say(21, ProtoWriter().bool(1, true))
    }

    fun front(app: String) { box++; say(20, ProtoWriter().message(1, ProtoWriter().int(1, box).int(2, 0).string(12, app))) }

    fun closeBox(app: String) { say(21, ProtoWriter().bool(1, false)); front(app) }

    /** Another remote, or the TV itself, changed the words. */
    fun changeText(to: String) { text = to; counter++; say(22, ProtoWriter().bool(1, false).message(2, status())) }

    private fun status() = ProtoWriter().int(1, counter).string(2, text).int(3, text.length).int(4, text.length)

    // Pairing

    private fun pair(socket: SSLSocket) {
        val client = socket.session.peerCertificates[0] as X509Certificate
        val input = BufferedInputStream(socket.inputStream)
        fun read(type: Int): ProtoMessage {
            val message = ProtoMessage.parse(input.readDelimited() ?: error("the phone left"))
            check(message.int(1) == 2 && message.int(2) == 200) { "bad header" }
            return message.message(type) ?: error("wanted $type, got ${message.fieldNumbers}")
        }
        fun answer(type: Int, body: ProtoWriter) = socket.outputStream.writeDelimited(ProtoWriter().int(1, 2).int(2, 200).message(type, body).toByteArray())
        val hello = read(10)
        check(!hello.string(1).isNullOrEmpty())
        pairingNames.add(hello.string(2)!!)
        answer(11, ProtoWriter())
        read(20)
        val six = ProtoWriter().int(1, 3).int(2, 6)
        answer(20, ProtoWriter().message(2, six).int(3, 2))
        val wanted = read(30)
        check(wanted.message(1)!!.int(1) == 3 && wanted.message(1)!!.int(2) == 6 && wanted.int(2) == 1) { "unsupported encoding" }
        answer(31, ProtoWriter())
        val nonce = byteArrayOf(0x5C, (codes.size + trusted.size * 7 + 0x21).toByte())
        val hash = MessageDigest.getInstance("SHA-256").run {
            for (key in listOf(client, certificate).map { it.publicKey as RSAPublicKey }) for (n in listOf(key.modulus, key.publicExponent)) {
                val hex = n.toString(16).let { if (it.length % 2 == 1) "0$it" else it }
                update(ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
            }
            digest(nonce)
        }
        codes.add((byteArrayOf(hash[0]) + nonce).joinToString("") { "%02X".format(it) })
        val secret = read(40).bytes(1)
        if (!secret.contentEquals(hash)) return socket.outputStream.writeDelimited(ProtoWriter().int(1, 2).int(2, 402).toByteArray())
        // As the real one does: another phone with the same subject is forgotten.
        trusted.removeAll { it.subjectX500Principal == client.subjectX500Principal }
        trusted.add(client)
        answer(41, ProtoWriter().bytes(1, hash))
    }

    // The remote

    private fun talk(socket: SSLSocket) {
        socket.startHandshake()
        phone = socket
        connections++
        val input = BufferedInputStream(socket.inputStream)
        fun read(): Pair<Int, ProtoMessage>? {
            val message = ProtoMessage.parse(input.readDelimited() ?: return null)
            val type = message.fieldNumbers.single()
            return type to message.message(type)!!
        }
        fun hangUp(code: Int, why: String) { complaints.add(why); say(3, ProtoWriter().int(1, code)) }
        say(1, ProtoWriter().int(1, features).message(2, ProtoWriter().string(1, "Fake 55").string(2, "Nobody").int(3, 1).string(4, "14").string(5, "com.google.android.tv.remote.service").string(6, "5")))
        val (first, hello) = read() ?: return
        val agreed = hello.int(1)
        if (first != 1 || agreed and features.inv() != 0) return hangUp(3, "wanted what was not offered")
        say(2, ProtoWriter())
        val (second, _) = read() ?: return
        if (second != 2) return hangUp(2, "not ready")
        say(8, ProtoWriter().int(1, 99))
        power(true)
        sayVolume()
        while (true) {
            val (type, body) = read() ?: return
            val needs = when (type) { 10 -> 2; 21 -> 4; 50, 51 -> 64; 90 -> 512; 9 -> 1; else -> return hangUp(5, "unknown message $type") }
            if (agreed and needs == 0) return hangUp(4, "message $type was not agreed on")
            when (type) {
                9 -> if (body.int(1) == 99) pings++
                10 -> {
                    val how = listOf(null, "down", "up", "press").getOrNull(body.int(2)) ?: return hangUp(7, "no direction")
                    keys.add("${body.int(1)} $how")
                    when (body.int(1)) { 24 -> volume++; 25 -> volume--; 164 -> muted = !muted }
                }
                51 -> {
                    if (body.int(1) != 7) return hangUp(7, "wrong speaker")
                    when (body.int(2)) { 0 -> volume++; 1 -> volume--; 2 -> muted = !muted; else -> return hangUp(7, "volume where?") }
                    keys.add("volume ${body.int(2)}")
                    sayVolume()
                }
                21 -> edit(body)
                90 -> {
                    links.add(body.string(1) + " " + (body.string(2) ?: "-"))
                    val fronts = answer(body.string(1)!!, body.string(2)) ?: return hangUp(7, "nothing opens ${body.string(1)}")
                    fronts.forEach(::front)
                }
            }
        }
    }

    private fun edit(batch: ProtoMessage) {
        if (batch.int(1) != 0 && batch.int(1) != box) return // another box by now
        var from = text.length; var to = text.length
        for (edit in batch.messages(3)) {
            edit.message(1)?.let { from = it.int(2); to = it.int(3) }
            edit.message(2)?.let {
                if (batch.int(1) == 0) text = text.dropLast(it.int(2) - it.int(1)) + it.string(3)
                else { check(it.int(1) == from && it.int(2) == to) { "not what is selected" }; text = text.replaceRange(from, to, it.string(3)!!) }
            }
            edit.message(5)?.let { actionDone = it.int(1) }
        }
        counter++
        say(22, ProtoWriter().bool(1, true).message(2, status()))
    }

    // Sockets

    private fun serve(server: SSLServerSocket, with: (SSLSocket) -> Unit) = Thread {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() as SSLSocket }.getOrNull() ?: continue
            if (asleep || shaky && calls++ % 2 == 0) { socket.close(); continue }
            Thread { runCatching { socket.use(with) } }.apply { isDaemon = true }.start()
        }
    }.apply { isDaemon = true }.start()

    private fun listen(everyone: Boolean): SSLServerSocket {
        val keys = object : X509ExtendedKeyManager() {
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) = if (type == "RSA") "tv" else null
            override fun getCertificateChain(alias: String?) = arrayOf(identity.certificate)
            override fun getPrivateKey(alias: String?) = identity.privateKey
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = arrayOf("tv")
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
        }
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String?) {
                if (!everyone && chain[0] !in trusted) throw CertificateException("unknown phone")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(trust), null) }
        return (context.serverSocketFactory.createServerSocket(0, 8, InetAddress.getLoopbackAddress()) as SSLServerSocket).apply { needClientAuth = true }
    }
}
