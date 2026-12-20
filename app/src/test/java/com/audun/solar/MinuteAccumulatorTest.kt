package com.audun.solar

import com.audun.solar.history.MinuteAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MinuteAccumulatorTest {
    private val t0 = 1_000_000L * 60_000 // an exact minute boundary

    @Test fun oneSteadyMinuteGivesAverageAndEnergy() {
        val acc = MinuteAccumulator()
        for (i in 0 until 12) assertNull(acc.add(t0 + i * 5000L, 600, 1200, 600, 40))
        val row = acc.add(t0 + 60_000, 0, 0, 0, 41)!!
        assertEquals(t0 / 1000, row.minuteStartSec)
        assertEquals(600f, row.solarW, 0.01f)
        assertEquals(40, row.socPct)
        // 600 W for 60 s = 10 Wh; 1200 W = 20 Wh
        assertEquals(10.0, row.solarWh, 0.001)
        assertEquals(20.0, row.houseWh, 0.001)
        assertEquals(10.0, row.importWh, 0.001)
        assertEquals(0.0, row.exportWh, 0.001)
    }

    @Test fun exportIsCountedSeparately() {
        val acc = MinuteAccumulator()
        for (i in 0 until 12) acc.add(t0 + i * 5000L, 900, 300, -600, 80)
        val row = acc.add(t0 + 60_000, 0, 0, 0, 80)!!
        assertEquals(-600f, row.gridW, 0.01f)
        assertEquals(0.0, row.importWh, 0.001)
        assertEquals(10.0, row.exportWh, 0.001)
    }

    @Test fun aPauseInPollingAddsNoInventedEnergy() {
        val acc = MinuteAccumulator()
        acc.add(t0, 3600, 3600, 3600, 50)
        // next reading an hour later: counts for 15 s at most, not for the hour
        val row = acc.add(t0 + 3_600_000, 3600, 3600, 3600, 50)!!
        assertEquals(5.0, row.solarWh, 0.001)
        val next = acc.add(t0 + 3_660_000, 0, 0, 0, 50)!!
        assertEquals(15.0, next.solarWh, 0.001)
    }
}
