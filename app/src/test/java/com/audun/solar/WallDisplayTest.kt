package com.audun.solar

import com.audun.solar.ui.WallDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class WallDisplayTest {
    private fun at(hour: Int, minute: Int = 0) = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 20, hour, minute, 0)
    }.timeInMillis

    @Test fun nightRunsFrom22To7() {
        assertTrue(WallDisplay.isNight(at(22)))
        assertTrue(WallDisplay.isNight(at(3)))
        assertTrue(WallDisplay.isNight(at(6, 59)))
        assertFalse(WallDisplay.isNight(at(7)))
        assertFalse(WallDisplay.isNight(at(21, 59)))
    }

    @Test fun aTouchLiftsTheDimmingForHalfAMinute() {
        val now = at(23)
        assertTrue(WallDisplay.isDimmed(now, lastTouchMs = 0))
        assertFalse(WallDisplay.isDimmed(now, lastTouchMs = now - 10_000))
        assertTrue(WallDisplay.isDimmed(now, lastTouchMs = now - 31_000))
        assertFalse(WallDisplay.isDimmed(at(12), lastTouchMs = 0))
    }

    @Test fun shiftVisitsEightPositionsWithinTheRadius() {
        val seen = HashSet<Pair<Int, Int>>()
        for (i in 0 until 8) {
            val (x, y) = WallDisplay.shift(i * 180_000L, 6f)
            assertEquals(6.0, Math.hypot(x.toDouble(), y.toDouble()), 0.001)
            seen += Math.round(x) to Math.round(y)
        }
        assertEquals(8, seen.size)
        assertEquals(WallDisplay.shift(0, 6f), WallDisplay.shift(8 * 180_000L, 6f))
    }
}
