package com.audun.solar.data.tuya

import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One open LAN connection to a Tuya device. Not thread-safe: use from a single thread.
 * Keeps every data point ("DP") value the device has reported in [dps].
 */
class TuyaConnection(
    private val ip: String,
    private val devId: String,
    private val localKey: ByteArray,
    private val version: String,
    private val port: Int = 6668,
) : Closeable {
    private val v34 = version == "3.4"
    private var socket: Socket? = null
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream
    private var seq = 1
    private var key = localKey
    /** Some 3.3 devices reject the normal query and want CONTROL_NEW with a DP list instead. */
    private var device22 = false

    val dps = HashMap<String, Any>()

    init {
        require(version == "3.3" || v34) { "unsupported Tuya protocol version $version" }
        require(localKey.size == 16) { "local key must be 16 bytes" }
    }

    fun connect() {
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(ip, port), 3000)
        s.soTimeout = 4000
        input = DataInputStream(s.getInputStream())
        output = s.getOutputStream()
        if (v34) negotiateSessionKey()
    }

    override fun close() {
        try { socket?.close() } catch (e: IOException) { }
        socket = null
    }

    /** Asks the device for its data points and returns everything known so far. */
    fun query(): Map<String, Any> {
        sendQuery()
        if (device22Detected) {
            device22Detected = false
            device22 = true
            sendQuery()
        }
        return HashMap(dps)
    }

    /** Sets one data point, e.g. set("1", true) to switch a relay on. */
    fun set(dp: String, value: Any) {
        val t = System.currentTimeMillis() / 1000
        val values = JSONObject().put(dp, value)
        if (v34) {
            val body = JSONObject().put("protocol", 5).put("t", t).put("data", JSONObject().put("dps", values))
            exchange(TuyaCodec.CONTROL_NEW, body)
        } else {
            val body = JSONObject().put("devId", devId).put("uid", devId).put("t", t.toString()).put("dps", values)
            exchange(TuyaCodec.CONTROL, body)
        }
    }

    private var device22Detected = false

    private fun sendQuery() {
        val t = (System.currentTimeMillis() / 1000).toString()
        when {
            v34 -> exchange(TuyaCodec.DP_QUERY_NEW, JSONObject())
            device22 -> exchange(
                TuyaCodec.CONTROL_NEW,
                JSONObject().put("devId", devId).put("uid", devId).put("t", t).put("dps", JSONObject().put("1", JSONObject.NULL)),
            )
            else -> exchange(
                TuyaCodec.DP_QUERY,
                JSONObject().put("gwId", devId).put("devId", devId).put("uid", devId).put("t", t),
            )
        }
    }

    /** Sends a command and reads frames until its reply arrives, absorbing pushed status updates. */
    private fun exchange(cmd: Int, body: JSONObject) {
        val json = body.toString().toByteArray()
        val header = if (cmd in TuyaCodec.NO_HEADER_CMDS) ByteArray(0) else TuyaCodec.versionHeader(version)
        val payload = if (v34) {
            TuyaCodec.aes(key, header + json, encrypt = true)
        } else {
            header + TuyaCodec.aes(key, json, encrypt = true)
        }
        output.write(TuyaCodec.pack(seq++, cmd, payload, if (v34) key else null))
        output.flush()

        val deadline = System.currentTimeMillis() + 4000
        while (true) {
            val frame = TuyaCodec.read(input, if (v34) key else null)
            absorb(frame)
            if (frame.cmd == cmd) break
            if (System.currentTimeMillis() > deadline) throw SocketTimeoutException("no reply to command $cmd")
        }
        // A status push often follows a reply within a moment; pick it up without stalling.
        val s = socket ?: return
        try {
            s.soTimeout = 300
            while (true) absorb(TuyaCodec.read(input, if (v34) key else null))
        } catch (e: SocketTimeoutException) {
            // nothing more pending
        } finally {
            s.soTimeout = 4000
        }
    }

    private fun absorb(frame: TuyaCodec.Frame) {
        val text = decode(frame.payload) ?: return
        if ("data unvalid" in text) {
            device22Detected = true
            return
        }
        if (!text.startsWith("{")) return
        val obj = try { JSONObject(text) } catch (e: Exception) { return }
        val d = obj.optJSONObject("dps") ?: obj.optJSONObject("data")?.optJSONObject("dps") ?: return
        for (k in d.keys()) {
            val v = d.get(k)
            if (v != JSONObject.NULL) dps[k] = v
        }
    }

    private fun decode(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val head = TuyaCodec.versionHeader(version)
        fun stripHeader(b: ByteArray) =
            if (b.size >= head.size && b.copyOf(3).contentEquals(head.copyOf(3))) b.copyOfRange(head.size, b.size) else b
        return try {
            val plain = if (v34) {
                stripHeader(TuyaCodec.aes(key, payload, encrypt = false))
            } else {
                val enc = stripHeader(payload)
                if (enc.isEmpty() || enc.size % 16 != 0) return String(enc)
                TuyaCodec.aes(key, enc, encrypt = false)
            }
            String(plain)
        } catch (e: java.security.GeneralSecurityException) {
            null
        }
    }

    /** 3.4 only: exchange nonces under the local key and derive the key for this connection. */
    private fun negotiateSessionKey() {
        val localNonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        output.write(TuyaCodec.pack(seq++, TuyaCodec.SESS_KEY_NEG_START, TuyaCodec.aes(localKey, localNonce, true), localKey))
        output.flush()
        val resp = TuyaCodec.read(input, localKey)
        if (resp.cmd != TuyaCodec.SESS_KEY_NEG_RESP) throw IOException("unexpected reply ${resp.cmd} to key negotiation")
        if (resp.payload.size < 48 || resp.payload.size % 16 != 0) throw IOException("bad key negotiation reply")
        val plain = TuyaCodec.aes(localKey, resp.payload, encrypt = false, pad = false)
        val remoteNonce = plain.copyOf(16)
        if (!MessageDigest.isEqual(TuyaCodec.hmac(localKey, localNonce), plain.copyOfRange(16, 48))) {
            throw IOException("device failed key negotiation check (wrong local key?)")
        }
        val finish = TuyaCodec.aes(localKey, TuyaCodec.hmac(localKey, remoteNonce), true)
        output.write(TuyaCodec.pack(seq++, TuyaCodec.SESS_KEY_NEG_FINISH, finish, localKey))
        output.flush()
        key = TuyaCodec.sessionKey(localKey, localNonce, remoteNonce)
    }
}
