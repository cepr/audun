package com.audun.solar.data.tuya

import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Tuya devices broadcast their ID, address and protocol version on UDP 6667 every few
 * seconds. This listens and remembers where each device ID currently lives.
 */
class TuyaDiscovery {
    data class Location(val ip: String, val version: String)

    val devices = ConcurrentHashMap<String, Location>()
    @Volatile private var socket: DatagramSocket? = null

    fun start() {
        if (socket != null) return
        val s = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(6667))
            }
        } catch (e: Exception) {
            Log.w("Audun", "tuya discovery: cannot listen: $e")
            return
        }
        socket = s
        Thread({ listen(s) }, "tuya-discovery").start()
    }

    fun stop() {
        socket?.close()
        socket = null
    }

    private fun listen(s: DatagramSocket) {
        val buf = ByteArray(2048)
        while (!s.isClosed) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                parse(buf.copyOf(p.length))?.let { (id, loc) -> devices[id] = loc }
            } catch (e: Exception) {
                if (s.isClosed) return
            }
        }
    }

    companion object {
        /** Decodes one broadcast datagram; null if it is not a readable 3.3/3.4 announcement. */
        fun parse(datagram: ByteArray): Pair<String, Location>? = try {
            val f = TuyaCodec.unpack(datagram, null)
            val o = JSONObject(String(TuyaCodec.aes(TuyaCodec.UDP_KEY, f.payload, encrypt = false)))
            o.getString("gwId") to Location(o.getString("ip"), o.getString("version"))
        } catch (e: Exception) {
            null
        }
    }
}
