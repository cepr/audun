package com.audun.solar

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.audun.solar.data.Discovery
import com.audun.solar.data.Http
import com.audun.solar.data.ZendureParser
import com.audun.solar.data.tuya.TuyaDeviceConfig
import com.audun.solar.data.tuya.TuyaDiscovery
import com.audun.solar.data.tuya.TuyaParser
import com.audun.solar.data.tuya.TuyaWorker
import com.audun.solar.history.Recorder
import com.audun.solar.model.PlantState
import org.json.JSONObject

/** Polls all devices on background threads and hands each new state to the UI thread. */
class Poller(
    private val prefs: SharedPreferences,
    private val recorder: Recorder?,
    private val onState: (PlantState) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var thread: Thread? = null
    private var state = PlantState()
    private val tuyaDiscovery = TuyaDiscovery()
    private var inverterWorker: TuyaWorker? = null
    private var heaterWorker: TuyaWorker? = null

    fun start() {
        if (thread != null) return
        val inverter = tuyaConfig(KEY_INVERTER)
        val heater = tuyaConfig(KEY_HEATER)
        update {
            it.copy(
                batteryIp = prefs.getString(KEY_BATTERY, null),
                meterIp = prefs.getString(KEY_METER, null),
                inverterConfigured = inverter != null,
                heaterConfigured = heater != null,
                heaterTarget = null,
                // Readings from before a restart may belong to other settings.
                inverter = null,
                heater = null,
            )
        }
        if (inverter != null || heater != null) tuyaDiscovery.start()
        inverterWorker = inverter?.let { cfg ->
            TuyaWorker("inverter", cfg, tuyaDiscovery, onDps = { dps ->
                TuyaParser.inverter(dps, System.currentTimeMillis())?.let { r -> update { it.copy(inverter = r) } }
            }).also { it.start() }
        }
        heaterWorker = heater?.let { cfg ->
            TuyaWorker("heater", cfg, tuyaDiscovery, onDps = { dps ->
                TuyaParser.switch(dps, System.currentTimeMillis())?.let { r -> update { it.copy(heater = r) } }
            }, onCommandDone = { update { it.copy(heaterTarget = null) } }).also { it.start() }
        }
        thread = Thread({ run() }, "poller").also { it.start() }
    }

    fun stop() {
        thread?.interrupt()
        thread = null
        inverterWorker?.stop()
        heaterWorker?.stop()
        inverterWorker = null
        heaterWorker = null
        tuyaDiscovery.stop()
    }

    /** Switches the water heater. The dashboard shows "switching" until the device confirms. */
    fun setHeater(on: Boolean) {
        val w = heaterWorker ?: return
        update { it.copy(heaterTarget = on) }
        w.set(TuyaParser.SWITCH_DP, on)
    }

    /** Stores Tuya device settings, given as {"inverter":{"id","key"[,"ip","version","port"]},"heater":{...}}. */
    fun saveTuyaConfig(json: JSONObject) {
        val e = prefs.edit()
        for (role in listOf(KEY_INVERTER, KEY_HEATER)) {
            json.optJSONObject(role)?.let { e.putString(role, it.toString()) }
        }
        e.apply()
    }

    private fun tuyaConfig(role: String): TuyaDeviceConfig? {
        val o = prefs.getString(role, null)?.let { JSONObject(it) } ?: return null
        val key = o.optString("key")
        if (o.optString("id").isEmpty() || key.toByteArray().size != 16) return null
        return TuyaDeviceConfig(
            id = o.getString("id"),
            key = key,
            ip = o.optString("ip").ifEmpty { null },
            version = o.optString("version").ifEmpty { null },
            port = o.optInt("port", 6668),
        )
    }

    @Synchronized
    private fun update(change: (PlantState) -> PlantState): PlantState {
        state = change(state)
        val s = state
        main.post { onState(s) }
        return s
    }

    private fun run() {
        val me = Thread.currentThread()
        var batteryFails = 0
        var meterFails = 0
        var lastScanMs = 0L
        try {
            while (thread === me) {
                val now = System.currentTimeMillis()
                var s = update { it }
                val needScan = s.batteryIp == null || s.meterIp == null ||
                    batteryFails >= FAILS_BEFORE_RESCAN || meterFails >= FAILS_BEFORE_RESCAN
                if (needScan && now - lastScanMs > RESCAN_INTERVAL_MS) {
                    lastScanMs = now
                    update { it.copy(searching = true) }
                    val found = Discovery.scan()
                    Log.i(TAG, "scan: $found")
                    s = update {
                        it.copy(
                            batteryIp = found.batteryIp ?: it.batteryIp,
                            meterIp = found.meterIp ?: it.meterIp,
                            searching = false,
                        )
                    }
                    prefs.edit().putString(KEY_BATTERY, s.batteryIp).putString(KEY_METER, s.meterIp).apply()
                }

                s.batteryIp?.let { ip ->
                    try {
                        val r = ZendureParser.battery(Http.getJson("http://$ip/properties/report"), System.currentTimeMillis())
                        update { it.copy(battery = r) }
                        batteryFails = 0
                    } catch (e: Exception) {
                        if (e is InterruptedException) throw e
                        batteryFails++
                        Log.w(TAG, "battery $ip: $e")
                    }
                }
                s.meterIp?.let { ip ->
                    try {
                        val r = ZendureParser.meter(Http.getJson("http://$ip/properties/report"), System.currentTimeMillis())
                        update { it.copy(meter = r) }
                        meterFails = 0
                    } catch (e: Exception) {
                        if (e is InterruptedException) throw e
                        meterFails++
                        Log.w(TAG, "meter $ip: $e")
                    }
                }
                recorder?.record(update { it }, System.currentTimeMillis())
                Thread.sleep(POLL_INTERVAL_MS)
            }
        } catch (e: InterruptedException) {
            // stopped
        }
    }

    companion object {
        private const val TAG = "Audun"
        private const val KEY_BATTERY = "battery_ip"
        private const val KEY_METER = "meter_ip"
        private const val KEY_INVERTER = "inverter"
        private const val KEY_HEATER = "heater"
        private const val POLL_INTERVAL_MS = 5_000L
        private const val RESCAN_INTERVAL_MS = 30_000L
        private const val FAILS_BEFORE_RESCAN = 6
    }
}
