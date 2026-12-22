package com.audun.solar.ui

import java.util.Calendar
import java.util.TimeZone

/** Sunrise times and the rule that swaps the solar inputs for the moon overnight. */
object Sun {
    /** Sunrise and sunset of one day, in epoch milliseconds. */
    data class Day(val riseMs: Long, val setMs: Long)

    /** Once the moon is up, the panels must produce this much before sunrise to bring the bars back. */
    const val WAKE_W = 10

    private const val J2000 = 2451545.0
    private const val UNIX_EPOCH_JD = 2440587.5
    private const val DAY_MS = 86_400_000.0

    /**
     * Sunrise and sunset of the day whose civil noon is [noonMs], at [lat]/[lon] in degrees
     * (north and east positive). Null when the sun does not rise or set that day (polar regions).
     * The standard "sunrise equation"; good to a minute or two.
     */
    fun day(noonMs: Long, lat: Double, lon: Double): Day? {
        val n = Math.round(noonMs / DAY_MS + UNIX_EPOCH_JD - J2000 + lon / 360.0)
        val meanNoon = n - lon / 360.0
        val m = Math.toRadians((357.5291 + 0.98560028 * meanNoon) % 360.0)
        val center = 1.9148 * Math.sin(m) + 0.02 * Math.sin(2 * m) + 0.0003 * Math.sin(3 * m)
        val lambda = Math.toRadians((Math.toDegrees(m) + center + 180.0 + 102.9372) % 360.0)
        val transit = J2000 + meanNoon + 0.0053 * Math.sin(m) - 0.0069 * Math.sin(2 * lambda)
        val sinDec = Math.sin(lambda) * Math.sin(Math.toRadians(23.4397))
        val cosDec = Math.cos(Math.asin(sinDec))
        val phi = Math.toRadians(lat)
        // -0.833°: refraction plus the sun's radius, so the upper edge is on the horizon.
        val cosHour = (Math.sin(Math.toRadians(-0.833)) - Math.sin(phi) * sinDec) / (Math.cos(phi) * cosDec)
        if (cosHour < -1 || cosHour > 1) return null
        val hour = Math.toDegrees(Math.acos(cosHour)) / 360.0
        fun ms(jd: Double) = Math.round((jd - UNIX_EPOCH_JD) * DAY_MS)
        return Day(ms(transit - hour), ms(transit + hour))
    }

    /** Sunrise and sunset of the local calendar day that contains [nowMs]. */
    fun today(nowMs: Long, lat: Double, lon: Double, tz: TimeZone = TimeZone.getDefault()): Day? =
        day(localNoon(nowMs, tz), lat, lon)

    /** The next sunrise after [nowMs]: today's if it is still to come, otherwise tomorrow's. */
    fun nextSunrise(nowMs: Long, lat: Double, lon: Double, tz: TimeZone = TimeZone.getDefault()): Long? {
        val noon = localNoon(nowMs, tz)
        val today = day(noon, lat, lon) ?: return null
        return if (nowMs < today.riseMs) today.riseMs else day(noon + DAY_MS.toLong(), lat, lon)?.riseMs
    }

    /**
     * Whether the panels are done for the day, so the moon replaces the solar inputs.
     *
     * The moon comes up when production reaches zero in the afternoon or at night, and stays
     * through the odd watt at dusk. From sunrise until the middle of the day the bars always
     * show. On a day without sunrise ([today] null) only production decides.
     *
     * @param was the previous answer
     * @param producingW total of the panel inputs, or null when the battery unit does not answer
     */
    fun asleep(was: Boolean, producingW: Int?, nowMs: Long, today: Day?): Boolean {
        if (today != null && nowMs >= today.riseMs && nowMs < (today.riseMs + today.setMs) / 2) return false
        return when {
            producingW == null -> was
            producingW <= 0 -> true
            producingW >= WAKE_W -> false
            else -> was
        }
    }

    private fun localNoon(nowMs: Long, tz: TimeZone): Long = Calendar.getInstance(tz).apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
