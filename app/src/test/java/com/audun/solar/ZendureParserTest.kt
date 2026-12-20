package com.audun.solar

import com.audun.solar.data.ZendureParser
import com.audun.solar.model.PlantState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZendureParserTest {
    // Trimmed from a real /properties/report of the SolarFlow 2400 Pro.
    private val batteryJson = JSONObject(
        """{"product":"solarFlow2400Pro","properties":{"packInputPower":0,"outputPackPower":0,
        "outputHomePower":146,"remainOutTime":59940,"electricLevel":31,"gridInputPower":0,
        "solarInputPower":146,"solarPower1":34,"solarPower2":36,"solarPower3":38,"solarPower4":37,
        "hyperTmp":2961,"faultLevel":0,"minSoc":330,"rssi":-61,"is_error":0},
        "packData":[{"socLevel":31,"maxTemp":2851,"totalVol":4890,"maxVol":326,"minVol":326}]}"""
    )
    private val meterJson = JSONObject("""{"deviceId":"x","a_aprt_power":0,"b_aprt_power":0,"c_aprt_power":1708,"total_power":1708}""")

    @Test fun parsesBattery() {
        assertTrue(ZendureParser.isBattery(batteryJson))
        assertFalse(ZendureParser.isMeter(batteryJson))
        val b = ZendureParser.battery(batteryJson, 1000)
        assertEquals(146, b.solarW)
        assertEquals(listOf(34, 36, 38, 37), b.pvW)
        assertEquals(31, b.socPct)
        assertEquals(33.0, b.minSocPct, 0.001)
        assertEquals(23.0, b.unitTempC, 0.001)
        assertEquals(12.0, b.packs[0].tempC, 0.001)
        assertEquals(48.9, b.packs[0].voltage, 0.001)
        assertNull(b.remainMin)
        assertFalse(b.fault)
    }

    @Test fun parsesMeter() {
        assertTrue(ZendureParser.isMeter(meterJson))
        assertEquals(1708, ZendureParser.meter(meterJson, 1000).gridW)
    }

    @Test fun houseIsGridPlusBatteryOutput() {
        val s = PlantState(ZendureParser.battery(batteryJson, 1000), ZendureParser.meter(meterJson, 1000))
        assertEquals(1854, s.houseW(2000))
    }

    @Test fun staleReadingsGiveNoHouseValue() {
        val s = PlantState(ZendureParser.battery(batteryJson, 1000), ZendureParser.meter(meterJson, 1000))
        assertNull(s.houseW(1000 + PlantState.STALE_MS))
    }
}
