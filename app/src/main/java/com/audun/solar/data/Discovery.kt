package com.audun.solar.data

import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Finds the Zendure devices by asking every address of the local /24 for
 * `/properties/report`. mDNS is unreliable on Android 5, and this takes ~3 s.
 */
object Discovery {
    data class Found(val batteryIp: String?, val meterIp: String?)

    fun localPrefix(): String? {
        for (nif in NetworkInterface.getNetworkInterfaces()) {
            if (!nif.isUp || nif.isLoopback) continue
            for (addr in nif.inetAddresses) {
                if (addr is Inet4Address && addr.isSiteLocalAddress) {
                    return addr.hostAddress!!.substringBeforeLast('.')
                }
            }
        }
        return null
    }

    fun scan(): Found {
        val prefix = localPrefix() ?: return Found(null, null)
        val pool = Executors.newFixedThreadPool(48)
        try {
            val jobs = (1..254).map { n ->
                val ip = "$prefix.$n"
                pool.submit(Callable { ip to probe(ip) })
            }
            var battery: String? = null
            var meter: String? = null
            for (j in jobs) {
                val (ip, json) = j.get()
                if (json == null) continue
                if (battery == null && ZendureParser.isBattery(json)) battery = ip
                if (meter == null && ZendureParser.isMeter(json)) meter = ip
            }
            return Found(battery, meter)
        } finally {
            pool.shutdownNow()
        }
    }

    // One connection only: the meter is a small device that can miss a request when a
    // second connection arrives right behind the first. Dead addresses fail the connect quickly.
    private fun probe(ip: String): JSONObject? = try {
        Http.getJson("http://$ip/properties/report", 600, 2500)
    } catch (e: Exception) {
        null
    }
}
