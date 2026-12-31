@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package moe.n4tsu.dextop.plasma

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Calendar
import java.util.Date

/**
 * Taskbar-attached panel surface: flat bottom edge flush with the taskbar, open-bottom continuous
 * outline, and bottom-anchored upward expansion so the menu grows directly out of the taskbar.
 */
@Composable
internal fun BookPanelSurface(
    width: Dp,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
    content: @Composable () -> Unit,
) {
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(210, easing = AospEasings.EmphasizedDecelerate))
    }
    val shape = if (floating) RoundedCornerShape(28.dp)
    else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
    Box(modifier.width(width).slideFromBehind(progress = { entrance.value }, fromBottom = true)) {
        Surface(
            Modifier.fillMaxWidth().blockPointer(),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp,
            shadowElevation = 0.dp,
        ) {
            content()
        }
    }
}

/** Network state and the Wi-Fi list, shared by the quick settings and the Settings app. */
internal class WifiState(private val host: BookHost) {
    var enabled by mutableStateOf(true)
    var networks by mutableStateOf<List<PlasmaSystemControls.WifiNetwork>?>(null)
    var connecting by mutableStateOf<String?>(null)
    var asking by mutableStateOf<PlasmaSystemControls.WifiNetwork?>(null)
    var failed by mutableStateOf<String?>(null)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun scan() {
        host.background {
            val status = runCatching { host.controls.networkStatus() }.getOrNull()
            val wifiOn = status?.wifiEnabled ?: enabled
            val immediate = if (!wifiOn) emptyList() else runCatching { host.controls.scanWifi(waitForResults = false) }.getOrDefault(emptyList())
            main.post {
                enabled = wifiOn
                networks = immediate
            }
            if (wifiOn) {
                val fresh = runCatching { host.controls.scanWifi(waitForResults = true) }.getOrNull()
                if (fresh != null) {
                    main.post {
                        if (enabled) networks = fresh
                    }
                }
            }
        }
    }

    fun switchWifi(value: Boolean) {
        enabled = value
        if (!value) networks = emptyList()
        host.background {
            host.controls.setWifiEnabled(value)
            main.post { host.refreshTray(); if (value) { networks = null; scan() } }
        }
    }

    fun connect(network: PlasmaSystemControls.WifiNetwork, passphrase: String?) {
        asking = null
        connecting = network.ssid
        failed = null
        host.background {
            val ok = host.controls.connectWifi(network, passphrase)
            android.os.SystemClock.sleep(1_500L)
            main.post {
                connecting = null
                if (!ok) failed = network.ssid
                host.refreshTray()
                scan()
            }
        }
    }

    fun choose(network: PlasmaSystemControls.WifiNetwork) {
        when {
            network.connected -> host.openSystemSettings(Intent(Settings.ACTION_WIFI_SETTINGS))
            network.secured && !network.saved -> asking = network
            else -> connect(network, null)
        }
    }
}

/** The Wi-Fi networks, strongest first; a secured one asks for its password in place. */
@Composable
internal fun WifiList(state: WifiState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val networks = state.networks
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (networks == null) item {
            Text(tr("uiSearchingForNetworks"), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        } else if (networks.isEmpty()) item {
            Text(if (state.enabled) tr("uiNoNetworksFound") else tr("uiWiFiIsOff"),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        }
        items(networks.orEmpty(), key = { it.ssid }) { network ->
            val asking = state.asking?.ssid == network.ssid
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(if (network.connected) colors.primaryContainer else colors.surfaceContainerHigh)) {
                Row(
                    Modifier.fillMaxWidth().clickable { state.choose(network) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val tint = if (network.connected) colors.onPrimaryContainer else colors.onSurface
                    Sym(wifiSymbol(network.level), tint, 22.dp, filled = true)
                    Column(Modifier.weight(1f)) {
                        Text(network.ssid, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        val status = when {
                            state.connecting == network.ssid -> tr("uiConnecting")
                            state.failed == network.ssid -> tr("uiCouldnTConnect")
                            network.connected -> tr("uiConnected")
                            network.saved -> tr("uiSaved")
                            network.secured -> null
                            else -> tr("uiOpen52ad6e32")
                        }
                        if (status != null) Text(status, style = MaterialTheme.typography.bodySmall,
                            color = if (network.connected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    }
                    if (network.secured && !network.connected) Sym("lock", colors.onSurfaceVariant, 18.dp)
                    if (network.connected) Sym("settings", tint, 22.dp)
                }
                AnimatedVisibility(asking) {
                    var password by remember { mutableStateOf("") }
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(
                            value = password,
                            onValueChange = { password = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = CircleShape,
                            placeholder = { Text(tr("uiPassword")) },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { state.connect(network, password) }),
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        )
                        BookIconButton("arrow_forward", { state.connect(network, password) }, selected = true, size = 48.dp)
                    }
                }
            }
        }
    }
}

internal fun wifiSymbol(level: Float) = when {
    level <= 0f -> "signal_wifi_0_bar"
    level < .34f -> "wifi_1_bar"
    level < .67f -> "wifi_2_bar"
    else -> "wifi"
}

/**
 * Book's floating panels: the quick settings (with their Internet, Bluetooth and sound pages),
 * notifications, the calendar, the media player and the taskbar menu.
 */
internal class BookPanels(private val context: Context, private val host: BookHost) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // region quick settings
    private var page by mutableStateOf("main")
    private var qsPageIndex by mutableIntStateOf(0)
    private var qsReady by mutableStateOf(true)
    private var network by mutableStateOf<PlasmaSystemControls.NetworkStatus?>(null)
    private var power by mutableStateOf<PlasmaSystemControls.PowerStatus?>(null)
    private var ssid by mutableStateOf<String?>(null)
    private var dnd by mutableStateOf(false)
    private var nightLight by mutableStateOf(false)
    private var autoRotate by mutableStateOf(false)
    private var torchOn by mutableStateOf(false)
    private var volume by mutableStateOf(.5f)
    private var micBlocked by mutableStateOf(false)
    private var cameraBlocked by mutableStateOf(false)
    private var locationOn by mutableStateOf(false)
    private var hotspotOn by mutableStateOf(false)
    private var nfcOn by mutableStateOf(false)
    private var autoSyncOn by mutableStateOf(false)
    private var extraDim by mutableStateOf(false)
    private var colorInversion by mutableStateOf(false)
    private var stayAwake by mutableStateOf(false)
    private var textFeedback by mutableStateOf<Pair<String, String>?>(null)
    private var showPowerMenu by mutableStateOf(false)
    private var screenRecording by mutableStateOf(PlasmaSystemControls.isScreenRecording())
    private val screenRecordSync: () -> Unit = {
        main.post { screenRecording = PlasmaSystemControls.isScreenRecording() }
    }
    private val clearFeedbackRunnable = Runnable { textFeedback = null }
    private var oemTiles by mutableStateOf<List<PlasmaSystemControls.OemQsTile>>(emptyList())
    private var oemTileStates by mutableStateOf<Map<String, Boolean>>(emptyMap())
    private var oemTileSubtitles by mutableStateOf<Map<String, String>>(emptyMap())
    private var dismissedNotifKeys by mutableStateOf(setOf<String>())
    private var clearingNotifKeys by mutableStateOf(setOf<String>())
    private var qsHasLoadedOnce = false
    private var qsLoadSeq = 0L
    private var clearAllGen = 0L
    private val clearAllRunnables = mutableListOf<Runnable>()
    private var selectedEditTileId by mutableStateOf<String?>(null)
    private var qsTiles by mutableStateOf(BookStore.qsTiles(context))
    private var editUndoStack by mutableStateOf<List<List<QsTileSpec>>>(emptyList())
    private var bluetoothDevices by mutableStateOf<List<PlasmaSystemControls.BluetoothDeviceInfo>>(emptyList())
    private var streams by mutableStateOf<List<PlasmaSystemControls.StreamVolume>>(emptyList())
    private var output by mutableStateOf<String?>(null)
    private val wifi = WifiState(host)

    init {
        PlasmaSystemControls.addScreenRecordListener(screenRecordSync)
        // Pre-warm Quick Settings state and OEM tiles at shell startup so opening QS is instant.
        loadQuickSettings("main", showSkeleton = false)
    }

    /** Keeps the QS volume slider synced immediately when hardware/keyboard volume keys are pressed. */
    fun syncVolume(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        if (kotlin.math.abs(volume - clamped) > 0.002f) volume = clamped
    }

    /** Reads the switches' state; opens instantly once pre-warmed without waiting on skeleton boxes. */
    private fun showTileFeedback(symbol: String, text: String) {
        main.removeCallbacks(clearFeedbackRunnable)
        textFeedback = symbol to text
        main.postDelayed(clearFeedbackRunnable, 2_200L)
    }

    private fun cancelClearAllNotifications() {
        clearAllGen++
        clearAllRunnables.forEach(main::removeCallbacks)
        clearAllRunnables.clear()
    }

    fun loadQuickSettings(startPage: String = "main", showSkeleton: Boolean = false) {
        val seq = ++qsLoadSeq
        cancelClearAllNotifications()
        page = startPage
        showPowerMenu = false
        dismissedNotifKeys = emptySet()
        clearingNotifKeys = emptySet()
        if (startPage == "main") {
            selectedEditTileId = null
            if (showSkeleton && !qsHasLoadedOnce) qsReady = false
            if (BookStore.hasCustomQsTiles(context)) {
                qsTiles = BookStore.qsTiles(context)
            }
        }
        volume = host.controls.streamVolume(AudioManager.STREAM_MUSIC).level
        host.background {
            val n = runCatching { host.controls.networkStatus() }.getOrNull()
            val p = runCatching { host.controls.powerStatus() }.getOrNull()
            val name = if (n?.transport == PlasmaSystemControls.Transport.WIFI) runCatching { host.controls.wifiConnection()?.ssid }.getOrNull() else null
            val d = runCatching { host.controls.doNotDisturb() }.getOrDefault(false)
            val night = runCatching { host.controls.nightLight() }.getOrDefault(false)
            val rotate = runCatching { host.controls.autoRotate() }.getOrDefault(false)
            val torch = runCatching { host.controls.torchEnabled() }.getOrDefault(false)
            val micOff = runCatching { host.controls.isSensorBlocked("microphone") }.getOrDefault(false)
            val camOff = runCatching { host.controls.isSensorBlocked("camera") }.getOrDefault(false)
            val locOn = runCatching { host.controls.locationEnabled() }.getOrDefault(false)
            val hsOn = runCatching { host.controls.hotspotEnabled() }.getOrDefault(false)
            val nfcState = runCatching { host.controls.nfcEnabled() }.getOrDefault(false)
            val syncState = runCatching { host.controls.autoSyncEnabled() }.getOrDefault(false)
            val dimOn = runCatching { host.controls.extraDim() }.getOrDefault(false)
            val invOn = runCatching { host.controls.colorInversion() }.getOrDefault(false)
            val awakeOn = runCatching { host.controls.stayAwake() }.getOrDefault(false)
            val btDevs = runCatching { host.controls.bluetoothDevices() }.getOrDefault(emptyList())
            val outName = runCatching { host.controls.mediaOutput()?.productName?.toString() }.getOrNull()
            val discoveredOem = if (oemTiles.isEmpty()) runCatching { host.controls.discoverOemQsTiles() }.getOrDefault(emptyList()) else oemTiles
            val liveOemMap = runCatching { host.controls.readAllLiveOemTileStates(discoveredOem) }.getOrDefault(emptyMap())
            val liveOemStates = liveOemMap.mapValues { it.value.active }
            val liveOemSubs = liveOemMap.mapNotNull { (k, v) -> v.subtitle?.let { k to it } }.toMap()
            val dynamicStock = if (!BookStore.hasCustomQsTiles(context)) {
                runCatching { host.controls.discoverStockQsTileSpecs() }.getOrNull()
            } else null
            main.post {
                if (seq != qsLoadSeq) return@post
                network = n; power = p; ssid = name?.trim('"'); dnd = d; nightLight = night
                autoRotate = rotate; torchOn = torch; micBlocked = micOff; cameraBlocked = camOff
                locationOn = locOn; hotspotOn = hsOn; nfcOn = nfcState; autoSyncOn = syncState
                extraDim = dimOn; colorInversion = invOn; stayAwake = awakeOn
                bluetoothDevices = btDevs; output = outName; oemTiles = discoveredOem
                oemTileStates = liveOemStates; oemTileSubtitles = liveOemSubs
                if (!dynamicStock.isNullOrEmpty()) qsTiles = dynamicStock
                qsHasLoadedOnce = true
                qsReady = true
            }
        }
        if (startPage == "internet") { wifi.networks = null; wifi.scan() }
    }

    private fun animateDismissNotification(item: DextopNotification) {
        if (item.key in clearingNotifKeys) return
        clearingNotifKeys = clearingNotifKeys + item.key
        main.postDelayed({
            dismissedNotifKeys = dismissedNotifKeys + item.key
            clearingNotifKeys = clearingNotifKeys - item.key
            host.dismissNotification(item)
        }, 220L)
    }

    private fun animateClearAllNotifications(clearable: List<DextopNotification>) {
        cancelClearAllNotifications()
        val gen = clearAllGen
        clearable.forEachIndexed { index, notif ->
            val markClearing = Runnable {
                if (gen != clearAllGen) return@Runnable
                clearingNotifKeys = clearingNotifKeys + notif.key
            }
            val commitDismiss = Runnable {
                if (gen != clearAllGen) return@Runnable
                dismissedNotifKeys = dismissedNotifKeys + notif.key
                clearingNotifKeys = clearingNotifKeys - notif.key
                host.dismissNotification(notif)
            }
            clearAllRunnables.add(markClearing)
            clearAllRunnables.add(commitDismiss)
            main.postDelayed(markClearing, index * 55L)
            main.postDelayed(commitDismiss, index * 55L + 220L)
        }
    }

    private fun toggle(work: () -> Unit) = host.background {
        work()
        main.post { host.refreshTray(); loadQuickSettings(page, showSkeleton = false) }
    }

    private fun updateQsTiles(next: List<QsTileSpec>) {
        editUndoStack = (editUndoStack + listOf(qsTiles)).takeLast(12)
        qsTiles = next
        BookStore.setQsTiles(context, next)
    }

    @Composable
    private fun buildTileCatalog(dark: Boolean, settings: PlasmaSettings): Map<String, QsTileData> {
        val n = network
        val wifiOn = n?.wifiEnabled ?: true
        val btOn = n?.bluetoothEnabled ?: false
        val btConnected = bluetoothDevices.firstOrNull { it.connected }
        return buildMap {
            put("wifi", QsTileData(
                symbol = if (wifiOn) "wifi" else "wifi_off",
                title = "Wi-Fi",
                subtitle = when {
                    !wifiOn -> tr("uiOffb5dc78ef")
                    ssid != null -> ssid.orEmpty()
                    n?.transport == PlasmaSystemControls.Transport.CELLULAR -> n.carrierName ?: tr("uiMobileData")
                    else -> tr("uiNotConnected")
                },
                on = wifiOn,
                dualTarget = true,
                onIcon = {
                    val next = !wifiOn
                    host.showActionPill(if (next) "wifi" else "wifi_off", if (next) "Wi-Fi on" else "Wi-Fi off")
                    toggle { host.controls.setWifiEnabled(next) }
                },
                onClick = { page = "internet"; wifi.networks = null; wifi.scan() },
            ))
            if (host.controls.hasTelephony()) {
                put("mobile_data", QsTileData(
                    symbol = "signal_cellular_alt",
                    title = tr("uiMobileData"),
                    subtitle = if (n?.mobileDataEnabled == true) (n.carrierName ?: tr("uiOn")) else tr("uiOffb5dc78ef"),
                    on = n?.mobileDataEnabled == true,
                    onClick = {
                        val next = n?.mobileDataEnabled != true
                        host.showActionPill("signal_cellular_alt", if (next) "Mobile data on" else "Mobile data off")
                        toggle { host.controls.setMobileData(next) }
                    },
                ))
            }
            if (host.controls.hasBluetooth()) {
                put("bluetooth", QsTileData(
                    symbol = if (btOn) (if (btConnected != null) "bluetooth_connected" else "bluetooth") else "bluetooth_disabled",
                    title = "Bluetooth",
                    subtitle = when {
                        !btOn -> tr("uiOffb5dc78ef")
                        btConnected != null -> btConnected.name
                        else -> tr("uiOn")
                    },
                    on = btOn,
                    dualTarget = true,
                    onIcon = {
                    val next = !btOn
                    host.showActionPill(if (next) "bluetooth" else "bluetooth_disabled", if (next) "Bluetooth on" else "Bluetooth off")
                    toggle { host.controls.setBluetooth(next) }
                },
                    onClick = { page = "bluetooth" },
                ))
            }
            if (host.controls.hasTorch()) {
                put("torch", QsTileData(
                    symbol = "bolt",
                    title = "Torch",
                    subtitle = if (torchOn) tr("uiOn") else tr("uiOffb5dc78ef"),
                    on = torchOn,
                    dualTarget = true,
                    onClick = {
                        val next = !torchOn
                        torchOn = next
                        host.showActionPill("bolt", if (next) "Flashlight on" else "Flashlight off")
                        toggle { host.controls.setTorch(next) }
                    },
                ))
            }
            put("cast", QsTileData(
                symbol = "devices",
                title = "Cast",
                subtitle = "Wireless display",
                on = false,
                onClick = {
                    host.closePanel()
                    host.openSystemSettings(Intent(Settings.ACTION_CAST_SETTINGS))
                },
            ))
            put("dnd", QsTileData(
                symbol = "do_not_disturb_on",
                title = tr("uiDoNotDisturb"),
                subtitle = if (dnd) tr("uiOn") else tr("uiOffb5dc78ef"),
                on = dnd,
                dualTarget = true,
                onIcon = {
                    val next = !dnd
                    dnd = next
                    host.showActionPill("do_not_disturb_on", if (next) "Do Not Disturb on" else "Do Not Disturb off")
                    toggle { host.controls.setDoNotDisturb(next) }
                },
                onClick = { page = "dnd" },
            ))
            put("battery_saver", QsTileData(
                symbol = "battery_saver",
                title = tr("uiBatterySaver"),
                subtitle = if (power?.batterySaver == true) tr("uiOn") else tr("uiOffb5dc78ef"),
                on = power?.batterySaver == true,
                dualTarget = true,
                onIcon = {
                    val next = power?.batterySaver != true
                    power = power?.copy(batterySaver = next)
                    host.showActionPill("battery_saver", if (next) "Battery Saver on" else "Battery Saver off")
                    toggle { host.controls.setBatterySaver(next) }
                },
                onClick = { page = "battery" },
            ))
            put("airplane", QsTileData("airplanemode_active", tr("uiAirplaneMode"), if (n?.airplaneMode == true) tr("uiOn") else tr("uiOffb5dc78ef"), n?.airplaneMode == true) {
                val next = n?.airplaneMode != true
                host.showActionPill("airplanemode_active", if (next) "Airplane mode on" else "Airplane mode off")
                toggle { host.controls.setAirplaneMode(next) }
            })
            put("night_light", QsTileData("nightlight", tr("uiNightLight"), if (nightLight) tr("uiOn") else tr("uiOffb5dc78ef"), nightLight) {
                val next = !nightLight
                nightLight = next
                host.showActionPill("nightlight", if (next) "Night Light on" else "Night Light off")
                toggle { host.controls.setNightLight(next) }
            })
            put("extra_dim", QsTileData("brightness_low", "Extra dim", if (extraDim) tr("uiOn") else tr("uiOffb5dc78ef"), extraDim) {
                val next = !extraDim
                extraDim = next
                host.showActionPill("brightness_low", if (next) "Extra dim on" else "Extra dim off")
                toggle { host.controls.setExtraDim(next) }
            })
            put("color_inversion", QsTileData("contrast", "Color inversion", if (colorInversion) tr("uiOn") else tr("uiOffb5dc78ef"), colorInversion) {
                val next = !colorInversion
                colorInversion = next
                host.showActionPill("contrast", if (next) "Color inversion on" else "Color inversion off")
                toggle { host.controls.setColorInversion(next) }
            })
            put("stay_awake", QsTileData("visibility", "Stay awake", if (stayAwake) tr("uiOn") else tr("uiOffb5dc78ef"), stayAwake) {
                val next = !stayAwake
                stayAwake = next
                host.showActionPill("visibility", if (next) "Stay awake on" else "Stay awake off")
                toggle { host.controls.setStayAwake(next) }
            })
            put("dark_mode", QsTileData("dark_mode", "Dark theme", if (dark) tr("uiOn") else tr("uiOffb5dc78ef"), dark) {
                val nextDark = !dark
                host.showActionPill("dark_mode", if (nextDark) "Dark theme on" else "Light theme on")
                host.applySettings(settings.copy(colorScheme = if (nextDark) "dark" else "light"))
                host.background { host.controls.setSystemDarkMode(nextDark) }
            })
            put("auto_rotate", QsTileData("screen_rotation", "Auto-rotate", if (autoRotate) tr("uiOn") else tr("uiOffb5dc78ef"), autoRotate) {
                val next = !autoRotate
                autoRotate = next
                host.showActionPill("screen_rotation", if (next) "Auto-rotate on" else "Auto-rotate off")
                toggle { host.controls.setAutoRotate(next) }
            })
            put("mic", QsTileData(if (micBlocked) "mic_off" else "mic", tr("uiMicrophoneAccess"), if (micBlocked) "Blocked" else "Allowed", !micBlocked) {
                val blocked = !micBlocked
                micBlocked = blocked
                host.showActionPill(if (blocked) "mic_off" else "mic", if (blocked) "Mic blocked" else "Mic allowed")
                toggle { host.controls.setSensorBlocked("microphone", blocked) }
            })
            put("camera", QsTileData(if (cameraBlocked) "videocam_off" else "videocam", tr("uiCameraAccess"), if (cameraBlocked) "Blocked" else "Allowed", !cameraBlocked) {
                val blocked = !cameraBlocked
                cameraBlocked = blocked
                host.showActionPill(if (blocked) "videocam_off" else "videocam", if (blocked) "Camera blocked" else "Camera allowed")
                toggle { host.controls.setSensorBlocked("camera", blocked) }
            })
            put("screenshot", QsTileData("crop_square", "Screenshot", "Capture", false) {
                host.closePanel()
                host.background {
                    Thread.sleep(160)
                    host.controls.takeScreenshot()
                }
            })
            put("screen_record", QsTileData(
                symbol = if (screenRecording) "radio_button_checked" else "videocam",
                title = "Screen record",
                subtitle = if (screenRecording) "Recording" else "Start",
                on = screenRecording,
            ) {
                val stopping = PlasmaSystemControls.isScreenRecording()
                host.closePanel()
                host.background {
                    if (!stopping) Thread.sleep(200)
                    host.controls.toggleScreenRecord()
                }
            })
            put("lock", QsTileData("lock", "Lock screen", "Sleep", false) {
                host.closePanel()
                host.background { host.controls.lockScreen() }
            })
            put("calculator", QsTileData("calculate", tr("uiCalculator"), "Open", false) { openCalculator() })
            put("accessibility", QsTileData("accessibility_new", tr("uiAccessibility"), "Settings", false) {
                host.closePanel(); host.openSystemSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            put("notifications", QsTileData("edit_notifications", tr("uiNotificationSettings"), "Settings", false) {
                host.closePanel(); host.openSystemSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS))
            })
            put("location", QsTileData(
                symbol = "location_on",
                title = "Location",
                subtitle = if (locationOn) tr("uiOn") else tr("uiOffb5dc78ef"),
                on = locationOn,
                dualTarget = true,
                onIcon = {
                    val next = !locationOn
                    locationOn = next
                    host.showActionPill("location_on", if (next) "Location on" else "Location off")
                    toggle { host.controls.setLocationEnabled(next) }
                },
                onClick = { page = "privacy" },
            ))
            put("hotspot", QsTileData(
                symbol = "wifi_tethering",
                title = "Hotspot",
                subtitle = if (hotspotOn) tr("uiOn") else tr("uiOffb5dc78ef"),
                on = hotspotOn,
                dualTarget = true,
                onIcon = {
                    val next = !hotspotOn
                    hotspotOn = next
                    host.showActionPill("wifi_tethering", if (next) "Hotspot on" else "Hotspot off")
                    toggle { host.controls.setHotspotEnabled(next) }
                },
                onClick = {
                    host.closePanel()
                    host.openSystemSettings(Intent("android.settings.TETHER_SETTINGS"))
                },
            ))
            if (host.controls.hasNfc()) {
                put("nfc", QsTileData(
                    symbol = "share",
                    title = "NFC",
                    subtitle = if (nfcOn) tr("uiOn") else tr("uiOffb5dc78ef"),
                    on = nfcOn,
                    onClick = {
                        val next = !nfcOn
                        nfcOn = next
                        host.showActionPill("share", if (next) "NFC on" else "NFC off")
                        toggle { host.controls.setNfcEnabled(next) }
                    },
                ))
            }
            put("sync", QsTileData(
                symbol = "refresh",
                title = "Auto-sync",
                subtitle = if (autoSyncOn) tr("uiOn") else tr("uiOffb5dc78ef"),
                on = autoSyncOn,
                onClick = {
                    val next = !autoSyncOn
                    autoSyncOn = next
                    host.showActionPill("refresh", if (next) "Auto-sync on" else "Auto-sync off")
                    toggle { host.controls.setAutoSyncEnabled(next) }
                },
            ))
            put("display", QsTileData(
                symbol = "desktop_windows",
                title = tr("uiDisplaySettings"),
                subtitle = "Brightness & modes",
                on = nightLight || extraDim,
                dualTarget = true,
                onIcon = { page = "display" },
                onClick = { page = "display" },
            ))
            put("phone_qs", QsTileData(
                symbol = "widgets",
                title = "Phone tiles",
                subtitle = if (oemTiles.isNotEmpty()) "${oemTiles.size} detected" else "System tiles",
                on = oemTileStates.values.any { it },
                dualTarget = true,
                onIcon = { page = "oem" },
                onClick = { page = "oem" },
            ))
            oemTiles.forEach { oem ->
                val isScreenRecOem = oem.component.contains("screenrecord", ignoreCase = true) ||
                    oem.label.contains("screen record", ignoreCase = true)
                if (isScreenRecOem) {
                    put(oem.id, QsTileData(
                        symbol = if (screenRecording) "radio_button_checked" else "videocam",
                        title = oem.label.ifBlank { "Screen record" },
                        subtitle = if (screenRecording) "Recording" else "Start",
                        on = screenRecording,
                        onClick = {
                            val stopping = PlasmaSystemControls.isScreenRecording()
                            host.closePanel()
                            host.background {
                                if (!stopping) Thread.sleep(200)
                                host.controls.toggleScreenRecord()
                            }
                        },
                    ))
                } else {
                    val isOn = oemTileStates[oem.id] == true
                    put(oem.id, QsTileData(
                        symbol = oem.symbol,
                        title = oem.label,
                        subtitle = oemTileSubtitles[oem.id] ?: if (isOn) tr("uiOn") else if (oem.inActivePanel) "Phone tile" else "Available",
                        on = isOn,
                        onClick = {
                            oemTileStates = oemTileStates + (oem.id to !isOn)
                            toggle { host.controls.clickOemTile(oem.component) }
                        },
                    ))
                }
            }
        }
    }

    @Volatile private var lastBrightnessApplyAt = 0L
    @Volatile private var lastVolumeApplyAt = 0L

    @Composable
    fun QuickSettings(notifications: List<DextopNotification> = emptyList()) {
        // Live OEM-grade system sync while QS is open: battery/charger, Wi-Fi, Bluetooth, DND, airplane, battery saver, auto-rotate, volume, brightness.
        DisposableEffect(Unit) {
            var lastSysRefreshAt = 0L
            val sysReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    when (action) {
                        "android.media.VOLUME_CHANGED_ACTION" -> {
                            if (android.os.SystemClock.uptimeMillis() - lastVolumeApplyAt < 250L) return
                            host.background {
                                val musicLvl = runCatching { host.controls.streamVolume(AudioManager.STREAM_MUSIC).level }.getOrNull()
                                val list = if (page == "sound") {
                                    runCatching { host.controls.streams.map { host.controls.streamVolume(it) } }.getOrNull()
                                } else null
                                main.post {
                                    if (musicLvl != null) volume = musicLvl
                                    if (list != null) streams = list
                                }
                            }
                        }
                        Intent.ACTION_BATTERY_CHANGED,
                        Intent.ACTION_POWER_CONNECTED,
                        Intent.ACTION_POWER_DISCONNECTED -> {
                            if (action == Intent.ACTION_BATTERY_CHANGED) {
                                val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                                val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                                val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                                val plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
                                val charging = plugged != 0 || status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL
                                val levelFrac = if (level >= 0) (level.toFloat() / scale.toFloat()).coerceIn(0f, 1f) else power?.level ?: 0f
                                power?.let { cur ->
                                    power = cur.copy(level = levelFrac, charging = charging)
                                }
                            } else {
                                val pluggedNow = action == Intent.ACTION_POWER_CONNECTED
                                power?.let { cur -> power = cur.copy(charging = pluggedNow) }
                            }
                            host.background {
                                val p = runCatching { host.controls.powerStatus() }.getOrNull() ?: return@background
                                main.post {
                                    power = p
                                    host.refreshTray()
                                }
                            }
                        }
                        android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                            if (page == "internet") wifi.scan()
                        }
                        else -> {
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastSysRefreshAt < 650L) return
                            lastSysRefreshAt = now
                            loadQuickSettings(page)
                            if (page == "internet" && (action == android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION || action == android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)) {
                                wifi.scan()
                            }
                            host.refreshTray()
                        }
                    }
                }
            }
            val sysObserver = object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    host.background {
                        val p = if (android.os.SystemClock.uptimeMillis() - lastBrightnessApplyAt >= 250L) {
                            runCatching { host.controls.powerStatus() }.getOrNull()
                        } else null
                        val rot = runCatching { host.controls.autoRotate() }.getOrNull()
                        main.post {
                            if (p != null) power = p
                            if (rot != null) autoRotate = rot
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)
                addAction(android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            }
            runCatching {
                context.registerReceiver(sysReceiver, filter, Context.RECEIVER_EXPORTED)
            }
            runCatching {
                context.contentResolver.registerContentObserver(
                    Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                    false,
                    sysObserver,
                )
                context.contentResolver.registerContentObserver(
                    Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                    false,
                    sysObserver,
                )
                context.contentResolver.registerContentObserver(
                    Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                    false,
                    sysObserver,
                )
            }
            onDispose {
                runCatching { context.unregisterReceiver(sysReceiver) }
                runCatching { context.contentResolver.unregisterContentObserver(sysObserver) }
            }
        }
        val panelWidth by animateDpAsState(
            if (page == "main") 796.dp else 432.dp,
            AospMotion.spatialExpressive(),
            label = "qs-panel-width",
        )
        BookPanelSurface(panelWidth.coerceAtLeast(360.dp), floating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)) {
            AnimatedContent(
                page,
                transitionSpec = { AospMotion.subPageTransition() },
                label = "qs",
            ) { current ->
                when (current) {
                    "internet" -> InternetPage()
                    "bluetooth" -> BluetoothPage()
                    "sound" -> SoundPage()
                    "display" -> DisplayQsPage()
                    "battery" -> BatteryQsPage()
                    "dnd" -> DndQsPage()
                    "privacy" -> PrivacyQsPage()
                    "oem" -> OemTilesQsPage()
                    "edit" -> EditTilesPage()
                    "power" -> PowerMenuPage()
                    else -> MainPage(notifications)
                }
            }
        }
    }

    /**
     * Ported from AOSP Android 17 QPR2 large-screen qs/panels/ui/compose/toolbar/PowerMenu.kt:
     * asymmetric 20dp/4dp outer corners, 44dp action rows, 14dp horizontal padding, 18dp icons.
     */
    @Composable
    private fun AospInlinePowerMenu(onDismiss: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        val menuShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 4.dp)
        val actions = listOf(
            Triple("lock", "Lock screen") {
                onDismiss()
                host.closePanel()
                host.background { host.controls.lockScreen() }
            },
            Triple("bedtime", tr("uiSleep")) {
                onDismiss()
                host.leave(LeaveAction.SLEEP)
            },
            Triple("crop_square", "Screenshot") {
                onDismiss()
                host.closePanel()
                host.background {
                    Thread.sleep(160)
                    host.controls.takeScreenshot()
                }
            },
            Triple("restart_alt", "Restart Vdex Book") {
                onDismiss()
                host.leave(LeaveAction.RESTART)
            },
            Triple("desktop_windows", "Switch to Samsung DeX") {
                onDismiss()
                host.leave(LeaveAction.LOGOUT)
            },
            Triple("logout", tr("uiEndSession")) {
                onDismiss()
                host.leave(LeaveAction.SHUTDOWN)
            },
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = menuShape,
            color = colors.surfaceBright,
            tonalElevation = 6.dp,
            shadowElevation = 0.dp,
        ) {
            Column {
                actions.forEachIndexed { idx, (symbol, label, onClick) ->
                    val isEnd = idx == actions.lastIndex
                    val fg = if (isEnd) colors.error else colors.onSurface
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clickable(onClick = onClick)
                            .padding(horizontal = 14.dp),
                    ) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            Sym(symbol, fg, 18.dp, filled = true)
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PowerMenuPage() {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BookIconButton("arrow_back", { page = "main" }, tint = colors.onSurface)
                Text("Power & session", style = MaterialTheme.typography.titleLarge, color = colors.onSurface, modifier = Modifier.weight(1f))
                BookIconButton("close", { host.closePanel() }, tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PowerActionCard("bedtime", tr("uiSleep"), "Turn off the display and lock device", colors.surfaceContainerHigh, colors.onSurface) {
                    host.leave(LeaveAction.SLEEP)
                }
                PowerActionCard("restart_alt", "Restart Vdex Book", "Reload the Vdex Book desktop shell", colors.surfaceContainerHigh, colors.onSurface) {
                    host.leave(LeaveAction.RESTART)
                }
                PowerActionCard("desktop_windows", "Switch to Samsung DeX", "Hand off display to system desktop mode", colors.secondaryContainer, colors.onSecondaryContainer) {
                    host.leave(LeaveAction.LOGOUT)
                }
                PowerActionCard("logout", tr("uiEndSession"), "Stop Vdex desktop and return to Android", colors.errorContainer, colors.onErrorContainer) {
                    host.leave(LeaveAction.SHUTDOWN)
                }
            }
        }
    }

    @Composable
    private fun PowerActionCard(symbol: String, title: String, subtitle: String, bg: Color, fg: Color, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(fg.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Sym(symbol, fg, 22.dp, filled = true)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = fg)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.78f))
            }
            Sym("chevron_right", fg.copy(alpha = 0.7f), 20.dp)
        }
    }

    @Composable
    private fun MainPage(notifications: List<DextopNotification>) {
        val colors = MaterialTheme.colorScheme
        val settings = host.settings()
        val dark = BookTheme.dark(context, settings)
        val tileCatalog = buildTileCatalog(dark, settings)
        val now = rememberNow(everyMs = 60_000L)
        val timeFmt = remember(context) { DateFormat.getTimeFormat(context) }
        val dateFmt = remember { java.text.SimpleDateFormat("EEE, d MMM", java.util.Locale.getDefault()) }
        val availableTiles = remember(qsTiles, tileCatalog) { qsTiles.filter { it.id in tileCatalog } }
        val packedRows = remember(availableTiles) { QuickSettingsLayout.packRows(availableTiles) }
        val visibleNotifs = remember(notifications, dismissedNotifKeys) {
            notifications.filter { it.key !in dismissedNotifKeys }
        }

        Row(
            Modifier.fillMaxWidth().height(656.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Left Pane: Full AOSP Dual Shade Notifications (header + empty/full list + pinned footer)
            Column(
                Modifier.width(356.dp).fillMaxHeight()
                    .padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EmbeddedNotificationsSection(visibleNotifs, modifier = Modifier.fillMaxWidth().weight(1f))
            }

            // Subtle vertical divider between Notifications (left) and Quick Settings (right)
            Box(
                Modifier.fillMaxHeight().padding(vertical = 18.dp).width(1.dp)
                    .background(colors.outlineVariant.copy(alpha = 0.28f)),
            )

            // Right Pane: Quick Settings (scrollable body + pinned controls/power footer)
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .padding(start = 16.dp, end = 18.dp, top = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            // Live Media Player Card ABOVE Date/Time header; clicking opens the playing app
            BookLive.media?.let { media ->
                QsLiveMediaCard(media)
            }

            // AOSP M3E Header: time + date on left, carrier + live status + battery pill on right
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(timeFmt.format(now), style = MaterialTheme.typography.headlineSmall, color = colors.onSurface)
                    Text(dateFmt.format(now), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    network?.carrierName?.takeIf { it.isNotBlank() }?.let { carrier ->
                        Text(carrier, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (network?.simPresent == true) {
                            Sym(if (network?.mobileDataEnabled == true) "signal_cellular_alt" else "signal_cellular_off", colors.onSurfaceVariant, 16.dp)
                        }
                        Sym(if (network?.wifiEnabled == true) "wifi" else "wifi_off", colors.onSurfaceVariant, 16.dp)
                        power?.let { p ->
                            val pillTint = if (p.charging) colors.onPrimaryContainer else colors.onSurface
                            Row(
                                Modifier.clip(RoundedCornerShape(10.dp))
                                    .background(if (p.charging) colors.primaryContainer else colors.surfaceContainerHighest)
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                AospHorizontalBattery(p.level, p.charging, pillTint, height = 12.dp)
                                Text(
                                    "${(p.level * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pillTint,
                                )
                            }
                        }
                    }
                }
            }

            // Expressive Brightness & Volume sliders
            val brightness = power?.brightness ?: .5f
            val autoBright = power?.autoBrightness == true
            val brightSymbol = when {
                autoBright -> "brightness_auto"
                brightness < 0.34f -> "brightness_low"
                brightness < 0.67f -> "brightness_medium"
                else -> "brightness_high"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookSlider(
                    value = brightness,
                    symbol = brightSymbol,
                    onChange = { level ->
                        power = power?.copy(brightness = level)
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastBrightnessApplyAt >= 35L) {
                            lastBrightnessApplyAt = now
                            host.background { host.controls.setBrightness(level) }
                        }
                    },
                    onCommit = { level -> host.background { host.controls.setBrightness(level) } },
                    modifier = Modifier.weight(1f),
                )
                BookIconButton(
                    if (autoBright) "brightness_auto" else "brightness_medium",
                    onClick = {
                        val nextAuto = !autoBright
                        power = power?.copy(autoBrightness = nextAuto)
                        showTileFeedback("brightness_auto", if (nextAuto) "Adaptive brightness · On" else "Adaptive brightness · Off")
                        toggle { host.controls.setAutoBrightness(nextAuto) }
                    },
                    size = 44.dp,
                    selected = autoBright,
                    container = if (autoBright) colors.primary else colors.surfaceContainerHighest,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookSlider(
                    value = volume,
                    symbol = if (volume <= 0f) "volume_off" else "volume_up",
                    onChange = { level ->
                        volume = level
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastVolumeApplyAt >= 35L) {
                            lastVolumeApplyAt = now
                            host.background { host.controls.setStreamVolume(AudioManager.STREAM_MUSIC, level) }
                        }
                    },
                    onCommit = { level ->
                        host.background {
                            host.controls.setStreamVolume(AudioManager.STREAM_MUSIC, level)
                            host.refreshTray()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                BookIconButton("tune", { openSound() }, size = 44.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
            }

            // Vertically scrollable QS Tile List (all tiles & OEM tiles in one smooth scroll, no pages)
            val tileSpring = spring<androidx.compose.ui.unit.IntSize>(
                dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
            )
            AnimatedContent(
                targetState = qsReady,
                transitionSpec = {
                    fadeIn(spring(dampingRatio = 1.0f, stiffness = 1600f)) togetherWith
                        fadeOut(spring(dampingRatio = 1.0f, stiffness = 3200f))
                },
                label = "qs-tile-list",
            ) { ready ->
                if (!ready) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        repeat(3) { rowIdx ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (rowIdx == 0) {
                                    Box(Modifier.weight(2f).height(56.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerHigh))
                                    Box(Modifier.weight(2f).height(56.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerHigh))
                                } else {
                                    repeat(4) {
                                        Box(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerHigh))
                                    }
                                }
                            }
                        }
                    }
                    return@AnimatedContent
                }
                Column(
                    Modifier.fillMaxWidth().animateContentSize(tileSpring),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    packedRows.forEachIndexed { rowIdx, row ->
                        val rowTiles = remember(row, tileCatalog) { row.mapNotNull { s -> tileCatalog[s.id]?.let { s to it } } }
                        val bounceables = remember(rowTiles.size, rowIdx) { List(rowTiles.size) { AospBounceableImpl() } }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            var used = 0
                            rowTiles.forEachIndexed { idx, (spec, data) ->
                                used += spec.clampedSpan
                                val bCur = bounceables[idx]
                                val bPrev = bounceables.getOrNull(idx - 1)
                                val bNext = bounceables.getOrNull(idx + 1)
                                val onLastCol = used >= QuickSettingsLayout.COLUMNS
                                val longPressAction: (() -> Unit)? = tileSettingsAction(spec.id)
                                if (spec.clampedSpan >= 2) {
                                    BigTile(
                                        Modifier.weight(2f),
                                        data.symbol,
                                        data.title,
                                        data.subtitle,
                                        data.on,
                                        dualTarget = data.dualTarget,
                                        bounceable = bCur,
                                        previousBounceable = bPrev,
                                        nextBounceable = bNext,
                                        bounceEnd = !onLastCol,
                                        onLongClick = longPressAction,
                                        onIcon = data.onIcon ?: data.onClick,
                                        onClick = data.onClick,
                                    )
                                } else {
                                    val tileClick = data.onIcon ?: data.onClick
                                    SmallTile(
                                        Tile(data.symbol, data.title, data.on) {
                                            val nextLabel = if (data.on) tr("uiOffb5dc78ef") else tr("uiOn")
                                            showTileFeedback(data.symbol, "${data.title} · $nextLabel")
                                            tileClick()
                                        },
                                        Modifier.weight(1f),
                                        bounceable = bCur,
                                        previousBounceable = bPrev,
                                        nextBounceable = bNext,
                                        bounceEnd = !onLastCol,
                                        onLongClick = longPressAction ?: data.onClick,
                                    )
                                }
                            }
                            if (used < QuickSettingsLayout.COLUMNS) {
                                Spacer(Modifier.weight((QuickSettingsLayout.COLUMNS - used).toFloat()))
                            }
                        }
                    }
                }
            }
            }

            // Pinned Controls Row: Page Dots (left) + Widgets, Settings & Edit Buttons (right)
            Row(
                Modifier.fillMaxWidth().height(36.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {

                // AOSP Android 17 QPR2 TextFeedback pill (36.dp CircleShape)
                AnimatedVisibility(
                    visible = textFeedback != null,
                    enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.92f, animationSpec = tween(140)),
                    exit = fadeOut(tween(180)),
                ) {
                    val fb = textFeedback
                    if (fb != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .height(36.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceContainerHighest)
                                .padding(horizontal = 10.dp),
                        ) {
                            Sym(fb.first, colors.onSurface, 16.dp, filled = true)
                            Text(
                                text = fb.second,
                                color = colors.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                BookIconButton("widgets", { host.closePanel(); host.openWidgetGallery() }, size = 34.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
                BookIconButton("settings", { host.closePanel(); host.openBookSettings() }, size = 34.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
                BookIconButton(
                    "edit",
                    onClick = {
                        editUndoStack = emptyList()
                        selectedEditTileId = null
                        if (BookStore.hasCustomQsTiles(context)) {
                            qsTiles = BookStore.qsTiles(context)
                        }
                        page = "edit"
                    },
                    size = 34.dp,
                    container = colors.surfaceContainerHighest,
                    tint = colors.onSurface,
                )
            }

            // AOSP Android 17 QPR2 inline PowerMenu card (expands above the footer when toggled)
            AnimatedVisibility(
                visible = showPowerMenu,
                enter = fadeIn(tween(140)) + expandVertically(expandFrom = Alignment.Bottom),
                exit = fadeOut(tween(110)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) {
                AospInlinePowerMenu(onDismiss = { showPowerMenu = false })
            }

            // AOSP Footer Row: Device chip on left + Power Button on right
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.weight(1f).clip(CircleShape).background(colors.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Sym("smartphone", colors.onSurfaceVariant, 16.dp)
                    Text(
                        android.os.Build.MODEL,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BookIconButton(
                    "power_settings_new",
                    onClick = { showPowerMenu = !showPowerMenu },
                    size = 42.dp,
                    selected = showPowerMenu,
                    container = if (showPowerMenu) colors.primary else colors.primaryContainer,
                    tint = if (showPowerMenu) colors.onPrimary else colors.onPrimaryContainer,
                )
            }
            }
        }
    }

    @Composable
    private fun EmbeddedNotificationsSection(items: List<DextopNotification>, modifier: Modifier = Modifier) {
        val colors = MaterialTheme.colorScheme
        val listenerConnected = DextopNotificationListener.isConnected()
        val ongoingItems = remember(items) { items.filter { it.isOngoing && !it.isSilent } }
        val activeItems = remember(items) { items.filter { !it.isOngoing && !it.isSilent } }
        val silentItems = remember(items) { items.filter { it.isSilent } }
        val hasClearable = remember(items) { items.any { it.clearable } }
        val allExpanded = remember(items, expanded) { items.isNotEmpty() && items.all { it.key in expanded } }

        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // AOSP Dual Shade Notifications Header: title + count badge + DND chip + expand/collapse all
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    tr("uiNotifications"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                if (items.isNotEmpty()) {
                    Box(
                        Modifier.clip(CircleShape).background(colors.primaryContainer)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            items.size.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
                if (dnd) {
                    Row(
                        Modifier.clip(CircleShape).background(colors.tertiaryContainer)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Sym("do_not_disturb_on", colors.onTertiaryContainer, 12.dp, filled = true)
                        Text(tr("uiSilent"), style = MaterialTheme.typography.labelSmall, color = colors.onTertiaryContainer)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (items.isNotEmpty()) {
                    BookIconButton(
                        if (allExpanded) "expand_less" else "expand_more",
                        onClick = {
                            expanded = if (allExpanded) emptySet() else items.mapTo(mutableSetOf()) { it.key }
                        },
                        size = 32.dp,
                        container = colors.surfaceContainerHighest,
                        tint = colors.onSurface,
                    )
                }
            }

            // Middle content: smooth AOSP AnimatedContent between Empty State and Full Notification Shade
            AnimatedContent(
                targetState = items.isEmpty(),
                transitionSpec = { AospMotion.subPageTransition() },
                modifier = Modifier.fillMaxWidth().weight(1f),
                label = "dual-shade-notifs",
            ) { empty ->
                if (empty) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(56.dp).clip(CircleShape).background(colors.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym(
                                    if (dnd) "do_not_disturb_on" else "notifications_off",
                                    colors.onSurfaceVariant,
                                    26.dp,
                                    filled = dnd,
                                )
                            }
                            Text(
                                tr("uiNoNotifications"),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                            Text(
                                if (dnd) "Do Not Disturb is on" else "You're all caught up",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                            if (!listenerConnected) {
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier.clip(CircleShape).background(colors.primaryContainer)
                                        .clickable {
                                            DextopNotificationListener.requestRebindIfNeeded(context)
                                            host.closePanel()
                                            host.openSystemSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                        }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        "Enable notification access",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.onPrimaryContainer,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(AospMotion.spatialExpressive()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (ongoingItems.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "Ongoing · ${ongoingItems.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp, bottom = 3.dp),
                                )
                                ongoingItems.forEachIndexed { idx, item ->
                                    val topR = if (idx == 0) 24.dp else 6.dp
                                    val botR = if (idx == ongoingItems.lastIndex) 24.dp else 6.dp
                                    androidx.compose.runtime.key(item.key) {
                                        NotificationCard(item, topCorner = topR, bottomCorner = botR)
                                    }
                                }
                            }
                        }
                        if (activeItems.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                activeItems.forEachIndexed { idx, item ->
                                    val topR = if (idx == 0) 24.dp else 6.dp
                                    val botR = if (idx == activeItems.lastIndex) 24.dp else 6.dp
                                    androidx.compose.runtime.key(item.key) {
                                        NotificationCard(item, topCorner = topR, bottomCorner = botR)
                                    }
                                }
                            }
                        }
                        if (silentItems.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "${tr("uiSilent")} · ${silentItems.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 3.dp),
                                )
                                silentItems.forEachIndexed { idx, item ->
                                    val topR = if (idx == 0) 24.dp else 6.dp
                                    val botR = if (idx == silentItems.lastIndex) 24.dp else 6.dp
                                    androidx.compose.runtime.key(item.key) {
                                        NotificationCard(item, topCorner = topR, bottomCorner = botR)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pinned AOSP Dual Shade Notification Footer: History + Clear All + Manage
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BookIconButton(
                    "history",
                    onClick = {
                        host.closePanel()
                        host.openSystemSettings(Intent("android.settings.NOTIFICATION_HISTORY"))
                    },
                    size = 40.dp,
                    container = colors.surfaceContainerHighest,
                    tint = colors.onSurface,
                )
                val clearBg by animateColorAsState(
                    if (hasClearable) colors.surfaceContainerHighest else colors.surfaceContainerHigh.copy(alpha = 0.6f),
                    AospMotion.effectsFast(),
                    label = "clear-all-bg",
                )
                val clearFg by animateColorAsState(
                    if (hasClearable) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.45f),
                    AospMotion.effectsFast(),
                    label = "clear-all-fg",
                )
                Box(
                    Modifier.weight(1f).height(40.dp).clip(CircleShape).background(clearBg)
                        .clickable(enabled = hasClearable) {
                            animateClearAllNotifications(items.filter { it.clearable })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("uiClearAll"), style = MaterialTheme.typography.labelLarge, color = clearFg)
                }
                BookIconButton(
                    "edit_notifications",
                    onClick = {
                        host.closePanel()
                        host.openSystemSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS))
                    },
                    size = 40.dp,
                    container = colors.surfaceContainerHighest,
                    tint = colors.onSurface,
                )
            }
        }
    }

    private fun formatMediaTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "%d:%02d".format(mins, secs)
    }

    @Composable
    private fun QsLiveMediaCard(
        media: PlasmaSystemControls.MediaInfo,
        allowCollapse: Boolean = true,
    ) {
        val colors = MaterialTheme.colorScheme
        val art = BookLive.mediaArt
        val appIcon = BookLive.mediaIcon
        val outputLabel = media.outputName ?: output ?: "This device"
        var mediaExpanded by remember { mutableStateOf(true) }
        val expandedNow = if (allowCollapse) mediaExpanded else true
        val cardHeight by animateDpAsState(
            if (expandedNow) 152.dp else 76.dp,
            AospMotion.spatialExpressive(),
            label = "media-card-h",
        )
        val progress = if (media.durationMs > 0L) {
            (media.positionMs.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0.35f
        }
        // AOSP MediaControlPanel morph: circle (26dp) when paused -> rounded square (16dp) when playing
        val playCorner by animateDpAsState(
            if (media.playing) 16.dp else 26.dp,
            AospMotion.spatialFast(),
            label = "media-play-corner",
        )

        Box(
            Modifier.fillMaxWidth().height(cardHeight.coerceAtLeast(68.dp)).clip(RoundedCornerShape(26.dp))
                .background(colors.surfaceContainerHigh)
                .clickable(enabled = media.packageName.isNotEmpty()) {
                    host.closePanel()
                    host.launch(media.packageName)
                },
        ) {
            if (art != null) {
                Image(
                    remember(art) { art.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(cardHeight.coerceAtLeast(68.dp)),
                )
                Box(
                    Modifier.fillMaxWidth().height(cardHeight.coerceAtLeast(68.dp)).background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x66000000), Color(0xBB000000), Color(0xDD000000)),
                        ),
                    ),
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().height(cardHeight.coerceAtLeast(68.dp)).background(
                        Brush.linearGradient(
                            colors = listOf(
                                colors.primaryContainer.copy(alpha = 0.42f),
                                colors.surfaceContainerHigh,
                            ),
                        ),
                    ),
                )
            }
            val fg = if (art != null) Color.White else colors.onSurface
            val fgSub = if (art != null) Color.White.copy(alpha = 0.78f) else colors.onSurfaceVariant

            Column(
                Modifier.fillMaxWidth().height(cardHeight.coerceAtLeast(68.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top row: app icon + output switcher chip + optional collapse button
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(26.dp).clip(CircleShape)
                            .background(if (art != null) Color.White.copy(alpha = 0.16f) else colors.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (appIcon != null) DrawableIcon(appIcon, 18.dp) else Sym("music_note", fg, 16.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(CircleShape).background(colors.primaryContainer.copy(alpha = 0.94f))
                                .clickable { openSound() }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Sym("speaker", colors.onPrimaryContainer, 14.dp, filled = true)
                            Text(
                                outputLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (allowCollapse) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape)
                                    .background(if (art != null) Color.White.copy(alpha = 0.16f) else colors.surfaceContainerHighest)
                                    .clickable { mediaExpanded = !mediaExpanded },
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym(if (expandedNow) "expand_less" else "expand_more", fg, 16.dp)
                            }
                        }
                    }
                }

                // Middle row: track title/artist + morphing AOSP play/pause button
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(media.title, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        media.artist?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = fgSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(
                        Modifier.size(width = 50.dp, height = 46.dp)
                            .clip(RoundedCornerShape(playCorner.coerceAtLeast(8.dp)))
                            .background(if (media.playing) colors.primary else colors.primaryContainer)
                            .clickable { host.background { host.controls.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Sym(
                            if (media.playing) "pause" else "play_arrow",
                            if (media.playing) colors.onPrimary else colors.onPrimaryContainer,
                            24.dp,
                            filled = true,
                        )
                    }
                }

                // Bottom row: prev + AOSP animated SquigglyProgress + timestamps + next + open app
                AnimatedVisibility(
                    visible = expandedNow,
                    enter = fadeIn(tween(160, easing = AospEasings.EmphasizedDecelerate)),
                    exit = fadeOut(tween(100, easing = AospEasings.EmphasizedAccelerate)),
                ) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BookIconButton("skip_previous", { host.background { host.controls.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) } }, size = 32.dp, tint = fg)
                            AospSquigglyProgressBar(
                                progress = progress,
                                playing = media.playing,
                                activeColor = fg,
                                inactiveColor = fg.copy(alpha = 0.30f),
                                onSeek = { frac ->
                                    if (media.durationMs > 0L) {
                                        host.background { host.controls.seekMedia((media.durationMs * frac).toLong()) }
                                    }
                                },
                                modifier = Modifier.weight(1f).height(24.dp),
                            )
                            BookIconButton("skip_next", { host.background { host.controls.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) } }, size = 32.dp, tint = fg)
                            if (media.packageName.isNotEmpty()) {
                                BookIconButton("open_in_new", { host.closePanel(); host.launch(media.packageName) }, size = 28.dp, tint = fgSub)
                            }
                        }
                        if (media.durationMs > 0L) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 38.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(formatMediaTime(media.positionMs), style = MaterialTheme.typography.labelSmall, color = fgSub)
                                Text(formatMediaTime(media.durationMs), style = MaterialTheme.typography.labelSmall, color = fgSub)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun EditTilesPage() {
        val colors = MaterialTheme.colorScheme
        val settings = host.settings()
        val dark = BookTheme.dark(context, settings)
        val tileCatalog = buildTileCatalog(dark, settings)
        val activeIds = remember(qsTiles) { qsTiles.map { it.id }.toSet() }
        val activeSpec = qsTiles.firstOrNull { it.id == selectedEditTileId }
        val activeData = activeSpec?.let { tileCatalog[it.id] }
        val packedRows = remember(qsTiles) { QuickSettingsLayout.packRows(qsTiles) }
        val categories = remember { QuickSettingsLayout.tilesByCategory() }
        val editScroll = rememberScrollState()
        var draggedTileId by remember { mutableStateOf<String?>(null) }

        Column(
            Modifier.heightIn(max = 680.dp)
                .verticalScroll(editScroll, enabled = draggedTileId == null)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // AOSP Edit Top Bar: Back arrow, Undo, Reset, filled Remove pill
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BookIconButton("arrow_back", {
                    selectedEditTileId = null
                    page = "main"
                }, tint = colors.onSurface)
                Spacer(Modifier.weight(1f))
                if (editUndoStack.isNotEmpty()) {
                    BookIconButton("restart_alt", {
                        val prev = editUndoStack.lastOrNull() ?: return@BookIconButton
                        editUndoStack = editUndoStack.dropLast(1)
                        qsTiles = prev
                        BookStore.setQsTiles(context, prev)
                    }, size = 36.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
                }
                Text(
                    "Reset",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.clip(CircleShape)
                        .background(colors.surfaceContainerHighest)
                        .clickable {
                            BookStore.clearCustomQsTiles(context)
                            selectedEditTileId = null
                            host.background {
                                val stock = runCatching { host.controls.discoverStockQsTileSpecs() }.getOrDefault(QuickSettingsLayout.defaultTiles)
                                main.post { qsTiles = stock }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                val canRemove = activeSpec != null && qsTiles.size > 1
                if (canRemove) {
                    Text(
                        "Remove",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onErrorContainer,
                        modifier = Modifier.clip(CircleShape)
                            .background(colors.errorContainer)
                            .clickable {
                                activeSpec?.let {
                                    updateQsTiles(QuickSettingsLayout.removeTile(qsTiles, it.id))
                                    selectedEditTileId = null
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                Text(
                    "Done",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onPrimary,
                    modifier = Modifier.clip(CircleShape)
                        .background(colors.primary)
                        .clickable {
                            selectedEditTileId = null
                            page = "main"
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Edit tiles", style = MaterialTheme.typography.headlineSmall, color = colors.onSurface)
                Text("Drag tiles to reorder · Click right handle to resize · Tap − to remove", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }

            // AOSP Bordered Active-Tiles Container with mouse & touch drag reorder + AOSP resize handle
            val tileSpring = spring<androidx.compose.ui.unit.IntSize>(
                dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
            )
            val tileBounds = remember { mutableMapOf<String, androidx.compose.ui.geometry.Rect>() }
            var dragOffset by remember { mutableStateOf(Offset.Zero) }
            var awaitingSwapLayout by remember { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .border(BorderStroke(1.5.dp, colors.primary.copy(alpha = 0.65f)), RoundedCornerShape(28.dp))
                    .background(colors.surfaceContainerLow)
                    .padding(10.dp)
                    .animateContentSize(tileSpring),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                packedRows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        var used = 0
                        row.forEach { spec ->
                            val data = tileCatalog[spec.id] ?: return@forEach
                            used += spec.clampedSpan
                            val selected = selectedEditTileId == spec.id
                            val isDragging = draggedTileId == spec.id
                            EditableQsTile(
                                spec = spec,
                                data = data,
                                selected = selected,
                                isDragging = isDragging,
                                dragOffset = if (isDragging) dragOffset else Offset.Zero,
                                modifier = Modifier.weight(spec.clampedSpan.toFloat())
                                    .onGloballyPositioned { coords ->
                                        tileBounds[spec.id] = coords.boundsInRoot()
                                        if (spec.id == draggedTileId) awaitingSwapLayout = false
                                    },
                                onClick = { selectedEditTileId = if (selected) null else spec.id },
                                onRemove = if (qsTiles.size > 1) {
                                    {
                                        updateQsTiles(QuickSettingsLayout.removeTile(qsTiles, spec.id))
                                        if (selectedEditTileId == spec.id) selectedEditTileId = null
                                    }
                                } else null,
                                onSetSpan = { targetSpan ->
                                    if (spec.clampedSpan != targetSpan) {
                                        updateQsTiles(QuickSettingsLayout.toggleSize(qsTiles, spec.id))
                                    }
                                },
                                onDragStart = {
                                    draggedTileId = spec.id
                                    selectedEditTileId = spec.id
                                    dragOffset = Offset.Zero
                                    awaitingSwapLayout = false
                                    editUndoStack = (editUndoStack + listOf(qsTiles)).takeLast(12)
                                },
                                onDragDelta = { delta ->
                                    dragOffset += delta
                                    if (awaitingSwapLayout) return@EditableQsTile
                                    val myRect = tileBounds[spec.id] ?: return@EditableQsTile
                                    val pt = Offset(myRect.center.x + dragOffset.x, myRect.center.y + dragOffset.y)
                                    val activeIds = qsTiles.mapTo(hashSetOf()) { it.id }
                                    val targetId = tileBounds.entries.firstOrNull { (id, rect) ->
                                        id != spec.id && id in activeIds && rect.contains(pt)
                                    }?.key
                                    if (targetId != null) {
                                        val fromIdx = qsTiles.indexOfFirst { it.id == spec.id }
                                        val toIdx = qsTiles.indexOfFirst { it.id == targetId }
                                        if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                            val mutable = qsTiles.toMutableList()
                                            val moved = mutable.removeAt(fromIdx)
                                            mutable.add(toIdx, moved)
                                            qsTiles = mutable
                                            dragOffset = Offset.Zero
                                            awaitingSwapLayout = true
                                        }
                                    }
                                },
                                onDragEnd = {
                                    draggedTileId = null
                                    dragOffset = Offset.Zero
                                    awaitingSwapLayout = false
                                    BookStore.setQsTiles(context, qsTiles)
                                },
                            )
                        }
                        if (used < QuickSettingsLayout.COLUMNS) {
                            Spacer(Modifier.weight((QuickSettingsLayout.COLUMNS - used).toFloat()))
                        }
                    }
                }
            }

            // AOSP Categorized Available Tiles Cards (Connectivity, Display, Privacy, Accessibility, Utilities)
            categories.forEach { (category, ids) ->
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.surfaceContainerHigh)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Sym(category.symbol, colors.onSurface, 18.dp)
                        Text(category.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    }
                    ids.chunked(4).forEach { chunk ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chunk.forEach { id ->
                                val data = tileCatalog[id] ?: return@forEach
                                val alreadyActive = id in activeIds
                                Column(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = !alreadyActive) {
                                            updateQsTiles(QuickSettingsLayout.addTile(qsTiles, id, span = 1))
                                            selectedEditTileId = id
                                        }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                        Box(
                                            Modifier.size(54.dp).clip(CircleShape)
                                                .background(
                                                    if (alreadyActive) colors.surfaceContainer.copy(alpha = 0.6f)
                                                    else colors.surfaceContainerHighest,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Sym(
                                                data.symbol,
                                                if (alreadyActive) colors.onSurfaceVariant.copy(alpha = 0.35f) else colors.onSurface,
                                                22.dp,
                                            )
                                        }
                                        if (!alreadyActive) {
                                            Box(
                                                Modifier.align(Alignment.TopEnd).size(20.dp)
                                                    .clip(CircleShape).background(colors.primaryContainer),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Sym("add", colors.onPrimaryContainer, 14.dp)
                                            }
                                        }
                                    }
                                    Text(
                                        data.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (alreadyActive) colors.onSurfaceVariant.copy(alpha = 0.45f) else colors.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(4 - chunk.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (oemTiles.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.surfaceContainerHigh)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Sym("smartphone", colors.onSurface, 18.dp)
                        Text("Device & OEM tiles (${oemTiles.size})", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    }
                    oemTiles.chunked(4).forEach { chunk ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chunk.forEach { oem ->
                                val alreadyActive = oem.id in activeIds
                                Column(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = !alreadyActive) {
                                            updateQsTiles(QuickSettingsLayout.addTile(qsTiles, oem.id, span = 1))
                                            selectedEditTileId = oem.id
                                        }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                        Box(
                                            Modifier.size(54.dp).clip(CircleShape)
                                                .background(
                                                    if (alreadyActive) colors.surfaceContainer.copy(alpha = 0.6f)
                                                    else colors.surfaceContainerHighest,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Sym(
                                                oem.symbol,
                                                if (alreadyActive) colors.onSurfaceVariant.copy(alpha = 0.35f) else colors.onSurface,
                                                22.dp,
                                            )
                                        }
                                        if (!alreadyActive) {
                                            Box(
                                                Modifier.align(Alignment.TopEnd).size(20.dp)
                                                    .clip(CircleShape).background(colors.primaryContainer),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Sym("add", colors.onPrimaryContainer, 14.dp)
                                            }
                                        }
                                    }
                                    Text(
                                        oem.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (alreadyActive) colors.onSurfaceVariant.copy(alpha = 0.45f) else colors.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(4 - chunk.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }

    private class Tile(val symbol: String, val label: String, val on: Boolean, val action: () -> Unit)

    private class QsTileData(
        val symbol: String,
        val title: String,
        val subtitle: String,
        val on: Boolean,
        val dualTarget: Boolean = false,
        val onIcon: (() -> Unit)? = null,
        val onClick: () -> Unit,
    )

    @Composable
    private fun EditableQsTile(
        spec: QsTileSpec,
        data: QsTileData,
        selected: Boolean,
        isDragging: Boolean,
        dragOffset: Offset,
        modifier: Modifier,
        onClick: () -> Unit,
        onRemove: (() -> Unit)?,
        onSetSpan: (Int) -> Unit,
        onDragStart: () -> Unit,
        onDragDelta: (Offset) -> Unit,
        onDragEnd: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        val wide = spec.clampedSpan >= 2
        val corner by animateDpAsState(
            if (wide) 22.dp else 32.dp,
            spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS),
            label = "qs-edit-corner",
        )
        val bg by animateColorAsState(
            if (isDragging) colors.primaryContainer else if (selected) colors.surfaceContainerHighest else colors.surfaceContainerHigh,
            label = "qs-edit-bg",
        )
        val borderCol by animateColorAsState(
            if (selected || isDragging) colors.primary else Color.Transparent,
            label = "qs-edit-border",
        )
        Box(
            modifier.height(64.dp)
                .zIndex(if (isDragging) 10f else 0f)
                .graphicsLayer {
                    if (isDragging) {
                        translationX = dragOffset.x
                        translationY = dragOffset.y
                        scaleX = 1.05f
                        scaleY = 1.05f
                        alpha = 0.94f
                    }
                }
                .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
                .background(bg)
                .border(BorderStroke(if (selected || isDragging) 2.dp else 0.dp, borderCol), RoundedCornerShape(corner.coerceAtLeast(0.dp)))
                .pointerInput(spec.id) {
                    // Unified Mouse (immediate click-and-drag) + Touch (hold-and-drag) reorder gesture
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val isMouse = down.type == PointerType.Mouse
                        var dragging = false
                        var totalMoved = Offset.Zero
                        val dragSlop = if (isMouse) 6f else viewConfiguration.touchSlop
                        val downTime = android.os.SystemClock.uptimeMillis()
                        var ended = false
                        while (!ended) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                ended = true
                                break
                            }
                            val delta = change.positionChange()
                            totalMoved += delta
                            if (!dragging) {
                                val elapsed = android.os.SystemClock.uptimeMillis() - downTime
                                if (!isMouse && totalMoved.getDistance() > dragSlop && elapsed < 300L) {
                                    // Touch scroll: yield immediately to parent verticalScroll.
                                    return@awaitEachGesture
                                }
                                val readyToDrag = if (isMouse) {
                                    totalMoved.getDistance() >= dragSlop
                                } else {
                                    elapsed >= 300L && totalMoved.getDistance() <= dragSlop
                                }
                                if (readyToDrag) {
                                    dragging = true
                                    change.consume()
                                    onDragStart()
                                    if (totalMoved != Offset.Zero) onDragDelta(totalMoved)
                                }
                            } else {
                                change.consume()
                                if (delta != Offset.Zero) onDragDelta(delta)
                            }
                        }
                        if (dragging) {
                            onDragEnd()
                        } else if (totalMoved.getDistance() < dragSlop) {
                            onClick()
                        }
                    }
                },
        ) {
            Row(
                Modifier.align(if (wide) Alignment.CenterStart else Alignment.Center)
                    .padding(start = if (wide) 12.dp else 0.dp, end = if (wide && selected) 22.dp else if (wide) 12.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(if (wide && data.dualTarget) colors.surfaceContainerHighest else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym(data.symbol, colors.onSurface, 22.dp)
                }
                if (wide) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(data.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(data.subtitle, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // AOSP quick-remove minus badge when tile is selected
            if (selected && onRemove != null && !isDragging) {
                Box(
                    Modifier.align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(colors.errorContainer)
                        .clickable { onRemove() },
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("remove", colors.onErrorContainer, 14.dp)
                }
            }
            // Right-edge draggable pill handle to slide between 1x1 and 2x1 (or tap to toggle)
            if (selected) {
                var slideAccum by remember(spec.id, wide) { mutableFloatStateOf(0f) }
                Box(
                    Modifier.align(Alignment.CenterEnd)
                        .width(24.dp).fillMaxHeight()
                        .pointerInput(spec.id, wide) {
                            detectHorizontalDragGestures(
                                onDragStart = { slideAccum = 0f },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    slideAccum += dragAmount
                                    if (!wide && slideAccum > 24f) {
                                        slideAccum = 0f
                                        onSetSpan(2)
                                    } else if (wide && slideAccum < -24f) {
                                        slideAccum = 0f
                                        onSetSpan(1)
                                    }
                                },
                                onDragEnd = { slideAccum = 0f },
                                onDragCancel = { slideAccum = 0f },
                            )
                        }
                        .clickable { onSetSpan(if (wide) 1 else 2) },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier.padding(end = 4.dp)
                            .width(5.dp).height(24.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
            }
        }
    }

    @Composable
    private fun PowerRow(symbol: String, label: String, action: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { host.closePanel(); action() }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Sym(symbol, MaterialTheme.colorScheme.onSurface, 22.dp)
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }

    private fun tileSettingsAction(tileId: String): (() -> Unit)? {
        val action = when (tileId) {
            "internet", "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "mobile_data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "bt", "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot" -> "android.settings.TETHER_SETTINGS"
            "cast" -> Settings.ACTION_CAST_SETTINGS
            "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "battery", "battery_saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "night", "night_light", "dark", "dark_mode", "rotation", "auto_rotate", "stay_awake" -> Settings.ACTION_DISPLAY_SETTINGS
            "extra_dim", "color_inversion" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "mic", "camera" -> Settings.ACTION_PRIVACY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            else -> null
        } ?: return null
        return {
            host.closePanel()
            host.openSystemSettings(Intent(action))
        }
    }

    @Composable
    private fun BigTile(
        modifier: Modifier,
        symbol: String,
        title: String,
        subtitle: String,
        on: Boolean,
        dualTarget: Boolean = false,
        bounceable: AospBounceable? = null,
        previousBounceable: AospBounceable? = null,
        nextBounceable: AospBounceable? = null,
        bounceEnd: Boolean = nextBounceable != null,
        onLongClick: (() -> Unit)? = null,
        onIcon: () -> Unit,
        onClick: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        var hovered by remember { mutableStateOf(false) }
        val interaction = remember { MutableInteractionSource() }
        val iconBounce = remember { Animatable(1f) }
        val iconSpin = remember { Animatable(0f) }
        val iconShake = remember { Animatable(0f) }
        var didInitBounce by remember { mutableStateOf(false) }
        LaunchedEffect(on) {
            if (!didInitBounce) {
                didInitBounce = true
                return@LaunchedEffect
            }
            when (symbol) {
                "screen_rotation" -> {
                    iconSpin.snapTo(if (on) -180f else 180f)
                    iconSpin.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 420f))
                }
                "dark_mode", "nightlight", "bedtime", "contrast" -> {
                    iconSpin.snapTo(if (on) -360f else 360f)
                    iconSpin.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 360f))
                }
                "do_not_disturb_on", "notifications_off", "mic_off", "videocam_off" -> {
                    for (dx in floatArrayOf(-5f, 5f, -3.5f, 3.5f, 0f)) {
                        iconShake.animateTo(dx, tween(42))
                    }
                }
                else -> {
                    iconBounce.snapTo(0.74f)
                    iconBounce.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 650f))
                }
            }
        }
        // AOSP Android 17 QPR2 TileDefaults: inactive pill (28dp) -> active squircle (16dp).
        val tileCorner by animateDpAsState(
            if (on && !dualTarget) 16.dp else 28.dp,
            spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS),
            label = "aosp-big-tile-corner",
        )
        val badgeCorner by animateDpAsState(
            if (on) 16.dp else 28.dp,
            spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS),
            label = "aosp-big-tile-badge-corner",
        )
        val tileBg by animateColorAsState(
            when {
                !dualTarget && on -> colors.primary
                hovered -> colors.surfaceContainerHighest
                else -> colors.surfaceContainerHigh
            },
            spring(dampingRatio = 1.0f, stiffness = 1600f),
            label = "big-tile-bg",
        )
        val badgeBg by animateColorAsState(
            when {
                !dualTarget -> Color.Transparent
                on -> colors.primary
                else -> colors.surfaceContainerHighest
            },
            spring(dampingRatio = 1.0f, stiffness = 1600f),
            label = "big-tile-badge-bg",
        )
        val badgeFg by animateColorAsState(
            if (on) colors.onPrimary else colors.onSurfaceVariant,
            spring(dampingRatio = 1.0f, stiffness = 1600f),
            label = "big-tile-badge-fg",
        )
        val titleFg = if (!dualTarget && on) colors.onPrimary else colors.onSurface
        val subFg = if (!dualTarget && on) colors.onPrimary.copy(alpha = 0.8f) else colors.onSurfaceVariant
        val bounceMod = if (bounceable != null) {
            Modifier.aospBounceable(
                bounceable = bounceable,
                previousBounceable = previousBounceable,
                nextBounceable = nextBounceable,
                orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                bounceEnd = bounceEnd,
                interactionSource = interaction.takeIf { !dualTarget },
            )
        } else {
            Modifier
        }
        Row(
            modifier
                .then(bounceMod)
                .height(58.dp).clip(RoundedCornerShape(tileCorner.coerceAtLeast(8.dp))).background(tileBg)
                .pointerButtons(onHover = { hovered = it })
                .combinedClickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(badgeCorner.coerceAtLeast(0.dp))).background(badgeBg)
                    .combinedClickable(onClick = onIcon, onLongClick = onLongClick),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.graphicsLayer {
                    scaleX = iconBounce.value
                    scaleY = iconBounce.value
                    rotationZ = iconSpin.value
                    translationX = iconShake.value
                }) {
                    Sym(symbol, badgeFg, 22.dp, filled = on)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = titleFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (dualTarget) {
                Sym("chevron_right", subFg, 18.dp)
            }
        }
    }

    @Composable
    private fun SmallTile(
        tile: Tile,
        modifier: Modifier,
        bounceable: AospBounceable? = null,
        previousBounceable: AospBounceable? = null,
        nextBounceable: AospBounceable? = null,
        bounceEnd: Boolean = nextBounceable != null,
        onLongClick: (() -> Unit)? = null,
    ) {
        val colors = MaterialTheme.colorScheme
        var hovered by remember { mutableStateOf(false) }
        val interaction = remember { MutableInteractionSource() }
        val iconBounce = remember { Animatable(1f) }
        val iconSpin = remember { Animatable(0f) }
        val iconShake = remember { Animatable(0f) }
        var didInitBounce by remember { mutableStateOf(false) }
        LaunchedEffect(tile.on) {
            if (!didInitBounce) {
                didInitBounce = true
                return@LaunchedEffect
            }
            when (tile.symbol) {
                "screen_rotation" -> {
                    iconSpin.snapTo(if (tile.on) -180f else 180f)
                    iconSpin.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 420f))
                }
                "dark_mode", "nightlight", "bedtime", "contrast" -> {
                    iconSpin.snapTo(if (tile.on) -360f else 360f)
                    iconSpin.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 360f))
                }
                "do_not_disturb_on", "notifications_off", "mic_off", "videocam_off" -> {
                    for (dx in floatArrayOf(-5f, 5f, -3.5f, 3.5f, 0f)) {
                        iconShake.animateTo(dx, tween(42))
                    }
                }
                else -> {
                    iconBounce.snapTo(0.74f)
                    iconBounce.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 650f))
                }
            }
        }
        // AOSP Android 17 QPR2 TileDefaults: circle/pill (28dp) -> active squircle (16dp).
        val corner by animateDpAsState(
            if (tile.on) 16.dp else 28.dp,
            spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS),
            label = "aosp-small-tile-corner",
        )
        val bg by animateColorAsState(
            if (tile.on) colors.primary else if (hovered) colors.surfaceContainerHighest else colors.surfaceContainerHigh,
            spring(dampingRatio = 1.0f, stiffness = 1600f),
            label = "qs-tile-bg",
        )
        val fg by animateColorAsState(
            if (tile.on) colors.onPrimary else colors.onSurface,
            spring(dampingRatio = 1.0f, stiffness = 1600f),
            label = "qs-tile-fg",
        )
        val bounceMod = if (bounceable != null) {
            Modifier.aospBounceable(
                bounceable = bounceable,
                previousBounceable = previousBounceable,
                nextBounceable = nextBounceable,
                orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                bounceEnd = bounceEnd,
                interactionSource = interaction,
            )
        } else {
            Modifier
        }
        Box(
            modifier
                .then(bounceMod)
                .height(58.dp).clip(RoundedCornerShape(corner.coerceAtLeast(8.dp)))
                .background(bg)
                .pointerButtons(onHover = { hovered = it })
                .combinedClickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    onClick = tile.action,
                    onLongClick = onLongClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.graphicsLayer {
                scaleX = iconBounce.value
                scaleY = iconBounce.value
                rotationZ = iconSpin.value
                translationX = iconShake.value
            }) {
                Sym(tile.symbol, fg, 24.dp, filled = tile.on)
            }
        }
    }

    @Composable
    private fun PageHeader(title: String, subtitle: String? = null, settings: Intent? = null) {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BookIconButton("arrow_back", { page = "main"; loadQuickSettings() }, tint = colors.onSurface)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (settings != null) BookIconButton("settings", { host.closePanel(); host.openSystemSettings(settings) }, tint = colors.onSurface)
            else Spacer(Modifier.size(40.dp))
        }
    }

    @Composable
    private fun InternetPage() {
        val colors = MaterialTheme.colorScheme
        LaunchedEffect(Unit) { wifi.enabled = network?.wifiEnabled ?: true }
        val n = network
        Column(Modifier.padding(20.dp).heightIn(max = 580.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PageHeader(tr("uiInternet"), tr("uiTapANetworkToConnect"), Intent(Settings.ACTION_WIFI_SETTINGS))
            if (n?.simPresent == true) {
                val mobileOn = n.mobileDataEnabled
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(if (mobileOn) colors.primaryContainer else colors.surfaceContainerHigh)
                        .clickable { toggle { host.controls.setMobileData(!mobileOn) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Sym("signal_cellular_alt", if (mobileOn) colors.onPrimaryContainer else colors.onSurfaceVariant, 22.dp)
                    Column(Modifier.weight(1f)) {
                        Text(n.carrierName ?: tr("uiMobileData"), style = MaterialTheme.typography.titleMedium,
                            color = if (mobileOn) colors.onPrimaryContainer else colors.onSurface)
                        Text(if (mobileOn) tr("uiConnected") else tr("uiOffb5dc78ef"), style = MaterialTheme.typography.bodySmall,
                            color = if (mobileOn) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant)
                    }
                    Switch(checked = mobileOn, onCheckedChange = { toggle { host.controls.setMobileData(it) } })
                }
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)
                .clickable { wifi.switchWifi(!wifi.enabled) }
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("uiWiFi"), style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                Switch(checked = wifi.enabled, onCheckedChange = { wifi.switchWifi(it) })
            }
            WifiList(wifi, Modifier.weight(1f, fill = false).heightIn(min = 120.dp, max = 340.dp))
            Row(Modifier.fillMaxWidth().clip(CircleShape).background(colors.surfaceContainerHighest)
                .clickable { host.closePanel(); host.openSystemSettings(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }.padding(14.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Sym("settings", colors.onSurface, 20.dp)
                Text(tr("uiNetworkInternetSettings"), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface, modifier = Modifier.padding(start = 10.dp))
            }
        }
    }

    @Composable
    private fun BluetoothPage() {
        val colors = MaterialTheme.colorScheme
        var busyAddress by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) { loadQuickSettings("bluetooth") }
        val on = network?.bluetoothEnabled ?: false
        val connected = bluetoothDevices.filter { it.connected }
        val paired = bluetoothDevices.filter { !it.connected }
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader(
                "Bluetooth",
                connected.firstOrNull()?.name,
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            )
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)
                .clickable {
                    val next = !on
                    network = network?.copy(bluetoothEnabled = next)
                    toggle { host.controls.setBluetooth(next) }
                }
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("uiUseBluetooth"), style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
                    modifier = Modifier.weight(1f))
                Switch(checked = on, onCheckedChange = { value -> network = network?.copy(bluetoothEnabled = value); toggle { host.controls.setBluetooth(value) } })
            }
            if (on && connected.isNotEmpty()) {
                Text("Connected", style = MaterialTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(start = 6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    connected.forEachIndexed { idx, dev ->
                        val shape = RoundedCornerShape(if (idx == 0) 20.dp else 4.dp, if (idx == 0) 20.dp else 4.dp, if (idx == connected.lastIndex) 20.dp else 4.dp, if (idx == connected.lastIndex) 20.dp else 4.dp)
                        val isBusy = busyAddress != null && busyAddress == dev.address
                        val sub = if (isBusy) "Disconnecting..." else buildList {
                            add(if (dev.activeAudio) "Active audio" else "Connected")
                            dev.batteryPercent?.let { add("$it% battery") }
                        }.joinToString(" · ")
                        Row(
                            Modifier.fillMaxWidth().clip(shape).background(colors.primaryContainer)
                                .clickable {
                                    if (dev.address.isNotBlank()) {
                                        busyAddress = dev.address
                                        host.background {
                                            val ok = host.controls.connectBluetoothDevice(dev.address, connect = false)
                                            android.os.SystemClock.sleep(600L)
                                            main.post {
                                                busyAddress = null
                                                if (!ok) {
                                                    host.closePanel()
                                                    host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                                } else {
                                                    loadQuickSettings("bluetooth")
                                                    host.refreshTray()
                                                }
                                            }
                                        }
                                    } else {
                                        host.closePanel()
                                        host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(colors.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym(dev.symbol, colors.onPrimary, 20.dp, filled = true)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(dev.name, style = MaterialTheme.typography.titleSmall, color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Sym("bluetooth_connected", colors.onPrimaryContainer, 18.dp)
                        }
                    }
                }
            }
            if (on && paired.isNotEmpty()) {
                Text("Paired devices", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    paired.forEachIndexed { idx, dev ->
                        val isBusy = busyAddress != null && busyAddress == dev.address
                        BookListItem(
                            dev.name,
                            if (isBusy) "Connecting..." else dev.address.ifBlank { "Saved device" },
                            dev.symbol,
                            RoundedCornerShape(if (idx == 0) 20.dp else 4.dp, if (idx == 0) 20.dp else 4.dp, if (idx == paired.lastIndex) 20.dp else 4.dp, if (idx == paired.lastIndex) 20.dp else 4.dp),
                            onClick = {
                                if (dev.address.isNotBlank()) {
                                    busyAddress = dev.address
                                    host.background {
                                        val ok = host.controls.connectBluetoothDevice(dev.address, connect = true)
                                        android.os.SystemClock.sleep(800L)
                                        main.post {
                                            busyAddress = null
                                            if (!ok) {
                                                host.closePanel()
                                                host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                            } else {
                                                loadQuickSettings("bluetooth")
                                                host.refreshTray()
                                            }
                                        }
                                    }
                                } else {
                                    host.closePanel()
                                    host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                }
                            },
                        )
                    }
                }
            }
            BookListItem(tr("uiPairNewDevice"), null, "add", RoundedCornerShape(20.dp),
                onClick = { host.closePanel(); host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
            BookListItem(tr("uiConnectedDevices"), tr("uiManagePairedDevices"),
                "devices", RoundedCornerShape(20.dp),
                onClick = { host.closePanel(); host.openSystemSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
        }
    }

    @Composable
    private fun DisplayQsPage() {
        val colors = MaterialTheme.colorScheme
        val settings = host.settings()
        val dark = settings.colorScheme != "light"
        val p = power
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader(tr("uiDisplaySettings"), "Brightness, night light & rotation", Intent(Settings.ACTION_DISPLAY_SETTINGS))
            if (p != null) {
                BookSlider(
                    value = p.brightness,
                    symbol = "brightness_high",
                    onChange = { v ->
                        lastBrightnessApplyAt = android.os.SystemClock.uptimeMillis()
                        power = p.copy(brightness = v)
                        host.background { host.controls.setBrightness(v) }
                    },
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)
                        .clickable { toggle { host.controls.setAutoBrightness(!p.autoBrightness) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Sym("brightness_auto", colors.onSurfaceVariant, 22.dp)
                    Text("Adaptive brightness", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                    Switch(checked = p.autoBrightness, onCheckedChange = { toggle { host.controls.setAutoBrightness(it) } })
                }
            }
            val toggles = listOf(
                Triple("nightlight", tr("uiNightLight"), nightLight) to { v: Boolean -> nightLight = v; toggle { host.controls.setNightLight(v) } },
                Triple("brightness_low", "Extra dim", extraDim) to { v: Boolean -> extraDim = v; toggle { host.controls.setExtraDim(v) } },
                Triple("dark_mode", "Dark theme", dark) to { v: Boolean ->
                    host.applySettings(settings.copy(colorScheme = if (v) "dark" else "light"))
                    host.background { host.controls.setSystemDarkMode(v) }
                },
                Triple("screen_rotation", "Auto-rotate", autoRotate) to { v: Boolean -> autoRotate = v; toggle { host.controls.setAutoRotate(v) } },
                Triple("visibility", "Stay awake", stayAwake) to { v: Boolean -> stayAwake = v; toggle { host.controls.setStayAwake(v) } },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                toggles.forEachIndexed { idx, (meta, onToggle) ->
                    val (sym, title, checked) = meta
                    val shape = RoundedCornerShape(
                        topStart = if (idx == 0) 20.dp else 4.dp,
                        topEnd = if (idx == 0) 20.dp else 4.dp,
                        bottomStart = if (idx == toggles.lastIndex) 20.dp else 4.dp,
                        bottomEnd = if (idx == toggles.lastIndex) 20.dp else 4.dp,
                    )
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .clickable { onToggle(!checked) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sym(sym, if (checked) colors.primary else colors.onSurfaceVariant, 22.dp, filled = checked)
                        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = checked, onCheckedChange = onToggle)
                    }
                }
            }
            BookListItem("Display settings", "System display preferences", "settings", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            }
        }
    }

    @Composable
    private fun BatteryQsPage() {
        val colors = MaterialTheme.colorScheme
        val p = power
        val pct = ((p?.level ?: 0f) * 100f).toInt().coerceIn(0, 100)
        val saverOn = p?.batterySaver == true
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader("Battery", if (p?.charging == true) "$pct% · Charging" else "$pct%", Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(if (p?.charging == true) colors.primaryContainer else colors.surfaceContainerHigh)
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Sym(
                    if (p?.charging == true) "battery_charging_full" else "battery_full",
                    if (p?.charging == true) colors.onPrimaryContainer else colors.primary,
                    32.dp,
                    filled = true,
                )
                Column(Modifier.weight(1f)) {
                    Text("$pct%", style = MaterialTheme.typography.headlineMedium, color = if (p?.charging == true) colors.onPrimaryContainer else colors.onSurface)
                    val detail = buildList {
                        add(if (p?.charging == true) "Charging" else "On battery")
                        p?.temperatureCelsius?.let { add(String.format(java.util.Locale.US, "%.1f°C", it)) }
                    }.joinToString(" · ")
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = if (p?.charging == true) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)
                    .clickable {
                        val next = !saverOn
                        power = power?.copy(batterySaver = next)
                        toggle { host.controls.setBatterySaver(next) }
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Sym("battery_saver", if (saverOn) colors.primary else colors.onSurfaceVariant, 22.dp, filled = saverOn)
                Column(Modifier.weight(1f)) {
                    Text(tr("uiBatterySaver"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Text("Reduce background activity & visual effects", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = saverOn, onCheckedChange = {
                    power = power?.copy(batterySaver = it)
                    toggle { host.controls.setBatterySaver(it) }
                })
            }
            BookListItem("Battery settings", "Usage & power management", "settings", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            }
        }
    }

    @Composable
    private fun DndQsPage() {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader(tr("uiDoNotDisturb"), if (dnd) "Silencing interruptions" else "Off", Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(if (dnd) colors.primaryContainer else colors.surfaceContainerHigh)
                    .clickable {
                        val next = !dnd
                        dnd = next
                        toggle { host.controls.setDoNotDisturb(next) }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Sym("do_not_disturb_on", if (dnd) colors.onPrimaryContainer else colors.onSurfaceVariant, 24.dp, filled = dnd)
                Column(Modifier.weight(1f)) {
                    Text(tr("uiDoNotDisturb"), style = MaterialTheme.typography.titleMedium, color = if (dnd) colors.onPrimaryContainer else colors.onSurface)
                    Text(if (dnd) "Only priority interruptions allowed" else "All notifications enabled", style = MaterialTheme.typography.bodySmall, color = if (dnd) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant)
                }
                Switch(checked = dnd, onCheckedChange = {
                    dnd = it
                    toggle { host.controls.setDoNotDisturb(it) }
                })
            }
            BookListItem("People, apps & alarms", "Configure priority exceptions", "tune", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS))
            }
            BookListItem(tr("uiNotificationSettings"), "App notification controls", "edit_notifications", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS))
            }
        }
    }

    @Composable
    private fun PrivacyQsPage() {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader("Location & privacy", "Sensors and access controls", Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            val items = listOf(
                Triple("location_on", "Location", locationOn) to { v: Boolean -> locationOn = v; toggle { host.controls.setLocationEnabled(v) } },
                Triple(if (micBlocked) "mic_off" else "mic", tr("uiMicrophoneAccess"), !micBlocked) to { v: Boolean -> micBlocked = !v; toggle { host.controls.setSensorBlocked("microphone", !v) } },
                Triple(if (cameraBlocked) "videocam_off" else "videocam", tr("uiCameraAccess"), !cameraBlocked) to { v: Boolean -> cameraBlocked = !v; toggle { host.controls.setSensorBlocked("camera", !v) } },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEachIndexed { idx, (meta, onToggle) ->
                    val (sym, title, allowed) = meta
                    val shape = RoundedCornerShape(
                        topStart = if (idx == 0) 20.dp else 4.dp,
                        topEnd = if (idx == 0) 20.dp else 4.dp,
                        bottomStart = if (idx == items.lastIndex) 20.dp else 4.dp,
                        bottomEnd = if (idx == items.lastIndex) 20.dp else 4.dp,
                    )
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .clickable { onToggle(!allowed) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sym(sym, if (allowed) colors.primary else colors.onSurfaceVariant, 22.dp, filled = allowed)
                        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = allowed, onCheckedChange = onToggle)
                    }
                }
            }
            BookListItem("Location settings", "App permissions & accuracy", "location_on", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            BookListItem("Privacy settings", "Dashboard & sensor permissions", "shield", RoundedCornerShape(20.dp)) {
                host.closePanel()
                host.openSystemSettings(Intent(Settings.ACTION_PRIVACY_SETTINGS))
            }
        }
    }

    @Composable
    private fun OemTilesQsPage() {
        val colors = MaterialTheme.colorScheme
        LaunchedEffect(Unit) { loadQuickSettings("oem") }
        val activeOem = oemTiles.filter { it.inActivePanel }
        val otherOem = oemTiles.filter { !it.inActivePanel }
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader("Phone Quick Settings", "${oemTiles.size} device tiles detected", Intent(Settings.ACTION_SETTINGS))
            if (oemTiles.isEmpty()) {
                BookListItem("No device-specific tiles found", "Open system settings", "settings", RoundedCornerShape(20.dp)) {
                    host.closePanel()
                    host.openSystemSettings(Intent(Settings.ACTION_SETTINGS))
                }
            }
            @Composable
            fun OemGroup(heading: String, list: List<PlasmaSystemControls.OemQsTile>) {
                if (list.isEmpty()) return
                Text(heading, style = MaterialTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(start = 6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.forEachIndexed { idx, oem ->
                        val isOn = oemTileStates[oem.id] == true
                        val shape = RoundedCornerShape(
                            topStart = if (idx == 0) 20.dp else 4.dp,
                            topEnd = if (idx == 0) 20.dp else 4.dp,
                            bottomStart = if (idx == list.lastIndex) 20.dp else 4.dp,
                            bottomEnd = if (idx == list.lastIndex) 20.dp else 4.dp,
                        )
                        Row(
                            Modifier.fillMaxWidth().clip(shape)
                                .background(if (isOn) colors.primaryContainer else colors.surfaceContainerHigh)
                                .clickable {
                                    oemTileStates = oemTileStates + (oem.id to !isOn)
                                    toggle { host.controls.clickOemTile(oem.component) }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape)
                                    .background(if (isOn) colors.primary else colors.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym(oem.symbol, if (isOn) colors.onPrimary else colors.onSurfaceVariant, 19.dp, filled = isOn)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(oem.label, style = MaterialTheme.typography.titleSmall, color = if (isOn) colors.onPrimaryContainer else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (isOn) "Active · Tap to toggle" else "Tap to toggle", style = MaterialTheme.typography.bodySmall, color = if (isOn) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            BookIconButton("settings", {
                                val intent = host.controls.resolveOemTileSettingsIntent(oem.component, oem.label)
                                host.closePanel()
                                host.openSystemSettings(intent)
                            }, tint = if (isOn) colors.onPrimaryContainer else colors.onSurfaceVariant)
                        }
                    }
                }
            }
            OemGroup("In phone QS panel", activeOem)
            OemGroup("Other installed device tiles", otherOem)
        }
    }

    private fun openSound() {
        page = "sound"
        val seq = ++qsLoadSeq
        host.background {
            val loadedStreams = host.controls.streams.map { host.controls.streamVolume(it) }
            val loadedOutput = host.controls.mediaOutput()?.productName?.toString()
            main.post {
                if (seq == qsLoadSeq) {
                    streams = loadedStreams
                    output = loadedOutput
                }
            }
        }
    }

    @Composable
    private fun SoundPage() {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageHeader(tr("uiSound"), output?.let { trf("uiOutput0", it) }, Intent(Settings.ACTION_SOUND_SETTINGS))
            streams.forEach { stream ->
                val (symbol, label) = when (stream.stream) {
                    AudioManager.STREAM_MUSIC -> "music_note" to tr("uiMedia")
                    AudioManager.STREAM_RING -> "ring_volume" to tr("uiRing")
                    AudioManager.STREAM_NOTIFICATION -> "notifications" to tr("uiNotifications")
                    else -> "alarm" to tr("uiAlarm")
                }
                Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
                BookSlider(stream.level, symbol, onChange = { level ->
                    streams = streams.map { if (it.stream == stream.stream) it.copy(level = level) else it }
                    if (stream.stream == AudioManager.STREAM_MUSIC) volume = level
                }, onCommit = { level ->
                    host.background {
                        host.controls.setStreamVolume(stream.stream, level)
                        host.refreshTray()
                    }
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    private fun openCalculator() {
        host.closePanel()
        val apps = host.apps()
        val calculator = apps.firstOrNull { it.packageName.contains("calculator", true) || it.packageName.contains("calc", true) }
        if (calculator != null) host.launch(calculator.packageName)
        else host.openSystemSettings(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR))
    }
    // endregion

    // region notifications
    private var expanded by mutableStateOf(setOf<String>())

    @Composable
    fun Notifications(items: List<DextopNotification>) {
        val colors = MaterialTheme.colorScheme
        val listenerConnected = DextopNotificationListener.isConnected()
        val activeItems = remember(items) { items.filter { !it.isSilent } }
        val silentItems = remember(items) { items.filter { it.isSilent } }
        BookPanelSurface(420.dp, floating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (dnd) tr("uiSilent") else tr("uiNotifications"), style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface, modifier = Modifier.weight(1f))
                    BookIconButton("close", { host.closePanel() }, tint = colors.onSurface)
                }
                if (items.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Sym("notifications_off", colors.onSurfaceVariant, 40.dp)
                        Text(tr("uiNoNotifications"), style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                        if (!listenerConnected) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                Modifier.clip(CircleShape).background(colors.primaryContainer)
                                    .clickable {
                                        DextopNotificationListener.requestRebindIfNeeded(context)
                                        host.closePanel()
                                        host.openSystemSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text("Enable notification access", style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
                            }
                        }
                    }
                } else {
                    LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(activeItems, key = { it.key }) { item -> NotificationCard(item) }
                        if (silentItems.isNotEmpty()) {
                            item(key = "silent-header") {
                                Text(
                                    tr("uiSilent"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp),
                                )
                            }
                            items(silentItems, key = { it.key }) { item -> NotificationCard(item) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BookIconButton("history", {
                        host.closePanel(); host.openSystemSettings(Intent("android.settings.NOTIFICATION_HISTORY"))
                    }, size = 48.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
                    Box(Modifier.weight(1f).height(48.dp).clip(CircleShape).background(colors.surfaceContainerHighest)
                        .clickable(enabled = items.any { it.clearable }) { items.filter { it.clearable }.forEach(host::dismissNotification) },
                        contentAlignment = Alignment.Center) {
                        Text(tr("uiClearAll"), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    }
                    BookIconButton("edit_notifications", {
                        host.closePanel()
                        host.openSystemSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS))
                    }, size = 48.dp, container = colors.surfaceContainerHighest, tint = colors.onSurface)
                }
            }
        }
    }

    @Composable
    private fun NotificationCard(
        item: DextopNotification,
        topCorner: Dp = 24.dp,
        bottomCorner: Dp = 24.dp,
    ) {
        val colors = MaterialTheme.colorScheme
        val open = item.key in expanded
        val clearing = item.key in clearingNotifKeys
        var replyAction by remember(item.key) { mutableStateOf<DextopNotificationAction?>(null) }
        var replyDraft by remember(item.key) { mutableStateOf("") }
        val targetBg = if (clearing) colors.surfaceContainerLow else if (item.isOngoing) colors.secondaryContainer else colors.surfaceContainerHigh
        val cardBg by animateColorAsState(
            targetBg,
            tween(210, easing = FastOutLinearInEasing),
            label = "notif-bg",
        )
        val dissolveAlpha by animateFloatAsState(
            if (clearing) 0f else 1f,
            tween(210, easing = FastOutLinearInEasing),
            label = "notif-alpha",
        )
        val dissolveScale by animateFloatAsState(
            if (clearing) 0.94f else 1f,
            tween(210, easing = FastOutLinearInEasing),
            label = "notif-scale",
        )
        val primaryText = if (item.isOngoing) colors.onSecondaryContainer else colors.onSurface
        val secondaryText = if (item.isOngoing) colors.onSecondaryContainer.copy(alpha = 0.82f) else colors.onSurfaceVariant
        val chevronRot by animateFloatAsState(
            if (open) 180f else 0f,
            AospMotion.spatialFast(),
            label = "notif-chevron",
        )
        val animTop by animateDpAsState(
            if (open) 20.dp else topCorner,
            AospMotion.spatialFast(),
            label = "notif-top-corner",
        )
        val animBot by animateDpAsState(
            if (open) 20.dp else bottomCorner,
            AospMotion.spatialFast(),
            label = "notif-bot-corner",
        )
        val swipeOffset = remember(item.key) { Animatable(0f) }
        val swipeScope = rememberCoroutineScope()
        val dismissThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
        val swipeAlpha = (1f - (kotlin.math.abs(swipeOffset.value) / (dismissThresholdPx * 2.2f))).coerceIn(0.25f, 1f)
        Column(
            Modifier.fillMaxWidth()
                .graphicsLayer {
                    translationX = swipeOffset.value
                    alpha = dissolveAlpha * swipeAlpha
                    scaleX = dissolveScale
                    scaleY = dissolveScale
                }
                .clip(
                    RoundedCornerShape(
                        topStart = animTop.coerceAtLeast(4.dp),
                        topEnd = animTop.coerceAtLeast(4.dp),
                        bottomStart = animBot.coerceAtLeast(4.dp),
                        bottomEnd = animBot.coerceAtLeast(4.dp),
                    ),
                )
                .background(cardBg)
                .animateContentSize(AospMotion.spatialExpressive())
                .then(
                    if (item.clearable && !clearing) {
                        Modifier.pointerInput(item.key) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val isTouch = down.type == PointerType.Touch
                                val slop = if (isTouch) viewConfiguration.touchSlop else 6f
                                var lockedHorizontal = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    if (change.isConsumed) {
                                        if (lockedHorizontal) {
                                            swipeScope.launch { swipeOffset.animateTo(0f, AospMotion.spatialFast()) }
                                        }
                                        return@awaitEachGesture
                                    }
                                    val totalDx = change.position.x - down.position.x
                                    val totalDy = change.position.y - down.position.y
                                    if (!lockedHorizontal) {
                                        val adx = kotlin.math.abs(totalDx)
                                        val ady = kotlin.math.abs(totalDy)
                                        if (isTouch && ady > slop && ady >= adx) {
                                            // Vertical touch scroll: let notification list scroll cleanly.
                                            return@awaitEachGesture
                                        }
                                        if (adx > slop && (!isTouch || adx > ady * 1.25f)) {
                                            lockedHorizontal = true
                                        }
                                    }
                                    if (lockedHorizontal) {
                                        val dx = change.positionChange().x
                                        change.consume()
                                        swipeScope.launch { swipeOffset.snapTo(swipeOffset.value + dx) }
                                    }
                                }
                                if (lockedHorizontal) {
                                    if (kotlin.math.abs(swipeOffset.value) >= dismissThresholdPx) {
                                        val dir = if (swipeOffset.value >= 0f) 1f else -1f
                                        swipeScope.launch {
                                            swipeOffset.animateTo(
                                                dir * dismissThresholdPx * 3.2f,
                                                tween(160, easing = AospEasings.EmphasizedAccelerate),
                                            )
                                            animateDismissNotification(item)
                                        }
                                    } else {
                                        swipeScope.launch { swipeOffset.animateTo(0f, AospMotion.spatialFast()) }
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                )
                .clickable(enabled = !clearing) { host.openNotification(item) }
                .padding(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                    if (item.icon != null) DrawableIcon(item.icon, 20.dp) else Sym("notifications", colors.onPrimaryContainer, 17.dp)
                }
                val headerMeta = buildString {
                    append(item.app)
                    if (item.subText.isNotBlank()) append(" • ").append(item.subText)
                    append(" • ")
                    append(
                        DateUtils.getRelativeTimeSpanString(
                            item.time,
                            System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS,
                            DateUtils.FORMAT_ABBREV_RELATIVE,
                        ),
                    )
                }
                Text(
                    headerMeta,
                    style = MaterialTheme.typography.labelMedium,
                    color = secondaryText,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.clearable) {
                    BookIconButton("close", {
                        animateDismissNotification(item)
                    }, size = 28.dp, tint = secondaryText)
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(colors.surfaceContainerHighest)
                        .clickable { expanded = if (item.key in expanded) expanded - item.key else expanded + item.key },
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("expand_more", colors.onSurface, 18.dp, modifier = Modifier.graphicsLayer { rotationZ = chevronRot })
                }
            }
            if (item.title.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryText,
                    maxLines = if (open) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val displayBody = if (open && item.bigText.isNotBlank()) item.bigText else item.text
            if (open && item.lines.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.lines.forEach { (sender, body) ->
                        if (sender != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    sender,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = primaryText,
                                )
                                Text(
                                    body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = secondaryText,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        } else {
                            Text(
                                body,
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryText,
                            )
                        }
                    }
                    if (item.summaryText.isNotBlank()) {
                        Text(
                            item.summaryText,
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryText.copy(alpha = 0.8f),
                        )
                    }
                }
            } else if (displayBody.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    displayBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryText,
                    maxLines = if (open) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!open && (item.lines.size > 1 || item.bigText.length > item.text.length + 20 || item.picture != null)) {
                val overflowLabel = when {
                    item.summaryText.isNotBlank() -> item.summaryText
                    item.lines.size > 1 -> "+${item.lines.size - 1} more"
                    item.picture != null -> "Photo attached"
                    else -> "Show more"
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    overflowLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                    modifier = Modifier.clickable { expanded = expanded + item.key },
                )
            }
            if (item.progressMax > 0 || item.progressIndeterminate) {
                Spacer(Modifier.height(8.dp))
                if (item.progressIndeterminate) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { (item.progress.toFloat() / item.progressMax.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                    )
                }
            }
            if (open && item.picture != null && !item.picture.isRecycled) {
                Spacer(Modifier.height(8.dp))
                Image(
                    bitmap = item.picture.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(16.dp)),
                )
            }
            if (open && item.actions.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.actions.forEach { action ->
                        Surface(
                            onClick = {
                                if (action.remoteInputs.isNotEmpty()) {
                                    replyAction = if (replyAction == action) null else action
                                    replyDraft = ""
                                } else {
                                    host.background { DextopNotificationListener.sendAction(action) }
                                }
                            },
                            shape = CircleShape,
                            color = colors.surfaceContainerHighest,
                        ) {
                            Text(
                                action.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            replyAction?.let { pendingReply ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextField(
                        value = replyDraft,
                        onValueChange = { replyDraft = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = CircleShape,
                        placeholder = { Text(pendingReply.remoteInputs.firstOrNull()?.label?.toString() ?: pendingReply.title) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val text = replyDraft
                            if (text.isNotBlank()) {
                                replyAction = null
                                replyDraft = ""
                                host.background { DextopNotificationListener.sendAction(pendingReply, text) }
                            }
                        }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainerHighest,
                            unfocusedContainerColor = colors.surfaceContainerHighest,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    BookIconButton("arrow_forward", {
                        val text = replyDraft
                        if (text.isNotBlank()) {
                            replyAction = null
                            replyDraft = ""
                            host.background { DextopNotificationListener.sendAction(pendingReply, text) }
                        }
                    }, size = 40.dp, container = colors.primary, tint = colors.onPrimary)
                }
            }
        }
    }
    // endregion

    // region calendar
    private var shownMonth by mutableStateOf(Calendar.getInstance())
    private var pickingMonth by mutableStateOf(false)

    fun resetCalendar() {
        shownMonth = Calendar.getInstance()
        pickingMonth = false
    }

    @Composable
    fun CalendarPanel() {
        val colors = MaterialTheme.colorScheme
        BookPanelSurface(380.dp, floating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.clip(CircleShape).clickable { pickingMonth = !pickingMonth }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(monthTitle(shownMonth), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                        Sym("arrow_drop_down", colors.onSurface, 24.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    BookIconButton("chevron_left", { shift(if (pickingMonth) -12 else -1) }, tint = colors.onSurface)
                    BookIconButton("chevron_right", { shift(if (pickingMonth) 12 else 1) }, tint = colors.onSurface)
                }
                Spacer(Modifier.height(8.dp))
                if (pickingMonth) {
                    val symbols = java.text.DateFormatSymbols.getInstance().shortMonths
                    (0 until 12).chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { month ->
                                val selected = month == shownMonth.get(Calendar.MONTH)
                                Box(Modifier.weight(1f).padding(4.dp).height(48.dp).clip(CircleShape)
                                    .background(if (selected) colors.primary else Color.Transparent)
                                    .clickable {
                                        shownMonth = (shownMonth.clone() as Calendar).apply { set(Calendar.MONTH, month) }
                                        pickingMonth = false
                                    }, contentAlignment = Alignment.Center) {
                                    Text(symbols[month], color = if (selected) colors.onPrimary else colors.onSurface)
                                }
                            }
                        }
                    }
                } else {
                    MonthGrid(shownMonth, Modifier.fillMaxWidth())
                }
            }
        }
    }

    private fun shift(months: Int) {
        shownMonth = (shownMonth.clone() as Calendar).apply { add(Calendar.MONTH, months) }
    }
    // endregion

    // region media (the live activity's panel — full AOSP MediaControlPanel with SquigglyProgress)
    @Composable
    fun MediaPanel() {
        val colors = MaterialTheme.colorScheme
        val media = BookLive.media
        BookPanelSurface(400.dp, floating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (media != null) {
                    QsLiveMediaCard(media, allowCollapse = false)
                } else {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                            .background(colors.surfaceContainerHigh).padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Sym("music_note", colors.onSurfaceVariant, 24.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(tr("uiNothingPlaying"), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                            Text("Start playing media to control it here", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    // endregion

    // region taskbar menu
    @Composable
    fun TaskbarMenu(
        alwaysShow: Boolean,
        floating: Boolean = false,
        compact: Boolean = false,
        showLabels: Boolean = false,
        onToggleAlwaysShow: (Boolean) -> Unit,
        onToggleFloating: (Boolean) -> Unit = {},
        onToggleCompact: (Boolean) -> Unit = {},
        onToggleLabels: (Boolean) -> Unit = {},
        onShowDesktop: () -> Unit = {},
        onOpenSettings: () -> Unit = {},
    ) {
        val colors = MaterialTheme.colorScheme
        var alwaysState by remember(alwaysShow) { mutableStateOf(alwaysShow) }
        var floatState by remember(floating) { mutableStateOf(floating) }
        var compactState by remember(compact) { mutableStateOf(compact) }
        var labelsState by remember(showLabels) { mutableStateOf(showLabels) }
        BookPanelSurface(310.dp, floating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)) {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text(
                    "Taskbar",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
                @Composable
                fun ToggleRow(symbol: String, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onChange(!checked) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sym(symbol, colors.onSurfaceVariant, 20.dp)
                        Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = checked, onCheckedChange = onChange)
                    }
                }
                ToggleRow(if (alwaysState) "visibility" else "visibility_off", tr("uiAlwaysShowTaskbar"), alwaysState) {
                    alwaysState = it; onToggleAlwaysShow(it)
                }
                ToggleRow("dock_to_bottom", "Floating dock", floatState) {
                    floatState = it; onToggleFloating(it)
                }
                ToggleRow("tune", "Compact taskbar", compactState) {
                    compactState = it; onToggleCompact(it)
                }
                ToggleRow("web_asset", "Show window titles", labelsState) {
                    labelsState = it; onToggleLabels(it)
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 14.dp).height(1.dp).background(colors.outlineVariant.copy(alpha = 0.45f)))
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onShowDesktop).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Sym("desktop_windows", colors.onSurfaceVariant, 20.dp)
                    Text("Show Desktop", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Sym("settings", colors.onSurfaceVariant, 20.dp)
                    Text("Taskbar settings", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
            }
        }
    }
    // endregion

    /** "Today, 10:20" style text for the status bar's notification count tooltip. */
    fun clockText(now: Date): String = DateFormat.getTimeFormat(context).format(now)
}
