package com.audun.solar.data.tuya

import com.audun.solar.model.InverterReading
import com.audun.solar.model.PvInput
import com.audun.solar.model.SwitchReading

/**
 * Meaning of the devices' data points. The inverter's were worked out by matching
 * live values against the Tuya app: its "input power" is PV1 V×A + PV2 V×A and its
 * "AC power" is grid V×A, all sent in hundredths.
 */
object TuyaParser {
    const val SWITCH_DP = "1"

    private fun Map<String, Any>.num(dp: String): Double? = (this[dp] as? Number)?.toDouble()

    fun inverter(dps: Map<String, Any>, nowMs: Long): InverterReading? {
        val acV = dps.num("104") ?: return null
        val acA = dps.num("105") ?: return null
        val inputs = listOf("114" to "115", "117" to "118").mapNotNull { (v, a) ->
            val volts = dps.num(v) ?: return@mapNotNull null
            val amps = dps.num(a) ?: return@mapNotNull null
            PvInput(volts / 100, amps / 100)
        }
        return InverterReading(
            inputs = inputs,
            acVolts = acV / 100,
            acAmps = acA / 100,
            hz = dps.num("116")?.toInt() ?: 0,
            running = dps["6"] as? Boolean ?: true,
            atMs = nowMs,
        )
    }

    fun switch(dps: Map<String, Any>, nowMs: Long): SwitchReading? =
        (dps[SWITCH_DP] as? Boolean)?.let { SwitchReading(it, nowMs) }
}
