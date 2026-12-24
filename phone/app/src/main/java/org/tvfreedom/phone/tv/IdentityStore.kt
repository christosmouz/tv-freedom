// SPDX-License-Identifier: GPL-3.0-only
// From Libremote for Android TV, Copyright the Libremote authors:
// https://github.com/sonalder-darlene/libremote-android-tv (commit 20ede87, app/). Changed for tv-freedom, see NOTICE.
package org.tvfreedom.phone.tv

import android.content.Context
import org.tvfreedom.phone.protocol.ClientIdentity
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.SecureRandom

/**
 * This phone's TLS identity, created on first use. TVs remember its certificate when paired, so it is kept for
 * the life of the install, encrypted, see [Vault].
 */
class IdentityStore(context: Context) {
    private val vault = Vault(File(context.noBackupFilesDir, "identity.bin"), "identity-wrap")
    @Volatile private var cached: ClientIdentity? = null

    /** The identity, created if needed. Generating an RSA key takes a moment: call off the main thread. */
    @Synchronized
    fun get(): ClientIdentity {
        cached?.let { return it }
        val identity = load() ?: create()
        cached = identity
        return identity
    }

    private fun load(): ClientIdentity? = try {
        vault.read()?.let { data ->
            DataInputStream(data.inputStream()).use { input ->
                val key = ByteArray(input.readInt()).also(input::readFully)
                val certificate = input.readBytes()
                ClientIdentity.decode(key, certificate)
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun create(): ClientIdentity {
        val random = SecureRandom()
        // Unique per install: TVs drop other certificates with the same name when pairing (see ClientIdentity).
        val id = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val identity = ClientIdentity.generate("phone/$id", random)
        val plain = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use {
                val key = identity.privateKey.encoded
                it.writeInt(key.size)
                it.write(key)
                it.write(identity.certificate.encoded)
            }
        }.toByteArray()
        vault.write(plain)
        return identity
    }
}
