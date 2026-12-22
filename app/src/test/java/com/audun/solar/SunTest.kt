package com.audun.solar

import com.audun.solar.ui.Sun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SunTest {
    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private val lat = 48.8566
    private val lon = 2.3522

    private fun at(month: Int, day: Int, hour: Int, minute: Int = 0) = Calendar.getInstance(paris).apply {
        clear()
        set(2026, month, day, hour, minute, 0)
    }.timeInMillis

    private fun assertWithin(expectedMs: Long, actualMs: Long, minutes: Int) =
        assertTrue("off by ${(actualMs - expectedMs) / 60_000} min", Math.abs(actualMs - expectedMs) <= minutes * 60_000L)

    // Expected times from published almanacs for Paris.
    @Test fun winterSolsticeInParis() {
        val d = Sun.today(at(Calendar.DECEMBER, 21, 15), lat, lon, paris)!!
        assertWithin(at(Calendar.DECEMBER, 21, 8, 41), d.riseMs, 3)
        assertWithin(at(Calendar.DECEMBER, 21, 16, 56), d.setMs, 3)
    }

    @Test fun summerSolsticeInParis() {
        val d = Sun.today(at(Calendar.JUNE, 21, 1), lat, lon, paris)!!
        assertWithin(at(Calendar.JUNE, 21, 5, 47), d.riseMs, 3)
        assertWithin(at(Calendar.JUNE, 21, 21, 58), d.setMs, 3)
    }

    @Test fun farWestOfGreenwichKeepsTheLocalDay() {
        val tz = TimeZone.getTimeZone("Pacific/Honolulu")
        val now = Calendar.getInstance(tz).apply { clear(); set(2026, Calendar.MARCH, 20, 23, 0, 0) }.timeInMillis
        val d = Sun.today(now, 21.3069, -157.8583, tz)!!
        val rise = Calendar.getInstance(tz).apply { timeInMillis = d.riseMs }
        assertEquals(20, rise.get(Calendar.DAY_OF_MONTH))
        assertEquals(6, rise.get(Calendar.HOUR_OF_DAY))
    }

    @Test fun noSunriseInThePolarNight() {
        assertNull(Sun.today(at(Calendar.DECEMBER, 21, 12), 78.22, 15.65, paris))
    }

    @Test fun nextSunriseIsTodayBeforeDawnAndTomorrowAfter() {
        val today = Sun.today(at(Calendar.DECEMBER, 21, 12), lat, lon, paris)!!.riseMs
        assertEquals(today, Sun.nextSunrise(at(Calendar.DECEMBER, 21, 3), lat, lon, paris))
        val next = Sun.nextSunrise(at(Calendar.DECEMBER, 21, 18), lat, lon, paris)!!
        assertWithin(today + 86_400_000L, next, 2)
    }

    @Test fun moonComesUpWhenProductionStopsAndLeavesAtSunrise() {
        val d = Sun.today(at(Calendar.DECEMBER, 21, 12), lat, lon, paris)!!
        // Afternoon: still producing, then nothing, then a stray watt at dusk.
        assertFalse(Sun.asleep(false, 40, at(Calendar.DECEMBER, 21, 16), d))
        assertTrue(Sun.asleep(false, 0, at(Calendar.DECEMBER, 21, 16, 30), d))
        assertTrue(Sun.asleep(true, 2, at(Calendar.DECEMBER, 21, 16, 31), d))
        assertFalse(Sun.asleep(true, 25, at(Calendar.DECEMBER, 21, 16, 32), d))
        // Night, including a WiFi drop.
        assertTrue(Sun.asleep(true, 0, at(Calendar.DECEMBER, 21, 23), d))
        assertTrue(Sun.asleep(true, null, at(Calendar.DECEMBER, 21, 23), d))
        assertTrue(Sun.asleep(false, 0, at(Calendar.DECEMBER, 21, 6), d))
        // From sunrise the bars are back, even with nothing produced yet.
        assertFalse(Sun.asleep(true, 0, d.riseMs, d))
        assertFalse(Sun.asleep(true, 0, at(Calendar.DECEMBER, 21, 11), d))
    }

    @Test fun withoutALocationOnlyProductionDecides() {
        val noon = at(Calendar.DECEMBER, 21, 12)
        assertTrue(Sun.asleep(false, 0, noon, null))
        assertTrue(Sun.asleep(true, 5, noon, null))
        assertFalse(Sun.asleep(true, 10, noon, null))
        assertFalse(Sun.asleep(false, null, noon, null))
    }
}
