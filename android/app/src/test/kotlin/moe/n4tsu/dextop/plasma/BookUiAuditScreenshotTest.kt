@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.plasma

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xxhdpi")
class BookUiAuditScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var outDir: File

    @Before
    fun setUp() {
        assumeTrue("Set -Dvdex.ui.audit=true to render UI audit PNGs", System.getProperty("vdex.ui.audit") == "true")
        context = ApplicationProvider.getApplicationContext()
        outDir = File("build/ui-audit").apply { mkdirs() }
    }

    private fun fakeHost(): BookHost = object : BookHost {
        override val controls = PlasmaSystemControls(context) { null }
        override fun background(work: () -> Unit) {}
        override fun openBookSettings(page: String?) {}
        override fun openWidgetGallery() {}
        override fun openSystemSettings(intent: Intent) {}
        override fun closePanel() {}
        override fun launch(packageName: String) {}
        override fun leave(action: LeaveAction) {}
        override fun settings(): PlasmaSettings = PlasmaSettings(colorScheme = "dark")
        override fun applySettings(next: PlasmaSettings) {}
        override fun refreshTray() {}
        override fun apps(): List<PlasmaApp> = emptyList()
        override fun appInfo(packageName: String) {}
        override fun pinnedApps(): List<PanelTask> = emptyList()
        override fun isPinned(packageName: String): Boolean = false
        override fun setPinned(packageName: String, pinned: Boolean) {}
        override fun openNotification(item: DextopNotification) {}
        override fun dismissNotification(item: DextopNotification) {}
    }

    private fun sampleNotifications(): List<DextopNotification> {
        val now = System.currentTimeMillis()
        return listOf(
            DextopNotification(
                key = "n1", linux = false, app = "Messages", title = "Alex",
                text = "Are you hopping on after this match? Ready when you are!",
                time = now - 120_000L, icon = null, owner = "com.google.android.apps.messaging", clearable = true,
            ),
            DextopNotification(
                key = "n2", linux = false, app = "Vdex", title = "Vdex Book desktop active",
                text = "1920x1200 @ 90 Hz · Direct capture ready",
                time = now - 600_000L, icon = null, owner = "com.varifocal.vdex", clearable = false, isOngoing = true,
            ),
            DextopNotification(
                key = "n3", linux = false, app = "GitHub", title = "Build APKs succeeded",
                text = "optimize/main · 3 artifacts uploaded",
                time = now - 900_000L, icon = null, owner = "com.github.android", clearable = true, isSilent = true,
            ),
        )
    }

    private fun renderPng(name: String, dark: Boolean = true, content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialExpressiveTheme(
                colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
                motionScheme = MotionScheme.expressive(),
            ) {
                Box(
                    Modifier
                        .background(if (dark) Color(0xFF0E1116) else Color(0xFFE7ECF2))
                        .padding(24.dp),
                ) {
                    content()
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(600L)
        composeRule.runOnIdle {
            val decor = composeRule.activity.window.decorView
            val contentView = decor.findViewById<View>(android.R.id.content) ?: decor
            val w = contentView.width.coerceAtLeast(1)
            val h = contentView.height.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            contentView.draw(canvas)
            File(outDir, name).outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
        }
    }

    @Test
    fun renderQsSplitDark() {
        BookLive.media = PlasmaSystemControls.MediaInfo(
            title = "Starboy", artist = "The Weeknd", playing = true,
            packageName = "com.spotify.music", positionMs = 74_000L, durationMs = 230_000L, outputName = "Tab A9+ Speakers",
        )
        val panels = BookPanels(context, fakeHost())
        renderPng("book_01_qs_split_dark.png", dark = true) {
            panels.QuickSettings(sampleNotifications())
        }
    }

    @Test
    fun renderQsSplitLight() {
        BookLive.media = PlasmaSystemControls.MediaInfo(
            title = "Starboy", artist = "The Weeknd", playing = true,
            packageName = "com.spotify.music", positionMs = 74_000L, durationMs = 230_000L, outputName = "Tab A9+ Speakers",
        )
        val panels = BookPanels(context, fakeHost())
        renderPng("book_02_qs_split_light.png", dark = false) {
            panels.QuickSettings(sampleNotifications())
        }
    }

    @Test
    fun renderQsPowerDark() {
        val panels = BookPanels(context, fakeHost())
        panels.loadQuickSettings("power")
        renderPng("book_03_qs_power_dark.png", dark = true) {
            panels.QuickSettings(sampleNotifications())
        }
    }

    @Test
    fun renderQsEditDark() {
        val panels = BookPanels(context, fakeHost())
        panels.loadQuickSettings("edit")
        renderPng("book_04_qs_edit_dark.png", dark = true) {
            panels.QuickSettings(sampleNotifications())
        }
    }

    @Test
    fun renderCalendarDark() {
        val panels = BookPanels(context, fakeHost())
        renderPng("book_05_calendar_dark.png", dark = true) {
            panels.CalendarPanel()
        }
    }

    @Test
    fun renderMediaDark() {
        BookLive.media = PlasmaSystemControls.MediaInfo(
            title = "Blinding Lights", artist = "The Weeknd", playing = true,
            packageName = "com.spotify.music", positionMs = 90_000L, durationMs = 200_000L,
        )
        val panels = BookPanels(context, fakeHost())
        renderPng("book_06_media_dark.png", dark = true) {
            panels.MediaPanel()
        }
    }

    @Test
    fun renderBookSettingsWindowsDark() {
        val widgets = BookAppWidgets(context, displayId = 0, log = {})
        val settingsContent = BookSettingsContent(context, fakeHost(), widgets) {}
        settingsContent.page = "windows"
        renderPng("book_07_settings_windows_dark.png", dark = true) {
            settingsContent.Content()
        }
    }

    @Test
    fun renderTaskbarMenuDark() {
        val panels = BookPanels(context, fakeHost())
        renderPng("book_08_taskbar_menu_dark.png", dark = true) {
            panels.TaskbarMenu(
                alwaysShow = true,
                floating = true,
                compact = false,
                showLabels = true,
                onToggleAlwaysShow = {},
            )
        }
    }

    @Test
    fun renderQsBluetoothDark() {
        val panels = BookPanels(context, fakeHost())
        panels.loadQuickSettings("bluetooth")
        renderPng("book_09_qs_bluetooth_dark.png", dark = true) {
            panels.QuickSettings(sampleNotifications())
        }
    }
}
