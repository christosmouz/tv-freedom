// SPDX-License-Identifier: GPL-3.0-only
// From Libremote for Android TV, Copyright the Libremote authors:
// https://github.com/sonalder-darlene/libremote-android-tv (commit 20ede87, app/). Changed for tv-freedom, see NOTICE.
package org.tvfreedom.phone.tv

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A file that is encrypted with a key that never leaves Android's keystore. [file] belongs in no-backup storage: a copy
 * restored on another phone could not be read there anyway.
 */
class Vault(private val file: File, private val alias: String) {
    /** What is in it, or null when there is nothing, or nothing that can be read any more. */
    fun read(): ByteArray? = try {
        if (!file.exists()) null else DataInputStream(file.inputStream()).use { input ->
            val iv = ByteArray(input.readUnsignedByte()).also(input::readFully)
            val sealed = input.readBytes()
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, iv))
                doFinal(sealed)
            }
        }
    } catch (e: Exception) {
        // Keystore reset, or a damaged file: the phone has to be paired again, and can be.
        null
    }

    fun write(plain: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrappingKey()) }
        val sealed = cipher.doFinal(plain)
        val temp = File(file.parentFile, "${file.name}.tmp")
        DataOutputStream(temp.outputStream()).use {
            it.writeByte(cipher.iv.size)
            it.write(cipher.iv)
            it.write(sealed)
        }
        temp.renameTo(file)
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
