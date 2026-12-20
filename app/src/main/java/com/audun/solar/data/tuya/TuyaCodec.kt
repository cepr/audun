package com.audun.solar.data.tuya

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Framing and crypto of the Tuya LAN protocol, versions 3.3 and 3.4 ("55AA" frames).
 *
 * Frame: prefix(4) seq(4) cmd(4) length(4) [retcode(4), device replies only] payload
 *        trailer suffix(4).   length counts everything after itself.
 * 3.3 trailer is a CRC32; 3.4 trailer is an HMAC-SHA256 with the session key.
 */
object TuyaCodec {
    const val SESS_KEY_NEG_START = 0x03
    const val SESS_KEY_NEG_RESP = 0x04
    const val SESS_KEY_NEG_FINISH = 0x05
    const val CONTROL = 0x07
    const val STATUS = 0x08
    const val HEART_BEAT = 0x09
    const val DP_QUERY = 0x0a
    const val CONTROL_NEW = 0x0d
    const val DP_QUERY_NEW = 0x10

    /** Commands whose payload carries no "3.x" version header. */
    val NO_HEADER_CMDS = setOf(DP_QUERY, DP_QUERY_NEW, HEART_BEAT, SESS_KEY_NEG_START, SESS_KEY_NEG_RESP, SESS_KEY_NEG_FINISH)

    private const val PREFIX = 0x000055AA
    private const val SUFFIX = 0x0000AA55
    private const val MAX_FRAME = 16 * 1024

    /** Key every Tuya device uses to encrypt its UDP discovery broadcast. */
    val UDP_KEY: ByteArray = MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".toByteArray())

    class Frame(val seq: Int, val cmd: Int, val retcode: Int, val payload: ByteArray)

    fun versionHeader(version: String): ByteArray = version.toByteArray() + ByteArray(12)

    fun aes(key: ByteArray, data: ByteArray, encrypt: Boolean, pad: Boolean = true): ByteArray {
        val c = Cipher.getInstance(if (pad) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding")
        c.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    /** 3.4 session key: both nonces XORed, encrypted with the device's local key. */
    fun sessionKey(localKey: ByteArray, localNonce: ByteArray, remoteNonce: ByteArray): ByteArray {
        val x = ByteArray(16) { (localNonce[it].toInt() xor remoteNonce[it].toInt()).toByte() }
        return aes(localKey, x, encrypt = true, pad = false)
    }

    /** Builds a frame as a client sends it (no retcode). [hmacKey] null means CRC32 trailer (3.3). */
    fun pack(seq: Int, cmd: Int, payload: ByteArray, hmacKey: ByteArray?): ByteArray {
        val trailerLen = if (hmacKey != null) 32 else 4
        val buf = ByteBuffer.allocate(16 + payload.size + trailerLen + 4)
        buf.putInt(PREFIX).putInt(seq).putInt(cmd).putInt(payload.size + trailerLen + 4)
        buf.put(payload)
        val signed = buf.array().copyOf(buf.position())
        if (hmacKey != null) buf.put(hmac(hmacKey, signed)) else buf.putInt(crc32(signed))
        buf.putInt(SUFFIX)
        return buf.array()
    }

    /** Reads one frame from a device and checks its integrity. */
    fun read(input: DataInputStream, hmacKey: ByteArray?): Frame {
        val head = ByteArray(16)
        input.readFully(head)
        val hb = ByteBuffer.wrap(head)
        if (hb.int != PREFIX) throw IOException("bad frame prefix")
        val seq = hb.int
        val cmd = hb.int
        val length = hb.int
        val trailerLen = if (hmacKey != null) 32 else 4
        if (length < trailerLen + 4 || length > MAX_FRAME) throw IOException("bad frame length $length")
        val body = ByteArray(length)
        input.readFully(body)
        return unpack(head, body, seq, cmd, hmacKey)
    }

    fun unpack(frame: ByteArray, hmacKey: ByteArray?): Frame {
        val hb = ByteBuffer.wrap(frame)
        if (hb.int != PREFIX) throw IOException("bad frame prefix")
        val seq = hb.int
        val cmd = hb.int
        val length = hb.int
        if (length != frame.size - 16) throw IOException("bad frame length $length")
        return unpack(frame.copyOf(16), frame.copyOfRange(16, frame.size), seq, cmd, hmacKey)
    }

    private fun unpack(head: ByteArray, body: ByteArray, seq: Int, cmd: Int, hmacKey: ByteArray?): Frame {
        val trailerLen = if (hmacKey != null) 32 else 4
        val dataEnd = body.size - trailerLen - 4
        if (dataEnd < 0) throw IOException("short frame")
        val signed = head + body.copyOf(dataEnd)
        val trailer = body.copyOfRange(dataEnd, dataEnd + trailerLen)
        val ok = if (hmacKey != null) {
            MessageDigest.isEqual(hmac(hmacKey, signed), trailer)
        } else {
            ByteBuffer.wrap(trailer).int == crc32(signed)
        }
        if (!ok) throw IOException("frame integrity check failed (wrong local key?)")
        // Device replies start with a 4-byte return code; it is always a small number,
        // which encrypted data or a "3.x" header never looks like.
        var start = 0
        var retcode = 0
        if (dataEnd >= 4) {
            val first = ByteBuffer.wrap(body, 0, 4).int
            if (first and 0xFFFFFF00.toInt() == 0) {
                retcode = first
                start = 4
            }
        }
        return Frame(seq, cmd, retcode, body.copyOfRange(start, dataEnd))
    }

    private fun crc32(data: ByteArray): Int = CRC32().also { it.update(data) }.value.toInt()
}
