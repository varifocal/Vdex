package moe.n4tsu.vdex.display

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Fullscreen low-latency Vdex Display receiver.
 * Performs VDX2 mutual challenge-response authentication + AES-256-GCM decryption
 * over Wi-Fi/TCP (or USB OTG AOA), decodes H.264 directly into SurfaceView with
 * zero-copy low-latency flags, plays 48 kHz stereo PCM via AudioTrack, forwards
 * encrypted multi-touch/mouse/keyboard input, and renders an unobtrusive M3E
 * floating telemetry & quick-control HUD.
 */
class DisplayClientActivity : ComponentActivity(), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "VdexDisplayClient"
    }

    private enum class StreamPhase { CONNECTING, STREAMING, DISCONNECTED }

    private lateinit var surfaceView: SurfaceView

    private val running = AtomicBoolean(false)
    private val inputSender = Executors.newSingleThreadExecutor()
    private val inputScratchBuf = ByteArrayOutputStream(128)
    private val inputScratchDos = DataOutputStream(inputScratchBuf)
    private val codecLock = Any()

    @Volatile private var socket: Socket? = null
    @Volatile private var usbPfd: ParcelFileDescriptor? = null
    private var usbOtgMode: Boolean = false
    @Volatile private var outStream: DataOutputStream? = null
    @Volatile private var txInputCipher: VdexDisplayProtocol.AesGcmCipher? = null
    @Volatile private var decoder: MediaCodec? = null
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var streamWidth: Int = 1920
    @Volatile private var streamHeight: Int = 1080

    private var hostIp: String = "127.0.0.1"
    private var hostPort: Int = VdexDisplayProtocol.DEFAULT_PORT
    private var hostPassword: String = ""
    private var mirrorMode: Boolean = false
    private var wantAudio: Boolean = true
    private var requestedFps: Int = 0

    // Telemetry counters
    private val decodedFramesWindow = AtomicInteger(0)
    private val receivedBytesWindow = AtomicLong(0)
    private var lastTelemetryAtMs = 0L
    private var lastThreeFingerToggleMs = 0L

    // Compose overlay state
    private val phaseState = mutableStateOf(StreamPhase.CONNECTING)
    private val statusDetailState = mutableStateOf("Connecting…")
    private val hudVisibleState = mutableStateOf(true)
    private val audioEnabledState = mutableStateOf(true)
    private val liveFpsState = mutableIntStateOf(0)
    private val liveBitrateMbpsState = mutableFloatStateOf(0f)
    private val liveResolutionState = mutableStateOf("")
    private val pendingMoveTask = java.util.concurrent.atomic.AtomicReference<((DataOutputStream) -> Unit)?>(null)
    private val moveDrainScheduled = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostIp = intent.getStringExtra("host") ?: "127.0.0.1"
        hostPort = intent.getIntExtra("port", VdexDisplayProtocol.DEFAULT_PORT)
        hostPassword = intent.getStringExtra("password")?.trim().orEmpty()
        mirrorMode = intent.getBooleanExtra("mirror", false)
        wantAudio = intent.getBooleanExtra("want_audio", true)
        audioEnabledState.value = wantAudio
        requestedFps = intent.getIntExtra("target_fps", 0)
        usbOtgMode = intent.getBooleanExtra("usb_otg", false)
        hudVisibleState.value = intent.getBooleanExtra("show_hud", true)
        statusDetailState.value = if (usbOtgMode) "Connecting via USB OTG…" else "Connecting to $hostIp:$hostPort…"

        val root = FrameLayout(this).apply { setBackgroundColor(AndroidColor.BLACK) }
        surfaceView = SurfaceView(this).apply {
            keepScreenOn = true
            holder.addCallback(this@DisplayClientActivity)
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { v, event ->
                // 3-finger tap toggles the floating telemetry & control HUD
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 3) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastThreeFingerToggleMs > 450L) {
                        lastThreeFingerToggleMs = now
                        hudVisibleState.value = !hudVisibleState.value
                    }
                }
                sendTouchOrMouse(v, event)
                true
            }
            setOnGenericMotionListener { v, event ->
                sendTouchOrMouse(v, event)
                true
            }
            setOnHoverListener { v, event ->
                sendTouchOrMouse(v, event)
                true
            }
        }
        val composeOverlay = ComposeView(this).apply {
            setContent {
                VdexDisplayTheme(darkTheme = true) {
                    StreamOverlayHud(
                        phase = phaseState.value,
                        statusDetail = statusDetailState.value,
                        hudVisible = hudVisibleState.value,
                        usbOtg = usbOtgMode,
                        audioEnabled = audioEnabledState.value,
                        resolution = liveResolutionState.value,
                        fps = liveFpsState.intValue,
                        bitrateMbps = liveBitrateMbpsState.floatValue,
                        onToggleAudio = {
                            wantAudio = !wantAudio
                            audioEnabledState.value = wantAudio
                        },
                        onHideHud = { hudVisibleState.value = false },
                        onRequestIdr = { sendEncodedInput { VdexDisplayProtocol.writeRequestIdr(it) } },
                        onRetry = { retryStream() },
                        onDisconnect = { finish() },
                    )
                }
            }
        }
        root.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        root.addView(composeOverlay, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        enterImmersive()
    }

    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { c ->
                c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (running.compareAndSet(false, true)) {
            val frame = holder.surfaceFrame
            val dm = resources.displayMetrics
            val rawW = when {
                frame != null && frame.width() >= 320 -> frame.width()
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> windowManager.currentWindowMetrics.bounds.width()
                else -> dm.widthPixels
            }
            val rawH = when {
                frame != null && frame.height() >= 240 -> frame.height()
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> windowManager.currentWindowMetrics.bounds.height()
                else -> dm.heightPixels
            }
            streamWidth = (rawW and 1.inv()).coerceAtLeast(640)
            streamHeight = (rawH and 1.inv()).coerceAtLeast(360)
            liveResolutionState.value = "${streamWidth}×${streamHeight}"
            val dpi = dm.densityDpi.coerceIn(120, 480)
            Log.i(TAG, "Surface created: ${streamWidth}x${streamHeight}@${dpi}dpi; connecting to $hostIp:$hostPort")
            Thread({ streamLoop(holder.surface, streamWidth, streamHeight, dpi) }, "vdex-display-rx").start()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        shutdown()
    }

    override fun onDestroy() {
        shutdown()
        inputSender.shutdownNow()
        super.onDestroy()
    }

    private fun retryStream() {
        val surf = surfaceView.holder.surface
        if (surf != null && surf.isValid && running.compareAndSet(false, true)) {
            phaseState.value = StreamPhase.CONNECTING
            statusDetailState.value = if (usbOtgMode) "Reconnecting via USB OTG…" else "Reconnecting to $hostIp:$hostPort…"
            val dm = resources.displayMetrics
            val dpi = dm.densityDpi.coerceIn(120, 480)
            Thread({ streamLoop(surf, streamWidth, streamHeight, dpi) }, "vdex-display-rx").start()
        }
    }

    private fun writeInputFrameNow(writer: (DataOutputStream) -> Unit) {
        val out = outStream ?: return
        val cipher = txInputCipher
        runCatching {
            synchronized(out) {
                if (cipher != null) {
                    inputScratchBuf.reset()
                    writer(inputScratchDos)
                    inputScratchDos.flush()
                    VdexDisplayProtocol.writeEncryptedFrame(out, inputScratchBuf.toByteArray(), cipher)
                } else {
                    writer(out)
                }
            }
        }
    }

    private fun sendEncodedInput(coalesce: Boolean = false, writer: (DataOutputStream) -> Unit) {
        if (outStream == null || !running.get() || inputSender.isShutdown) return
        if (coalesce) {
            pendingMoveTask.set(writer)
            if (moveDrainScheduled.compareAndSet(false, true)) {
                runCatching {
                    inputSender.execute {
                        moveDrainScheduled.set(false)
                        val latest = pendingMoveTask.getAndSet(null) ?: return@execute
                        writeInputFrameNow(latest)
                    }
                }.onFailure { moveDrainScheduled.set(false) }
            }
            return
        }
        // Flush any stale move before a discrete DOWN/UP/KEY event so clicks never lag behind moves.
        pendingMoveTask.getAndSet(null)?.let { stale ->
            runCatching { inputSender.execute { writeInputFrameNow(stale) } }
        }
        runCatching {
            inputSender.execute { writeInputFrameNow(writer) }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.dispatchKeyEvent(event)
        }
        if (outStream != null && running.get()) {
            val action = event.action
            val code = event.keyCode
            val meta = event.metaState
            val rep = event.repeatCount
            sendEncodedInput { VdexDisplayProtocol.writeKey(it, action, code, meta, rep) }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun sendTouchOrMouse(view: View, event: MotionEvent) {
        if (outStream == null || !running.get() || view.width <= 0 || view.height <= 0) return
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            val action = event.actionMasked
            val buttons = event.buttonState
            val nx = (event.x / w).coerceIn(0f, 1f)
            val ny = (event.y / h).coerceIn(0f, 1f)
            val vs = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val hs = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val isMove = action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE
            sendEncodedInput(coalesce = isMove) { VdexDisplayProtocol.writeMouse(it, action, buttons, nx, ny, vs, hs) }
        } else {
            val action = event.actionMasked
            val index = event.actionIndex
            val pointers = (0 until event.pointerCount.coerceAtMost(10)).map { i ->
                VdexDisplayProtocol.TouchPointer(
                    id = event.getPointerId(i),
                    normX = (event.getX(i) / w).coerceIn(0f, 1f),
                    normY = (event.getY(i) / h).coerceIn(0f, 1f),
                    pressure = event.getPressure(i).coerceIn(0f, 1f),
                )
            }
            sendEncodedInput(coalesce = action == MotionEvent.ACTION_MOVE) {
                VdexDisplayProtocol.writeTouch(it, action, index, pointers)
            }
        }
    }

    private fun performOtaAuth(
        input: DataInputStream,
        output: DataOutputStream,
    ): Pair<VdexDisplayProtocol.AesGcmCipher, VdexDisplayProtocol.AesGcmCipher> {
        runOnUiThread { statusDetailState.value = "Authenticating (VDX2)…" }
        val magic = input.readInt()
        require(magic == VdexDisplayProtocol.MAGIC_V2) { "Host uses an incompatible protocol version" }
        val authFlags = input.readUnsignedByte()
        val serverNonce = ByteArray(VdexDisplayProtocol.NONCE_BYTES)
        input.readFully(serverNonce)

        val clientNonce = VdexDisplayProtocol.randomBytes(VdexDisplayProtocol.NONCE_BYTES)
        val keys = VdexDisplayProtocol.deriveSessionKeys(hostPassword, serverNonce, clientNonce)
        val clientProof = VdexDisplayProtocol.computeAuthProof(
            keys.authKey,
            "VDX2-CLIENT",
            serverNonce,
            clientNonce,
        )
        output.write(clientNonce)
        output.write(clientProof)
        output.flush()

        when (input.readByte()) {
            VdexDisplayProtocol.AUTH_STATUS_OK -> {
                val serverProof = ByteArray(VdexDisplayProtocol.PROOF_BYTES)
                input.readFully(serverProof)
                val expectedServerProof = VdexDisplayProtocol.computeAuthProof(
                    keys.authKey,
                    "VDX2-SERVER",
                    clientNonce,
                    serverNonce,
                )
                require(VdexDisplayProtocol.constantTimeEquals(serverProof, expectedServerProof)) {
                    "Host verification failed"
                }
                val useAes = (authFlags and VdexDisplayProtocol.AUTH_FLAG_AES_GCM) != 0
                require(useAes) { "Host did not enable AES-256-GCM encryption" }
                val rxCipher = VdexDisplayProtocol.AesGcmCipher(keys.aesKey, 1)
                val txCipher = VdexDisplayProtocol.AesGcmCipher(keys.aesKey, 2)
                return rxCipher to txCipher
            }
            VdexDisplayProtocol.AUTH_STATUS_LOCKED_OUT ->
                error("Too many failed attempts — wait 30s and retry")
            else ->
                error("Wrong pairing password")
        }
    }

    private fun streamLoop(surface: Surface, reqWidth: Int, reqHeight: Int, dpi: Int) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        var disconnectReason: String? = null
        try {
            val input: DataInputStream
            val output: DataOutputStream
            var rxVideoCipher: VdexDisplayProtocol.AesGcmCipher? = null
            var txCipher: VdexDisplayProtocol.AesGcmCipher? = null

            if (usbOtgMode) {
                val usb = getSystemService(Context.USB_SERVICE) as UsbManager
                val acc = usb.accessoryList?.firstOrNull { it.manufacturer == "Vdex" && it.model == "VdexDisplay" }
                    ?: usb.accessoryList?.firstOrNull()
                    ?: error("USB OTG Vdex accessory not found")
                val pfd = usb.openAccessory(acc) ?: error("Unable to open USB OTG accessory")
                usbPfd = pfd
                input = DataInputStream(BufferedInputStream(FileInputStream(pfd.fileDescriptor), 131_072))
                output = DataOutputStream(BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), 32_768))
            } else {
                val sock = Socket().apply {
                    tcpNoDelay = true
                    runCatching { trafficClass = 0x10 } // IPTOS_LOWDELAY
                    receiveBufferSize = 524_288
                    sendBufferSize = 262_144
                    connect(InetSocketAddress(hostIp, hostPort), 8_000)
                    soTimeout = 10_000 // Bounded auth timeout so a dead peer never stalls handshake
                }
                socket = sock
                input = DataInputStream(BufferedInputStream(sock.getInputStream(), 131_072))
                output = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 32_768))
                val ciphers = performOtaAuth(input, output)
                sock.soTimeout = 0
                rxVideoCipher = ciphers.first
                txCipher = ciphers.second
            }
            txInputCipher = txCipher
            outStream = output

            val flags = (if (wantAudio) VdexDisplayProtocol.FLAG_WANT_AUDIO else 0) or
                (if (mirrorMode) VdexDisplayProtocol.FLAG_MIRROR_MODE else 0)
            val targetFps = if (requestedFps in 30..60) {
                requestedFps
            } else {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.refreshRate else null
                }.getOrNull()?.toInt()?.coerceIn(30, 60) ?: 60
            }
            val (fitW, fitH) = fitDecoderGeometry(reqWidth, reqHeight)
            val hs = VdexDisplayProtocol.ClientHandshake(fitW, fitH, dpi, targetFps, flags)
            synchronized(output) {
                if (txCipher != null) {
                    val buf = ByteArrayOutputStream(32)
                    VdexDisplayProtocol.writeHandshake(DataOutputStream(buf), hs)
                    VdexDisplayProtocol.writeEncryptedFrame(output, buf.toByteArray(), txCipher)
                } else {
                    VdexDisplayProtocol.writeHandshake(output, hs)
                }
            }
            runOnUiThread {
                statusDetailState.value = if (usbOtgMode) {
                    "USB OTG connected — waiting for video…"
                } else {
                    "Secured (AES-256-GCM) — waiting for video…"
                }
            }

            var activeDecoder: MediaCodec? = null
            var outputThread: Thread? = null
            fun ensureDecoder(w: Int, h: Int): MediaCodec {
                activeDecoder?.let { return it }
                val started = createLowLatencyDecoder(surface, w, h, targetFps)
                synchronized(codecLock) { decoder = started }
                activeDecoder = started
                lastTelemetryAtMs = SystemClock.elapsedRealtime()
                decodedFramesWindow.set(0)
                receivedBytesWindow.set(0)
                outputThread = Thread({ drainDecoderLoop(started) }, "vdex-decode-out").apply { start() }
                return started
            }

            var scratch = ByteArray(131_072)
            var firstFrameQueued = false
            while (running.get() && (usbOtgMode || socket?.isClosed == false)) {
                val header = VdexDisplayProtocol.readPacketHeader(input)
                if (header.length > scratch.size) scratch = ByteArray(header.length)
                if (header.length > 0) input.readFully(scratch, 0, header.length)
                receivedBytesWindow.addAndGet(header.length.toLong())

                val payload: ByteArray
                val payloadLen: Int
                if (rxVideoCipher != null && header.length > 0) {
                    payload = rxVideoCipher.decrypt(scratch, 0, header.length)
                    payloadLen = payload.size
                } else {
                    payload = scratch
                    payloadLen = header.length
                }

                when (header.type) {
                    VdexDisplayProtocol.TYPE_DISPLAY_META -> {
                        if (payloadLen >= 12) {
                            val bb = ByteBuffer.wrap(payload, 0, payloadLen)
                            streamWidth = bb.int
                            streamHeight = bb.int
                            Log.i(TAG, "Received DISPLAY_META: ${streamWidth}x${streamHeight}")
                            runOnUiThread { liveResolutionState.value = "${streamWidth}×${streamHeight}" }
                            ensureDecoder(streamWidth, streamHeight)
                        }
                    }
                    VdexDisplayProtocol.TYPE_VIDEO_CONFIG, VdexDisplayProtocol.TYPE_VIDEO_FRAME -> {
                        val isConfig = header.type == VdexDisplayProtocol.TYPE_VIDEO_CONFIG
                        if (isConfig) {
                            Log.i(TAG, "Received VIDEO_CONFIG ($payloadLen bytes)")
                        } else if (!firstFrameQueued) {
                            firstFrameQueued = true
                            Log.i(TAG, "Queued first VIDEO_FRAME ($payloadLen bytes)")
                        }
                        val dec = ensureDecoder(streamWidth.takeIf { it >= 320 } ?: fitW, streamHeight.takeIf { it >= 240 } ?: fitH)
                        val inIndex = dec.dequeueInputBuffer(if (usbOtgMode) 1_500L else 4_000L)
                        if (inIndex >= 0) {
                            val buf = dec.getInputBuffer(inIndex)
                            buf?.clear()
                            buf?.put(payload, 0, payloadLen)
                            val codecFlags = if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                            dec.queueInputBuffer(inIndex, 0, payloadLen, header.ptsUs, codecFlags)
                        } else if (!isConfig) {
                            sendEncodedInput { VdexDisplayProtocol.writeRequestIdr(it) }
                        }
                    }
                    VdexDisplayProtocol.TYPE_AUDIO_PCM -> {
                        if (wantAudio) playPcm(payload, payloadLen)
                    }
                    VdexDisplayProtocol.TYPE_CLIPBOARD_TEXT -> {
                        val text = String(payload, 0, payloadLen, StandardCharsets.UTF_8)
                        runOnUiThread {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Vdex", text))
                        }
                    }
                }
            }
            outputThread?.interrupt()
            runCatching { outputThread?.join(300L) }
            if (running.get()) {
                disconnectReason = "Host closed connection"
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Stream ended: ${e.message}")
            disconnectReason = e.message ?: "Connection closed"
        } finally {
            shutdown()
            val reason = disconnectReason
            if (reason != null && !isFinishing && !isDestroyed) {
                runOnUiThread {
                    phaseState.value = StreamPhase.DISCONNECTED
                    statusDetailState.value = reason
                }
            }
        }
    }

    private fun fitDecoderGeometry(reqW: Int, reqH: Int): Pair<Int, Int> {
        val probe = runCatching { MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
        val caps = probe?.let { c ->
            try {
                c.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { c.release() }
            }
        }
        var w = (reqW and 15.inv()).coerceAtLeast(320)
        var h = (reqH and 15.inv()).coerceAtLeast(240)
        if (caps == null) return w to h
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
        return w to h
    }

    private fun tryStartDecoder(
        codecName: String?,
        surface: Surface,
        width: Int,
        height: Int,
        targetFps: Int,
        lowLatency: Boolean,
    ): MediaCodec? {
        val codec = runCatching {
            if (codecName != null) MediaCodec.createByCodecName(codecName)
            else MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }.getOrNull() ?: return null
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            if (lowLatency) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, maxOf(targetFps, 60))
            }
        }
        return try {
            codec.configure(format, surface, null, 0)
            codec.start()
            Log.i(TAG, "H.264 decoder started: ${codec.name} ${width}x${height} lowLatency=$lowLatency")
            codec
        } catch (e: Throwable) {
            Log.w(TAG, "Decoder ${codec.name} (${width}x${height}, lowLatency=$lowLatency) failed: ${e.message}")
            runCatching { codec.release() }
            null
        }
    }

    private fun createLowLatencyDecoder(surface: Surface, width: Int, height: Int, targetFps: Int): MediaCodec {
        tryStartDecoder(null, surface, width, height, targetFps, lowLatency = true)?.let { return it }
        tryStartDecoder(null, surface, width, height, targetFps, lowLatency = false)?.let { return it }
        tryStartDecoder("c2.android.avc.decoder", surface, width, height, targetFps, lowLatency = false)?.let { return it }
        error("No working H.264 decoder available for ${width}x${height}")
    }

    private fun drainDecoderLoop(codec: MediaCodec) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        val info = MediaCodec.BufferInfo()
        val pollUs = if (usbOtgMode) 1_500L else 4_000L
        var renderedFirst = false
        try {
            while (running.get()) {
                val outIndex = codec.dequeueOutputBuffer(info, pollUs)
                if (outIndex >= 0) {
                    codec.releaseOutputBuffer(outIndex, true)
                    if (!renderedFirst) {
                        renderedFirst = true
                        Log.i(TAG, "First H.264 frame rendered to SurfaceView!")
                        runOnUiThread { phaseState.value = StreamPhase.STREAMING }
                    }
                    decodedFramesWindow.incrementAndGet()
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - lastTelemetryAtMs
                    if (elapsed >= 1000L) {
                        val frames = decodedFramesWindow.getAndSet(0)
                        val bytes = receivedBytesWindow.getAndSet(0)
                        lastTelemetryAtMs = now
                        val fps = ((frames * 1000L) / elapsed).toInt()
                        val mbps = ((bytes * 8f) / (elapsed * 1000f))
                        runOnUiThread {
                            liveFpsState.intValue = fps
                            liveBitrateMbpsState.floatValue = mbps
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            if (running.get()) Log.w(TAG, "Decoder drain ended: ${e.message}")
        }
    }

    private fun playPcm(data: ByteArray, length: Int) {
        val track = audioTrack ?: run {
            val minBuf = AudioTrack.getMinBufferSize(
                48_000,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(if (usbOtgMode) 3840 * 2 else 3840 * 4)
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(48_000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
                .also {
                    it.play()
                    audioTrack = it
                }
        }
        track.write(data, 0, length, AudioTrack.WRITE_NON_BLOCKING)
    }

    private fun shutdown() {
        running.set(false)
        txInputCipher = null
        runCatching { socket?.close() }
        socket = null
        runCatching { usbPfd?.close() }
        usbPfd = null
        outStream = null
        synchronized(codecLock) {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            decoder = null
        }
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    @Composable
    private fun StreamOverlayHud(
        phase: StreamPhase,
        statusDetail: String,
        hudVisible: Boolean,
        usbOtg: Boolean,
        audioEnabled: Boolean,
        resolution: String,
        fps: Int,
        bitrateMbps: Float,
        onToggleAudio: () -> Unit,
        onHideHud: () -> Unit,
        onRequestIdr: () -> Unit,
        onRetry: () -> Unit,
        onDisconnect: () -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        Box(modifier = Modifier.fillMaxSize()) {
            // Connecting / Authenticating pill
            AnimatedVisibility(
                visible = phase == StreamPhase.CONNECTING,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Card(
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh.copy(alpha = 0.94f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                        )
                        Text(
                            text = statusDetail,
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                        )
                    }
                }
            }

            // Live streaming floating telemetry + quick-control pill
            AnimatedVisibility(
                visible = phase == StreamPhase.STREAMING && hudVisible,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC16141C),
                    tonalElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (usbOtg) Icons.Rounded.Usb else Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        val mbpsText = String.format("%.1f Mbps", bitrateMbps)
                        Text(
                            text = "$resolution · $fps fps · $mbpsText",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                        )
                        IconButton(
                            onClick = onToggleAudio,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = if (audioEnabled) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                                contentDescription = if (audioEnabled) "Mute audio" else "Unmute audio",
                                tint = if (audioEnabled) cs.primary else Color.White.copy(alpha = 0.55f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(
                            onClick = onRequestIdr,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Request keyframe",
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(
                            onClick = onHideHud,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VisibilityOff,
                                contentDescription = "Hide HUD",
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(cs.errorContainer)
                                .clickable(onClick = onDisconnect),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Disconnect",
                                tint = cs.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Disconnected M3E recovery card
            AnimatedVisibility(
                visible = phase == StreamPhase.DISCONNECTED,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Card(
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh.copy(alpha = 0.96f)),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(cs.errorContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LinkOff,
                                contentDescription = null,
                                tint = cs.onErrorContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Display disconnected",
                            style = MaterialTheme.typography.titleLarge,
                            color = cs.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = statusDetail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                onClick = onDisconnect,
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(Icons.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Hosts")
                            }
                            Button(
                                onClick = onRetry,
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reconnect")
                            }
                        }
                    }
                }
            }
        }
    }
}
