package com.audun.solar.history

import android.util.Log
import com.audun.solar.model.PlantState

/** Feeds live readings into the history database. Called from the polling thread only. */
class Recorder(private val db: HistoryDb) {
    private val minutes = MinuteAccumulator()
    private var lastPruneDay = 0L

    fun record(state: PlantState, nowMs: Long) {
        // Without both the battery unit and the meter there is no house figure worth storing.
        val house = state.houseW(nowMs) ?: return
        val solar = state.solarW(nowMs) ?: return
        val grid = state.freshMeter(nowMs)?.gridW ?: return
        val soc = state.freshBattery(nowMs)?.socPct ?: return
        val row = minutes.add(nowMs, solar, house, grid, soc) ?: return
        try {
            db.add(row)
            val day = nowMs / 86_400_000
            if (day != lastPruneDay) {
                lastPruneDay = day
                db.prune(nowMs)
            }
        } catch (e: Exception) {
            Log.w("Audun", "history: $e")
        }
    }
}
