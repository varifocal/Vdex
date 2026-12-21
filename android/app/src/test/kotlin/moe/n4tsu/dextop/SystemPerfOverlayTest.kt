package moe.n4tsu.dextop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemPerfOverlayTest {
    @Test
    fun parsesProcStatAndComputesCpuDeltaPercent() {
        val s1 = PerfMetricParser.parseProcStat("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 50 0 50 400 0 0 0 0 0 0")
        val s2 = PerfMetricParser.parseProcStat("cpu  150 0 150 850 0 0 0 0 0 0\ncpu0 75 0 75 425 0 0 0 0 0 0")
        assertEquals(66, PerfMetricParser.cpuUsagePercent(s1, s2))
    }

    @Test
    fun parsesAdrenoGpuBusy() {
        assertEquals(25, PerfMetricParser.parseAdrenoGpuBusy("   25000   100000\n"))
        assertEquals(0, PerfMetricParser.parseAdrenoGpuBusy("0 50000"))
        assertNull(PerfMetricParser.parseAdrenoGpuBusy("0 0"))
        assertNull(PerfMetricParser.parseAdrenoGpuBusy(null))
    }

    @Test
    fun parsesThermalTempAndPicksSocZone() {
        assertEquals(43, PerfMetricParser.parseThermalTempCelsius("42600"))
        assertEquals(51, PerfMetricParser.parseThermalTempCelsius("51"))
        assertNull(PerfMetricParser.parseThermalTempCelsius("-1000"))
        assertNull(PerfMetricParser.parseThermalTempCelsius("5000"))

        val zones = listOf(
            "battery" to "34000",
            "skin-therm" to "39000",
            "cpuss-0-usr" to "48200",
            "gpuss-0-usr" to "45000",
        )
        assertEquals(48, PerfMetricParser.pickSocTempCelsius(zones))

        val paths = listOf(
            Triple("/sys/class/thermal/thermal_zone0/temp", "battery", "34000"),
            Triple("/sys/class/thermal/thermal_zone4/temp", "cpuss-0-usr", "48200"),
        )
        assertEquals("/sys/class/thermal/thermal_zone4/temp", PerfMetricParser.pickSocZonePath(paths))
    }
}
