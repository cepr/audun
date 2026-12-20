package com.audun.solar.ui

import java.util.Calendar

/** Rules that make the dashboard behave as an always-on wall display. */
object WallDisplay {
    const val NIGHT_START_HOUR = 22
    const val NIGHT_END_HOUR = 7
    /** After a touch at night the screen stays at full brightness this long. */
    const val WAKE_MS = 30_000L
    private const val SHIFT_PERIOD_MS = 3 * 60_000L

    /** True between 22:00 and 07:00 local time. */
    fun isNight(nowMs: Long): Boolean {
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        return hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR
    }

    fun isDimmed(nowMs: Long, lastTouchMs: Long) = isNight(nowMs) && nowMs - lastTouchMs > WAKE_MS

    /**
     * Burn-in protection: every few minutes the whole picture moves to the next of
     * eight positions around a small circle, so no pixel shows the same thing all day.
     * Returns the (x, y) offset as fractions of [radius].
     */
    fun shift(nowMs: Long, radius: Float): Pair<Float, Float> {
        val step = (nowMs / SHIFT_PERIOD_MS % 8).toInt()
        val angle = step * Math.PI / 4
        return (Math.cos(angle) * radius).toFloat() to (Math.sin(angle) * radius).toFloat()
    }
}
