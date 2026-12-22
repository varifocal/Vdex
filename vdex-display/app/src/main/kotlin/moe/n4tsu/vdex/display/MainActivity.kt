package moe.n4tsu.vdex.display

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

data class DiscoveredHost(
    val name: String,
    val ip: String,
    val port: Int,
)

/**
 * Clean, utilitarian Material 3 Expressive receiver screen for Vdex Display.
 * Supports LAN discovery (NSD + JmDNS), direct 127.0.0.1 loopback, USB OTG/ADB,
 * manual IP:port entry, and stream preferences.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val ACTION_USB_ACCESSORY_PERMISSION = "com.varifocal.vdex.display.USB_ACCESSORY_PERMISSION"
        private const val PREFS_NAME = "vdex_display"
        private const val KEY_LAST_HOST = "last_host"
        private const val KEY_LAST_PASSWORD = "last_password"
        private const val KEY_RECENT_HOSTS = "recent_hosts"
        private const val KEY_MIRROR_MODE = "mirror_mode"
        private const val KEY_WANT_AUDIO = "want_audio"
        private const val KEY_TARGET_FPS = "target_fps"
        private const val KEY_SHOW_HUD = "show_hud"
    }

    private var nsdManager: NsdManager? = null
    private var usbReceiver: BroadcastReceiver? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var jmdns: JmDNS? = null
    private val discovering = AtomicBoolean(false)
    private val discoveredMap = ConcurrentHashMap<String, Pair<String, Int>>()

    private val discoveredHostsState = mutableStateOf<List<DiscoveredHost>>(emptyList())
    private val recentHostsState = mutableStateOf<List<String>>(emptyList())
    private val statusTextState = mutableStateOf("Scanning LAN…")
    private val usbAccessoryDetectedState = mutableStateOf(false)
    private val hostInputState = mutableStateOf("")
    private val passwordInputState = mutableStateOf("")
    private val mirrorModeState = mutableStateOf(false)
    private val wantAudioState = mutableStateOf(true)
    private val targetFpsState = mutableIntStateOf(0)
    private val showHudState = mutableStateOf(true)
    private val passwordPromptHostState = mutableStateOf<Pair<String, Int>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        hostInputState.value = prefs.getString(KEY_LAST_HOST, "").orEmpty()
        passwordInputState.value = prefs.getString(KEY_LAST_PASSWORD, "").orEmpty()
        mirrorModeState.value = prefs.getBoolean(KEY_MIRROR_MODE, false)
        wantAudioState.value = prefs.getBoolean(KEY_WANT_AUDIO, true)
        targetFpsState.intValue = prefs.getInt(KEY_TARGET_FPS, 0)
        showHudState.value = prefs.getBoolean(KEY_SHOW_HUD, true)
        recentHostsState.value = loadRecentHosts(prefs)

        setContent {
            VdexDisplayTheme {
                VdexDisplayScreen(
                    discoveredHosts = discoveredHostsState.value,
                    recentHosts = recentHostsState.value,
                    statusText = statusTextState.value,
                    usbAccessoryDetected = usbAccessoryDetectedState.value,
                    hostInput = hostInputState.value,
                    passwordInput = passwordInputState.value,
                    mirrorMode = mirrorModeState.value,
                    wantAudio = wantAudioState.value,
                    targetFps = targetFpsState.intValue,
                    showHud = showHudState.value,
                    passwordPromptTarget = passwordPromptHostState.value,
                    onHostInputChange = { hostInputState.value = it },
                    onPasswordInputChange = { passwordInputState.value = it },
                    onMirrorModeChange = {
                        mirrorModeState.value = it
                        prefs.edit().putBoolean(KEY_MIRROR_MODE, it).apply()
                    },
                    onWantAudioChange = {
                        wantAudioState.value = it
                        prefs.edit().putBoolean(KEY_WANT_AUDIO, it).apply()
                    },
                    onTargetFpsChange = {
                        targetFpsState.intValue = it
                        prefs.edit().putInt(KEY_TARGET_FPS, it).apply()
                    },
                    onShowHudChange = {
                        showHudState.value = it
                        prefs.edit().putBoolean(KEY_SHOW_HUD, it).apply()
                    },
                    onRefreshDiscovery = { restartDiscovery() },
                    onConnectUsb = { connectViaUsb() },
                    onConnectLocal = { launchClient("127.0.0.1", VdexDisplayProtocol.DEFAULT_PORT) },
                    onConnectHost = { ip, port -> launchClient(ip, port) },
                    onConnectManual = { connectManual(hostInputState.value) },
                    onRemoveRecentHost = { removeRecentHost(it) },
                    onDismissPasswordPrompt = { passwordPromptHostState.value = null },
                    onSubmitPasswordPrompt = { host, port, entered ->
                        passwordPromptHostState.value = null
                        if (entered.isNotBlank()) {
                            passwordInputState.value = entered.trim()
                            launchClient(host, port, entered.trim())
                        }
                    },
                )
            }
        }
        checkUsbAccessoryLaunch(intent, requestIfMissing = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        checkUsbAccessoryLaunch(intent, requestIfMissing = true)
    }

    override fun onStart() {
        super.onStart()
        refreshUsbAccessoryStatus()
        registerUsbReceiver()
        startDiscovery()
        checkUsbAccessoryLaunch(intent, requestIfMissing = false)
    }

    override fun onStop() {
        stopDiscovery()
        unregisterUsbReceiver()
        super.onStop()
    }

    private fun refreshUsbAccessoryStatus() {
        val usb = getSystemService(Context.USB_SERVICE) as? UsbManager
        usbAccessoryDetectedState.value = usb?.let { findVdexAccessory(it) } != null
    }

    private fun findVdexAccessory(usb: UsbManager): UsbAccessory? =
        usb.accessoryList?.firstOrNull { it.manufacturer == "Vdex" && it.model == "VdexDisplay" }
            ?: usb.accessoryList?.firstOrNull()

    private fun launchUsbOtgClient() {
        startActivity(
            Intent(this, DisplayClientActivity::class.java).apply {
                putExtra("usb_otg", true)
                putExtra("mirror", mirrorModeState.value)
                putExtra("want_audio", wantAudioState.value)
                putExtra("target_fps", targetFpsState.intValue)
                putExtra("show_hud", showHudState.value)
            }
        )
    }

    private fun requestAccessoryPermission(usb: UsbManager, accessory: UsbAccessory) {
        val intent = Intent(ACTION_USB_ACCESSORY_PERMISSION).setPackage(packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(this, 0, intent, flags)
        statusTextState.value = "Allow USB accessory prompt"
        runCatching { usb.requestPermission(accessory, pi) }
    }

    private fun connectViaUsb() {
        val usb = getSystemService(Context.USB_SERVICE) as? UsbManager
        val acc = usb?.let { findVdexAccessory(it) }
        if (usb != null && acc != null) {
            usbAccessoryDetectedState.value = true
            if (usb.hasPermission(acc)) {
                launchUsbOtgClient()
            } else {
                requestAccessoryPermission(usb, acc)
            }
            return
        }
        launchClient("127.0.0.1", VdexDisplayProtocol.DEFAULT_PORT)
    }

    private fun checkUsbAccessoryLaunch(launchIntent: Intent?, requestIfMissing: Boolean = true) {
        val usb = getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        val accessory = findVdexAccessory(usb)
        usbAccessoryDetectedState.value = accessory != null
        if (accessory == null) return
        if (usb.hasPermission(accessory)) {
            launchUsbOtgClient()
        } else if (requestIfMissing) {
            requestAccessoryPermission(usb, accessory)
        }
    }

    private fun registerUsbReceiver() {
        if (usbReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_USB_ACCESSORY_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) launchUsbOtgClient() else statusTextState.value = "USB permission denied"
            }
        }
        val filter = IntentFilter(ACTION_USB_ACCESSORY_PERMISSION)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            usbReceiver = receiver
        }
    }

    private fun unregisterUsbReceiver() {
        val receiver = usbReceiver ?: return
        usbReceiver = null
        runCatching { unregisterReceiver(receiver) }
    }

    private fun connectManual(rawInput: String) {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return
        val parts = raw.split(":")
        val ip = parts[0].trim()
        if (ip.isEmpty()) return
        val port = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(1, 65535)
            ?: VdexDisplayProtocol.DEFAULT_PORT
        val formatted = if (port == VdexDisplayProtocol.DEFAULT_PORT) ip else "$ip:$port"
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_LAST_HOST, formatted).apply()
        recordRecentHost(formatted)
        launchClient(ip, port)
    }

    private fun launchClient(host: String, port: Int, explicitPassword: String? = null) {
        val pass = (explicitPassword ?: passwordInputState.value).trim()
        if (pass.isEmpty()) {
            passwordPromptHostState.value = host to port
            return
        }
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_PASSWORD, pass).apply()
        val formatted = if (port == VdexDisplayProtocol.DEFAULT_PORT) host else "$host:$port"
        recordRecentHost(formatted)
        startActivity(
            Intent(this, DisplayClientActivity::class.java).apply {
                putExtra("host", host)
                putExtra("port", port)
                putExtra("password", pass)
                putExtra("mirror", mirrorModeState.value)
                putExtra("want_audio", wantAudioState.value)
                putExtra("target_fps", targetFpsState.intValue)
                putExtra("show_hud", showHudState.value)
            }
        )
    }

    private fun loadRecentHosts(prefs: android.content.SharedPreferences): List<String> =
        prefs.getString(KEY_RECENT_HOSTS, "").orEmpty()
            .split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)

    private fun recordRecentHost(entry: String) {
        if (entry == "127.0.0.1") return
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val updated = (listOf(entry) + loadRecentHosts(prefs)).distinct().take(4)
        prefs.edit().putString(KEY_RECENT_HOSTS, updated.joinToString("|")).apply()
        recentHostsState.value = updated
    }

    private fun removeRecentHost(entry: String) {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val updated = loadRecentHosts(prefs).filterNot { it == entry }
        prefs.edit().putString(KEY_RECENT_HOSTS, updated.joinToString("|")).apply()
        recentHostsState.value = updated
    }

    private fun refreshHostList() {
        val snapshot = discoveredMap.entries
            .map { DiscoveredHost(name = it.key, ip = it.value.first, port = it.value.second) }
            .sortedBy { it.name.lowercase() }
            .distinctBy { it.ip to it.port }
        runOnUiThread {
            discoveredHostsState.value = snapshot
            statusTextState.value = when {
                snapshot.isNotEmpty() -> "${snapshot.size} host${if (snapshot.size == 1) "" else "s"} on LAN"
                usbAccessoryDetectedState.value -> "USB OTG ready"
                else -> "Scanning LAN…"
            }
        }
    }

    private fun restartDiscovery() {
        stopDiscovery()
        discoveredMap.clear()
        discoveredHostsState.value = emptyList()
        refreshUsbAccessoryStatus()
        statusTextState.value = "Scanning LAN…"
        startDiscovery()
    }

    private fun startDiscovery() {
        if (!discovering.compareAndSet(false, true)) return
        runCatching {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("vdex-nsd")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val mgr = getSystemService(Context.NSD_SERVICE) as? NsdManager
            nsdManager = mgr
            if (mgr != null) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) {}
                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        if (!serviceInfo.serviceType.trim('.').equals("_vdex._tcp", ignoreCase = true)) return
                        @Suppress("DEPRECATION")
                        mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val ip = info.host?.hostAddress ?: return
                                discoveredMap[info.serviceName] = ip to info.port
                                refreshHostList()
                            }
                        })
                    }
                    override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                        discoveredMap.remove(serviceInfo.serviceName)
                        refreshHostList()
                    }
                    override fun onDiscoveryStopped(serviceType: String) {}
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                }
                discoveryListener = listener
                mgr.discoverServices(VdexDisplayProtocol.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }
            Thread({
                runCatching {
                    val bindAddr = preferredLanInetAddress()
                    val mdns = if (bindAddr != null) JmDNS.create(bindAddr) else JmDNS.create()
                    if (!discovering.get()) {
                        runCatching { mdns.close() }
                        return@runCatching
                    }
                    jmdns = mdns
                    mdns.addServiceListener("_vdex._tcp.local.", object : ServiceListener {
                        override fun serviceAdded(event: ServiceEvent) {
                            mdns.requestServiceInfo(event.type, event.name, true)
                        }
                        override fun serviceRemoved(event: ServiceEvent) {
                            discoveredMap.remove(event.name)
                            refreshHostList()
                        }
                        override fun serviceResolved(event: ServiceEvent) {
                            val ip = event.info.inet4Addresses.firstOrNull()?.hostAddress ?: return
                            discoveredMap[event.name] = ip to event.info.port
                            refreshHostList()
                        }
                    })
                }
            }, "vdex-jmdns").start()
        }
    }

    private fun stopDiscovery() {
        discovering.set(false)
        runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        discoveryListener = null
        val activeMdns = jmdns
        jmdns = null
        if (activeMdns != null) {
            Thread({ runCatching { activeMdns.close() } }, "vdex-jmdns-close").start()
        }
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    private fun preferredLanInetAddress(): InetAddress? = runCatching {
        val ranked = mutableListOf<Pair<Int, Inet4Address>>()
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val n = iface.name.orEmpty().lowercase()
            if (n.startsWith("rmnet") || n.startsWith("v4-rmnet") || n.startsWith("ccmni") ||
                n.startsWith("dummy") || n.startsWith("tun") || n.startsWith("p2p")
            ) continue
            val prio = when {
                n.startsWith("wlan") -> 0
                n.startsWith("ap") || n.startsWith("swlan") -> 1
                n.startsWith("rndis") || n.startsWith("usb") -> 2
                n.startsWith("eth") -> 3
                else -> 4
            }
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    ranked.add(prio to addr)
                }
            }
        }
        ranked.minByOrNull { it.first }?.second
    }.getOrNull()
}

@Composable
private fun VdexDisplayScreen(
    discoveredHosts: List<DiscoveredHost>,
    recentHosts: List<String>,
    statusText: String,
    usbAccessoryDetected: Boolean,
    hostInput: String,
    passwordInput: String,
    mirrorMode: Boolean,
    wantAudio: Boolean,
    targetFps: Int,
    showHud: Boolean,
    passwordPromptTarget: Pair<String, Int>?,
    onHostInputChange: (String) -> Unit,
    onPasswordInputChange: (String) -> Unit,
    onMirrorModeChange: (Boolean) -> Unit,
    onWantAudioChange: (Boolean) -> Unit,
    onTargetFpsChange: (Int) -> Unit,
    onShowHudChange: (Boolean) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onConnectUsb: () -> Unit,
    onConnectLocal: () -> Unit,
    onConnectHost: (String, Int) -> Unit,
    onConnectManual: () -> Unit,
    onRemoveRecentHost: (String) -> Unit,
    onDismissPasswordPrompt: () -> Unit,
    onSubmitPasswordPrompt: (String, Int, String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var passwordVisible by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = cs.surface) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Simple, utilitarian top header — no gradient banner
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "Vdex Display",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onRefreshDiscovery) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Rescan",
                            tint = cs.onSurfaceVariant,
                        )
                    }
                }

                // Hosts panel
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Hosts",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        if (discoveredHosts.isEmpty()) {
                            Text(
                                text = "No LAN hosts found yet. Start Vdex Display on your host device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        } else {
                            discoveredHosts.forEach { host ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(cs.surfaceContainerHigh)
                                        .clickable { onConnectHost(host.ip, host.port) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Wifi,
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = host.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${host.ip}:${host.port}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { onConnectHost(host.ip, host.port) },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text("Connect")
                                    }
                                }
                            }
                        }

                        if (recentHosts.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                recentHosts.forEach { entry ->
                                    FilterChip(
                                        selected = false,
                                        onClick = {
                                            onHostInputChange(entry)
                                            val p = entry.split(":")
                                            onConnectHost(
                                                p[0],
                                                p.getOrNull(1)?.toIntOrNull() ?: VdexDisplayProtocol.DEFAULT_PORT,
                                            )
                                        },
                                        label = { Text(entry) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove",
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { onRemoveRecentHost(entry) },
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onConnectLocal,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Rounded.DesktopWindows, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("This device")
                            }
                            if (usbAccessoryDetected) {
                                Button(
                                    onClick = onConnectUsb,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("USB OTG")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = onConnectUsb,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("USB / ADB")
                                }
                            }
                        }
                    }
                }

                // Direct IP + password panel
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Direct connection",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = hostInput,
                                onValueChange = onHostInputChange,
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Host IP or IP:Port") },
                                placeholder = { Text("192.168.1.57") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(onGo = { onConnectManual() }),
                            )
                            Button(
                                onClick = onConnectManual,
                                enabled = hostInput.isNotBlank(),
                                modifier = Modifier.height(54.dp),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Connect")
                            }
                        }
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = onPasswordInputChange,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            label = { Text("Pairing password") },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = null,
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        )
                    }
                }

                // Stream preferences panel
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Stream options",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !mirrorMode,
                                onClick = { onMirrorModeChange(false) },
                                label = { Text("Secondary") },
                            )
                            FilterChip(
                                selected = mirrorMode,
                                onClick = { onMirrorModeChange(true) },
                                label = { Text("Mirror") },
                            )
                            Spacer(Modifier.weight(1f))
                            listOf(0 to "Auto", 60 to "60", 30 to "30").forEach { (fps, label) ->
                                FilterChip(
                                    selected = targetFps == fps,
                                    onClick = { onTargetFpsChange(fps) },
                                    label = { Text(label) },
                                )
                            }
                        }
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Stream audio", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                            Switch(checked = wantAudio, onCheckedChange = onWantAudioChange)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Show telemetry HUD", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                            Switch(checked = showHud, onCheckedChange = onShowHudChange)
                        }
                    }
                }
            }
        }
    }

    if (passwordPromptTarget != null) {
        val (targetHost, targetPort) = passwordPromptTarget
        var dialogPass by remember(targetHost, targetPort) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismissPasswordPrompt,
            title = { Text("Pairing password") },
            text = {
                OutlinedTextField(
                    value = dialogPass,
                    onValueChange = { dialogPass = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Code for $targetHost:$targetPort") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = { onSubmitPasswordPrompt(targetHost, targetPort, dialogPass) },
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = { onSubmitPasswordPrompt(targetHost, targetPort, dialogPass) },
                    enabled = dialogPass.isNotBlank(),
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPasswordPrompt) { Text("Cancel") }
            },
        )
    }
}
