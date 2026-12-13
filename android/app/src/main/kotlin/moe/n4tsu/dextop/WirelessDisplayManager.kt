package moe.n4tsu.dextop

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display

/**
 * Discovers and launches Miracast / Samsung Smart View wireless displays
 * alongside Google Cast so Dextop can mirror or extend to TVs and monitors.
 */
internal object WirelessDisplayManager {
    private const val SMART_VIEW_PACKAGE = "com.samsung.android.smartmirroring"

    data class WirelessDisplaySummary(
        val smartViewInstalled: Boolean,
        val presentationDisplays: List<String>,
        val wifiDisplayActive: Boolean,
    )

    fun isSmartViewInstalled(context: Context): Boolean =
        runCatching {
            context.packageManager.getLaunchIntentForPackage(SMART_VIEW_PACKAGE) != null
        }.getOrDefault(false)

    fun querySummary(context: Context): WirelessDisplaySummary {
        val dm = context.getSystemService(DisplayManager::class.java)
        val presentation = dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            ?.filter { it.displayId != Display.DEFAULT_DISPLAY }
            ?.map { "${it.name} (#${it.displayId})" }
            .orEmpty()
        val wifiActive = runCatching {
            val status = DisplayManager::class.java.getMethod("getWifiDisplayStatus").invoke(dm)
            val activeState = status?.javaClass?.getMethod("getActiveDisplayState")?.invoke(status) as? Int
            activeState == 2
        }.getOrDefault(false)
        return WirelessDisplaySummary(
            smartViewInstalled = isSmartViewInstalled(context),
            presentationDisplays = presentation,
            wifiDisplayActive = wifiActive,
        )
    }

    /**
     * Opens Samsung Smart View directly on Galaxy devices, falling back to
     * Android's system Cast / Wireless Display settings on other builds.
     */
    fun openWirelessDisplayPicker(context: Context): Boolean {
        val smartView = runCatching {
            context.packageManager.getLaunchIntentForPackage(SMART_VIEW_PACKAGE)
        }.getOrNull()
        val intent = (smartView ?: Intent(Settings.ACTION_CAST_SETTINGS)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrDefault(false)
        }
    }

    fun startPrivilegedWifiDisplayScan(privilegedAccess: PrivilegedAccess): Boolean = runCatching {
        val service = privilegedAccess.service("display", "android.hardware.display.IDisplayManager")
        service.javaClass.getMethod("startWifiDisplayScan").invoke(service)
        true
    }.getOrDefault(false)

    fun connectPrivilegedWifiDisplay(privilegedAccess: PrivilegedAccess, address: String): Boolean = runCatching {
        val service = privilegedAccess.service("display", "android.hardware.display.IDisplayManager")
        service.javaClass.getMethod("connectWifiDisplay", String::class.java).invoke(service, address)
        true
    }.getOrDefault(false)

    fun disconnectPrivilegedWifiDisplay(privilegedAccess: PrivilegedAccess): Boolean = runCatching {
        val service = privilegedAccess.service("display", "android.hardware.display.IDisplayManager")
        service.javaClass.getMethod("disconnectWifiDisplay").invoke(service)
        true
    }.getOrDefault(false)
}
