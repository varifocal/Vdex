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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
 * Material 3 Expressive discovery & receiver configuration screen for phones,
 * tablets, and Android TV. Supports Wi-Fi LAN discovery (NSD + JmDNS for
 * `_vdex._tcp.`), wired USB (AOA 2.0 or `adb reverse` on 127.0.0.1:47920),
 * recent hosts, manual IP:port entry, and stream preferences.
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

    // Compose UI state
    private val discoveredHostsState = mutableStateOf<List<DiscoveredHost>>(emptyList())
    private val recentHostsState = mutableStateOf<List<String>>(emptyList())
    private val statusTextState = mutableStateOf("Scanning Wi-Fi LAN for Vdex hosts…")
    private val isScanningState = mutableStateOf(true)
    private val usbAccessoryDetectedState = mutableStateOf(false)
    private val hostInputState = mutableStateOf("")
    private val passwordInputState = mutableStateOf("")
    private val mirrorModeState = mutableStateOf(false)
    private val wantAudioState = mutableStateOf(true)
    private val targetFpsState = mutableIntStateOf(0) // 0 = Auto (display refresh rate)
    private val showHudState = mutableStateOf(true)
    private val localIpState = mutableStateOf("")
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
        localIpState.value = preferredLanInetAddress()?.hostAddress.orEmpty()

        val dm = resources.displayMetrics
        val displayW = (dm.widthPixels and 1.inv()).coerceAtLeast(640)
        val displayH = (dm.heightPixels and 1.inv()).coerceAtLeast(360)
        val displayDpi = dm.densityDpi.coerceIn(120, 480)
        val nativeHz = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.refreshRate else null
        }.getOrNull()?.toInt()?.coerceIn(30, 120) ?: 60

        setContent {
            VdexDisplayTheme {
                VdexDisplayHomeScreen(
                    discoveredHosts = discoveredHostsState.value,
                    recentHosts = recentHostsState.value,
                    statusText = statusTextState.value,
                    isScanning = isScanningState.value,
                    usbAccessoryDetected = usbAccessoryDetectedState.value,
                    hostInput = hostInputState.value,
                    passwordInput = passwordInputState.value,
                    mirrorMode = mirrorModeState.value,
                    wantAudio = wantAudioState.value,
                    targetFps = targetFpsState.intValue,
                    showHud = showHudState.value,
                    receiverSpec = "${displayW}×${displayH} · ${nativeHz} Hz · ${displayDpi} dpi",
                    localIp = localIpState.value,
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
        localIpState.value = preferredLanInetAddress()?.hostAddress.orEmpty()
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
        statusTextState.value = "Tap Allow on the USB accessory prompt"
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
        // Fallback for wired ADB reverse (adb reverse tcp:47920 tcp:47920)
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
                if (granted) {
                    launchUsbOtgClient()
                } else {
                    statusTextState.value = "USB accessory permission denied"
                }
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
        runOnUiThread {
            discoveredHostsState.value = snapshot
            statusTextState.value = when {
                snapshot.isNotEmpty() -> "Found ${snapshot.size} Vdex host${if (snapshot.size == 1) "" else "s"} on Wi-Fi"
                usbAccessoryDetectedState.value -> "USB OTG host detected · ready to connect"
                else -> "Scanning Wi-Fi LAN for Vdex hosts…"
            }
        }
    }

    private fun restartDiscovery() {
        stopDiscovery()
        discoveredMap.clear()
        discoveredHostsState.value = emptyList()
        localIpState.value = preferredLanInetAddress()?.hostAddress.orEmpty()
        refreshUsbAccessoryStatus()
        statusTextState.value = "Rescanning Wi-Fi LAN…"
        startDiscovery()
    }

    private fun startDiscovery() {
        if (!discovering.compareAndSet(false, true)) return
        isScanningState.value = true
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
        isScanningState.value = false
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
private fun VdexDisplayHomeScreen(
    discoveredHosts: List<DiscoveredHost>,
    recentHosts: List<String>,
    statusText: String,
    isScanning: Boolean,
    usbAccessoryDetected: Boolean,
    hostInput: String,
    passwordInput: String,
    mirrorMode: Boolean,
    wantAudio: Boolean,
    targetFps: Int,
    showHud: Boolean,
    receiverSpec: String,
    localIp: String,
    passwordPromptTarget: Pair<String, Int>?,
    onHostInputChange: (String) -> Unit,
    onPasswordInputChange: (String) -> Unit,
    onMirrorModeChange: (Boolean) -> Unit,
    onWantAudioChange: (Boolean) -> Unit,
    onTargetFpsChange: (Int) -> Unit,
    onShowHudChange: (Boolean) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onConnectUsb: () -> Unit,
    onConnectHost: (String, Int) -> Unit,
    onConnectManual: () -> Unit,
    onRemoveRecentHost: (String) -> Unit,
    onDismissPasswordPrompt: () -> Unit,
    onSubmitPasswordPrompt: (String, Int, String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var passwordVisible by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.surface,
    ) {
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
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Hero header card
                HeroHeaderCard(
                    statusText = statusText,
                    isScanning = isScanning,
                    hasHosts = discoveredHosts.isNotEmpty() || usbAccessoryDetected,
                    receiverSpec = receiverSpec,
                    localIp = localIp,
                    onRefreshDiscovery = onRefreshDiscovery,
                )

                // Nearby hosts (NSD + JmDNS)
                SectionHeader(icon = Icons.Rounded.Wifi, title = "Nearby Vdex hosts")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AnimatedContent(
                            targetState = discoveredHosts,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                            label = "hostsList",
                        ) { hosts ->
                            if (hosts.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(cs.surfaceContainerHighest),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lan,
                                            contentDescription = null,
                                            tint = cs.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Waiting for a Vdex host",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = cs.onSurface,
                                        )
                                        Text(
                                            text = "Turn on Vdex Display on your tablet or phone on the same Wi-Fi.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    hosts.forEach { host ->
                                        DiscoveredHostRow(
                                            host = host,
                                            onClick = { onConnectHost(host.ip, host.port) },
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = recentHosts.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = cs.outlineVariant.copy(alpha = 0.5f),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Recent hosts",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    recentHosts.forEach { entry ->
                                        RecentHostChip(
                                            entry = entry,
                                            onConnect = {
                                                onHostInputChange(entry)
                                                val parts = entry.split(":")
                                                val ip = parts[0]
                                                val port = parts.getOrNull(1)?.toIntOrNull()
                                                    ?: VdexDisplayProtocol.DEFAULT_PORT
                                                onConnectHost(ip, port)
                                            },
                                            onRemove = { onRemoveRecentHost(entry) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Direct & USB connection card
                SectionHeader(icon = Icons.Rounded.Usb, title = "Direct & wired connection")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Button(
                            onClick = onConnectUsb,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.primary,
                                contentColor = cs.onPrimary,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Usb,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (usbAccessoryDetected) {
                                    "Connect via USB OTG (Host Ready)"
                                } else {
                                    "Connect via USB (OTG or ADB)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = hostInput,
                                onValueChange = onHostInputChange,
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                label = { Text("Host IP or IP:Port") },
                                placeholder = { Text("192.168.1.42") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(onGo = { onConnectManual() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = cs.surfaceContainerHigh,
                                    unfocusedContainerColor = cs.surfaceContainerHigh,
                                ),
                            )
                            FilledTonalButton(
                                onClick = onConnectManual,
                                enabled = hostInput.isNotBlank(),
                                modifier = Modifier.height(56.dp),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Go")
                            }
                        }

                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = onPasswordInputChange,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            label = { Text("Pairing password (Wi-Fi AES-256-GCM)") },
                            placeholder = { Text("6-character code from host") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                                    )
                                }
                            },
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onConnectManual() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = cs.surfaceContainerHigh,
                                unfocusedContainerColor = cs.surfaceContainerHigh,
                            ),
                        )
                    }
                }

                // Display & stream preferences card
                SectionHeader(icon = Icons.Rounded.Tune, title = "Display & stream preferences")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Extend vs Mirror segmented row
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Display mode",
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ModeOptionCard(
                                    modifier = Modifier.weight(1f),
                                    selected = !mirrorMode,
                                    icon = Icons.Rounded.DesktopWindows,
                                    title = "Extend",
                                    subtitle = "Independent display",
                                    onClick = { onMirrorModeChange(false) },
                                )
                                ModeOptionCard(
                                    modifier = Modifier.weight(1f),
                                    selected = mirrorMode,
                                    icon = Icons.Rounded.CastConnected,
                                    title = "Mirror",
                                    subtitle = "Clone host screen",
                                    onClick = { onMirrorModeChange(true) },
                                )
                            }
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))

                        // Target refresh rate chips
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Target refresh rate",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = cs.onSurface,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0 to "Auto", 60 to "60 Hz", 90 to "90 Hz").forEach { (fps, label) ->
                                    FilterChip(
                                        selected = targetFps == fps,
                                        onClick = { onTargetFpsChange(fps) },
                                        label = { Text(label) },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primaryContainer,
                                            selectedLabelColor = cs.onPrimaryContainer,
                                        ),
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))

                        PreferenceToggleRow(
                            icon = Icons.Rounded.GraphicEq,
                            title = "Stream host audio",
                            subtitle = "Low-latency 48 kHz stereo PCM audio forwarding",
                            checked = wantAudio,
                            onCheckedChange = onWantAudioChange,
                        )

                        PreferenceToggleRow(
                            icon = Icons.Rounded.Speed,
                            title = "Live telemetry HUD",
                            subtitle = "Show floating FPS, bitrate, and quick-disconnect pill (3-finger tap toggles)",
                            checked = showHud,
                            onCheckedChange = onShowHudChange,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Password prompt dialog when user taps a discovered host without a password entered
    if (passwordPromptTarget != null) {
        val (targetHost, targetPort) = passwordPromptTarget
        var dialogPass by remember(targetHost, targetPort) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismissPasswordPrompt,
            shape = RoundedCornerShape(28.dp),
            icon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
            title = { Text("Pairing password required") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Enter the 6-character code shown on your Vdex host ($targetHost:$targetPort) to authenticate with AES-256-GCM.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = dialogPass,
                        onValueChange = { dialogPass = it },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        label = { Text("Pairing code") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = { onSubmitPasswordPrompt(targetHost, targetPort, dialogPass) },
                        ),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSubmitPasswordPrompt(targetHost, targetPort, dialogPass) },
                    enabled = dialogPass.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPasswordPrompt) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun HeroHeaderCard(
    statusText: String,
    isScanning: Boolean,
    hasHosts: Boolean,
    receiverSpec: String,
    localIp: String,
    onRefreshDiscovery: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pulse = rememberInfiniteTransition(label = "scanPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotAlpha",
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            cs.primaryContainer,
                            cs.secondaryContainer.copy(alpha = 0.92f),
                        )
                    )
                )
                .padding(22.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vdex Display",
                            style = MaterialTheme.typography.headlineMedium,
                            color = cs.onPrimaryContainer,
                        )
                        Text(
                            text = "Encrypted secondary display receiver",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onPrimaryContainer.copy(alpha = 0.82f),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onRefreshDiscovery,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Rescan network",
                        )
                    }
                }

                // Live status pill
                Surface(
                    shape = CircleShape,
                    color = cs.surface.copy(alpha = 0.72f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .alpha(if (isScanning && !hasHosts) dotAlpha else 1f)
                                .clip(CircleShape)
                                .background(if (hasHosts) cs.primary else cs.tertiary),
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Device receiver profile chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InfoPill(text = receiverSpec)
                    if (localIp.isNotEmpty()) {
                        InfoPill(text = "LAN $localIp")
                    }
                    InfoPill(text = "VDX2 · AES-256-GCM")
                }
            }
        }
    }
}

@Composable
private fun InfoPill(text: String) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.onPrimaryContainer.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onPrimaryContainer,
        )
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.padding(start = 6.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary,
        )
    }
}

@Composable
private fun DiscoveredHostRow(
    host: DiscoveredHost,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DesktopWindows,
                    contentDescription = null,
                    tint = cs.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = host.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${host.ip}:${host.port} · AES-256-GCM",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Surface(
                shape = CircleShape,
                color = cs.primary,
            ) {
                Text(
                    text = "Connect",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun RecentHostChip(
    entry: String,
    onConnect: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceContainerHigh,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Text(
                text = entry,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onConnect)
                    .padding(vertical = 4.dp, horizontal = 2.dp),
            )
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove recent host",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun ModeOptionCard(
    modifier: Modifier = Modifier,
    selected: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val container = if (selected) cs.primaryContainer else cs.surfaceContainerHigh
    val content = if (selected) cs.onPrimaryContainer else cs.onSurface
    val borderColor = if (selected) cs.primary else Color.Transparent

    Surface(
        onClick = onClick,
        modifier = modifier
            .border(1.5.dp, borderColor, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = container,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = content,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = content.copy(alpha = 0.78f),
            )
        }
    }
}

@Composable
private fun PreferenceToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(cs.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
