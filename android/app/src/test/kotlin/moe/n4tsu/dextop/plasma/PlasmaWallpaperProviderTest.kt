package moe.n4tsu.dextop.plasma

import kotlin.test.Test
import kotlin.test.assertEquals

class PlasmaWallpaperProviderTest {
    @Test
    fun computeInSampleSizeDownsamplesLargeWallpapersByPowerOfTwo() {
        assertEquals(1, PlasmaWallpaperProvider.computeInSampleSize(1280, 720, 1280, 720))
        assertEquals(1, PlasmaWallpaperProvider.computeInSampleSize(1600, 999, 1280, 720))
        assertEquals(2, PlasmaWallpaperProvider.computeInSampleSize(3840, 2160, 1280, 720))
        assertEquals(4, PlasmaWallpaperProvider.computeInSampleSize(7680, 4320, 1280, 720))
        assertEquals(1, PlasmaWallpaperProvider.computeInSampleSize(0, 0, 1280, 720))
    }
}
