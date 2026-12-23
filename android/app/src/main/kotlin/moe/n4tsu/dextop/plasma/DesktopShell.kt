package moe.n4tsu.dextop.plasma

import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.view.View
import java.util.concurrent.ExecutorService

/** A Vdex-owned desktop shell running on the virtual display (Vdex Book or Auto). */
internal interface DesktopShell {
    interface Host {
        fun privilegedService(name: String, interfaceName: String): Any
        fun privilegedExecute(vararg arguments: String): Boolean
        /** Runs a privileged command and waits; returns its output, or null on failure. */
        fun privilegedCommand(vararg arguments: String): String? = null
        /** Starts the desktop layer while the display still accepts HOME activities. */
        fun launchDesktopHome(intent: Intent): Boolean
        fun stopSession()
        fun switchToSystemWindowManager()
        fun restartShell()
        fun log(message: String)
        fun setHostPointerCapture(captured: Boolean) {}
    }

    val displayId: Int
    fun start()
    fun stop(restoreWindows: Boolean = true)
    fun setAutoViewport(left: Float, top: Float, right: Float, bottom: Float) {}
    /** Where a car swipe without a start position should begin, in display pixels. */
    fun autoGestureAnchor(): android.graphics.PointF? = null
    fun showHome(): Boolean = false
    fun onVolumeChanged() {}
    fun onEditableFieldFocused(targetDisplay: Int, bounds: Rect, alreadyFocused: Boolean) {}
    fun handleKey(event: android.view.KeyEvent): Boolean
    fun focusedWindowDisplayId(): Int = -1
    fun handleHostCapturedMouse(event: android.view.MotionEvent, dx: Float, dy: Float): Boolean = false
    fun handleRawMouseEvent(dx: Int, dy: Int, buttonCode: Int, buttonValue: Int): Boolean = false
    fun resolvePointerIconType(x: Float, y: Float): Int = android.view.PointerIcon.TYPE_ARROW
    fun onWindowsChanged()
    fun onDisplayResized(newWidth: Int, newHeight: Int)
    fun reloadSettings()
    /**
     * The screens of an extended desktop, as parts of this display: the first one carries the
     * panel. Empty: the display is one screen.
     */
    fun setOutputs(outputs: List<Rect>) {}
}

/**
 * Runs blocking [PlasmaSystemControls] calls off the main thread and hands
 * results back to the main thread, but only while [owner] is still attached.
 */
internal class TrayWorker(private val executor: ExecutorService, private val handler: Handler) {
    fun <T> load(owner: View, work: () -> T, done: (T) -> Unit) {
        runCatching {
            executor.execute {
                val result = runCatching(work).getOrNull()
                handler.post { if (result != null && owner.isAttachedToWindow) done(result) }
            }
        }
    }
}

internal fun Rect.toRectF() = android.graphics.RectF(this)

internal fun percentText(value: Float): String =
    java.text.NumberFormat.getPercentInstance().format(value.coerceIn(0f, 1f).toDouble())

/** Localised "September 2026" / "2026年9月" title. */
internal fun monthTitle(calendar: java.util.Calendar): String {
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "MMMMyyyy")
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(calendar.time)
}
