package moe.n4tsu.dextop.plasma

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.KeyEvent
import moe.n4tsu.dextop.RootSuBridge

/**
 * Reads and changes the phone's network, audio and power state for the
 * Plasma system tray.
 *
 * Reads use public APIs where Android allows it. Changes Android reserves
 * for the system (Wi-Fi, airplane mode, mobile data, Bluetooth, battery
 * saver, brightness) go through [command], the privileged shell. Every
 * method that may run a command blocks, so call those off the main thread.
 */
internal class PlasmaSystemControls(
    private val context: Context,
    /** Runs a privileged shell command; returns its output, or null on failure. */
    private val command: (Array<String>) -> String?,
) {
    private val resolver get() = context.contentResolver
    private val audio = context.getSystemService(AudioManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)

    private fun run(vararg arguments: String): String? = command(arrayOf(*arguments))
    private fun globalInt(name: String) = runCatching { Settings.Global.getInt(resolver, name) }.getOrDefault(0)

    // region network
    enum class Transport { NONE, WIFI, CELLULAR, ETHERNET, OTHER }

    data class NetworkStatus(
        val transport: Transport,
        val internet: Boolean,
        val wifiEnabled: Boolean,
        /** 0..1, or null when not on Wi-Fi. */
        val wifiLevel: Float?,
        val cellularLevel: Float?,
        val mobileDataEnabled: Boolean,
        val airplaneMode: Boolean,
        val bluetoothEnabled: Boolean,
        val vpn: Boolean,
        /** A SIM is inserted and ready in at least one slot. */
        val simPresent: Boolean = false,
        /** Name of the network the default SIM is registered on, e.g. "KDDI". */
        val carrierName: String? = null,
    )

    data class BluetoothDeviceInfo(
        val name: String,
        val address: String,
        val connected: Boolean,
        val activeAudio: Boolean = false,
        val batteryPercent: Int? = null,
        val symbol: String = "bluetooth",
    )

    /** Lists connected and paired Bluetooth devices using AudioManager, BluetoothAdapter, and dumpsys fallback. */
    @android.annotation.SuppressLint("MissingPermission")
    fun bluetoothDevices(): List<BluetoothDeviceInfo> {
        val byKey = LinkedHashMap<String, BluetoothDeviceInfo>()
        runCatching {
            audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.forEach { dev ->
                val isBt = dev.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (dev.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            dev.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER))
                if (isBt) {
                    val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) dev.address.orEmpty() else ""
                    val label = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: addr.ifBlank { "Bluetooth audio" }
                    val key = addr.ifBlank { label.lowercase() }
                    byKey[key] = BluetoothDeviceInfo(
                        name = label,
                        address = addr,
                        connected = true,
                        activeAudio = true,
                        symbol = "headphones",
                    )
                }
            }
        }
        runCatching {
            val bm = context.getSystemService(android.bluetooth.BluetoothManager::class.java)
            val adapter = bm?.adapter
            val bonded = adapter?.bondedDevices.orEmpty()
            for (device in bonded) {
                val addr = device.address.orEmpty()
                val label = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: addr
                val connected = runCatching {
                    device.javaClass.getMethod("isConnected").invoke(device) as? Boolean ?: false
                }.getOrDefault(false)
                val battery = runCatching {
                    (device.javaClass.getMethod("getBatteryLevel").invoke(device) as? Int)?.takeIf { it in 0..100 }
                }.getOrNull()
                val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
                val sym = when (major) {
                    android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO -> "headphones"
                    android.bluetooth.BluetoothClass.Device.Major.PERIPHERAL -> "keyboard"
                    android.bluetooth.BluetoothClass.Device.Major.PHONE -> "smartphone"
                    android.bluetooth.BluetoothClass.Device.Major.COMPUTER -> "computer"
                    else -> "bluetooth"
                }
                val key = addr.ifBlank { label.lowercase() }
                val existing = byKey[key] ?: byKey[label.lowercase()]
                byKey.remove(label.lowercase())
                byKey[key] = BluetoothDeviceInfo(
                    name = label,
                    address = addr,
                    connected = connected || (existing?.connected == true),
                    activeAudio = existing?.activeAudio == true,
                    batteryPercent = battery ?: existing?.batteryPercent,
                    symbol = if (existing?.activeAudio == true) "headphones" else sym,
                )
            }
        }
        // Always query dumpsys bluetooth_manager via Shizuku so ALL bonded/connected stock ROM devices
        // show up immediately even when BLUETOOTH_CONNECT is restricted or activeAudio is already populated.
        runCatching {
            val dump = run("dumpsys", "bluetooth_manager") ?: return@runCatching
            val bondedRegex = Regex("([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})\\s+(?:\\[[^\\]]*\\]\\s+)?(.+)")
            val connectedAddrs = mutableSetOf<String>()
            var inBonded = false
            for (rawLine in dump.lineSequence()) {
                val line = rawLine.trim()
                if (line.contains("Connected", ignoreCase = true) || line.contains("mActiveDevice", ignoreCase = true)) {
                    Regex("([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})").findAll(line).forEach {
                        connectedAddrs += it.groupValues[1].uppercase()
                    }
                }
                if (line.startsWith("Bonded devices", ignoreCase = true) || line.startsWith("mBondedDevices", ignoreCase = true)) {
                    inBonded = true
                    continue
                }
                if (inBonded && (line.isEmpty() || line.startsWith("Adapter") || line.startsWith("Profile") || line.endsWith(":"))) {
                    inBonded = false
                    continue
                }
                if (inBonded) {
                    val m = bondedRegex.find(line) ?: continue
                    val addr = m.groupValues[1].uppercase()
                    val name = m.groupValues[2].trim().removePrefix("[").removeSuffix("]").trim()
                    if (name.isBlank()) continue
                    val existing = byKey[addr] ?: byKey[name.lowercase()]
                    val isConn = (existing?.connected == true) || (addr in connectedAddrs)
                    if (existing != null) {
                        byKey.remove(name.lowercase())
                        byKey[addr] = existing.copy(name = name, address = addr, connected = isConn)
                    } else {
                        byKey[addr] = BluetoothDeviceInfo(name = name, address = addr, connected = isConn)
                    }
                }
            }
            for (addr in connectedAddrs) {
                byKey[addr]?.let { if (!it.connected) byKey[addr] = it.copy(connected = true) }
            }
        }
        return byKey.values.sortedWith(
            compareByDescending<BluetoothDeviceInfo> { it.connected }
                .thenByDescending { it.activeAudio }
                .thenBy { it.name.lowercase() },
        )
    }

    /** Attempts to connect or disconnect a paired Bluetooth device via BluetoothAdapter reflection or shell. */
    @android.annotation.SuppressLint("MissingPermission")
    fun connectBluetoothDevice(address: String, connect: Boolean): Boolean {
        if (address.isBlank()) return false
        val invoked = runCatching {
            val bm = context.getSystemService(android.bluetooth.BluetoothManager::class.java)
            val adapter = bm?.adapter ?: return@runCatching false
            val device = adapter.getRemoteDevice(address)
            val methodName = if (connect) "connect" else "disconnect"
            val m = device.javaClass.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }
            if (m != null) {
                val res = m.invoke(device)
                (res as? Boolean) ?: true
            } else {
                false
            }
        }.getOrDefault(false)
        if (invoked) return true
        val verb = if (connect) "connect" else "disconnect"
        return run("cmd", "bluetooth_manager", verb, address)?.contains("error", ignoreCase = true) == false
    }

    data class WifiNetwork(
        val ssid: String,
        val level: Float,
        /** connect-network security keyword: open, owe, wpa2, wpa3 or wep. */
        val security: String,
        val saved: Boolean,
        val connected: Boolean,
    ) {
        val secured: Boolean get() = security != "open" && security != "owe"
    }

    data class WifiConnection(val ssid: String?, val ipAddress: String?, val linkSpeedMbps: Int?, val frequencyMhz: Int?)

    fun networkStatus(): NetworkStatus {
        val active = runCatching { connectivity.activeNetwork }.getOrNull()
        val caps = runCatching { connectivity.getNetworkCapabilities(active) }.getOrNull()
        val transport = when {
            caps == null -> Transport.NONE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
            else -> Transport.OTHER
        }
        val wifiLevel = if (transport == Transport.WIFI) {
            val rssi = caps?.signalStrength?.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && it > -127 }
                ?: runCatching { @Suppress("DEPRECATION") wifi.connectionInfo?.rssi?.takeIf { it > -127 } }.getOrNull()
                ?: runCatching {
                    val out = run("sh", "-c", "dumpsys wifi | grep -m 1 'IsPrimary: 1'").orEmpty()
                    Regex("RSSI:\\s*(-?\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > -127 }
                }.getOrNull()
            rssi?.let(::rssiLevel) ?: 1f
        } else {
            null
        }
        val telephony = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val cellularLevel = runCatching {
            // Samsung One UI reports accurate 5G/LTE bars in SignalBarInfo (0..5) even when
            // Android's generic SignalStrength.level stays stuck at 1.
            val sigLine = run("sh", "-c", "dumpsys telephony.registry | grep -m 2 'mSignalStrength='").orEmpty()
            val samsungBar = Regex("SignalBarInfo\\{[^}]*Level=(\\d+)").find(sigLine)?.groupValues?.get(1)?.toIntOrNull()
            val genericBar = Regex("\\blevel\\s*=\\s*(\\d+)").find(sigLine)?.groupValues?.get(1)?.toIntOrNull()
            when {
                samsungBar != null -> (samsungBar / 5f).coerceIn(0f, 1f)
                genericBar != null -> (genericBar / 4f).coerceIn(0f, 1f)
                else -> telephony?.signalStrength?.level?.let { (it / 4f).coerceIn(0f, 1f) }
            }
        }.getOrNull() ?: runCatching { telephony?.signalStrength?.level?.let { (it / 4f).coerceIn(0f, 1f) } }.getOrNull()
        val simPresent = runCatching {
            val slots = telephony?.activeModemCount ?: 0
            (0 until slots).any { telephony?.getSimState(it) == TelephonyManager.SIM_STATE_READY }
        }.getOrDefault(false)
        val carrier = runCatching {
            telephony?.networkOperatorName?.takeIf { it.isNotBlank() } ?: telephony?.simOperatorName?.takeIf { it.isNotBlank() }
        }.getOrNull()
        return NetworkStatus(
            transport = transport,
            internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            wifiEnabled = transport == Transport.WIFI ||
                runCatching { wifi.isWifiEnabled }.getOrNull() ?: (globalInt(Settings.Global.WIFI_ON) != 0),
            wifiLevel = wifiLevel,
            cellularLevel = cellularLevel,
            mobileDataEnabled = globalInt("mobile_data") == 1,
            airplaneMode = globalInt(Settings.Global.AIRPLANE_MODE_ON) == 1,
            bluetoothEnabled = globalInt(Settings.Global.BLUETOOTH_ON) == 1,
            vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            simPresent = simPresent,
            carrierName = carrier,
        )
    }

    /** Radio technology of the default SIM ("5G", "LTE", "3G"…), read from the telephony properties. */
    fun cellularNetworkType(): String? {
        // Includes NSA overrides: gsm.network.type alone reports LTE for 5G NSA.
        // The full registry dump is about 0.7 MB and overflows the 1 MB Binder buffer; filter it in the shell.
        val registry = run("sh", "-c", "dumpsys telephony.registry | grep mTelephonyDisplayInfo=").orEmpty()
        val displays = Regex("mTelephonyDisplayInfo=TelephonyDisplayInfo[^\n]*").findAll(registry).map { it.value }.toList()
        val slot = runCatching {
            android.telephony.SubscriptionManager.getSlotIndex(
                android.telephony.SubscriptionManager.getDefaultDataSubscriptionId())
        }.getOrDefault(0).coerceAtLeast(0)
        val display = displays.getOrNull(slot) ?: displays.firstOrNull().orEmpty()
        when {
            "NR_ADVANCED" in display -> return "5G+"
            "NR_NSA" in display || "network=NR," in display -> return "5G"
            "LTE_ADVANCED_PRO" in display -> return "4G+"
            "LTE_CA" in display -> return "4G+"
        }
        val raw = run("getprop", "gsm.network.type")?.split(',')?.map { it.trim() }
            ?.getOrNull(slot)?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) } ?: return null
        return when (raw.uppercase()) {
            "NR", "NR_SA", "NR_NSA" -> "5G"
            "LTE", "LTE_CA" -> "LTE"
            "HSPAP", "HSPA", "HSDPA", "HSUPA", "UMTS", "TD_SCDMA", "EVDO_0", "EVDO_A", "EVDO_B", "EHRPD" -> "3G"
            "EDGE", "GPRS", "GSM", "CDMA", "1XRTT", "IDEN" -> "2G"
            "IWLAN" -> moe.n4tsu.dextop.localText("uiWiFiCalling")
            else -> raw
        }
    }

    private fun rssiLevel(rssi: Int): Float {
        val max = wifi.maxSignalLevel.coerceAtLeast(1)
        return wifi.calculateSignalLevel(rssi).coerceIn(0, max) / max.toFloat()
    }

    /** SSID, address and link details of the current Wi-Fi connection. */
    fun wifiConnection(): WifiConnection? {
        val status = run("cmd", "wifi", "status") ?: return null
        val info = status.lineSequence().firstOrNull { it.trimStart().startsWith("WifiInfo:") } ?: return null
        fun field(name: String) = Regex("$name: ([^,]+)").find(info)?.groupValues?.get(1)?.trim()
        val ssid = field("SSID")?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        return WifiConnection(
            ssid = ssid,
            ipAddress = field("IP")?.removePrefix("/"),
            linkSpeedMbps = field("Link speed")?.removeSuffix("Mbps")?.toIntOrNull(),
            frequencyMhz = field("Frequency")?.removeSuffix("MHz")?.toIntOrNull(),
        )
    }

    /** Returns visible and saved Wi-Fi networks immediately when [waitForResults] is false, or after a fresh scan when true. */
    fun scanWifi(waitForResults: Boolean = false): List<WifiNetwork> {
        if (waitForResults) {
            run("cmd", "wifi", "start-scan")
            SystemClock.sleep(1_800L)
        }
        val connected = wifiConnection()?.ssid
        val saved = run("cmd", "wifi", "list-networks").orEmpty().lineSequence().drop(1).mapNotNull { line ->
            Regex("^\\s*\\d+\\s+(.+?)\\s{2,}\\S+\\s*$").find(line)?.groupValues?.get(1)?.trim()
        }.filter { it.isNotEmpty() }.toSet()
        val results = run("cmd", "wifi", "list-scan-results").orEmpty().lineSequence().drop(1).mapNotNull { line ->
            val match = Regex("^\\s*\\S+\\s+\\d+\\s+(-?\\d+)\\S*\\s+[\\d.]+\\s+(.*?)\\s+(\\[.*)$").find(line)
                ?: return@mapNotNull null
            val ssid = match.groupValues[2].trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rssi = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            WifiNetwork(ssid, rssiLevel(rssi), security(match.groupValues[3]), ssid in saved, ssid == connected)
        }.groupBy { it.ssid }.values.map { group -> group.maxBy { it.level } }.toMutableList()
        val seen = results.map { it.ssid }.toMutableSet()
        if (!connected.isNullOrBlank() && connected !in seen) {
            results += WifiNetwork(connected, 1f, "wpa2", saved = true, connected = true)
            seen += connected
        }
        for (s in saved) {
            if (s !in seen) {
                results += WifiNetwork(s, 0.25f, "wpa2", saved = true, connected = false)
                seen += s
            }
        }
        return results.sortedWith(
            compareByDescending<WifiNetwork> { it.connected }
                .thenByDescending { it.saved }
                .thenByDescending { it.level },
        )
    }

    private fun security(flags: String): String = when {
        "SAE" in flags -> "wpa3"
        "PSK" in flags -> "wpa2"
        "OWE" in flags -> "owe"
        "WEP" in flags -> "wep"
        "EAP" in flags -> "wpa2"
        else -> "open"
    }

    fun connectWifi(network: WifiNetwork, passphrase: String?): Boolean {
        val arguments = mutableListOf("cmd", "wifi", "connect-network", network.ssid, network.security)
        if (network.secured && !passphrase.isNullOrEmpty()) arguments += passphrase
        return run(*arguments.toTypedArray())?.contains("failed", ignoreCase = true) == false
    }

    fun setWifiEnabled(enabled: Boolean): Boolean {
        val state = if (enabled) "enabled" else "disabled"
        val svcState = if (enabled) "enable" else "disable"
        return run("cmd", "wifi", "set-wifi-enabled", state) != null ||
            run("svc", "wifi", svcState) != null
    }

    fun setAirplaneMode(enabled: Boolean): Boolean {
        val cmdOk = run("cmd", "connectivity", "airplane-mode", if (enabled) "enable" else "disable") != null
        val flag = if (enabled) "1" else "0"
        val settingOk = run("settings", "put", "global", "airplane_mode_on", flag) != null
        run("am", "broadcast", "-a", "android.intent.action.AIRPLANE_MODE", "--ez", "state", enabled.toString())
        return cmdOk || settingOk
    }

    fun setMobileData(enabled: Boolean): Boolean {
        val state = if (enabled) "enable" else "disable"
        return run("cmd", "phone", "data", state) != null || run("svc", "data", state) != null
    }

    fun setBluetooth(enabled: Boolean): Boolean {
        val state = if (enabled) "enable" else "disable"
        return run("cmd", "bluetooth_manager", state) != null || run("svc", "bluetooth", state) != null
    }

    fun hotspotEnabled(): Boolean = runCatching {
        val m = wifi.javaClass.getMethod("isWifiApEnabled")
        (m.invoke(wifi) as? Boolean) == true
    }.getOrElse {
        val out = run("sh", "-c", "dumpsys wifi | grep -m 1 -E 'curState=Started|mWifiApState=13'").orEmpty()
        out.isNotBlank()
    }

    fun setHotspotEnabled(enabled: Boolean): Boolean {
        val currentlyOn = hotspotEnabled()
        if (currentlyOn == enabled) return true
        // Triggering the phone's own Hotspot QS tile preserves saved SSID/password across all OEMs.
        if (run("cmd", "statusbar", "click-tile", "hotspot") != null) return true
        return if (enabled) {
            run("cmd", "wifi", "start-softap", "VdexHotspot", "open") != null
        } else {
            run("cmd", "wifi", "stop-softap") != null
        }
    }

    fun hasNfc(): Boolean = runCatching {
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_NFC)
    }.getOrDefault(false)

    fun nfcEnabled(): Boolean = runCatching {
        val adapter = android.nfc.NfcAdapter.getDefaultAdapter(context)
        adapter?.isEnabled == true
    }.getOrDefault(false)

    fun setNfcEnabled(enabled: Boolean): Boolean {
        val state = if (enabled) "enable" else "disable"
        return run("svc", "nfc", state) != null ||
            run("cmd", "nfc", state) != null ||
            run("cmd", "statusbar", "click-tile", "nfc") != null
    }

    fun autoSyncEnabled(): Boolean = runCatching {
        android.content.ContentResolver.getMasterSyncAutomatically()
    }.getOrDefault(false)

    fun setAutoSyncEnabled(enabled: Boolean): Boolean = runCatching {
        android.content.ContentResolver.setMasterSyncAutomatically(enabled)
        true
    }.getOrDefault(false)
    // endregion

    // region audio
    data class StreamVolume(val stream: Int, val level: Float, val muted: Boolean, val adjustable: Boolean)

    data class MediaInfo(
        val packageName: String,
        val title: String,
        val artist: String?,
        val playing: Boolean,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val outputName: String? = null,
    )

    val streams = listOf(
        AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM,
    )

    fun streamVolume(stream: Int): StreamVolume {
        val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        val min = runCatching { audio.getStreamMinVolume(stream) }.getOrDefault(0)
        val current = audio.getStreamVolume(stream)
        return StreamVolume(
            stream,
            ((current - min) / (max - min).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f),
            audio.isStreamMute(stream),
            !audio.isVolumeFixed,
        )
    }

    fun setStreamVolume(stream: Int, level: Float): Boolean = runCatching {
        val max = audio.getStreamMaxVolume(stream)
        val min = runCatching { audio.getStreamMinVolume(stream) }.getOrDefault(0)
        audio.setStreamVolume(stream, (min + level.coerceIn(0f, 1f) * (max - min)).toInt(), 0)
        true
    }.getOrDefault(false)

    fun toggleMute(stream: Int): Boolean = runCatching {
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_TOGGLE_MUTE, 0)
        true
    }.getOrDefault(false)

    /** Name of the device media currently plays through, e.g. "Speaker" or a headset. */
    fun mediaOutput(): AudioDeviceInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            audio.getAudioDevicesForAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            ).firstOrNull()?.let { device ->
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == device.type }
            }
        } else {
            null
        }
    }.getOrNull()

    /**
     * The most relevant media session: from the media sessions themselves with Dextop's
     * notification access, else read from `dumpsys media_session` (a privileged process each time).
     */
    fun nowPlaying(): MediaInfo? {
        val sessions = runCatching {
            context.getSystemService(android.media.session.MediaSessionManager::class.java)
                .getActiveSessions(DextopNotificationListener.component(context))
        }.getOrNull() ?: return nowPlayingFromDump()
        val outName = mediaOutput()?.productName?.toString()?.takeIf { it.isNotBlank() }
        val playing = sessions.mapNotNull { controller ->
            val metadata = controller.metadata
            val description = metadata?.description ?: return@mapNotNull null
            val title = description.title?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val pb = controller.playbackState
            val pos = pb?.position?.coerceAtLeast(0L) ?: 0L
            val dur = metadata.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            MediaInfo(
                packageName = controller.packageName,
                title = title,
                artist = description.subtitle?.toString()?.takeIf { it.isNotBlank() },
                playing = pb?.state == android.media.session.PlaybackState.STATE_PLAYING,
                positionMs = pos,
                durationMs = dur,
                outputName = outName,
            )
        }
        return playing.firstOrNull { it.playing } ?: playing.firstOrNull()
    }

    private fun nowPlayingFromDump(): MediaInfo? {
        val dump = run("dumpsys", "media_session") ?: return null
        val sessions = dump.split(Regex("\\n\\s*package=")).drop(1).mapNotNull { block ->
            val packageName = block.lineSequence().first().trim()
            val description = Regex("metadata: size=\\d+, description=(.*)").find(block)?.groupValues?.get(1)
                ?.split(", ")?.map { it.trim() }?.filter { it.isNotEmpty() && it != "null" }
                ?: return@mapNotNull null
            if (description.isEmpty()) return@mapNotNull null
            val state = Regex("state=PlaybackState \\{state=(?:[A-Z_]+\\()?(\\d+)").find(block)?.groupValues?.get(1)?.toIntOrNull()
            MediaInfo(packageName, description[0], description.getOrNull(1), state == 3)
        }
        return sessions.firstOrNull { it.playing } ?: sessions.firstOrNull()
    }

    fun mediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }

    fun seekMedia(positionMs: Long): Boolean = runCatching {
        val sessions = context.getSystemService(android.media.session.MediaSessionManager::class.java)
            .getActiveSessions(DextopNotificationListener.component(context))
        val target = sessions.firstOrNull {
            it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
        } ?: sessions.firstOrNull() ?: return false
        target.transportControls.seekTo(positionMs.coerceAtLeast(0L))
        true
    }.getOrDefault(false)
    // endregion

    // region power
    enum class PowerSource { NONE, AC, USB, WIRELESS, DOCK }

    data class PowerStatus(
        val level: Float,
        val charging: Boolean,
        val full: Boolean,
        val source: PowerSource,
        val temperatureCelsius: Float?,
        val chargeTimeRemainingMs: Long?,
        val batterySaver: Boolean,
        val brightness: Float,
        val autoBrightness: Boolean,
    )

    fun powerStatus(): PowerStatus {
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.takeIf { it >= 0 }?.let { it / scale.toFloat() }
            ?: (battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100) / 100f)
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val source = when (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> PowerSource.AC
            BatteryManager.BATTERY_PLUGGED_USB -> PowerSource.USB
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> PowerSource.WIRELESS
            BatteryManager.BATTERY_PLUGGED_DOCK -> PowerSource.DOCK
            else -> PowerSource.NONE
        }
        val temperature = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
        val brightness = runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        return PowerStatus(
            level = level.coerceIn(0f, 1f),
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || battery.isCharging,
            full = status == BatteryManager.BATTERY_STATUS_FULL,
            source = source,
            temperatureCelsius = temperature,
            chargeTimeRemainingMs = battery.computeChargeTimeRemaining().takeIf { it > 0 },
            batterySaver = power.isPowerSaveMode,
            brightness = (brightness / 255f).coerceIn(0f, 1f),
            autoBrightness = runCatching {
                Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
            }.getOrDefault(0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
        )
    }

    fun setBatterySaver(enabled: Boolean): Boolean {
        val flag = if (enabled) "1" else "0"
        return run("cmd", "power", "set-mode", flag) != null ||
            run("settings", "put", "global", "low_power", flag) != null
    }

    fun setBrightness(level: Float) =
        run("settings", "put", "system", Settings.System.SCREEN_BRIGHTNESS, (level.coerceIn(0f, 1f) * 255).toInt().coerceAtLeast(1).toString()) != null

    fun setAutoBrightness(enabled: Boolean) =
        run("settings", "put", "system", Settings.System.SCREEN_BRIGHTNESS_MODE, if (enabled) "1" else "0") != null
    // endregion

    // region Book quick settings
    fun doNotDisturb(): Boolean = globalInt("zen_mode") != 0
    fun setDoNotDisturb(enabled: Boolean): Boolean {
        if (enabled) return run("cmd", "notification", "set_dnd", "priority") != null
        return run("cmd", "notification", "set_dnd", "off") != null ||
            run("cmd", "notification", "set_dnd", "all") != null
    }

    /** Night Light / Reading Mode across AOSP, One UI, and MIUI/HyperOS. */
    fun nightLight(): Boolean {
        val aosp = runCatching { Settings.Secure.getInt(resolver, "night_display_activated") }.getOrDefault(0) == 1
        val oneUi = runCatching { Settings.System.getInt(resolver, "blue_light_filter") }.getOrDefault(0) == 1
        val miui = runCatching { Settings.System.getInt(resolver, "screen_paper_mode_enabled") }.getOrDefault(0) == 1
        return aosp || oneUi || miui
    }

    fun setNightLight(enabled: Boolean): Boolean {
        val flag = if (enabled) "1" else "0"
        var ok = run("settings", "put", "secure", "night_display_activated", flag) != null
        if (runCatching { Settings.System.getString(resolver, "blue_light_filter") }.getOrNull() != null) {
            ok = (run("settings", "put", "system", "blue_light_filter", flag) != null) || ok
        }
        if (runCatching { Settings.System.getString(resolver, "screen_paper_mode_enabled") }.getOrNull() != null) {
            ok = (run("settings", "put", "system", "screen_paper_mode_enabled", flag) != null) || ok
        }
        return ok
    }

    fun setSystemDarkMode(enabled: Boolean) =
        run("cmd", "uimode", "night", if (enabled) "yes" else "no") != null

    fun autoRotate(): Boolean =
        runCatching { Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION) }.getOrDefault(0) == 1

    fun setAutoRotate(enabled: Boolean) =
        run("settings", "put", "system", Settings.System.ACCELEROMETER_ROTATION, if (enabled) "1" else "0") != null

    fun extraDim(): Boolean =
        runCatching { Settings.Secure.getInt(resolver, "reduce_bright_colors_activated") }.getOrDefault(0) == 1

    fun setExtraDim(enabled: Boolean) =
        run("settings", "put", "secure", "reduce_bright_colors_activated", if (enabled) "1" else "0") != null

    fun colorInversion(): Boolean =
        runCatching { Settings.Secure.getInt(resolver, "accessibility_display_inversion_enabled") }.getOrDefault(0) == 1

    fun setColorInversion(enabled: Boolean) =
        run("settings", "put", "secure", "accessibility_display_inversion_enabled", if (enabled) "1" else "0") != null

    fun stayAwake(): Boolean = globalInt(Settings.Global.STAY_ON_WHILE_PLUGGED_IN) != 0

    fun setStayAwake(enabled: Boolean) =
        run("settings", "put", "global", Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (enabled) "7" else "0") != null

    @Volatile private var cachedSensorPrivacyDump: String? = null
    @Volatile private var cachedSensorPrivacyAt: Long = 0L

    /** Reads whether microphone ("microphone") or camera ("camera") privacy block is active. */
    fun isSensorBlocked(sensor: String): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        val dump = if (now - cachedSensorPrivacyAt < 600L && cachedSensorPrivacyDump != null) {
            cachedSensorPrivacyDump
        } else {
            run("dumpsys", "sensor_privacy")?.also {
                cachedSensorPrivacyDump = it
                cachedSensorPrivacyAt = now
            }
        } ?: return false
        val token = if (sensor == "camera") "camera" else "microphone"
        return dump.lineSequence().any { line ->
            line.contains(token, ignoreCase = true) &&
                (line.contains("is_enabled=true", ignoreCase = true) || line.contains("enabled=true", ignoreCase = true))
        }
    }

    /** Blocks or allows every app's access to the microphone or camera ("microphone" / "camera"). */
    fun setSensorBlocked(sensor: String, blocked: Boolean) =
        run("cmd", "sensor_privacy", if (blocked) "enable" else "disable", "0", sensor) != null

    fun captureDisplayBitmap(displayId: Int): android.graphics.Bitmap? {
        if (displayId <= 0) return null
        val tmpFile = java.io.File(context.cacheDir, "vdex_snip_${System.nanoTime()}.png")
        val qTmp = RootSuBridge.shellQuote(tmpFile.absolutePath)
        val uid = android.os.Process.myUid()
        val ok = run("sh", "-c", "screencap -d $displayId -p $qTmp && chown $uid:$uid $qTmp && chmod 600 $qTmp") != null
        if (!ok) {
            tmpFile.delete()
            return null
        }
        val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(tmpFile.absolutePath) }.getOrNull()
        tmpFile.delete()
        return bmp
    }

    fun saveBitmapScreenshot(bitmap: android.graphics.Bitmap, crop: android.graphics.Rect? = null): Boolean {
        val target = if (crop != null && crop.width() >= 4 && crop.height() >= 4) {
            val left = crop.left.coerceIn(0, bitmap.width - 1)
            val top = crop.top.coerceIn(0, bitmap.height - 1)
            val w = crop.width().coerceIn(1, bitmap.width - left)
            val h = crop.height().coerceIn(1, bitmap.height - top)
            runCatching { android.graphics.Bitmap.createBitmap(bitmap, left, top, w, h) }.getOrNull() ?: bitmap
        } else {
            bitmap
        }
        val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val dir = "/sdcard/Pictures/Screenshots"
        val destPath = "$dir/Vdex_$ts.png"
        val cacheFile = java.io.File(context.cacheDir, "vdex_ss_$ts.png")
        val wrote = runCatching {
            java.io.FileOutputStream(cacheFile).use { out ->
                target.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            true
        }.getOrDefault(false)
        if (!wrote) return false
        val qDir = RootSuBridge.shellQuote(dir)
        val qSrc = RootSuBridge.shellQuote(cacheFile.absolutePath)
        val qDst = RootSuBridge.shellQuote(destPath)
        val copied = run("sh", "-c", "mkdir -p $qDir && cp $qSrc $qDst && rm -f $qSrc") != null
        if (copied) {
            runCatching {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(destPath), arrayOf("image/png"), null)
            }
            return true
        }
        cacheFile.delete()
        return false
    }

    fun takeScreenshot(displayId: Int = -1): Boolean {
        if (displayId > 0) {
            val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val dir = "/sdcard/Pictures/Screenshots"
            val path = "$dir/Vdex_$ts.png"
            val qDir = RootSuBridge.shellQuote(dir)
            val qPath = RootSuBridge.shellQuote(path)
            val ok = run("sh", "-c", "mkdir -p $qDir && screencap -d $displayId -p $qPath") != null
            if (ok) {
                runCatching {
                    android.media.MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("image/png"), null)
                }
                notifyAction("photo_camera", "Screenshot saved")
                return true
            }
        }
        return run("input", "keyevent", "KEYCODE_SYSRQ") != null
    }

    fun lockScreen(): Boolean =
        run("input", "keyevent", "KEYCODE_SLEEP") != null

    fun isScreenRecording(): Boolean = Companion.isScreenRecording()

    fun screenRecordingStartedAtMs(): Long = Companion.screenRecordingStartedAtMs()

    private fun notifyAction(
        symbol: String,
        label: String,
        isError: Boolean = false,
        isRecording: Boolean = false,
    ) {
        if (Companion.emitActionPill(symbol, label, isError, isRecording)) return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                android.widget.Toast.makeText(context, label, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showToast(msg: String, isError: Boolean = false) {
        notifyAction(if (isError) "error" else "info", msg, isError = isError)
    }

    private fun scanRecording(path: String) {
        runCatching {
            android.media.MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("video/mp4"), null)
        }
    }

    private fun primaryPhysicalDisplayId(): String? {
        val out = run("dumpsys", "SurfaceFlinger", "--display-id") ?: return null
        val match = Regex("Display\\s+(\\d{8,})").find(out) ?: return null
        return match.groupValues[1]
    }

    /** Starts recording Display 0 directly via root `su` when SU mode is active, else via Shizuku. */
    fun startScreenRecord(): Boolean {
        if (Companion.isScreenRecording()) return true
        val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val dir = "/sdcard/Movies/VdexRecordings"
        val path = "$dir/Vdex_$ts.mp4"
        run("mkdir", "-p", dir)

        val candidates = ArrayList<Array<String>>()
        candidates.add(arrayOf("/system/bin/screenrecord", "--time-limit", "0", path))
        candidates.add(arrayOf("/system/bin/screenrecord", "--time-limit", "180", path))
        candidates.add(arrayOf("/system/bin/screenrecord", "--size", "1280x800", "--bit-rate", "8000000", "--time-limit", "180", path))
        primaryPhysicalDisplayId()?.let { physId ->
            candidates.add(arrayOf("/system/bin/screenrecord", "--display-id", physId, "--time-limit", "180", path))
        }

        if (moe.n4tsu.dextop.RootSuBridge.isSuModeActive()) {
            return startScreenRecordViaRoot(candidates, path)
        }

        val binder = runCatching { rikka.shizuku.Shizuku.getBinder() }.getOrNull()
        if (binder == null || !binder.isBinderAlive) {
            showToast("Screen recording unavailable (enable Root or start Shizuku)", isError = true)
            return false
        }
        val shizuku = runCatching { moe.shizuku.server.IShizukuService.Stub.asInterface(binder) }.getOrNull()
        if (shizuku == null) {
            showToast("Screen recording unavailable (Shizuku service error)", isError = true)
            return false
        }

        var lastError = ""
        for (argv in candidates) {
            val proc = runCatching { shizuku.newProcess(argv, null, null) }.getOrNull() ?: continue
            val errBuf = StringBuilder()
            val exitLatch = java.util.concurrent.CountDownLatch(1)
            val errThread = Thread({
                runCatching {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream).bufferedReader().use { r ->
                        var line = r.readLine()
                        while (line != null) {
                            if (errBuf.length < 512) {
                                if (errBuf.isNotEmpty()) errBuf.append(' ')
                                errBuf.append(line.trim())
                            }
                            line = r.readLine()
                        }
                    }
                }
            }, "VdexScreenRecordErr").apply { isDaemon = true }
            val outThread = Thread({
                runCatching {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream).use { it.readBytes() }
                }
            }, "VdexScreenRecordOut").apply { isDaemon = true }
            errThread.start()
            outThread.start()
            Thread({
                runCatching { proc.waitFor() }
                exitLatch.countDown()
                val cleared = Companion.clearIfProcess(proc)
                if (cleared != null) {
                    scanRecording(cleared)
                    notifyAction("videocam", "Screen recording saved")
                }
            }, "VdexScreenRecordWait").apply { isDaemon = true }.start()

            val exitedEarly = exitLatch.await(500L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!exitedEarly) {
                Companion.setRecordingState(proc, null, null, exitLatch, path, android.os.SystemClock.elapsedRealtime())
                notifyAction("radio_button_checked", "Screen recording started", isRecording = true)
                return true
            }
            runCatching { errThread.join(150L) }
            if (errBuf.isNotEmpty()) lastError = errBuf.toString().take(120)
            runCatching { proc.destroy() }
        }

        val detail = if (lastError.isNotBlank()) ": $lastError" else ""
        showToast("Screen record failed$detail", isError = true)
        return false
    }

    private fun startScreenRecordViaRoot(candidates: List<Array<String>>, path: String): Boolean {
        var lastError = ""
        for (argv in candidates) {
            val quoted = argv.joinToString(" ") { moe.n4tsu.dextop.RootSuBridge.shellQuote(it) }
            val cmd = "echo $$; exec $quoted"
            val proc = runCatching { ProcessBuilder("su", "-c", cmd).start() }.getOrNull() ?: continue
            val errBuf = StringBuilder()
            val pidRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val exitLatch = java.util.concurrent.CountDownLatch(1)
            val outThread = Thread({
                runCatching {
                    proc.inputStream.bufferedReader().use { r ->
                        var first = true
                        var line = r.readLine()
                        while (line != null) {
                            if (first) {
                                first = false
                                val trimmed = line.trim()
                                if (trimmed.isNotEmpty() && trimmed.all(Char::isDigit)) {
                                    pidRef.set(trimmed)
                                }
                            }
                            line = r.readLine()
                        }
                    }
                }
            }, "VdexRootScreenRecordOut").apply { isDaemon = true }
            val errThread = Thread({
                runCatching {
                    proc.errorStream.bufferedReader().use { r ->
                        var line = r.readLine()
                        while (line != null) {
                            if (errBuf.length < 512) {
                                if (errBuf.isNotEmpty()) errBuf.append(' ')
                                errBuf.append(line.trim())
                            }
                            line = r.readLine()
                        }
                    }
                }
            }, "VdexRootScreenRecordErr").apply { isDaemon = true }
            outThread.start()
            errThread.start()
            Thread({
                runCatching { proc.waitFor() }
                exitLatch.countDown()
                val cleared = Companion.clearIfProcess(proc)
                if (cleared != null) {
                    scanRecording(cleared)
                    notifyAction("videocam", "Screen recording saved")
                }
            }, "VdexRootScreenRecordWait").apply { isDaemon = true }.start()

            val exitedEarly = exitLatch.await(550L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!exitedEarly) {
                Companion.setRecordingState(
                    null,
                    proc,
                    pidRef.get(),
                    exitLatch,
                    path,
                    android.os.SystemClock.elapsedRealtime(),
                )
                notifyAction("radio_button_checked", "Screen recording started", isRecording = true)
                return true
            }
            runCatching { errThread.join(150L) }
            if (errBuf.isNotEmpty()) lastError = errBuf.toString().take(120)
            runCatching { proc.destroyForcibly() }
        }
        val detail = if (lastError.isNotBlank()) ": $lastError" else ""
        showToast("Screen record failed$detail", isError = true)
        return false
    }

    /** Sends SIGINT to screenrecord so the MP4 header finalizes cleanly, then scans it into Gallery. */
    fun stopScreenRecord(): String? {
        val state = Companion.clearRecordingState() ?: return null
        val specificPid = state.pid?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        if (specificPid != null) {
            run("kill", "-2", specificPid)
        } else {
            val pids = run("pidof", "screenrecord")?.trim()?.split(Regex("\\s+")).orEmpty()
            pids.filter { it.all(Char::isDigit) && it.isNotEmpty() }.forEach { pid ->
                run("kill", "-2", pid)
            }
        }
        val exited = runCatching { state.exitLatch.await(2500L, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!exited) {
            runCatching { state.remoteProcess?.destroy() }
            runCatching { state.localProcess?.destroyForcibly() }
            runCatching { state.exitLatch.await(500L, java.util.concurrent.TimeUnit.MILLISECONDS) }
        }
        scanRecording(state.path)
        notifyAction("videocam", "Screen recording saved")
        return state.path
    }

    fun toggleScreenRecord(): Boolean =
        if (isScreenRecording()) stopScreenRecord() != null else startScreenRecord()

    @Volatile private var torchEnabledState = false

    private val hasTorchCamera: Boolean by lazy {
        runCatching {
            val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return@runCatching false
            cm.cameraIdList.any { id ->
                cm.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrDefault(false)
    }

    fun hasTorch(): Boolean = hasTorchCamera

    private val hasTelephonyHardware: Boolean by lazy {
        runCatching {
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
        }.getOrDefault(true)
    }

    private val hasBluetoothHardware: Boolean by lazy {
        runCatching {
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH)
        }.getOrDefault(true)
    }

    fun hasTelephony(): Boolean = hasTelephonyHardware
    fun hasBluetooth(): Boolean = hasBluetoothHardware

    /**
     * Dynamically reads the device's stock Android / Samsung One UI `sysui_qs_tiles` list
     * and maps every supported built-in and `custom(...)` OEM tile in the exact stock order.
     */
    fun discoverStockQsTileSpecs(): List<QsTileSpec> {
        val raw = runCatching { Settings.Secure.getString(resolver, "sysui_qs_tiles") }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: run("settings", "get", "secure", "sysui_qs_tiles")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
            ?: ""
        if (raw.isBlank()) {
            return QuickSettingsLayout.defaultTiles.filter { spec ->
                when (spec.id) {
                    "mobile_data" -> hasTelephony()
                    "bluetooth" -> hasBluetooth()
                    "torch" -> hasTorch()
                    else -> true
                }
            }
        }
        val parsed = raw.split(',').mapNotNull { token ->
            QuickSettingsLayout.resolveStockToken(
                rawToken = token,
                hasTelephony = hasTelephony(),
                hasBluetooth = hasBluetooth(),
                hasTorch = hasTorch(),
            )
        }.distinctBy { it.id }
        val base = if (parsed.isNotEmpty()) parsed else QuickSettingsLayout.defaultTiles.filter { spec ->
            when (spec.id) {
                "mobile_data" -> hasTelephony()
                "bluetooth" -> hasBluetooth()
                "torch" -> hasTorch()
                else -> true
            }
        }
        // On Samsung One UI, Wi-Fi and Bluetooth sit side-by-side as 2x1 pills on the top row.
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            val top = buildList {
                add(QsTileSpec("wifi", 2))
                if (hasBluetooth()) add(QsTileSpec("bluetooth", 2))
            }
            val topIds = top.map { it.id }.toSet()
            return top + base.filterNot { it.id in topIds }
        }
        return base
    }

    fun torchEnabled(): Boolean = torchEnabledState

    fun setTorch(enabled: Boolean): Boolean = runCatching {
        val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return false
        val camId = cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return false
        cm.setTorchMode(camId, enabled)
        torchEnabledState = enabled
        true
    }.getOrDefault(false)

    fun locationEnabled(): Boolean = runCatching {
        val lm = context.getSystemService(android.location.LocationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lm?.isLocationEnabled == true
        else Settings.Secure.getInt(resolver, Settings.Secure.LOCATION_MODE, 0) != 0
    }.getOrDefault(false)

    fun setLocationEnabled(enabled: Boolean): Boolean {
        val cliOk = run("cmd", "location", "set-location-enabled", enabled.toString()) != null
        val legacyOk = run("settings", "put", "secure", "location_mode", if (enabled) "3" else "0") != null
        return cliOk || legacyOk
    }

    data class OemQsTile(
        val id: String,
        val component: String,
        val label: String,
        val symbol: String,
        val inActivePanel: Boolean,
    )

    /**
     * Discovers every real Quick Settings TileService installed on this device (Samsung One UI,
     * AOSP, and third-party apps), including tiles not currently added to the OEM QS panel.
     */
    fun discoverOemQsTiles(): List<OemQsTile> {
        val activeRaw = runCatching { Settings.Secure.getString(resolver, "sysui_qs_tiles") }.getOrNull().orEmpty()
        val activeComponents = Regex("custom\\(([^)]+)\\)").findAll(activeRaw).map { it.groupValues[1] }.toSet()
        val pm = context.packageManager
        val intent = Intent("android.service.quicksettings.action.QS_TILE")
        val services = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = LinkedHashSet<String>()
        val result = ArrayList<OemQsTile>()
        for (ri in services) {
            val si = ri.serviceInfo ?: continue
            if (!si.enabled) continue
            val comp = "${si.packageName}/${si.name}"
            if (!seen.add(comp)) continue
            val shortComp = if (si.name.startsWith(si.packageName)) {
                "${si.packageName}/${si.name.removePrefix(si.packageName)}"
            } else comp
            val label = runCatching { ri.loadLabel(pm)?.toString()?.trim() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: si.name.substringAfterLast('.')
            val lower = "${si.name} $label".lowercase()
            val symbol = when {
                "record" in lower || "capture" in lower -> "videocam"
                "battery" in lower || "power" in lower -> "battery_saver"
                "dolby" in lower || "sound" in lower || "audio" in lower -> "volume_up"
                "share" in lower || "visibility" in lower -> "share"
                "qr" in lower || "scan" in lower -> "qr_code_scanner"
                "secure" in lower || "knox" in lower || "lock" in lower -> "lock"
                "dex" in lower || "desktop" in lower -> "desktop_windows"
                "caption" in lower -> "closed_caption"
                "routine" in lower || "mode" in lower -> "auto_awesome"
                "wifi" in lower || "wfc" in lower -> "wifi"
                "camera" in lower -> "photo_camera"
                "mic" in lower -> "mic"
                else -> "tune"
            }
            val inActive = comp in activeComponents || shortComp in activeComponents
            result += OemQsTile(
                id = "oem:$comp",
                component = comp,
                label = label,
                symbol = symbol,
                inActivePanel = inActive,
            )
        }
        return result.sortedWith(compareByDescending<OemQsTile> { it.inActivePanel }.thenBy { it.label.lowercase() })
    }

    data class LiveOemTileState(
        val active: Boolean,
        val subtitle: String? = null,
    )

    /**
     * Triggers any installed OEM or third-party TileService via privileged `cmd statusbar click-tile`.
     * When a tile is not yet pinned in SystemUI's active bar, temporarily registers it with
     * `add-tile`, clicks it, and cleans up so every phone QS tile works with one tap.
     */
    fun clickOemTile(component: String): Boolean {
        val raw = component.removePrefix("custom(").removeSuffix(")").trim()
        if (raw.isEmpty() || raw.length > 200 ||
            !raw.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '/' || it == '$' || it == '-' }
        ) {
            return false
        }
        if (run("cmd", "statusbar", "click-tile", raw) != null) return true
        if (run("cmd", "statusbar", "click-tile", "custom($raw)") != null) return true
        // Fallback for unpinned TileServices: add -> click -> remove cleanly.
        val added = run("cmd", "statusbar", "add-tile", raw) != null
        if (added) {
            val clicked = run("cmd", "statusbar", "click-tile", raw) != null ||
                run("cmd", "statusbar", "click-tile", "custom($raw)") != null
            run("cmd", "statusbar", "remove-tile", raw)
            if (clicked) return true
        }
        return false
    }

    /**
     * Batch-reads live ON/OFF state and secondary labels for all discovered phone QS tiles
     * from SystemUI's QSTileHost dump in a single privileged call, with settings fallback.
     */
    fun readAllLiveOemTileStates(tiles: List<OemQsTile>): Map<String, LiveOemTileState> {
        if (tiles.isEmpty()) return emptyMap()
        val dump = run(
            "sh", "-c",
            "dumpsys activity service com.android.systemui/.SystemUIService 2>/dev/null | grep -E 'custom\\(|Tile\\.(state|label|secondaryLabel)=' | head -n 400",
        ).orEmpty()
        val byComp = HashMap<String, LiveOemTileState>()
        if (dump.isNotBlank()) {
            val customRe = Regex("""custom\(([^)]+)\)""")
            val stateRe = Regex("""state=(\d+)""")
            val subRe = Regex("""secondaryLabel=([^,\]]+)""")
            var currentKey: String? = null
            var curState = 0
            var curSub: String? = null
            fun flush() {
                val k = currentKey ?: return
                byComp[k.lowercase()] = LiveOemTileState(active = curState == 2, subtitle = curSub)
            }
            for (rawLine in dump.lineSequence()) {
                val line = rawLine.trim()
                val customMatch = customRe.find(line)
                if (customMatch != null) {
                    flush()
                    currentKey = customMatch.groupValues[1]
                    curState = 0
                    curSub = null
                    continue
                }
                if (currentKey == null) continue
                stateRe.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { curState = it }
                subRe.find(line)?.groupValues?.get(1)?.trim()
                    ?.takeIf { it.isNotBlank() && it != "null" }?.let { curSub = it }
            }
            flush()
        }
        return tiles.associate { oem ->
            val shortComp = if (oem.component.contains('/')) {
                val parts = oem.component.split('/', limit = 2)
                if (parts[1].startsWith(parts[0])) "${parts[0]}/${parts[1].removePrefix(parts[0])}" else oem.component
            } else oem.component
            val live = byComp[oem.component.lowercase()] ?: byComp[shortComp.lowercase()]
            val state = live ?: LiveOemTileState(active = readOemTileState(oem.component))
            oem.id to state
        }
    }

    /** Reads live ON/OFF state for known OEM tiles when backed by system/global/secure settings. */
    fun readOemTileState(component: String): Boolean {
        val c = component.lowercase()
        return when {
            "dolby" in c -> readSetting("system", "dolby_enable") == "1"
            "batterymode" in c || "powersaving" in c -> readSetting("global", "low_power") == "1"
            "bluelight" in c || "eyecomfort" in c -> readSetting("system", "blue_light_filter") == "1"
            "extradim" in c || "reduce_bright" in c -> readSetting("secure", "reduce_bright_colors_activated") == "1"
            "mctileservice" in c || "inputshare" in c -> readSetting("system", "multi_control_enabled") == "1"
            "hotspot" in c -> hotspotEnabled()
            "nfc" in c -> nfcEnabled()
            "sync" in c -> autoSyncEnabled()
            else -> false
        }
    }

    /** Resolves the exact Android / OEM Settings Intent for a discovered phone QS tile. */
    fun resolveOemTileSettingsIntent(component: String, label: String): Intent {
        val raw = component.removePrefix("custom(").removeSuffix(")")
        val pkg = raw.substringBefore('/', "")
        val pm = context.packageManager
        // 1. Official AOSP TileService preferences contract (ACTION_QS_TILE_PREFERENCES)
        if (pkg.isNotBlank()) {
            val prefIntent = Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES").apply {
                setPackage(pkg)
                val comp = android.content.ComponentName.unflattenFromString(raw)
                if (comp != null) putExtra(Intent.EXTRA_COMPONENT_NAME, comp)
            }
            val resolved = runCatching { pm.resolveActivity(prefIntent, 0) }.getOrNull()
            if (resolved != null) return prefIntent
        }
        // 2. Device / Samsung One UI & AOSP known OEM tile -> exact Settings page
        val lower = "$raw $label".lowercase()
        val mappedAction = when {
            "dolby" in lower || "sound" in lower || "audio" in lower -> Settings.ACTION_SOUND_SETTINGS
            "eye" in lower || "bluelight" in lower || "night" in lower -> "android.settings.NIGHT_DISPLAY_SETTINGS"
            "extradim" in lower || "reduce_bright" in lower || "caption" in lower -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "power" in lower || "battery" in lower -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "dex" in lower || "desktop" in lower || "display" in lower || "screen" in lower -> Settings.ACTION_DISPLAY_SETTINGS
            "cast" in lower || "smartview" in lower || "mirror" in lower -> Settings.ACTION_CAST_SETTINGS
            "share" in lower || "nearby" in lower || "quickshare" in lower || "multi_control" in lower -> Settings.ACTION_WIRELESS_SETTINGS
            "wifi" in lower || "wfc" in lower -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" in lower -> Settings.ACTION_BLUETOOTH_SETTINGS
            "location" in lower || "gps" in lower -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "secure" in lower || "knox" in lower || "privacy" in lower || "lock" in lower -> Settings.ACTION_SECURITY_SETTINGS
            "dnd" in lower || "routine" in lower || "mode" in lower -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
            "nfc" in lower -> Settings.ACTION_NFC_SETTINGS
            "vpn" in lower -> Settings.ACTION_VPN_SETTINGS
            "hotspot" in lower || "tether" in lower -> "android.settings.TETHER_SETTINGS"
            else -> null
        }
        if (mappedAction != null) {
            val intent = Intent(mappedAction)
            if (runCatching { pm.resolveActivity(intent, 0) }.getOrNull() != null) return intent
        }
        // 3. Owning package launcher or app details fallback
        if (pkg.isNotBlank()) {
            runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()?.let { return it }
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg"))
        }
        return Intent(Settings.ACTION_SETTINGS)
    }

    private fun readSetting(table: String, key: String): String =
        run("settings", "get", table, key)?.trim().orEmpty()
    // endregion

    companion object {
        private data class ActiveRecording(
            val remoteProcess: moe.shizuku.server.IRemoteProcess?,
            val localProcess: Process?,
            val pid: String?,
            val exitLatch: java.util.concurrent.CountDownLatch,
            val path: String,
        )

        data class ActionPillEvent(
            val symbol: String,
            val label: String,
            val isError: Boolean = false,
            val isRecording: Boolean = false,
        )

        @Volatile private var activeRecording: ActiveRecording? = null
        @Volatile private var activeRecordingStartedAtMs: Long = 0L
        private val screenRecordListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
        private val actionPillListeners = java.util.concurrent.CopyOnWriteArrayList<(ActionPillEvent) -> Unit>()

        fun isScreenRecording(): Boolean = activeRecording != null
        fun screenRecordingStartedAtMs(): Long = activeRecordingStartedAtMs

        fun addScreenRecordListener(listener: () -> Unit) {
            if (!screenRecordListeners.contains(listener)) screenRecordListeners.add(listener)
        }

        fun removeScreenRecordListener(listener: () -> Unit) {
            screenRecordListeners.remove(listener)
        }

        fun addActionPillListener(listener: (ActionPillEvent) -> Unit) {
            if (!actionPillListeners.contains(listener)) actionPillListeners.add(listener)
        }

        fun removeActionPillListener(listener: (ActionPillEvent) -> Unit) {
            actionPillListeners.remove(listener)
        }

        fun emitActionPill(
            symbol: String,
            label: String,
            isError: Boolean = false,
            isRecording: Boolean = false,
        ): Boolean {
            if (actionPillListeners.isEmpty()) return false
            val event = ActionPillEvent(symbol, label, isError, isRecording)
            actionPillListeners.forEach { runCatching { it(event) } }
            return true
        }

        private fun setRecordingState(
            remoteProcess: moe.shizuku.server.IRemoteProcess?,
            localProcess: Process?,
            pid: String?,
            exitLatch: java.util.concurrent.CountDownLatch,
            path: String,
            startedAtMs: Long,
        ) {
            activeRecording = ActiveRecording(remoteProcess, localProcess, pid, exitLatch, path)
            activeRecordingStartedAtMs = startedAtMs
            screenRecordListeners.forEach { runCatching { it() } }
        }

        private fun clearRecordingState(): ActiveRecording? {
            val prev = activeRecording
            activeRecording = null
            activeRecordingStartedAtMs = 0L
            if (prev != null) screenRecordListeners.forEach { runCatching { it() } }
            return prev
        }

        private fun clearIfProcess(process: Any): String? {
            val cur = activeRecording
            if (cur == null || (cur.remoteProcess !== process && cur.localProcess !== process)) return null
            activeRecording = null
            activeRecordingStartedAtMs = 0L
            screenRecordListeners.forEach { runCatching { it() } }
            return cur.path
        }
    }
}
