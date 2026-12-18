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
        ): Map<String, Any> {
            stop(context)
            val appCtx = context.applicationContext
            val host = VdexDisplayHost(appCtx)
            activeHost = host
            host.startServer(mirrorMode = mirrorMode, bitrateMbps = bitrateMbps, password = password)
            if (host.running.get()) {
                VdexDisplayService.start(appCtx)
            }
            return host.status()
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
    @Volatile private var targetBitrateBps: Int = 10_000_000
    @Volatile private var sessionPassword: String = ""
    @Volatile private var streamedDisplayId: Int = -1
    @Volatile private var activeEncoder: MediaCodec? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var readyPresentation: Presentation? = null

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

    fun startServer(mirrorMode: Boolean, bitrateMbps: Int, password: String? = null) {
        if (!running.compareAndSet(false, true)) return
        mirrorModeEnabled = mirrorMode
        targetBitrateBps = (bitrateMbps.coerceIn(2, 30)) * 1_000_000
        val cleanPass = password?.trim().orEmpty()
        sessionPassword = if (cleanPass.isNotEmpty()) cleanPass else VdexDisplayProtocol.generatePairingPassword(6)
        failedAuthByIp.clear()
        lastError = ""
        activeTransport = ""
        connectionState = "listening"
        inputErrorLogged.set(false)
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
        Log.i(TAG, "Vdex Display host started on port $port (mirror=$mirrorMode, auth=VDX2+AES256-GCM, lan=${localIpv4Addresses()})")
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

    private fun showReadySurface(display: Display, width: Int, height: Int, secured: Boolean) {
        mainHandler.post {
            runCatching {
                readyPresentation?.dismiss()
                val displayCtx = context.createDisplayContext(display)
                val pres = object : Presentation(displayCtx, display) {
                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                        val box = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            setBackgroundColor(Color.parseColor("#141218"))
                        }
                        val title = TextView(context).apply {
                            text = "Vdex Display"
                            textSize = 26f
                            setTextColor(Color.parseColor("#E6E0E9"))
                            gravity = Gravity.CENTER
                        }
                        val sub = TextView(context).apply {
                            text = if (secured) "Secured (AES-256-GCM) · ${width}x${height}" else "USB OTG · ${width}x${height}"
                            textSize = 14f
                            setTextColor(Color.parseColor("#CAC4D0"))
                            gravity = Gravity.CENTER
                            setPadding(0, 12, 0, 0)
                        }
                        box.addView(title)
                        box.addView(sub)
                        setContentView(box)
                    }
                }
                pres.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                pres.show()
                readyPresentation = pres
            }.onFailure {
                Log.d(TAG, "Ready presentation skipped: ${it.message}")
            }
        }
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
        val width = VdexDisplayProtocol.alignEven(hs.width)
        val height = VdexDisplayProtocol.alignEven(hs.height)
        val dpi = hs.dpi.coerceIn(120, 480)
        val fps = hs.fps.coerceIn(30, 90)
        Log.i(TAG, "Client connected $connectedClientAddress ${width}x${height}@${fps}dpi=$dpi (aesGcm=${txCipher != null})")

        val encoder = createLowLatencyEncoder(width, height, fps, targetBitrateBps)
        val inputSurface: Surface = encoder.createInputSurface()
        encoder.start()
        // Immediately request a sync IDR keyframe so the receiver renders frame 1 with zero wait
        runCatching {
            encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        activeEncoder = encoder

        val vd = createVirtualDisplayCompat(displayName, width, height, dpi, inputSurface)
        virtualDisplay = vd
        val displayId = vd.display.displayId
        streamedDisplayId = displayId
        connectionState = "streaming"
        lastError = ""
        showReadySurface(vd.display, width, height, secured = txCipher != null)

        val meta = ByteBuffer.allocate(13).apply {
            putInt(width)
            putInt(height)
            putInt(dpi)
            put(if (mirrorModeEnabled || hs.mirrorMode) 1.toByte() else 0.toByte())
        }.array()
        synchronized(output) {
            VdexDisplayProtocol.writeSecurePacket(output, VdexDisplayProtocol.TYPE_DISPLAY_META, 0L, meta, cipher = txCipher)
        }

        val inputThread = Thread({
            readInputLoop(input, displayId, width, height, rxCipher)
        }, "vdex-display-input").apply { start() }

        streamVideoLoop(encoder, output, txCipher)
        inputThread.interrupt()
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
                if (!sessionActive.compareAndSet(false, true)) {
                    Log.w(TAG, "Rejecting extra client ${sock.inetAddress?.hostAddress}: session already active")
                    runCatching { sock.close() }
                    continue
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

    private fun createLowLatencyEncoder(width: Int, height: Int, fps: Int, bitrate: Int): MediaCodec {
        val fullFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LATENCY, 0)
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        return try {
            codec.configure(fullFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec
        } catch (e: Throwable) {
            Log.w(TAG, "Low-latency encoder format rejected (${e.message}); falling back to baseline")
            runCatching { codec.release() }
            val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(fallback, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun streamVideoLoop(
        encoder: MediaCodec,
        output: DataOutputStream,
        txCipher: VdexDisplayProtocol.AesGcmCipher?,
    ) {
        val info = MediaCodec.BufferInfo()
        var scratch = ByteArray(131_072)
        while (running.get() && sessionActive.get()) {
            val outIndex = encoder.dequeueOutputBuffer(info, 16_000L)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val fmt = encoder.outputFormat
                    val csd0 = fmt.getByteBuffer("csd-0")
                    val csd1 = fmt.getByteBuffer("csd-1")
                    if (csd0 != null) {
                        val b0 = ByteArray(csd0.remaining()).also { csd0.get(it) }
                        val b1 = if (csd1 != null) ByteArray(csd1.remaining()).also { csd1.get(it) } else ByteArray(0)
                        val combined = ByteArray(b0.size + b1.size)
                        System.arraycopy(b0, 0, combined, 0, b0.size)
                        System.arraycopy(b1, 0, combined, b0.size, b1.size)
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
                            val packetType = if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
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
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchDownTime = now
                        val count = ev.pointers.size
                        if (count > 0) {
                            val props = Array(count) { i ->
                                MotionEvent.PointerProperties().apply {
                                    id = ev.pointers[i].id
                                    toolType = MotionEvent.TOOL_TYPE_FINGER
                                }
                            }
                            val coords = Array(count) { i ->
                                MotionEvent.PointerCoords().apply {
                                    x = ev.pointers[i].normX * width
                                    y = ev.pointers[i].normY * height
                                    pressure = ev.pointers[i].pressure
                                    size = 1f
                                }
                            }
                            val action = ev.actionMasked or (ev.actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                            val me = MotionEvent.obtain(
                                touchDownTime, now, action, count, props, coords,
                                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
                            )
                            injectToDisplay(me, displayId)
                            me.recycle()
                        }
                    }
                    VdexDisplayProtocol.INPUT_MOUSE -> {
                        val ev = VdexDisplayProtocol.readMouse(frameInput)
                        val now = SystemClock.uptimeMillis()
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchDownTime = now
                        val props = arrayOf(MotionEvent.PointerProperties().apply {
                            id = 0
                            toolType = MotionEvent.TOOL_TYPE_MOUSE
                        })
                        val coords = arrayOf(MotionEvent.PointerCoords().apply {
                            x = ev.normX * width
                            y = ev.normY * height
                            pressure = if (ev.buttonState != 0) 1f else 0f
                            setAxisValue(MotionEvent.AXIS_VSCROLL, ev.vScroll)
                            setAxisValue(MotionEvent.AXIS_HSCROLL, ev.hScroll)
                        })
                        val me = MotionEvent.obtain(
                            touchDownTime, now, ev.actionMasked, 1, props, coords,
                            0, ev.buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
                        )
                        injectToDisplay(me, displayId)
                        me.recycle()
                    }
                    VdexDisplayProtocol.INPUT_KEY -> {
                        val ev = VdexDisplayProtocol.readKey(frameInput)
                        val now = SystemClock.uptimeMillis()
                        val ke = KeyEvent(
                            now, now, ev.action, ev.keyCode, ev.repeatCount, ev.metaState,
                            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
                        )
                        injectToDisplay(ke, displayId)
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
        mainHandler.post {
            runCatching { readyPresentation?.dismiss() }
            readyPresentation = null
        }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { activeEncoder?.stop() }
        runCatching { activeEncoder?.release() }
        activeEncoder = null
    }
}
