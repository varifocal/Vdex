package moe.n4tsu.dextop.plasma.root

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.text.format.DateFormat
import moe.n4tsu.dextop.RootSuBridge
import moe.n4tsu.dextop.plasma.DextopNotification
import moe.n4tsu.dextop.plasma.DextopNotificationListener
import moe.n4tsu.dextop.plasma.NotificationCenter
import moe.n4tsu.dextop.plasma.PlasmaSystemControls
import java.util.Date

/**
 * Off-main-thread system surface bridge wiring [PlasmaSystemControls] and [NotificationCenter]
 * into [RootPlasmaShell] and [RootPlasmaActivity] using base Android + root APIs.
 */
internal class RootSystemSurfaceBridge(
    private val context: Context,
    privilegedCommand: ((Array<out String>) -> String?)? = null,
) {
    private val controls = PlasmaSystemControls(context) { args ->
        privilegedCommand?.invoke(args) ?: runRootFallback(args)
    }

    @Volatile
    private var cachedOemTiles: List<PlasmaSystemControls.OemQsTile> = emptyList()

    private val cachedTimeFormat: java.text.DateFormat by lazy(LazyThreadSafetyMode.PUBLICATION) {
        DateFormat.getTimeFormat(context.applicationContext)
    }
    private val hasBluetoothCap: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { controls.hasBluetooth() }.getOrDefault(false)
    }
    private val hasTelephonyCap: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { controls.hasTelephony() }.getOrDefault(false)
    }
    private val hasNfcCap: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { controls.hasNfc() }.getOrDefault(false)
    }
    private val hasTorchCap: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { controls.hasTorch() }.getOrDefault(false)
    }

    data class SystemSnapshot(
        val wifiConnected: Boolean,
        val wifiSsid: String,
        val bluetoothOn: Boolean,
        val dndActive: Boolean,
        val airplaneOn: Boolean,
        val micBlocked: Boolean,
        val cameraBlocked: Boolean,
        val batteryPct: Int,
        val charging: Boolean,
        val qs: RootQsState,
    )

    fun readFullSnapshot(darkTheme: Boolean): SystemSnapshot {
        val net = runCatching { controls.networkStatus() }.getOrNull()
        val power = runCatching { controls.powerStatus() }.getOrNull()
        val mediaVol = runCatching { controls.streamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val ringVol = runCatching { controls.streamVolume(AudioManager.STREAM_RING) }.getOrNull()
        val alarmVol = runCatching { controls.streamVolume(AudioManager.STREAM_ALARM) }.getOrNull()
        val nowPlaying = runCatching { controls.nowPlaying() }.getOrNull()

        val brightness = power?.brightness?.coerceIn(0.05f, 1f)
            ?: (runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 160)
            }.getOrDefault(160) / 255f).coerceIn(0.05f, 1f)

        val wifiOn = net?.wifiEnabled ?: true
        val wifiSsid = if (wifiOn) runCatching { controls.wifiConnection()?.ssid }.getOrNull().orEmpty() else ""
        val btOn = net?.bluetoothEnabled ?: false
        val mobileOn = net?.mobileDataEnabled ?: false
        val airplaneOn = net?.airplaneMode ?: false
        val hotspotOn = runCatching { controls.hotspotEnabled() }.getOrDefault(false)
        val locOn = runCatching { controls.locationEnabled() }.getOrDefault(false)
        val hasNfc = hasNfcCap
        val nfcOn = if (hasNfc) runCatching { controls.nfcEnabled() }.getOrDefault(false) else false
        val autoSyncOn = runCatching { controls.autoSyncEnabled() }.getOrDefault(true)
        val batterySaverOn = power?.batterySaver ?: false
        val dndOn = runCatching { controls.doNotDisturb() }.getOrDefault(false)
        val nightLightOn = runCatching { controls.nightLight() }.getOrDefault(false)
        val extraDimOn = runCatching { controls.extraDim() }.getOrDefault(false)
        val autoRotateOn = runCatching { controls.autoRotate() }.getOrDefault(true)
        val hasTorch = hasTorchCap
        val torchOn = if (hasTorch) runCatching { controls.torchEnabled() }.getOrDefault(false) else false
        val micBlocked = runCatching { controls.isSensorBlocked("microphone") }.getOrDefault(false)
        val camBlocked = runCatching { controls.isSensorBlocked("camera") }.getOrDefault(false)

        val coreTiles = buildList {
            add(RootQsTileState("wifi", "Wi-Fi", if (wifiOn) wifiSsid.ifBlank { "On" } else "Off", wifiOn))
            if (hasBluetoothCap) {
                add(RootQsTileState("bluetooth", "Bluetooth", if (btOn) "On" else "Off", btOn))
            }
            if (hasTelephonyCap) {
                add(RootQsTileState("mobile_data", "Mobile data", if (mobileOn) "On" else "Off", mobileOn))
                add(RootQsTileState("hotspot", "Hotspot", if (hotspotOn) "Active" else "Off", hotspotOn))
            }
            add(RootQsTileState("airplane", "Airplane", if (airplaneOn) "On" else "Off", airplaneOn))
            add(RootQsTileState("dnd", "Do Not Disturb", if (dndOn) "On" else "Off", dndOn))
            add(RootQsTileState("location", "Location", if (locOn) "On" else "Off", locOn))
            if (hasNfc) {
                add(RootQsTileState("nfc", "NFC", if (nfcOn) "On" else "Off", nfcOn))
            }
            add(RootQsTileState("battery_saver", "Battery Saver", if (batterySaverOn) "On" else "Off", batterySaverOn))
            add(RootQsTileState("dark_theme", "Dark theme", if (darkTheme) "On" else "Off", darkTheme))
            add(RootQsTileState("night_light", "Night Light", if (nightLightOn) "Warm" else "Off", nightLightOn))
            add(RootQsTileState("extra_dim", "Extra Dim", if (extraDimOn) "On" else "Off", extraDimOn))
            add(RootQsTileState("auto_rotate", "Auto-rotate", if (autoRotateOn) "On" else "Locked", autoRotateOn))
            add(RootQsTileState("auto_sync", "Auto-sync", if (autoSyncOn) "On" else "Off", autoSyncOn))
            if (hasTorch) {
                add(RootQsTileState("torch", "Flashlight", if (torchOn) "On" else "Off", torchOn))
            }
            add(RootQsTileState("mic_privacy", "Mic access", if (micBlocked) "Blocked" else "Allowed", !micBlocked))
            add(RootQsTileState("camera_privacy", "Camera access", if (camBlocked) "Blocked" else "Allowed", !camBlocked))
        }

        if (cachedOemTiles.isEmpty()) {
            cachedOemTiles = runCatching { controls.discoverOemQsTiles() }.getOrDefault(emptyList())
        }
        val liveOemStates = if (cachedOemTiles.isNotEmpty()) {
            runCatching { controls.readAllLiveOemTileStates(cachedOemTiles) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val oemTileStates = cachedOemTiles.take(8).map { tile ->
            val live = liveOemStates[tile.component]
            RootQsTileState(
                id = "oem:${tile.component}",
                label = tile.label,
                subtitle = live?.subtitle.orEmpty().ifBlank { if (live?.active == true) "On" else "Off" },
                active = live?.active ?: false,
                oemComponent = tile.component,
            )
        }

        val qs = RootQsState(
            tiles = coreTiles,
            oemTiles = oemTileStates,
            brightness = brightness,
            mediaVolume = mediaVol?.level ?: 0.5f,
            ringVolume = ringVol?.level ?: 0.5f,
            alarmVolume = alarmVol?.level ?: 0.7f,
            mediaTitle = nowPlaying?.title?.takeIf { it.isNotBlank() },
            mediaArtist = nowPlaying?.artist?.takeIf { it.isNotBlank() },
            mediaPlaying = nowPlaying?.playing ?: false,
            screenRecording = controls.isScreenRecording(),
        )

        return SystemSnapshot(
            wifiConnected = wifiOn,
            wifiSsid = wifiSsid,
            bluetoothOn = btOn,
            dndActive = dndOn,
            airplaneOn = airplaneOn,
            micBlocked = micBlocked,
            cameraBlocked = camBlocked,
            batteryPct = ((power?.level ?: 1f) * 100f).toInt().coerceIn(0, 100),
            charging = power?.charging ?: false,
            qs = qs,
        )
    }

    fun toggleTile(tile: RootQsTileState): Boolean {
        val next = !tile.active
        if (tile.oemComponent != null) {
            return runCatching { controls.clickOemTile(tile.oemComponent) }.getOrDefault(false)
        }
        return runCatching {
            when (tile.id) {
                "wifi" -> controls.setWifiEnabled(next)
                "bluetooth" -> controls.setBluetooth(next)
                "mobile_data" -> controls.setMobileData(next)
                "hotspot" -> controls.setHotspotEnabled(next)
                "airplane" -> controls.setAirplaneMode(next)
                "location" -> controls.setLocationEnabled(next)
                "nfc" -> controls.setNfcEnabled(next)
                "auto_sync" -> controls.setAutoSyncEnabled(next)
                "battery_saver" -> controls.setBatterySaver(next)
                "dnd" -> controls.setDoNotDisturb(next)
                "dark_theme" -> { controls.setSystemDarkMode(next); true }
                "night_light" -> controls.setNightLight(next)
                "extra_dim" -> controls.setExtraDim(next)
                "auto_rotate" -> controls.setAutoRotate(next)
                "torch" -> controls.setTorch(next)
                "mic_privacy" -> { controls.setSensorBlocked("microphone", !next); true }
                "camera_privacy" -> { controls.setSensorBlocked("camera", !next); true }
                else -> false
            }
        }.getOrDefault(false)
    }

    fun setBrightness(level: Float) {
        runCatching { controls.setBrightness(level.coerceIn(0.05f, 1f)) }
    }

    fun setVolume(stream: Int, level: Float) {
        runCatching { controls.setStreamVolume(stream, level.coerceIn(0f, 1f)) }
    }

    fun readMediaVolume(): RootVolumeOsdState {
        val v = runCatching { controls.streamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        return RootVolumeOsdState(
            visible = true,
            streamLabel = "Media",
            level = v?.level ?: 0.5f,
            muted = v?.muted ?: false,
        )
    }

    fun sendMediaKey(keyCode: Int) {
        runCatching { controls.mediaKey(keyCode) }
    }

    fun takeScreenshot(displayId: Int): Boolean =
        runCatching { controls.takeScreenshot(displayId) }.getOrDefault(false)

    fun toggleScreenRecord(): Boolean =
        runCatching { controls.toggleScreenRecord() }.getOrDefault(false)

    fun lockScreen(): Boolean =
        runCatching { controls.lockScreen() }.getOrDefault(false)

    fun rebootDevice(recovery: Boolean): Boolean {
        if (!RootSuBridge.isSuModeActive()) return false
        val args = if (recovery) arrayOf("svc", "power", "reboot", "recovery") else arrayOf("svc", "power", "reboot")
        return RootSuBridge.execute(*args, timeoutSeconds = 5L).succeeded
    }

    fun readNotifications(): List<RootNotificationItem> {
        val list = NotificationCenter.all()
        if (list.isEmpty()) return emptyList()
        return synchronized(cachedTimeFormat) {
            list.map { n ->
                toRootNotification(n, cachedTimeFormat.format(Date(n.time)))
            }
        }
    }

    fun dismissNotification(key: String) {
        NotificationCenter.remove(key)
        if (key.startsWith("android:")) {
            DextopNotificationListener.cancel(key.removePrefix("android:"))
        }
    }

    fun clearAllNotifications() {
        val clearable = NotificationCenter.all().filter { it.clearable }
        for (n in clearable) {
            dismissNotification(n.key)
        }
    }

    private fun toRootNotification(n: DextopNotification, timeText: String): RootNotificationItem =
        RootNotificationItem(
            key = n.key,
            appName = n.app.ifBlank { n.owner.substringAfterLast('.') },
            title = n.title.ifBlank { n.app },
            text = n.text,
            timeText = timeText,
            clearable = n.clearable,
            ongoing = n.isOngoing,
        )

    private fun runRootFallback(args: Array<out String>): String? {
        if (!RootSuBridge.isSuModeActive()) return null
        val res = RootSuBridge.execute(*args, timeoutSeconds = 5L)
        return if (res.succeeded) res.output else null
    }
}
