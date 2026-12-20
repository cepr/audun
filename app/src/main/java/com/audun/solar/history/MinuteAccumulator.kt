package com.audun.solar.history

/** One stored minute: average powers, last battery level, and the energy that flowed. */
data class MinuteRow(
    val minuteStartSec: Long,
    val solarW: Float,
    val houseW: Float,
    val gridW: Float,
    val socPct: Int,
    val solarWh: Double,
    val houseWh: Double,
    val importWh: Double,
    val exportWh: Double,
)

/**
 * Turns the stream of ~5 s readings into one row per minute. Each reading counts for
 * the time since the previous one, capped so a pause in polling adds no made-up energy.
 */
class MinuteAccumulator {
    private var minute = -1L
    private var lastMs = 0L
    private var n = 0
    private var solarSum = 0.0
    private var houseSum = 0.0
    private var gridSum = 0.0
    private var soc = 0
    private var solarWs = 0.0
    private var houseWs = 0.0
    private var importWs = 0.0
    private var exportWs = 0.0

    /** Adds a reading; returns the previous minute's row when this reading starts a new minute. */
    fun add(nowMs: Long, solarW: Int, houseW: Int, gridW: Int, socPct: Int): MinuteRow? {
        val m = nowMs / 60_000
        val finished = if (m != minute) finish() else null
        minute = m
        val dt = if (lastMs == 0L) DEFAULT_DT_S else ((nowMs - lastMs) / 1000.0).coerceIn(0.0, MAX_DT_S)
        lastMs = nowMs
        n++
        solarSum += solarW
        houseSum += houseW
        gridSum += gridW
        soc = socPct
        solarWs += solarW * dt
        houseWs += houseW * dt
        if (gridW > 0) importWs += gridW * dt else exportWs += -gridW * dt
        return finished
    }

    private fun finish(): MinuteRow? {
        if (n == 0) return null
        val row = MinuteRow(
            minute * 60, (solarSum / n).toFloat(), (houseSum / n).toFloat(), (gridSum / n).toFloat(), soc,
            solarWs / 3600, houseWs / 3600, importWs / 3600, exportWs / 3600,
        )
        n = 0
        solarSum = 0.0; houseSum = 0.0; gridSum = 0.0
        solarWs = 0.0; houseWs = 0.0; importWs = 0.0; exportWs = 0.0
        return row
    }

    private companion object {
        const val DEFAULT_DT_S = 5.0
        const val MAX_DT_S = 15.0
    }
}
