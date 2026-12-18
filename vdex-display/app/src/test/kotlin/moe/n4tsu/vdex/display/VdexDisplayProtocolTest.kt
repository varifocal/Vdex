package moe.n4tsu.vdex.display

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VdexDisplayProtocolTest {

    @Test
    fun `VDX2 key derivation and mutual auth proofs match and reject wrong password`() {
        val serverNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)
        val clientNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)

        val hostKeys = VdexDisplayProtocol.deriveSessionKeys("A7K9P2", serverNonce, clientNonce)
        val clientKeys = VdexDisplayProtocol.deriveSessionKeys("A7K9P2", serverNonce, clientNonce)
        val wrongKeys = VdexDisplayProtocol.deriveSessionKeys("WRONG1", serverNonce, clientNonce)

        assertContentEquals(hostKeys.authKey, clientKeys.authKey)
        assertContentEquals(hostKeys.aesKey, clientKeys.aesKey)

        val clientProof = VdexDisplayProtocol.computeAuthProof(clientKeys.authKey, "VDX2-CLIENT", serverNonce, clientNonce)
        val expectedProof = VdexDisplayProtocol.computeAuthProof(hostKeys.authKey, "VDX2-CLIENT", serverNonce, clientNonce)
        val wrongProof = VdexDisplayProtocol.computeAuthProof(wrongKeys.authKey, "VDX2-CLIENT", serverNonce, clientNonce)

        assertTrue(VdexDisplayProtocol.constantTimeEquals(clientProof, expectedProof))
        assertFalse(VdexDisplayProtocol.constantTimeEquals(wrongProof, expectedProof))
    }

    @Test
    fun `AES-256-GCM cipher round-trips frames and rejects tampered ciphertext`() {
        val key = VdexDisplayProtocol.randomBytes(32)
        val tx = VdexDisplayProtocol.AesGcmCipher(key, 1)
        val rx = VdexDisplayProtocol.AesGcmCipher(key, 1)

        val plain1 = "hello vdex display".toByteArray()
        val enc1 = tx.encrypt(plain1)
        assertContentEquals(plain1, rx.decrypt(enc1))

        val plain2 = "second frame".toByteArray()
        val enc2 = tx.encrypt(plain2)
        enc2[enc2.lastIndex] = (enc2[enc2.lastIndex].toInt() xor 0x01).toByte()
        assertFailsWith<AEADBadTagException> {
            rx.decrypt(enc2)
        }
    }

    @Test
    fun `packet header enforces MAX_PACKET_BYTES bound`() {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).apply {
            writeByte(VdexDisplayProtocol.TYPE_VIDEO_FRAME.toInt())
            writeLong(12345L)
            writeInt(VdexDisplayProtocol.MAX_PACKET_BYTES + 1)
        }
        assertFailsWith<IllegalArgumentException> {
            VdexDisplayProtocol.readPacketHeader(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        }
    }
}
