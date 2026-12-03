// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import org.junit.Assert.*
import org.junit.Test

class AudioEnvelopeTest {
    @Test fun decodesSharedCryptoKitCompatibilityVector() {
        val key="AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        val packet="R1:AAECAwQFBgcICQoLFU2bWuWwll2gea2r3oW7zHqr72daCCsRuJnBOOQqr/U="
        assertEquals("ROMA UTF-8: olá",AudioEnvelope.decode(packet.toByteArray(),key).text)
    }
    @Test fun encryptedFramesAuthenticateAndRejectChanges() {
        val key=AudioEnvelope.newKey()
        val packet=AudioEnvelope.encode("Olá ROMA",true,key)
        val received=AudioEnvelope.decode(packet,key)
        assertEquals("Olá ROMA",received.text); assertTrue(received.encrypted)
        assertNotEquals(packet.toList(),AudioEnvelope.encode("Olá ROMA",true,key).toList())
        assertThrows(Exception::class.java) { AudioEnvelope.decode(packet,AudioEnvelope.newKey()) }
        val changed=packet.copyOf(); changed[changed.size-4]=if(changed[changed.size-4].toInt()==65) 66 else 65
        assertThrows(Exception::class.java) { AudioEnvelope.decode(changed,key) }
    }
    @Test fun byteLimitsAndPlaintextAreExplicit() {
        val key=AudioEnvelope.newKey()
        assertTrue(AudioEnvelope.encode("a".repeat(95),true,key).size<=170)
        assertThrows(IllegalArgumentException::class.java) { AudioEnvelope.encode("é".repeat(48),true,key) }
        assertEquals(170,AudioEnvelope.encode("a".repeat(170),false,"").size)
        assertFalse(AudioEnvelope.decode("aberta".toByteArray(),"").encrypted)
        assertThrows(IllegalArgumentException::class.java) { AudioEnvelope.encode("R1:aberta",false,"") }
        assertThrows(Exception::class.java) { AudioEnvelope.decode("R1:inválido".toByteArray(),key) }
    }
}
