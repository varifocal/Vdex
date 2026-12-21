package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlasmaPerformanceModeTest {
    @Test
    fun parsesAllThreeModesAndDefaultsToEyeCandy() {
        assertEquals(PlasmaPerformanceMode.EYECANDY, PlasmaPerformanceMode.fromKey(null))
        assertEquals(PlasmaPerformanceMode.EYECANDY, PlasmaPerformanceMode.fromKey("eyecandy"))
        assertEquals(PlasmaPerformanceMode.NORMAL, PlasmaPerformanceMode.fromKey("normal"))
        assertEquals(PlasmaPerformanceMode.PERFORMANCE, PlasmaPerformanceMode.fromKey("performance"))
        assertEquals(PlasmaPerformanceMode.EYECANDY, PlasmaPerformanceMode.fromKey("unknown"))
    }

    @Test
    fun normalAndPerformanceDisableExpressiveDuration() {
        val eyecandy = PlasmaSettings(performanceMode = PlasmaPerformanceMode.EYECANDY, animationSpeed = 1f)
        val normal = PlasmaSettings(performanceMode = PlasmaPerformanceMode.NORMAL, animationSpeed = 1f)
        val perf = PlasmaSettings(performanceMode = PlasmaPerformanceMode.PERFORMANCE, animationSpeed = 1f)

        assertTrue(eyecandy.duration(200L) > 0L)
        assertEquals(0L, normal.duration(200L))
        assertEquals(0L, perf.duration(200L))
        assertTrue(eyecandy.performanceMode.expressiveMotion)
        assertFalse(normal.performanceMode.expressiveMotion)
        assertTrue(perf.performanceMode.nativeCompositing)
    }
}
