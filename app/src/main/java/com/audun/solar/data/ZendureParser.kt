package com.audun.solar.data

import com.audun.solar.model.BatteryReading
import com.audun.solar.model.MeterReading
import com.audun.solar.model.Pack
import org.json.JSONObject

/** Parses the `/properties/report` JSON of the Zendure devices. */
object ZendureParser {

    fun isBattery(json: JSONObject) = json.has("properties") && json.optJSONObject("properties")?.has("electricLevel") == true
    fun isMeter(json: JSONObject) = json.has("total_power")

    fun meter(json: JSONObject, nowMs: Long) = MeterReading(json.getInt("total_power"), nowMs)

    fun battery(json: JSONObject, nowMs: Long): BatteryReading {
        val p = json.getJSONObject("properties")
        val pv = (1..6).mapNotNull { i -> if (p.has("solarPower$i")) p.getInt("solarPower$i") else null }
        val packs = ArrayList<Pack>()
        json.optJSONArray("packData")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                packs += Pack(
                    socPct = o.optInt("socLevel"),
                    tempC = deciKelvinToC(o.optInt("maxTemp")),
                    voltage = o.optInt("totalVol") / 100.0,
                    cellMinV = o.optInt("minVol") / 100.0,
                    cellMaxV = o.optInt("maxVol") / 100.0,
                )
            }
        }
        val remain = p.optInt("remainOutTime", NO_REMAIN)
        return BatteryReading(
            product = json.optString("product"),
            solarW = p.optInt("solarInputPower"),
            pvW = pv,
            socPct = p.getInt("electricLevel"),
            // Named from the unit's point of view: "output to pack" charges it,
            // "input from pack" discharges it.
            chargeW = p.optInt("outputPackPower"),
            dischargeW = p.optInt("packInputPower"),
            toHomeW = p.optInt("outputHomePower"),
            fromGridW = p.optInt("gridInputPower"),
            remainMin = remain.takeIf { it in 1 until NO_REMAIN },
            minSocPct = p.optInt("minSoc") / 10.0,
            unitTempC = deciKelvinToC(p.optInt("hyperTmp")),
            packs = packs,
            fault = p.optInt("is_error") != 0 || p.optInt("faultLevel") != 0,
            rssi = p.optInt("rssi"),
            atMs = nowMs,
        )
    }

    /** The devices report temperatures in tenths of a kelvin. */
    fun deciKelvinToC(v: Int) = (v - 2731) / 10.0

    /** 59940 minutes (999 h) is what the unit sends when no estimate applies. */
    private const val NO_REMAIN = 59940
}
