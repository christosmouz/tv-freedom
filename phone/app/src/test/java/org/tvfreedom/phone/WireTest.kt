package org.tvfreedom.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.protocol.PairingCode
import org.tvfreedom.phone.protocol.ProtoMessage
import org.tvfreedom.phone.protocol.ProtoWriter
import org.tvfreedom.phone.protocol.TextChange
import org.tvfreedom.phone.protocol.writeDelimited
import java.io.ByteArrayOutputStream

/** Bytes worked out by hand from the protocol's description, so the app is not only checked against itself. */
class WireTest {
    private fun ByteArray.hex() = joinToString(" ") { "%02x".format(it) }

    @Test fun aHomePressIsTheseBytes() {
        val message = ProtoWriter().message(10, ProtoWriter().int(1, 3).int(2, 3)).toByteArray()
        assertEquals("52 04 08 03 10 03", message.hex())
        val framed = ByteArrayOutputStream().apply { writeDelimited(message) }.toByteArray()
        assertEquals("06 52 04 08 03 10 03", framed.hex())
    }

    @Test fun aLinkIsTheseBytes() = // field 90: 90 * 8 + 2 = 722 = d2 05
        assertEquals("d2 05 05 0a 03 61 3a 2f", ProtoWriter().message(90, ProtoWriter().string(1, "a:/")).toByteArray().hex())

    @Test fun readsBackLargeAndNegativeNumbers() {
        val read = ProtoMessage.parse(ProtoWriter().varint(1, 1L shl 40).int(2, -5).string(3, "γειά").toByteArray())
        assertEquals(1L shl 40, read.long(1)); assertEquals(-5, read.int(2)); assertEquals("γειά", read.string(3))
    }

    @Test fun everyInstallHasItsOwnName() {
        val a = ClientIdentity.generate("phone/1"); val b = ClientIdentity.generate("phone/2")
        assertNotEquals(a.certificate.subjectX500Principal, b.certificate.subjectX500Principal)
        a.certificate.verify(a.certificate.publicKey); a.certificate.checkValidity()
        assertEquals("RSA", a.privateKey.algorithm)
    }

    @Test fun aCodeIsReadAsTypedByPeople() {
        assertEquals("AB12CD", PairingCode.normalize(" ab-12 cd "))
        assertEquals("", PairingCode.normalize("xyz"))
    }

    @Test fun aCodeForAnotherTvIsNoticed() {
        val phone = ClientIdentity.generate("phone/1").certificate; val tv = ClientIdentity.generate("tv").certificate
        // One first byte out of 256 fits, so of these exactly one passes.
        assertEquals(1, (0..255).count { PairingCode.secret("%02X1234".format(it), phone, tv) != null })
    }

    @Test fun onlyWhatChangedIsSent() {
        assertEquals(TextChange(3, 3, "d"), TextChange.between("abc", "abcd"))
        assertEquals(TextChange(1, 2, ""), TextChange.between("abc", "ac"))
        // An emoji is never cut in two.
        assertEquals(TextChange(0, 2, "\uD83D\uDE01"), TextChange.between("\uD83D\uDE00", "\uD83D\uDE01"))
    }
}
