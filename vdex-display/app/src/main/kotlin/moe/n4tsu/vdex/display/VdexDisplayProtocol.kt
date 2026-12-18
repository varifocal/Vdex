package moe.n4tsu.vdex.display

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object VdexDisplayProtocol {
    const val DEFAULT_PORT = 47920
    const val NSD_SERVICE_TYPE = "_vdex._tcp."
    const val MAGIC = 0x56445831 // "VDX1"

    const val FLAG_WANT_AUDIO = 1 shl 0
    const val FLAG_MIRROR_MODE = 1 shl 1

    const val TYPE_VIDEO_CONFIG: Byte = 1
    const val TYPE_VIDEO_FRAME: Byte = 2
    const val TYPE_AUDIO_PCM: Byte = 3
    const val TYPE_DISPLAY_META: Byte = 4

    const val INPUT_TOUCH: Byte = 10
    const val INPUT_MOUSE: Byte = 11
    const val INPUT_KEY: Byte = 12
    const val INPUT_REQUEST_IDR: Byte = 13
    const val TYPE_CLIPBOARD_TEXT: Byte = 20
    const val TYPE_FILE_META: Byte = 21
    const val TYPE_FILE_CHUNK: Byte = 22

    const val MAX_PACKET_BYTES = 4 * 1024 * 1024

    data class ClientHandshake(
        val width: Int,
        val height: Int,
        val dpi: Int,
        val fps: Int,
        val flags: Int,
    )

    data class PacketHeader(val type: Byte, val ptsUs: Long, val length: Int)
    data class TouchPointer(val id: Int, val normX: Float, val normY: Float, val pressure: Float)

    fun writeHandshake(out: DataOutputStream, hs: ClientHandshake) {
        out.writeInt(MAGIC)
        out.writeInt(hs.width.coerceIn(320, 3840))
        out.writeInt(hs.height.coerceIn(240, 2160))
        out.writeInt(hs.dpi.coerceIn(80, 640))
        out.writeInt(hs.fps.coerceIn(15, 120))
        out.writeInt(hs.flags)
        out.flush()
    }

    fun readPacketHeader(input: DataInputStream): PacketHeader {
        val type = input.readByte()
        val ptsUs = input.readLong()
        val length = input.readInt()
        require(length in 0..MAX_PACKET_BYTES) { "Invalid packet length: $length" }
        return PacketHeader(type, ptsUs, length)
    }

    fun writeTouch(out: DataOutputStream, actionMasked: Int, actionIndex: Int, pointers: List<TouchPointer>) {
        out.writeByte(INPUT_TOUCH.toInt())
        out.writeByte(actionMasked)
        out.writeByte(actionIndex)
        val count = pointers.size.coerceAtMost(10)
        out.writeByte(count)
        for (i in 0 until count) {
            val p = pointers[i]
            out.writeInt(p.id)
            out.writeFloat(p.normX.coerceIn(0f, 1f))
            out.writeFloat(p.normY.coerceIn(0f, 1f))
            out.writeFloat(p.pressure.coerceIn(0f, 1f))
        }
        out.flush()
    }

    fun writeMouse(out: DataOutputStream, actionMasked: Int, buttonState: Int, normX: Float, normY: Float, vScroll: Float, hScroll: Float) {
        out.writeByte(INPUT_MOUSE.toInt())
        out.writeByte(actionMasked)
        out.writeInt(buttonState)
        out.writeFloat(normX.coerceIn(0f, 1f))
        out.writeFloat(normY.coerceIn(0f, 1f))
        out.writeFloat(vScroll)
        out.writeFloat(hScroll)
        out.flush()
    }

    fun writeKey(out: DataOutputStream, action: Int, keyCode: Int, metaState: Int, repeatCount: Int) {
        out.writeByte(INPUT_KEY.toInt())
        out.writeByte(action)
        out.writeInt(keyCode)
        out.writeInt(metaState)
        out.writeInt(repeatCount)
        out.flush()
    }

    fun writeRequestIdr(out: DataOutputStream) {
        out.writeByte(INPUT_REQUEST_IDR.toInt())
        out.flush()
    }

    // Protocol v2: mutual challenge-response authentication + AES-256-GCM stream encryption
    const val MAGIC_V2 = 0x56445832 // "VDX2"
    const val AUTH_FLAG_REQUIRED = 1 shl 0
    const val AUTH_FLAG_AES_GCM = 1 shl 1
    const val AUTH_STATUS_OK: Byte = 1
    const val AUTH_STATUS_BAD_PASSWORD: Byte = 0
    const val AUTH_STATUS_LOCKED_OUT: Byte = 2
    const val NONCE_BYTES = 32
    const val PROOF_BYTES = 32
    private const val PBKDF2_ITERATIONS = 10_000
    private val secureRandom = SecureRandom()

    data class DerivedSessionKeys(
        val authKey: ByteArray,
        val aesKey: ByteArray,
    )

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { secureRandom.nextBytes(it) }

    fun deriveSessionKeys(password: String, serverNonce: ByteArray, clientNonce: ByteArray): DerivedSessionKeys {
        val salt = ByteArray(serverNonce.size + clientNonce.size)
        System.arraycopy(serverNonce, 0, salt, 0, serverNonce.size)
        System.arraycopy(clientNonce, 0, salt, serverNonce.size, clientNonce.size)
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 512)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        val authKey = raw.copyOfRange(0, 32)
        val aesKey = raw.copyOfRange(32, 64)
        raw.fill(0)
        return DerivedSessionKeys(authKey = authKey, aesKey = aesKey)
    }

    fun computeAuthProof(authKey: ByteArray, label: String, firstNonce: ByteArray, secondNonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(authKey, "HmacSHA256"))
        mac.update(label.toByteArray(StandardCharsets.UTF_8))
        mac.update(firstNonce)
        mac.update(secondNonce)
        return mac.doFinal()
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    class AesGcmCipher(keyBytes: ByteArray, directionPrefix: Byte) {
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private val nonce = ByteArray(12).apply { this[0] = directionPrefix }
        private var counter = 0L

        private fun nextNonce(): ByteArray {
            check(counter < Long.MAX_VALUE) { "AES-GCM nonce counter exhausted; re-key session" }
            val c = counter++
            nonce[4] = (c ushr 56).toByte()
            nonce[5] = (c ushr 48).toByte()
            nonce[6] = (c ushr 40).toByte()
            nonce[7] = (c ushr 32).toByte()
            nonce[8] = (c ushr 24).toByte()
            nonce[9] = (c ushr 16).toByte()
            nonce[10] = (c ushr 8).toByte()
            nonce[11] = c.toByte()
            return nonce
        }

        @Synchronized
        fun encrypt(plain: ByteArray, offset: Int = 0, length: Int = plain.size): ByteArray {
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, nextNonce()))
            return cipher.doFinal(plain, offset, length)
        }

        @Synchronized
        fun decrypt(ciphertext: ByteArray, offset: Int = 0, length: Int = ciphertext.size): ByteArray {
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, nextNonce()))
            return cipher.doFinal(ciphertext, offset, length)
        }
    }

    fun writeEncryptedFrame(out: DataOutputStream, plain: ByteArray, cipher: AesGcmCipher) {
        val enc = cipher.encrypt(plain)
        out.writeInt(enc.size)
        out.write(enc)
        out.flush()
    }
}
