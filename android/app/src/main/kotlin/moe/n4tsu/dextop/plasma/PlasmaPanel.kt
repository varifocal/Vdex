package moe.n4tsu.dextop.plasma

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Panel model contract shared between CompositedWindowShell and BookUi. */
internal interface PanelHost {
    val palette: PlasmaPalette
    val settings: PlasmaSettings
    fun panelEntries(): List<PanelTask>
    fun currentDesktop(): Int
    fun desktopCount(): Int
    fun pagerWindows(desktop: Int): List<Pair<Rect, Boolean>>
    fun displaySize(): Pair<Int, Int>
    fun tray(): TrayState
    fun onLauncherClicked(anchor: RectF)
    fun onTaskClicked(entry: PanelTask, anchor: RectF)
    fun onTaskMiddleClicked(entry: PanelTask)
    fun onTaskContextMenu(entry: PanelTask, anchor: RectF)
    fun onTaskHover(entry: PanelTask?, anchor: RectF?)
    fun onDesktopClicked(index: Int)
    fun onDesktopScroll(delta: Int)
    fun onTrayClicked(item: TrayItem, anchor: RectF)
    fun onClockClicked(anchor: RectF)
    fun onShowDesktopClicked()
    fun onPanelContextMenu(rawX: Float, rawY: Float)
    fun taskWindowPreviews(packageName: String): List<Pair<ManagedWindow, android.graphics.Bitmap?>> = emptyList()
    fun onPreviewWindowClicked(window: ManagedWindow) {}
    fun onPreviewWindowClosed(window: ManagedWindow) {}
}

/** A task-manager slot: a pinned launcher, a running app, or both. */
internal data class PanelTask(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val windows: List<ManagedWindow>,
    val pinned: Boolean,
    val active: Boolean,
    val attention: Boolean = false,
)

internal enum class TrayItem { EXPAND, VOLUME, NETWORK, CELLULAR, BATTERY, NOTIFICATIONS }

internal data class TrayState(
    val volume: Float,
    val muted: Boolean,
    val battery: Float,
    val charging: Boolean,
    val networkConnected: Boolean,
    /** Glyph for the network tray icon (Wi-Fi, mobile, Ethernet, airplane mode…). */
    val networkGlyph: Glyph = Glyph.NETWORK,
    /** Signal level for [networkGlyph], 0..1. */
    val networkLevel: Float = 1f,
    val batterySaver: Boolean = false,
    /** Shows the mobile antenna next to the network icon while a SIM is inserted. */
    val cellularVisible: Boolean = false,
    val cellularLevel: Float = 0f,
    val cellularNoService: Boolean = false,
    val cellularType: String? = null,
    /** The active connection is Wi-Fi (networkGlyph alone also shows Wi-Fi state beside a SIM). */
    val wifiConnected: Boolean = false,
    /** Shows the charge in percent under the battery icon. */
    val batteryPercentVisible: Boolean = true,
)
