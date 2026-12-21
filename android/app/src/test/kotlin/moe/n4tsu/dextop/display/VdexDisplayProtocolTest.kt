package moe.n4tsu.dextop.display

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

class VdexDisplayProtocolTest {
    @Test
    fun handshakeRoundTripsAndClamps() {
        val buf = ByteArrayOutputStream()
        val hs = VdexDisplayProtocol.ClientHandshake(
            width = 1920,
            height = 1080,
            dpi = 240,
            fps = 60,
            flags = VdexDisplayProtocol.FLAG_WANT_AUDIO or VdexDisplayProtocol.FLAG_MIRROR_MODE,
        )
        VdexDisplayProtocol.writeHandshake(DataOutputStream(buf), hs)
        val decoded = VdexDisplayProtocol.readHandshake(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(1920, decoded.width)
        assertEquals(1080, decoded.height)
        assertEquals(240, decoded.dpi)
        assertEquals(60, decoded.fps)
        assertTrue(decoded.wantAudio)
        assertTrue(decoded.mirrorMode)
    }

    @Test
    fun packetInputAndClipboardRoundTrip() {
        val buf = ByteArrayOutputStream()
        val out = DataOutputStream(buf)
        val payload = byteArrayOf(0, 0, 0, 1, 0x67, 0x42)
        VdexDisplayProtocol.writePacket(out, VdexDisplayProtocol.TYPE_VIDEO_CONFIG, 123456L, payload)
        val clipBytes = "Hello from Vdex".toByteArray(StandardCharsets.UTF_8)
        VdexDisplayProtocol.writePacket(out, VdexDisplayProtocol.TYPE_CLIPBOARD_TEXT, 0L, clipBytes)
        VdexDisplayProtocol.writeTouch(
            out,
            VdexDisplayProtocol.TouchEventPacket(
                actionMasked = 0,
                actionIndex = 0,
                pointers = listOf(VdexDisplayProtocol.TouchPointer(1, 0.5f, 0.25f, 1.0f)),
            ),
        )
        VdexDisplayProtocol.writeKey(out, VdexDisplayProtocol.KeyEventPacket(0, 66, 0, 0))

        val input = DataInputStream(ByteArrayInputStream(buf.toByteArray()))
        val header = VdexDisplayProtocol.readPacketHeader(input)
        assertEquals(VdexDisplayProtocol.TYPE_VIDEO_CONFIG, header.type)
        assertEquals(123456L, header.ptsUs)
        val got = ByteArray(header.length)
        input.readFully(got)
        assertArrayEquals(payload, got)

        val clipHeader = VdexDisplayProtocol.readPacketHeader(input)
        assertEquals(VdexDisplayProtocol.TYPE_CLIPBOARD_TEXT, clipHeader.type)
        val gotClip = ByteArray(clipHeader.length)
        input.readFully(gotClip)
        assertEquals("Hello from Vdex", String(gotClip, StandardCharsets.UTF_8))

        assertEquals(VdexDisplayProtocol.INPUT_TOUCH, input.readByte())
        val touch = VdexDisplayProtocol.readTouch(input)
        assertEquals(1, touch.pointers.size)
        assertEquals(0.5f, touch.pointers[0].normX, 0.0001f)

        assertEquals(VdexDisplayProtocol.INPUT_KEY, input.readByte())
        val key = VdexDisplayProtocol.readKey(input)
        assertEquals(66, key.keyCode)
    }

    @Test
    fun alignEvenAndAoaIdsAreValid() {
        assertEquals(1920, VdexDisplayProtocol.alignEven(1921))
        assertEquals(1080, VdexDisplayProtocol.alignEven(1080))
        assertEquals(320, VdexDisplayProtocol.alignEven(100))
        assertTrue(VdexUsbOtgTransport.isAccessoryModeDevice(0x18D1, 0x2D00))
        assertTrue(VdexUsbOtgTransport.isAccessoryModeDevice(0x18D1, 0x2D01))
        assertFalse(VdexUsbOtgTransport.isAccessoryModeDevice(0x04E8, 0x6860))
    }

    @Test
    fun vdx2AuthAndAesGcmRoundTrip() {
        val pass = VdexDisplayProtocol.generatePairingPassword(6)
        assertEquals(6, pass.length)
        val sNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)
        val cNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)

        val hostKeys = VdexDisplayProtocol.deriveSessionKeys(pass, sNonce, cNonce)
        val clientKeys = VdexDisplayProtocol.deriveSessionKeys(pass, sNonce, cNonce)
        val wrongKeys = VdexDisplayProtocol.deriveSessionKeys("WRONG1", sNonce, cNonce)

        val clientProof = VdexDisplayProtocol.computeAuthProof(clientKeys.authKey, "VDX2-CLIENT", sNonce, cNonce)
        val expectedProof = VdexDisplayProtocol.computeAuthProof(hostKeys.authKey, "VDX2-CLIENT", sNonce, cNonce)
        val wrongProof = VdexDisplayProtocol.computeAuthProof(wrongKeys.authKey, "VDX2-CLIENT", sNonce, cNonce)
        assertTrue(VdexDisplayProtocol.constantTimeEquals(clientProof, expectedProof))
        assertFalse(VdexDisplayProtocol.constantTimeEquals(wrongProof, expectedProof))

        val tx = VdexDisplayProtocol.AesGcmCipher(hostKeys.aesKey, 1)
        val rx = VdexDisplayProtocol.AesGcmCipher(clientKeys.aesKey, 1)
        val plain = "H264-FRAME-PAYLOAD-12345".toByteArray(StandardCharsets.UTF_8)
        val enc = tx.encrypt(plain)
        assertFalse(enc.contentEquals(plain))
        assertArrayEquals(plain, rx.decrypt(enc))
    }
}
