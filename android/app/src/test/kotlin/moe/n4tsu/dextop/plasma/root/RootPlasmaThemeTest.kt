package moe.n4tsu.dextop.plasma.root

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RootPlasmaThemeTest {
    @Test
    fun adaptiveMetricsScaleAcrossPhoneTabletAndDesktopMonitor() {
        val phone = RootPlasmaTheme.adaptiveMetrics(widthDp = 412, heightDp = 915)
        assertTrue(phone.compact)
        assertEquals(3, phone.launcherColumns)
        assertTrue(phone.qsWidth <= 400.dp)

        val tablet = RootPlasmaTheme.adaptiveMetrics(widthDp = 800, heightDp = 500)
        assertFalse(tablet.compact)
        assertEquals(4, tablet.launcherColumns)
        assertEquals(396.dp, tablet.qsWidth)

        val monitor = RootPlasmaTheme.adaptiveMetrics(widthDp = 1280, heightDp = 720)
        assertFalse(monitor.compact)
        assertEquals(5, monitor.launcherColumns)
        assertEquals(420.dp, monitor.qsWidth)
    }

    @Test
    fun darkAndLightTokensProduceDistinctContrastingSurfaces() {
        val dark = RootPlasmaTheme.tokensFromScheme(darkColorScheme(), dark = true)
        val light = RootPlasmaTheme.tokensFromScheme(lightColorScheme(), dark = false)
        assertTrue(dark.dark)
        assertFalse(light.dark)
        assertNotEquals(dark.sheetBg, light.sheetBg)
        assertNotEquals(dark.textPrimary, dark.sheetBg)
        assertNotEquals(light.textPrimary, light.sheetBg)
    }
}
