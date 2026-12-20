package com.audun.solar

import com.audun.solar.data.tuya.TuyaParser
import com.audun.solar.model.BatteryReading
import com.audun.solar.model.MeterReading
import com.audun.solar.model.PlantState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TuyaParserTest {
    // Real data points of the SPD-800, taken while the Tuya app showed 35.34 W in / 32.62 W AC.
    private val dps = mapOf<String, Any>(
        "6" to true, "104" to 23300, "105" to 14, "114" to 3106, "115" to 53, "116" to 50, "117" to 2996, "118" to 63,
    )

    @Test fun inverterPowersMatchTuyaApp() {
        val r = TuyaParser.inverter(dps, 1000)!!
        assertEquals(35.34, r.dcW, 0.005)
        assertEquals(32.62, r.acW, 0.005)
        assertEquals(50, r.hz)
    }

    @Test fun switchState() {
        assertEquals(true, TuyaParser.switch(mapOf("1" to true, "9" to 0), 1000)!!.on)
        assertNull(TuyaParser.switch(mapOf("9" to 0), 1000))
    }

    @Test fun houseAndSolarIncludeInverter() {
        val battery = BatteryReading("x", 59, listOf(15, 14, 14, 14), 31, 0, 0, 59, 0, null, 33.0, 23.0, emptyList(), false, -60, 1000)
        val s = PlantState(battery = battery, meter = MeterReading(1000, 1000), inverter = TuyaParser.inverter(dps, 1000))
        assertEquals(59 + 35, s.solarW(2000))
        assertEquals(1000 + 59 + 33, s.houseW(2000))
        // An inverter that stopped answering (night) counts as zero rather than hiding the house value.
        assertEquals(1059, s.houseW(1000 + PlantState.STALE_MS - 1).let { s.copy(inverter = null).houseW(2000) })
    }
}
