package moe.n4tsu.dextop.display

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import moe.n4tsu.dextop.InputDispatcher
import moe.n4tsu.dextop.MirrorAttachRequest
import moe.n4tsu.dextop.MirrorAttachment
import moe.n4tsu.dextop.MirrorService
import moe.n4tsu.dextop.OwnedVirtualDisplay
import moe.n4tsu.dextop.PrivilegedAccess
import moe.n4tsu.dextop.VirtualDisplayPlatform
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * Low-latency, password-authenticated Vdex Display host server.
 *
 * OTA (Wi-Fi/LAN) connections require VDX2 mutual challenge-response authentication
 * (PBKDF2-HMAC-SHA256 + HMAC-SHA256 proofs) with per-IP brute-force lockout and
 * hardware-accelerated AES-256-GCM encryption for all video, audio, clipboard, and
 * reverse input frames.
 */
class VdexDisplayHost(
    private val context: Context,
    private val port: Int = VdexDisplayProtocol.DEFAULT_PORT,
) {
    companion object {
        private const val TAG = "VdexDisplayHost"
        private const val PREFS_NAME = "vdex_display_prefs"
        private const val KEY_POSITION = "secondary_position"
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val MAX_AUTH_FAILURES = 5
        private const val AUTH_LOCKOUT_MS = 30_000L

        @Volatile
        private var activeHost: VdexDisplayHost? = null

        fun start(
            context: Context,
            mirrorMode: Boolean = false,
            bitrateMbps: Int = 10,
            password: String? = null,
            companionOnly: Boolean = false,
            position: String? = null,
        ): Map<String, Any> {
            stop(context)
            val appCtx = context.applicationContext
            if (!position.isNullOrBlank()) {
                setPosition(appCtx, position)
            }
            val host = VdexDisplayHost(appCtx)
            activeHost = host
            host.startServer(
                mirrorMode = mirrorMode,
                bitrateMbps = bitrateMbps,
                password = password,
                companionOnly = companionOnly,
            )
            if (host.running.get()) {
                VdexDisplayService.start(appCtx)
            }
            return host.status()
        }

        fun setPosition(context: Context, position: String): String {
            val normalized = when (position.lowercase()) {
                "left", "right", "top", "bottom" -> position.lowercase()
                else -> "right"
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_POSITION, normalized)
                .apply()
            activeHost?.displayPosition = normalized
            MirrorService.updateVdexDisplayPosition(normalized)
            return normalized
        }

        fun getPosition(context: Context): String =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_POSITION, "right")
                ?: "right"

        /** Returns the active independent secondary display ID when connected, or -1. */
        fun activeSecondaryDisplayId(): Int {
            val h = activeHost ?: return -1
            if (!h.running.get() || !h.sessionActive.get() || h.mirrorModeEnabled || h.companionOnlyEnabled) return -1
            return h.streamedDisplayId.takeIf { it > 0 } ?: -1
        }

        /** Returns the configured edge ("right", "left", "top", "bottom") of the secondary display. */
        fun secondaryPosition(): String = activeHost?.displayPosition ?: "right"

        /** Dismisses the idle waiting screen once extended Plasma takes over the secondary display. */
        fun dismissReadySurface() {
            activeHost?.dismissReadySurfaceInternal()
        }

        /** Returns the real pixel dimensions (width, height) of the active secondary display, or null. */
        fun activeSecondaryDimensions(): Pair<Int, Int>? {
            val h = activeHost ?: return null
            val id = activeSecondaryDisplayId()
            if (id <= 0) return null
            return h.targetDisplayDimensions(id, h.streamedWidth.coerceAtLeast(1280), h.streamedHeight.coerceAtLeast(720))
        }

        fun stop(context: Context? = null) {
            val prev = activeHost
            activeHost = null
            prev?.stopServer()
            val ctx = context ?: prev?.context
            if (ctx != null) VdexDisplayService.stop(ctx)
        }

        fun currentStatus(context: Context): Map<String, Any> =
            activeHost?.status() ?: mapOf(
                "running" to false,
                "connected" to false,
                "port" to VdexDisplayProtocol.DEFAULT_PORT,
                "addresses" to localIpv4Addresses(),
                "mirrorMode" to false,
                "companionOnly" to false,
                "position" to getPosition(context),
                "clientAddress" to "",
                "password" to "",
                "secured" to true,
            )

        private fun isExcludedInterface(name: String): Boolean {
            val n = name.lowercase()
            return n.startsWith("rmnet") ||
                n.startsWith("v4-rmnet") ||
                n.startsWith("ccmni") ||
                n.startsWith("pdp") ||
                n.startsWith("wwan") ||
                n.startsWith("dummy") ||
                n.startsWith("tun") ||
                n.startsWith("tap") ||
                n.startsWith("ppp") ||
                n.startsWith("p2p") ||
                n == "lo"
        }

        private fun interfacePriority(name: String, ip: String): Int {
            val n = name.lowercase()
            return when {
                n.startsWith("wlan") -> 0
                n.startsWith("ap") || n.startsWith("swlan") -> 1
                n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") -> 2
                n.startsWith("eth") -> 3
                ip.startsWith("192.168.") || ip.startsWith("10.") -> 4
                else -> 5
            }
        }

        private fun rankedLanAddresses(): List<Pair<Int, Inet4Address>> = runCatching {
            val preferred = mutableListOf<Pair<Int, Inet4Address>>()
            val fallback = mutableListOf<Pair<Int, Inet4Address>>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val ifName = iface.name.orEmpty()
                val excluded = isExcludedInterface(ifName)
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val prio = interfacePriority(ifName, ip)
                        if (excluded) fallback.add(prio + 10 to addr) else preferred.add(prio to addr)
                    }
                }
            }
            val list = if (preferred.isNotEmpty()) preferred else fallback
            list.sortedBy { it.first }
        }.getOrDefault(emptyList())

        fun preferredLanInetAddress(): InetAddress? = rankedLanAddresses().firstOrNull()?.second

        fun localIpv4Addresses(): List<String> =
            rankedLanAddresses().mapNotNull { it.second.hostAddress }.distinct()
    }

    private data class FailureRecord(var count: Int, var lockedUntilMs: Long)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val sessionActive = AtomicBoolean(false)
    private val inputErrorLogged = AtomicBoolean(false)
    private val failedAuthByIp = ConcurrentHashMap<String, FailureRecord>()
    @Volatile private var lastError: String = ""
    @Volatile private var activeTransport: String = ""
    @Volatile private var connectionState: String = "idle" 
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    @Volatile private var connectedClientAddress: String = ""
    @Volatile private var mirrorModeEnabled: Boolean = false
    @Volatile private var companionOnlyEnabled: Boolean = false
    @Volatile private var startedHeadlessDesktop: Boolean = false
    @Volatile private var displayPosition: String = getPosition(context)
    @Volatile private var targetBitrateBps: Int = 10_000_000
    @Volatile private var sessionPassword: String = ""
    @Volatile private var streamedDisplayId: Int = -1
    @Volatile private var streamedWidth: Int = 1280
    @Volatile private var streamedHeight: Int = 720
    @Volatile private var activeEncoder: MediaCodec? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var activeOwnedDisplay: OwnedVirtualDisplay? = null
    @Volatile private var activeMirrorAttachment: MirrorAttachment? = null
    @Volatile private var readyPresentation: Presentation? = null
    @Volatile private var audioCaptureProcess: moe.shizuku.server.IRemoteProcess? = null
    @Volatile private var clipboardListener: android.content.ClipboardManager.OnPrimaryClipChangedListener? = null
    private val encodedFrameCount = AtomicLong(0L)
    private val firstTouchLogged = AtomicBoolean(false)
    private val privilegedAccess = PrivilegedAccess(TAG)
    private val privilegedInputDispatcher by lazy {
        InputDispatcher(privilegedAccess) { _, displayId, accepted, failure ->
            if (!accepted && failure != null && inputErrorLogged.compareAndSet(false, true)) {
                Log.w(TAG, "Privileged input injection failed on display $displayId: ${failure.message}")
            }
        }
    }

    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var jmdns: JmDNS? = null
    private var otgThread: Thread? = null
    private var acceptThread: Thread? = null

    private val inputService by lazy {
        context.getSystemService(Context.INPUT_SERVICE)
    }
    private val injectMethod by lazy {
        Class.forName("android.hardware.input.InputManager")
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }
    private val setDisplayIdMethod by lazy {
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    }

    fun startServer(mirrorMode: Boolean, bitrateMbps: Int, password: String? = null, companionOnly: Boolean = false) {
        if (!running.compareAndSet(false, true)) return
        mirrorModeEnabled = mirrorMode
        companionOnlyEnabled = companionOnly && !mirrorMode
        displayPosition = getPosition(context)
        targetBitrateBps = (bitrateMbps.coerceIn(2, 30)) * 1_000_000
        val cleanPass = password?.trim().orEmpty()
        sessionPassword = if (cleanPass.isNotEmpty()) cleanPass else VdexDisplayProtocol.generatePairingPassword(6)
        failedAuthByIp.clear()
        lastError = ""
        activeTransport = ""
        connectionState = "listening"
        inputErrorLogged.set(false)
        firstTouchLogged.set(false)
        VdexUsbOtgTransport.registerPermissionReceiver(context)
        val boundLatch = CountDownLatch(1)
        acceptThread = Thread({ acceptLoop(boundLatch) }, "vdex-display-accept").apply { start() }
        boundLatch.await(2, TimeUnit.SECONDS)
        if (!running.get()) {
            VdexUsbOtgTransport.unregisterPermissionReceiver(context)
            return
        }
        Thread({ registerNsd() }, "vdex-nsd-start").start()
        otgThread = Thread({ usbOtgLoop() }, "vdex-display-otg").apply { start() }
        Log.i(TAG, "Vdex Display host started on port $port (mirror=$mirrorMode, companionOnly=$companionOnlyEnabled, pos=$displayPosition, lan=${localIpv4Addresses()})")
    }

    fun stopServer() {
        if (!running.compareAndSet(true, false)) return
        sessionActive.set(false)
        connectionState = "idle"
        activeTransport = ""
        connectedClientAddress = ""
        sessionPassword = ""
        VdexUsbOtgTransport.unregisterPermissionReceiver(context)
        val cs = clientSocket; clientSocket = null
        val ss = serverSocket; serverSocket = null
        // Close sockets synchronously so an immediate restart can re-bind port 47920 without EADDRINUSE.
        runCatching { cs?.close() }
        runCatching { ss?.close() }
        otgThread?.interrupt()
        Thread({
            unregisterNsd()
            releaseStreamResources()
            Log.i(TAG, "Vdex Display host stopped")
        }, "vdex-display-stop").start()
    }

    fun status(): Map<String, Any> = mapOf(
        "running" to running.get(),
        "connected" to (sessionActive.get() && streamedDisplayId >= 0),
        "connectionState" to connectionState,
        "transport" to activeTransport,
        "error" to lastError,
        "bitrateMbps" to (targetBitrateBps / 1_000_000),
        "port" to port,
        "addresses" to localIpv4Addresses(),
        "mirrorMode" to mirrorModeEnabled,
        "companionOnly" to companionOnlyEnabled,
        "position" to displayPosition,
        "clientAddress" to connectedClientAddress,
        "displayId" to streamedDisplayId,
        "password" to sessionPassword,
        "secured" to true,
    )

    private fun registerNsd() {
        runCatching {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("vdex-host-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            nsdManager = mgr
            if (mgr != null) {
                val info = NsdServiceInfo().apply {
                    serviceName = "Vdex-${Build.MODEL.replace(" ", "_")}"
                    serviceType = VdexDisplayProtocol.NSD_SERVICE_TYPE
                    port = this@VdexDisplayHost.port
                }
                val listener = object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                        Log.i(TAG, "NSD registered: ${serviceInfo.serviceName}")
                    }
                    override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "NSD registration failed: $errorCode")
                    }
                    override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                    override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                }
                nsdListener = listener
                mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            }
            Thread({
                runCatching {
                    val bindAddr = preferredLanInetAddress()
                    val mdns = if (bindAddr != null) JmDNS.create(bindAddr) else JmDNS.create()
                    if (!running.get()) {
                        runCatching { mdns.close() }
                        return@runCatching
                    }
                    jmdns = mdns
                    val svc = ServiceInfo.create(
                        "_vdex._tcp.local.",
                        "Vdex-${Build.MODEL.replace(" ", "_")}",
                        port,
                        "vdex-display-v2",
                    )
                    mdns.registerService(svc)
                    Log.i(TAG, "JmDNS registered on ${bindAddr?.hostAddress ?: "default"}:$port")
                }.onFailure {
                    Log.w(TAG, "JmDNS registration failed: ${it.message}")
                }
            }, "vdex-jmdns-reg").start()
        }
    }

    private fun unregisterNsd() {
        runCatching { nsdListener?.let { nsdManager?.unregisterService(it) } }
        nsdListener = null
        runCatching { jmdns?.unregisterAllServices(); jmdns?.close() }
        jmdns = null
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    private fun usbOtgLoop() {
        while (running.get()) {
            val link = runCatching { VdexUsbOtgTransport.openOrNegotiate(context) }.getOrNull()
            if (link != null) {
                if (!sessionActive.compareAndSet(false, true)) {
                    runCatching { link.close() }
                } else {
                    Log.i(TAG, "USB OTG AOA display connected: ${link.deviceName}")
                    activeTransport = "usb"
                    connectionState = "streaming"
                    lastError = ""
                    connectedClientAddress = "USB-OTG:${link.deviceName}"
                    try {
                        val input = DataInputStream(BufferedInputStream(link.input, 65_536))
                        val output = DataOutputStream(BufferedOutputStream(link.output, 131_072))
                        handleStreamSession(input, output, "VdexDisplayOtg", txCipher = null, rxCipher = null)
                    } catch (e: Throwable) {
                        lastError = e.message ?: "USB display session ended"
                        Log.w(TAG, "USB OTG session ended: ${e.message}")
                    } finally {
                        sessionActive.set(false)
                        releaseStreamResources()
                        runCatching { link.close() }
                        connectedClientAddress = ""
                        activeTransport = ""
                        if (running.get()) connectionState = "listening"
                    }
                }
            }
            try { Thread.sleep(1200L) } catch (_: InterruptedException) { break }
        }
    }

    /**
     * Performs VDX2 mutual challenge-response authentication over OTA TCP and returns
     * paired AES-256-GCM ciphers (host->client, client->host) on success, or null on failure.
     */
    private fun authenticateOtaClient(
        remoteIp: String,
        input: DataInputStream,
        output: DataOutputStream,
    ): Pair<VdexDisplayProtocol.AesGcmCipher, VdexDisplayProtocol.AesGcmCipher>? {
        val now = SystemClock.elapsedRealtime()
        val rec = failedAuthByIp[remoteIp]
        if (rec != null && rec.lockedUntilMs > now) {
            Log.w(TAG, "Rejecting locked-out OTA client $remoteIp")
            output.writeInt(VdexDisplayProtocol.MAGIC_V2)
            output.writeByte(VdexDisplayProtocol.AUTH_FLAG_REQUIRED or VdexDisplayProtocol.AUTH_FLAG_AES_GCM)
            output.write(ByteArray(VdexDisplayProtocol.NONCE_BYTES))
            output.flush()
            // Read client response if sent, then return locked-out status
            runCatching {
                val dummy = ByteArray(VdexDisplayProtocol.NONCE_BYTES + VdexDisplayProtocol.PROOF_BYTES)
                input.readFully(dummy)
            }
            output.writeByte(VdexDisplayProtocol.AUTH_STATUS_LOCKED_OUT.toInt())
            output.flush()
            return null
        }

        val serverNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)
        output.writeInt(VdexDisplayProtocol.MAGIC_V2)
        output.writeByte(VdexDisplayProtocol.AUTH_FLAG_REQUIRED or VdexDisplayProtocol.AUTH_FLAG_AES_GCM)
        output.write(serverNonce)
        output.flush()

        val clientNonce = ByteArray(VdexDisplayProtocol.NONCE_BYTES)
        val clientProof = ByteArray(VdexDisplayProtocol.PROOF_BYTES)
        input.readFully(clientNonce)
        input.readFully(clientProof)

        val keys = VdexDisplayProtocol.deriveSessionKeys(sessionPassword, serverNonce, clientNonce)
        val expectedClientProof = VdexDisplayProtocol.computeAuthProof(
            keys.authKey,
            "VDX2-CLIENT",
            serverNonce,
            clientNonce,
        )
        if (!VdexDisplayProtocol.constantTimeEquals(clientProof, expectedClientProof)) {
            if (failedAuthByIp.size >= 256) {
                failedAuthByIp.entries.removeIf { it.value.lockedUntilMs in 1..now }
                if (failedAuthByIp.size >= 256) failedAuthByIp.clear()
            }
            val updated = failedAuthByIp.compute(remoteIp) { _, prev ->
                val nextCount = (prev?.count ?: 0) + 1
                val lockUntil = if (nextCount >= MAX_AUTH_FAILURES) now + AUTH_LOCKOUT_MS else 0L
                FailureRecord(nextCount, lockUntil)
            }
            val locked = (updated?.lockedUntilMs ?: 0L) > now
            Log.w(TAG, "OTA auth failed from $remoteIp (attempts=${updated?.count}, locked=$locked)")
            output.writeByte(
                if (locked) VdexDisplayProtocol.AUTH_STATUS_LOCKED_OUT.toInt()
                else VdexDisplayProtocol.AUTH_STATUS_BAD_PASSWORD.toInt()
            )
            output.flush()
            return null
        }

        failedAuthByIp.remove(remoteIp)
        val serverProof = VdexDisplayProtocol.computeAuthProof(
            keys.authKey,
            "VDX2-SERVER",
            clientNonce,
            serverNonce,
        )
        output.writeByte(VdexDisplayProtocol.AUTH_STATUS_OK.toInt())
        output.write(serverProof)
        output.flush()

        val txCipher = VdexDisplayProtocol.AesGcmCipher(keys.aesKey, 1)
        val rxCipher = VdexDisplayProtocol.AesGcmCipher(keys.aesKey, 2)
        return txCipher to rxCipher
    }

    private fun createVirtualDisplayCompat(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface,
    ): VirtualDisplay {
        val dm = context.getSystemService(DisplayManager::class.java)
        val primaryFlags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        return try {
            dm.createVirtualDisplay(name, width, height, dpi, surface, primaryFlags)
        } catch (e: SecurityException) {
            Log.w(TAG, "Primary VirtualDisplay flags rejected (${e.message}); retrying with flags=0")
            dm.createVirtualDisplay(name, width, height, dpi, surface, 0)
        }
    }

    private fun dismissReadySurfaceInternal() {
        mainHandler.post {
            runCatching { readyPresentation?.dismiss() }
            readyPresentation = null
        }
    }

    private fun showReadySurface(display: Display, width: Int, height: Int, secured: Boolean) {
        mainHandler.post {
            runCatching {
                readyPresentation?.dismiss()
                val displayCtx = context.createDisplayContext(display)
                val pres = object : Presentation(displayCtx, display) {
                    private var clockView: TextView? = null
                    private val clockTick = object : Runnable {
                        override fun run() {
                            val now = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                                .format(java.util.Date())
                            clockView?.text = now
                            if (isShowing) mainHandler.postDelayed(this, 1000L)
                        }
                    }

                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                        val box = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            setBackgroundColor(Color.parseColor("#141218"))
                        }
                        val title = TextView(context).apply {
                            text = "Vdex Display"
                            textSize = 28f
                            setTextColor(Color.parseColor("#E6E0E9"))
                            gravity = Gravity.CENTER
                        }
                        val sub = TextView(context).apply {
                            text = if (secured) {
                                "Connected (AES-256-GCM) · ${width}×${height}\nStart Vdex Book on host to extend desktop"
                            } else {
                                "Connected (USB OTG) · ${width}×${height}\nStart Vdex Book on host to extend desktop"
                            }
                            textSize = 15f
                            setTextColor(Color.parseColor("#CAC4D0"))
                            gravity = Gravity.CENTER
                            setPadding(0, 12, 0, 0)
                        }
                        val clock = TextView(context).apply {
                            textSize = 18f
                            setTextColor(Color.parseColor("#D0BCFF"))
                            gravity = Gravity.CENTER
                            setPadding(0, 18, 0, 0)
                        }
                        clockView = clock
                        box.addView(title)
                        box.addView(sub)
                        box.addView(clock)
                        setContentView(box)
                        clockTick.run()
                    }

                    override fun onStop() {
                        mainHandler.removeCallbacks(clockTick)
                        super.onStop()
                    }
                }
                // Try standard Presentation window first; fall back to TYPE_APPLICATION_OVERLAY if needed.
                val shown = runCatching {
                    pres.show()
                    true
                }.getOrElse {
                    runCatching {
                        pres.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                        pres.show()
                        true
                    }.getOrDefault(false)
                }
                if (shown) {
                    readyPresentation = pres
                    Log.i(TAG, "Ready surface shown on display ${display.displayId}")
                } else {
                    Log.w(TAG, "Ready presentation could not be shown on display ${display.displayId}")
                }
            }.onFailure {
                Log.w(TAG, "Ready presentation skipped: ${it.message}")
            }
        }
    }

    private fun attachStreamDisplay(
        displayName: String,
        width: Int,
        height: Int,
        dpi: Int,
        fps: Int,
        wantMirror: Boolean,
        inputSurface: Surface,
        secured: Boolean,
    ): Int {
        val activeDesktopId = MirrorService.activeDisplayId()
        val canUseShizuku = privilegedAccess.isAvailable()

        // Companion-only headless mode: start the full Vdex desktop directly onto the encoder surface
        // without rendering any overlay on the host tablet!
        if (companionOnlyEnabled && !wantMirror) {
            val latch = CountDownLatch(1)
            var headlessDisplayId = -1
            mainHandler.post {
                MirrorService.launch(
                    context = context,
                    width = width,
                    height = height,
                    density = dpi,
                    secure = false,
                    decorations = true,
                    autoOnly = true,
                    autoSurface = inputSurface,
                    forceFreeform = false,
                ) { res ->
                    res.onSuccess { map ->
                        headlessDisplayId = (map["displayId"] as? Number)?.toInt() ?: MirrorService.activeDisplayId()
                        startedHeadlessDesktop = true
                    }.onFailure { err ->
                        Log.w(TAG, "Companion-only headless desktop launch failed: ${err.message}")
                    }
                    latch.countDown()
                }
            }
            latch.await(4, TimeUnit.SECONDS)
            if (headlessDisplayId >= 0) {
                Log.i(TAG, "Streaming companion-only headless desktop displayId=$headlessDisplayId (${width}x${height}@${fps})")
                return headlessDisplayId
            }
        }

        if (canUseShizuku) {
            val platform = runCatching { VirtualDisplayPlatform.inspect() }.getOrNull()
            val displayService = runCatching {
                privilegedAccess.service("display", VirtualDisplayPlatform.MANAGER_INTERFACE)
            }.getOrNull()

            if (platform != null && displayService != null) {
                // Mirror mode ONLY when explicitly requested: mirror active desktop if running, else Display 0.
                if (wantMirror) {
                    val sourceId = if (activeDesktopId >= 0) activeDesktopId else Display.DEFAULT_DISPLAY
                    val req = MirrorAttachRequest(
                        displayId = sourceId,
                        host = null,
                        destinationSurface = inputSurface,
                        hostWidth = width,
                        hostHeight = height,
                        contentWidth = width,
                        contentHeight = height,
                        contentDensity = dpi,
                    )
                    val attachment = runCatching {
                        platform.open(displayService, req, inputSurface, requestMaximumRefreshRate = false, trusted = true)
                    }.getOrElse { firstErr ->
                        Log.w(TAG, "Trusted mirror attach rejected (${firstErr.message}); retrying untrusted")
                        runCatching {
                            platform.open(displayService, req, inputSurface, requestMaximumRefreshRate = false, trusted = false)
                        }.getOrNull()
                    }
                    if (attachment != null) {
                        activeMirrorAttachment = attachment
                        Log.i(TAG, "Streaming live mirror of displayId=$sourceId (${width}x${height}@${fps})")
                        return sourceId
                    }
                }

                // Secondary display mode: create an independent display WITHOUT system decorations
                // so Samsung DeX never hijacks it, then extend Plasma/Vdex Book continuously onto it!
                val owned = runCatching {
                    platform.openOwned(
                        context = context,
                        service = displayService,
                        surface = inputSurface,
                        width = width,
                        height = height,
                        density = dpi,
                        decorations = false,
                        publicDisplay = true,
                        name = displayName,
                        requestedRefreshRate = fps.toFloat(),
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Privileged secondary display creation failed (${err.message}); falling back")
                }.getOrNull()

                if (owned != null) {
                    activeOwnedDisplay = owned
                    // DisplayManagerGlobal receives DISPLAY_ADDED asynchronously after Shizuku creates
                    // the virtual display. Wait briefly until getDisplay(id) resolves so MirrorService
                    // can attach the extended Plasma desktop immediately on the first try.
                    val dm = context.getSystemService(DisplayManager::class.java)
                    var resolvedDisplay: Display? = dm?.getDisplay(owned.displayId)
                    var waitAttempts = 0
                    while (resolvedDisplay == null && waitAttempts < 20 && running.get() && sessionActive.get()) {
                        try { Thread.sleep(40L) } catch (_: InterruptedException) { break }
                        resolvedDisplay = dm?.getDisplay(owned.displayId)
                        waitAttempts++
                    }
                    val desktopNow = MirrorService.activeDisplayId()
                    val extendedPlasma = if (desktopNow >= 0 && resolvedDisplay != null) {
                        MirrorService.attachVdexDisplayExtended(owned.displayId, displayPosition)
                    } else false
                    Log.i(TAG, "Streaming secondary displayId=${owned.displayId} (${width}x${height}@${fps}, pos=$displayPosition, plasmaExtended=$extendedPlasma, waitMs=${waitAttempts * 40})")
                    if (extendedPlasma) {
                        dismissReadySurfaceInternal()
                    } else {
                        mainHandler.postDelayed({
                            if (!running.get() || !sessionActive.get()) return@postDelayed
                            val retryDesktop = MirrorService.activeDisplayId()
                            val disp = context.getSystemService(DisplayManager::class.java)?.getDisplay(owned.displayId)
                            if (retryDesktop >= 0 && disp != null) {
                                // Retry attaching extended Plasma if MirrorService was still initializing.
                                Thread({
                                    val ok = MirrorService.attachVdexDisplayExtended(owned.displayId, displayPosition)
                                    if (ok) {
                                        dismissReadySurfaceInternal()
                                    } else if (running.get() && sessionActive.get()) {
                                        showReadySurface(disp, width, height, secured)
                                    }
                                }, "vdex-extend-retry").start()
                            } else if (disp != null) {
                                showReadySurface(disp, width, height, secured)
                            }
                        }, 500L)
                    }
                    return owned.displayId
                }
            }
        }

        // Unprivileged fallback when Shizuku is unavailable.
        val vd = createVirtualDisplayCompat(displayName, width, height, dpi, inputSurface)
        virtualDisplay = vd
        val displayId = vd.display.displayId
        showReadySurface(vd.display, width, height, secured)
        Log.i(TAG, "Streaming fallback VirtualDisplay displayId=$displayId (${width}x${height}@${fps})")
        return displayId
    }

    private fun startAudioStreamThread(
        output: DataOutputStream,
        txCipher: VdexDisplayProtocol.AesGcmCipher?,
    ): Thread? {
        if (!privilegedAccess.isAvailable()) return null
        val apkPath = runCatching { context.applicationInfo.sourceDir }.getOrNull().orEmpty()
        if (apkPath.isEmpty()) return null
        return Thread({
            var proc: moe.shizuku.server.IRemoteProcess? = null
            try {
                val binder = rikka.shizuku.Shizuku.getBinder() ?: return@Thread
                val service = moe.shizuku.server.IShizukuService.Stub.asInterface(binder)
                proc = service.newProcess(
                    arrayOf(
                        "app_process",
                        "-Djava.class.path=$apkPath",
                        "/system/bin",
                        "moe.n4tsu.dextop.display.PrivilegedAudioCapture",
                    ),
                    null,
                    null,
                )
                audioCaptureProcess = proc
                val stream = android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
                val pcmBuf = ByteArray(3840) // 20ms @ 48kHz stereo 16-bit
                Log.i(TAG, "Privileged audio capture started (48kHz stereo PCM)")
                while (running.get() && sessionActive.get()) {
                    var filled = 0
                    while (filled < pcmBuf.size && running.get() && sessionActive.get()) {
                        val n = stream.read(pcmBuf, filled, pcmBuf.size - filled)
                        if (n <= 0) {
                            filled = -1
                            break
                        }
                        filled += n
                    }
                    if (filled <= 0) break
                    val ptsUs = SystemClock.elapsedRealtimeNanos() / 1000L
                    synchronized(output) {
                        VdexDisplayProtocol.writeSecurePacket(
                            output,
                            VdexDisplayProtocol.TYPE_AUDIO_PCM,
                            ptsUs,
                            pcmBuf,
                            0,
                            filled,
                            cipher = txCipher,
                        )
                    }
                }
            } catch (e: Throwable) {
                if (running.get() && sessionActive.get()) {
                    Log.w(TAG, "Audio capture stream ended: ${e.message}")
                }
            } finally {
                runCatching { proc?.destroy() }
                if (audioCaptureProcess === proc) audioCaptureProcess = null
            }
        }, "vdex-display-audio").apply { start() }
    }

    private fun targetDisplayDimensions(displayId: Int, fallbackW: Int, fallbackH: Int): Pair<Int, Int> {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return fallbackW to fallbackH
        val display = dm.getDisplay(displayId) ?: return fallbackW to fallbackH
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        val rw = metrics.widthPixels.takeIf { it > 0 } ?: fallbackW
        val rh = metrics.heightPixels.takeIf { it > 0 } ?: fallbackH
        return rw to rh
    }

    private fun handleStreamSession(
        input: DataInputStream,
        output: DataOutputStream,
        displayName: String,
        txCipher: VdexDisplayProtocol.AesGcmCipher?,
        rxCipher: VdexDisplayProtocol.AesGcmCipher?,
    ) {
        val hs = if (rxCipher != null) {
            val plain = VdexDisplayProtocol.readEncryptedFrame(input, rxCipher)
            VdexDisplayProtocol.readHandshake(DataInputStream(ByteArrayInputStream(plain)))
        } else {
            VdexDisplayProtocol.readHandshake(input)
        }
        val reqWidth = VdexDisplayProtocol.alignEven(hs.width)
        val reqHeight = VdexDisplayProtocol.alignEven(hs.height)
        val dpi = hs.dpi.coerceIn(120, 480)
        val reqFps = hs.fps.coerceIn(30, 60)
        val wantMirror = mirrorModeEnabled || hs.mirrorMode
        Log.i(TAG, "Client connected $connectedClientAddress req=${reqWidth}x${reqHeight}@${reqFps}dpi=$dpi mirror=$wantMirror (aesGcm=${txCipher != null})")

        encodedFrameCount.set(0L)
        val isUsbOtg = txCipher == null
        val effectiveBitrate = if (isUsbOtg) maxOf(targetBitrateBps, 24_000_000) else targetBitrateBps
        val (encoder, width, height, fps, inputSurface) = createAndStartEncoder(
            reqWidth, reqHeight, reqFps, effectiveBitrate, usbOtgTurbo = isUsbOtg,
        )
        streamedWidth = width
        streamedHeight = height
        runCatching {
            encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        activeEncoder = encoder

        val displayId = attachStreamDisplay(
            displayName = displayName,
            width = width,
            height = height,
            dpi = dpi,
            fps = fps,
            wantMirror = wantMirror,
            inputSurface = inputSurface,
            secured = txCipher != null,
        )
        streamedDisplayId = displayId
        connectionState = "streaming"
        lastError = ""

        val meta = ByteBuffer.allocate(13).apply {
            putInt(width)
            putInt(height)
            putInt(dpi)
            put(if (wantMirror) 1.toByte() else 0.toByte())
        }.array()
        synchronized(output) {
            VdexDisplayProtocol.writeSecurePacket(output, VdexDisplayProtocol.TYPE_DISPLAY_META, 0L, meta, cipher = txCipher)
        }

        val inputThread = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
            readInputLoop(input, displayId, width, height, rxCipher)
        }, "vdex-display-input").apply { start() }

        val audioThread = if (hs.wantAudio) startAudioStreamThread(output, txCipher) else null
        registerClipboardRelay(output, txCipher)

        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        streamVideoLoop(encoder, output, txCipher, dequeueTimeoutUs = if (isUsbOtg) 1_500L else 4_000L)
        unregisterClipboardRelay()
        audioThread?.interrupt()
        runCatching { audioCaptureProcess?.destroy() }
        inputThread.interrupt()
    }

    private fun registerClipboardRelay(output: DataOutputStream, txCipher: VdexDisplayProtocol.AesGcmCipher?) {
        mainHandler.post {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return@post
                unregisterClipboardRelay()
                val listener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
                    if (!running.get() || !sessionActive.get()) return@OnPrimaryClipChangedListener
                    val text = runCatching {
                        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                    }.getOrNull().orEmpty()
                    if (text.isNotEmpty() && text.length <= 16_384) {
                        val bytes = text.toByteArray(Charsets.UTF_8)
                        Thread({
                            runCatching {
                                synchronized(output) {
                                    VdexDisplayProtocol.writeSecurePacket(
                                        output,
                                        VdexDisplayProtocol.TYPE_CLIPBOARD_TEXT,
                                        0L,
                                        bytes,
                                        cipher = txCipher,
                                    )
                                }
                            }
                        }, "vdex-clip-tx").start()
                    }
                }
                cm.addPrimaryClipChangedListener(listener)
                clipboardListener = listener
            }
        }
    }

    private fun unregisterClipboardRelay() {
        val listener = clipboardListener ?: return
        clipboardListener = null
        mainHandler.post {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.removePrimaryClipChangedListener(listener)
            }
        }
    }

    private fun acceptLoop(boundLatch: CountDownLatch) {
        try {
            val ss = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
            serverSocket = ss
            boundLatch.countDown()
            Log.i(TAG, "TCP server listening on *:$port (VDX2 password required)")
            while (running.get()) {
                val sock = try {
                    ss.accept()
                } catch (_: Throwable) {
                    break
                }
                val incomingIp = sock.inetAddress?.hostAddress.orEmpty()
                if (!sessionActive.compareAndSet(false, true)) {
                    val canTakeOver = incomingIp == connectedClientAddress ||
                        incomingIp == "127.0.0.1" ||
                        incomingIp == "::1" ||
                        connectedClientAddress.isEmpty()
                    if (canTakeOver) {
                        Log.i(TAG, "Replacing stale session ($connectedClientAddress) for reconnecting client $incomingIp")
                        runCatching { clientSocket?.close() }
                        var waited = 0
                        while (!sessionActive.compareAndSet(false, true) && waited < 25) {
                            try { Thread.sleep(25L) } catch (_: InterruptedException) { break }
                            waited++
                        }
                        if (!sessionActive.get()) {
                            runCatching { sock.close() }
                            continue
                        }
                    } else {
                        Log.w(TAG, "Rejecting extra client $incomingIp: session already active ($connectedClientAddress)")
                        runCatching { sock.close() }
                        continue
                    }
                }
                Thread({
                    try {
                        activeTransport = "wifi"
                        connectionState = "authenticating"
                        handleClient(sock)
                    } finally {
                        sessionActive.set(false)
                        activeTransport = ""
                        if (running.get()) connectionState = "listening"
                    }
                }, "vdex-display-client").start()
            }
        } catch (e: Throwable) {
            if (running.get()) {
                lastError = e.message ?: "Server socket error"
                connectionState = "error"
                if (serverSocket == null) running.set(false)
            }
            boundLatch.countDown()
            Log.e(TAG, "Accept loop terminated", e)
        } finally {
            boundLatch.countDown()
            releaseStreamResources()
        }
    }

    private fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress.orEmpty()
        clientSocket = socket
        connectedClientAddress = remoteIp
        try {
            socket.tcpNoDelay = true
            runCatching { socket.trafficClass = 0x10 } // IPTOS_LOWDELAY
            socket.sendBufferSize = 524_288
            socket.receiveBufferSize = 262_144
            socket.soTimeout = 10_000 // Bounded auth timeout so idle scanners cannot stall the server
            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 65_536))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 131_072))

            val ciphers = authenticateOtaClient(remoteIp, input, output)
            if (ciphers == null) {
                return
            }
            socket.soTimeout = 0 // Authenticated stream runs until disconnect
            handleStreamSession(input, output, "VdexDisplay", txCipher = ciphers.first, rxCipher = ciphers.second)
        } catch (e: Throwable) {
            Log.w(TAG, "Client session ended ($remoteIp): ${e.message}")
        } finally {
            releaseStreamResources()
            runCatching { socket.close() }
            connectedClientAddress = ""
            clientSocket = null
        }
    }

    private data class StartedEncoder(
        val codec: MediaCodec,
        val width: Int,
        val height: Int,
        val fps: Int,
        val inputSurface: Surface,
    )

    private fun fitEncoderGeometry(codec: MediaCodec, reqW: Int, reqH: Int, reqFps: Int): Triple<Int, Int, Int> {
        val caps = runCatching {
            codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull() ?: return Triple(reqW and 15.inv(), reqH and 15.inv(), reqFps.coerceIn(30, 60))

        var w = (reqW and 15.inv()).coerceAtLeast(320)
        var h = (reqH and 15.inv()).coerceAtLeast(240)
        val maxW = caps.supportedWidths.upper
        val maxH = caps.supportedHeights.upper
        if (w > maxW || h > maxH) {
            val scale = minOf(maxW.toFloat() / w, maxH.toFloat() / h)
            w = ((w * scale).toInt() and 15.inv()).coerceAtLeast(320)
            h = ((h * scale).toInt() and 15.inv()).coerceAtLeast(240)
        }
        var attempts = 0
        while (!caps.isSizeSupported(w, h) && attempts < 12) {
            w = ((w * 0.9f).toInt() and 15.inv()).coerceAtLeast(320)
            h = ((h * 0.9f).toInt() and 15.inv()).coerceAtLeast(240)
            attempts++
        }
        val maxFps = runCatching {
            caps.getSupportedFrameRatesFor(w, h).upper.toInt()
        }.getOrDefault(60)
        val safeFps = reqFps.coerceIn(30, maxFps.coerceIn(30, 60))
        return Triple(w, h, safeFps)
    }

    private fun tryStartEncoder(
        codecName: String?,
        width: Int,
        height: Int,
        fps: Int,
        bitrate: Int,
        lowLatency: Boolean,
        usbOtgTurbo: Boolean = false,
    ): StartedEncoder? {
        val codec = runCatching {
            if (codecName != null) MediaCodec.createByCodecName(codecName)
            else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }.getOrNull() ?: return null
        val (w, h, safeFps) = fitEncoderGeometry(codec, width, height, fps)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (usbOtgTurbo) 1 else 2)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, if (usbOtgTurbo) 16_666L else 33_333L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
            if (lowLatency) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, if (usbOtgTurbo) minOf(safeFps * 2, 120) else safeFps)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LATENCY, 0)
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
        }
        return try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            Log.i(TAG, "H.264 encoder started: ${codec.name} ${w}x${h}@${safeFps} ${bitrate / 1_000_000}Mbps lowLatency=$lowLatency otgTurbo=$usbOtgTurbo")
            StartedEncoder(codec, w, h, safeFps, surface)
        } catch (e: Throwable) {
            Log.w(TAG, "Encoder ${codec.name} (${w}x${h}@${safeFps}, lowLatency=$lowLatency) failed: ${e.message}")
            runCatching { codec.release() }
            null
        }
    }

    private fun createAndStartEncoder(
        reqWidth: Int,
        reqHeight: Int,
        reqFps: Int,
        bitrate: Int,
        usbOtgTurbo: Boolean = false,
    ): StartedEncoder {
        // 1. Hardware low-latency at fitted native resolution
        tryStartEncoder(null, reqWidth, reqHeight, reqFps, bitrate, lowLatency = true, usbOtgTurbo = usbOtgTurbo)?.let { return it }
        // 2. Hardware baseline at fitted native resolution
        tryStartEncoder(null, reqWidth, reqHeight, reqFps, bitrate, lowLatency = false, usbOtgTurbo = usbOtgTurbo)?.let { return it }
        // 3. Hardware baseline at 720p-class resolution (leaves VPU budget for loopback decoding)
        val scale720 = minOf(1280f / reqWidth, 800f / reqHeight, 1f)
        val w720 = ((reqWidth * scale720).toInt() and 15.inv()).coerceAtLeast(640)
        val h720 = ((reqHeight * scale720).toInt() and 15.inv()).coerceAtLeast(360)
        tryStartEncoder(null, w720, h720, minOf(reqFps, 60), minOf(bitrate, 12_000_000), lowLatency = false, usbOtgTurbo = usbOtgTurbo)?.let { return it }
        // 4. Software AVC fallback
        tryStartEncoder("c2.android.avc.encoder", w720, h720, 30, minOf(bitrate, 6_000_000), lowLatency = false)?.let { return it }
        error("No working H.264 encoder available")
    }

    private fun streamVideoLoop(
        encoder: MediaCodec,
        output: DataOutputStream,
        txCipher: VdexDisplayProtocol.AesGcmCipher?,
        dequeueTimeoutUs: Long = 12_000L,
    ) {
        val info = MediaCodec.BufferInfo()
        var scratch = ByteArray(131_072)
        while (running.get() && sessionActive.get()) {
            val outIndex = encoder.dequeueOutputBuffer(info, dequeueTimeoutUs)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val fmt = encoder.outputFormat
                    val csd0 = fmt.getByteBuffer("csd-0")?.duplicate()
                    val csd1 = fmt.getByteBuffer("csd-1")?.duplicate()
                    if (csd0 != null) {
                        val b0 = ByteArray(csd0.remaining()).also { csd0.get(it) }
                        val b1 = if (csd1 != null) ByteArray(csd1.remaining()).also { csd1.get(it) } else ByteArray(0)
                        val combined = ByteArray(b0.size + b1.size)
                        System.arraycopy(b0, 0, combined, 0, b0.size)
                        System.arraycopy(b1, 0, combined, b0.size, b1.size)
                        Log.i(TAG, "Sending H.264 CSD config (${combined.size} bytes)")
                        synchronized(output) {
                            VdexDisplayProtocol.writeSecurePacket(
                                output,
                                VdexDisplayProtocol.TYPE_VIDEO_CONFIG,
                                0L,
                                combined,
                                cipher = txCipher,
                            )
                        }
                    }
                }
                outIndex >= 0 -> {
                    try {
                        val buf = encoder.getOutputBuffer(outIndex)
                        if (buf != null && info.size > 0) {
                            if (scratch.size < info.size) scratch = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            buf.get(scratch, 0, info.size)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            val packetType = if (isConfig) {
                                VdexDisplayProtocol.TYPE_VIDEO_CONFIG
                            } else {
                                VdexDisplayProtocol.TYPE_VIDEO_FRAME
                            }
                            synchronized(output) {
                                VdexDisplayProtocol.writeSecurePacket(
                                    output,
                                    packetType,
                                    info.presentationTimeUs,
                                    scratch,
                                    0,
                                    info.size,
                                    cipher = txCipher,
                                )
                            }
                            if (!isConfig) {
                                val count = encodedFrameCount.incrementAndGet()
                                if (count == 1L) {
                                    Log.i(TAG, "First H.264 video frame sent (${info.size} bytes, flags=${info.flags})")
                                }
                            }
                        }
                    } finally {
                        encoder.releaseOutputBuffer(outIndex, false)
                    }
                }
            }
        }
    }

    private fun readInputLoop(
        input: DataInputStream,
        displayId: Int,
        width: Int,
        height: Int,
        rxCipher: VdexDisplayProtocol.AesGcmCipher?,
    ) {
        var touchDownTime = 0L
        try {
            while (running.get() && sessionActive.get()) {
                val frameInput = if (rxCipher != null) {
                    val plain = VdexDisplayProtocol.readEncryptedFrame(input, rxCipher)
                    DataInputStream(ByteArrayInputStream(plain))
                } else {
                    input
                }
                when (frameInput.readByte()) {
                    VdexDisplayProtocol.INPUT_TOUCH -> {
                        val ev = VdexDisplayProtocol.readTouch(frameInput)
                        val now = SystemClock.uptimeMillis()
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN || touchDownTime == 0L) touchDownTime = now
                        val count = ev.pointers.size
                        if (count > 0) {
                            val extRect = MirrorService.extendedExternalRegion()
                            val desktopId = MirrorService.activeDisplayId()
                            val useExtended = extRect != null && desktopId >= 0 && !mirrorModeEnabled
                            val targetId = if (useExtended) desktopId else displayId
                            val (targetW, targetH) = if (useExtended) {
                                extRect!!.width() to extRect.height()
                            } else {
                                targetDisplayDimensions(displayId, width, height)
                            }
                            val offX = if (useExtended) extRect!!.left.toFloat() else 0f
                            val offY = if (useExtended) extRect!!.top.toFloat() else 0f
                            val props = Array(count) { i ->
                                MotionEvent.PointerProperties().apply {
                                    id = ev.pointers[i].id
                                    toolType = MotionEvent.TOOL_TYPE_FINGER
                                }
                            }
                            val coords = Array(count) { i ->
                                MotionEvent.PointerCoords().apply {
                                    x = offX + (ev.pointers[i].normX * targetW).coerceIn(0f, (targetW - 1).coerceAtLeast(1).toFloat())
                                    y = offY + (ev.pointers[i].normY * targetH).coerceIn(0f, (targetH - 1).coerceAtLeast(1).toFloat())
                                    pressure = if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                                        0f
                                    } else {
                                        ev.pointers[i].pressure.coerceAtLeast(1f)
                                    }
                                    size = 1f
                                }
                            }
                            val action = ev.actionMasked or (ev.actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                            val me = MotionEvent.obtain(
                                touchDownTime, now, action, count, props, coords,
                                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
                            )
                            injectToDisplay(me, targetId)
                            me.recycle()
                        }
                    }
                    VdexDisplayProtocol.INPUT_MOUSE -> {
                        val ev = VdexDisplayProtocol.readMouse(frameInput)
                        val now = SystemClock.uptimeMillis()
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN || touchDownTime == 0L) touchDownTime = now
                        val extRect = MirrorService.extendedExternalRegion()
                        val desktopId = MirrorService.activeDisplayId()
                        val useExtended = extRect != null && desktopId >= 0 && !mirrorModeEnabled
                        val targetId = if (useExtended) desktopId else displayId
                        val (targetW, targetH) = if (useExtended) {
                            extRect!!.width() to extRect.height()
                        } else {
                            targetDisplayDimensions(displayId, width, height)
                        }
                        val offX = if (useExtended) extRect!!.left.toFloat() else 0f
                        val offY = if (useExtended) extRect!!.top.toFloat() else 0f
                        val props = arrayOf(MotionEvent.PointerProperties().apply {
                            id = 0
                            toolType = MotionEvent.TOOL_TYPE_MOUSE
                        })
                        val coords = arrayOf(MotionEvent.PointerCoords().apply {
                            x = offX + (ev.normX * targetW).coerceIn(0f, (targetW - 1).coerceAtLeast(1).toFloat())
                            y = offY + (ev.normY * targetH).coerceIn(0f, (targetH - 1).coerceAtLeast(1).toFloat())
                            pressure = if (ev.buttonState != 0) 1f else 0f
                            setAxisValue(MotionEvent.AXIS_VSCROLL, ev.vScroll)
                            setAxisValue(MotionEvent.AXIS_HSCROLL, ev.hScroll)
                        })
                        val me = MotionEvent.obtain(
                            touchDownTime, now, ev.actionMasked, 1, props, coords,
                            0, ev.buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
                        )
                        injectToDisplay(me, targetId)
                        me.recycle()
                    }
                    VdexDisplayProtocol.INPUT_KEY -> {
                        val ev = VdexDisplayProtocol.readKey(frameInput)
                        val now = SystemClock.uptimeMillis()
                        val desktopId = MirrorService.activeDisplayId()
                        val keyTargetId = if (MirrorService.extendedExternalRegion() != null && desktopId >= 0 && !mirrorModeEnabled) {
                            desktopId
                        } else {
                            displayId
                        }
                        val ke = KeyEvent(
                            now, now, ev.action, ev.keyCode, ev.repeatCount, ev.metaState,
                            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
                        )
                        injectToDisplay(ke, keyTargetId)
                    }
                    VdexDisplayProtocol.INPUT_REQUEST_IDR -> {
                        activeEncoder?.runCatching {
                            setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Stream closed cleanly
        } finally {
            sessionActive.set(false)
        }
    }

    private fun injectToDisplay(event: InputEvent, displayId: Int) {
        // Avoid infinite self-injection feedback loop when mirroring display 0 locally on 127.0.0.1.
        if (displayId == Display.DEFAULT_DISPLAY &&
            (connectedClientAddress == "127.0.0.1" || connectedClientAddress == "::1")
        ) {
            return
        }
        if (privilegedAccess.isAvailable()) {
            val ok = privilegedInputDispatcher.send(event, displayId, waitForResult = false)
            if (firstTouchLogged.compareAndSet(false, true)) {
                Log.i(TAG, "Injected first remote input on displayId=$displayId accepted=$ok")
            }
            return
        }
        runCatching {
            setDisplayIdMethod.invoke(event, displayId)
            injectMethod.invoke(inputService, event, INJECT_INPUT_EVENT_MODE_ASYNC)
        }.onFailure { err ->
            if (inputErrorLogged.compareAndSet(false, true)) {
                Log.w(TAG, "Remote input injection failed on display $displayId: ${err.message}")
            }
        }
    }

    private fun releaseStreamResources() {
        streamedDisplayId = -1
        unregisterClipboardRelay()
        runCatching { MirrorService.detachVdexDisplayExtended() }
        runCatching { audioCaptureProcess?.destroy() }
        audioCaptureProcess = null
        if (startedHeadlessDesktop) {
            startedHeadlessDesktop = false
            mainHandler.post { runCatching { MirrorService.stopActive() } }
        }
        mainHandler.post {
            runCatching { readyPresentation?.dismiss() }
            readyPresentation = null
        }
        runCatching { activeMirrorAttachment?.release() }
        activeMirrorAttachment = null
        runCatching { activeOwnedDisplay?.attachment?.release() }
        activeOwnedDisplay = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { activeEncoder?.stop() }
        runCatching { activeEncoder?.release() }
        activeEncoder = null
    }
}
