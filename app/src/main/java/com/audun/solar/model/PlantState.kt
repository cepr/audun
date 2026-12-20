package com.audun.solar.model

/** One battery pack attached to the SolarFlow unit. */
data class Pack(
    val socPct: Int,
    val tempC: Double,
    val voltage: Double,
    val cellMinV: Double,
    val cellMaxV: Double,
)

/** A reading of the Zendure SolarFlow unit. All powers in watts. */
data class BatteryReading(
    val product: String,
    val solarW: Int,
    val pvW: List<Int>,
    val socPct: Int,
    /** Power flowing into the battery pack. */
    val chargeW: Int,
    /** Power drawn from the battery pack. */
    val dischargeW: Int,
    /** AC power the unit delivers to the house. */
    val toHomeW: Int,
    /** AC power the unit draws from the house wiring (grid charging). */
    val fromGridW: Int,
    /** Minutes of discharge left, or null when the unit reports none. */
    val remainMin: Int?,
    val minSocPct: Double,
    val unitTempC: Double,
    val packs: List<Pack>,
    val fault: Boolean,
    val rssi: Int,
    val atMs: Long,
)

/** A reading of the 1CT-S meter at the grid connection. Positive = importing. */
data class MeterReading(val gridW: Int, val atMs: Long)

/** One DC input of the micro inverter. */
data class PvInput(val volts: Double, val amps: Double) {
    val watts get() = volts * amps
}

/** A reading of the SPD-800 micro inverter. */
data class InverterReading(
    val inputs: List<PvInput>,
    val acVolts: Double,
    val acAmps: Double,
    val hz: Int,
    val running: Boolean,
    val atMs: Long,
) {
    val dcW get() = inputs.sumOf { it.watts }
    val acW get() = acVolts * acAmps
}

/** State of the water heater's smart switch. */
data class SwitchReading(val on: Boolean, val atMs: Long)

data class PlantState(
    val battery: BatteryReading? = null,
    val meter: MeterReading? = null,
    val batteryIp: String? = null,
    val meterIp: String? = null,
    val searching: Boolean = false,
    val inverter: InverterReading? = null,
    val heater: SwitchReading? = null,
    val inverterConfigured: Boolean = false,
    val heaterConfigured: Boolean = false,
    /** The state a switch command in flight is trying to reach, or null. */
    val heaterTarget: Boolean? = null,
) {
    fun freshBattery(nowMs: Long) = battery?.takeIf { nowMs - it.atMs < STALE_MS }
    fun freshMeter(nowMs: Long) = meter?.takeIf { nowMs - it.atMs < STALE_MS }
    fun freshInverter(nowMs: Long) = inverter?.takeIf { nowMs - it.atMs < STALE_MS }
    fun freshHeater(nowMs: Long) = heater?.takeIf { nowMs - it.atMs < STALE_MS }

    /** DC power from all panels: battery unit plus micro inverter. */
    fun solarW(nowMs: Long): Int? {
        val b = freshBattery(nowMs) ?: return null
        return b.solarW + Math.round(freshInverter(nowMs)?.dcW ?: 0.0).toInt()
    }

    /**
     * House consumption. The clamp sits at the grid connection, so everything the
     * battery unit and the micro inverter feed in adds to the grid reading, and what
     * the battery unit draws subtracts. The micro inverter powers down without sun,
     * so when it does not answer it is counted as producing nothing.
     */
    fun houseW(nowMs: Long): Int? {
        val m = freshMeter(nowMs) ?: return null
        val b = freshBattery(nowMs) ?: return null
        val inv = Math.round(freshInverter(nowMs)?.acW ?: 0.0).toInt()
        return (m.gridW + b.toHomeW - b.fromGridW + inv).coerceAtLeast(0)
    }

    companion object {
        const val STALE_MS = 20_000L
    }
}
