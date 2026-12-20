package com.audun.solar.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Calendar

/** Everything the History page shows for one day. Times are seconds since local midnight. */
class DayHistory(
    val dayStartMs: Long,
    val t: IntArray,
    val solar: FloatArray,
    val house: FloatArray,
    val grid: FloatArray,
    val soc: FloatArray,
    val solarWh: Double,
    val houseWh: Double,
    val importWh: Double,
    val exportWh: Double,
)

/**
 * Minute samples (kept for [KEEP_DAYS]) and per-day energy totals (kept for good).
 * Plain SQLite with statements Android 5 understands.
 */
class HistoryDb(context: Context) : SQLiteOpenHelper(context, "history.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE samples (ts INTEGER PRIMARY KEY, solar REAL, house REAL, grid REAL, soc INTEGER)")
        db.execSQL("CREATE TABLE days (day INTEGER PRIMARY KEY, solar_wh REAL, house_wh REAL, import_wh REAL, export_wh REAL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Synchronized
    fun add(row: MinuteRow) {
        val db = writableDatabase
        val day = dayStartMs(row.minuteStartSec * 1000) / 1000
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO samples (ts, solar, house, grid, soc) VALUES (?,?,?,?,?)",
                arrayOf<Any>(row.minuteStartSec, row.solarW, row.houseW, row.gridW, row.socPct),
            )
            db.execSQL("INSERT OR IGNORE INTO days (day, solar_wh, house_wh, import_wh, export_wh) VALUES (?,0,0,0,0)", arrayOf<Any>(day))
            db.execSQL(
                "UPDATE days SET solar_wh = solar_wh + ?, house_wh = house_wh + ?, import_wh = import_wh + ?, export_wh = export_wh + ? WHERE day = ?",
                arrayOf<Any>(row.solarWh, row.houseWh, row.importWh, row.exportWh, day),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun prune(nowMs: Long) {
        writableDatabase.execSQL("DELETE FROM samples WHERE ts < ?", arrayOf<Any>(nowMs / 1000 - KEEP_DAYS * 86_400L))
    }

    @Synchronized
    fun loadDay(dayStartMs: Long): DayHistory {
        val db = readableDatabase
        val start = dayStartMs / 1000
        val end = nextDayStartMs(dayStartMs) / 1000
        val t = ArrayList<Int>()
        val cols = Array(4) { ArrayList<Float>() }
        db.rawQuery(
            "SELECT ts, solar, house, grid, soc FROM samples WHERE ts >= ? AND ts < ? ORDER BY ts",
            arrayOf(start.toString(), end.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                t += (c.getLong(0) - start).toInt()
                for (i in 0..3) cols[i] += c.getFloat(i + 1)
            }
        }
        var totals = DoubleArray(4)
        db.rawQuery("SELECT solar_wh, house_wh, import_wh, export_wh FROM days WHERE day = ?", arrayOf(start.toString())).use { c ->
            if (c.moveToFirst()) totals = DoubleArray(4) { c.getDouble(it) }
        }
        return DayHistory(
            dayStartMs, t.toIntArray(), cols[0].toFloatArray(), cols[1].toFloatArray(), cols[2].toFloatArray(), cols[3].toFloatArray(),
            totals[0], totals[1], totals[2], totals[3],
        )
    }

    companion object {
        const val KEEP_DAYS = 60

        /** Local midnight of the day containing [ms]. */
        fun dayStartMs(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** Local midnight [days] after (or before) the given one; survives daylight-saving changes. */
        fun shiftDay(dayStartMs: Long, days: Int): Long = Calendar.getInstance().apply {
            timeInMillis = dayStartMs
            add(Calendar.DAY_OF_YEAR, days)
        }.timeInMillis

        fun nextDayStartMs(dayStartMs: Long) = shiftDay(dayStartMs, 1)
    }
}
