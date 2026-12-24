package moe.n4tsu.dextop.plasma

import android.content.Context
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Overlay node types for Game Capture. */
internal enum class GameNodeType {
    CROSSHAIR,
    WASD,
    KEY,
}

/**
 * One draggable overlay node in normalized window coordinates ([0f..1f]).
 * Never hardcoded at runtime — all touch coordinates come directly from the placed nodes.
 */
internal data class GameKeymapNode(
    val id: Int,
    val type: GameNodeType,
    val normX: Float,
    val normY: Float,
    val radius: Float = 0.06f,
    val keyCode: Int = 0,
    val label: String = "",
)

/** Per-game persistent Capture overlay profile. */
internal data class GameKeymapProfile(
    val packageName: String,
    val aimSensitivity: Float = 1.15f,
    val gachaDragJoystick: Boolean = true,
    val toggleKeyCode: Int = KeyEvent.KEYCODE_GRAVE,
    val nodes: List<GameKeymapNode> = defaultNodes(),
    val showKeyHints: Boolean = true,
) {
    companion object {
        fun defaultNodes(): List<GameKeymapNode> = listOf(
            GameKeymapNode(1, GameNodeType.CROSSHAIR, 0.50f, 0.50f, radius = 0.22f, label = "Aim"),
            GameKeymapNode(2, GameNodeType.WASD, 0.17f, 0.74f, radius = 0.11f, label = "WASD"),
            GameKeymapNode(3, GameNodeType.KEY, 0.86f, 0.74f, radius = 0.055f, keyCode = KEYCODE_MOUSE_LEFT, label = "LMB"),
            GameKeymapNode(4, GameNodeType.KEY, 0.86f, 0.54f, radius = 0.050f, keyCode = KEYCODE_MOUSE_RIGHT, label = "RMB"),
            GameKeymapNode(5, GameNodeType.KEY, 0.91f, 0.64f, radius = 0.048f, keyCode = KeyEvent.KEYCODE_SPACE, label = "Space"),
            GameKeymapNode(6, GameNodeType.KEY, 0.78f, 0.78f, radius = 0.048f, keyCode = KeyEvent.KEYCODE_E, label = "E"),
            GameKeymapNode(7, GameNodeType.KEY, 0.78f, 0.62f, radius = 0.048f, keyCode = KeyEvent.KEYCODE_Q, label = "Q"),
        )

        /** Synthetic key codes so LMB / RMB bind to overlay buttons cleanly. */
        const val KEYCODE_MOUSE_LEFT = -1001
        const val KEYCODE_MOUSE_RIGHT = -1002
    }
}

/** SharedPreferences-backed JSON persistence for per-package Capture profiles. */
internal object GameKeymapStore {
    private const val PREFS = "vdex_game_capture_profiles"
    private const val PRESET_PREFS = "vdex_game_capture_presets"

    fun load(context: Context, packageName: String): GameKeymapProfile {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(packageName, null)
            ?: return GameKeymapProfile(packageName)
        return runCatching { decode(packageName, raw) }.getOrElse { GameKeymapProfile(packageName) }
    }

    fun save(context: Context, profile: GameKeymapProfile) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(profile.packageName, encode(profile))
            .apply()
    }

    fun savePreset(context: Context, presetName: String, profile: GameKeymapProfile) {
        context.getSharedPreferences(PRESET_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(presetName, encode(profile))
            .apply()
    }

    fun loadPreset(context: Context, presetName: String, packageName: String): GameKeymapProfile? {
        val raw = context.getSharedPreferences(PRESET_PREFS, Context.MODE_PRIVATE).getString(presetName, null)
            ?: return null
        return runCatching { decode(packageName, raw) }.getOrNull()
    }

    fun hasPreset(context: Context, presetName: String): Boolean =
        context.getSharedPreferences(PRESET_PREFS, Context.MODE_PRIVATE).contains(presetName)

    fun deletePreset(context: Context, presetName: String) {
        context.getSharedPreferences(PRESET_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(presetName)
            .apply()
    }

    internal fun encode(profile: GameKeymapProfile): String {
        val arr = JSONArray()
        profile.nodes.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id)
                put("type", n.type.name)
                put("x", n.normX.toDouble())
                put("y", n.normY.toDouble())
                put("r", n.radius.toDouble())
                put("k", n.keyCode)
                put("l", n.label)
            })
        }
        return JSONObject().apply {
            put("sens", profile.aimSensitivity.toDouble())
            put("gacha", profile.gachaDragJoystick)
            put("toggle", profile.toggleKeyCode)
            put("hints", profile.showKeyHints)
            put("nodes", arr)
        }.toString()
    }

    internal fun decode(packageName: String, json: String): GameKeymapProfile {
        val obj = JSONObject(json)
        val sens = obj.optDouble("sens", 1.15).toFloat().coerceIn(0.25f, 4.0f)
        val gacha = obj.optBoolean("gacha", true)
        val toggle = obj.optInt("toggle", KeyEvent.KEYCODE_GRAVE)
        val hints = obj.optBoolean("hints", true)
        val arr = obj.optJSONArray("nodes") ?: return GameKeymapProfile(packageName, sens, gacha, toggle, showKeyHints = hints)
        val nodes = ArrayList<GameKeymapNode>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val type = runCatching { GameNodeType.valueOf(item.optString("type")) }.getOrNull() ?: continue
            nodes += GameKeymapNode(
                id = item.optInt("id", i + 1),
                type = type,
                normX = item.optDouble("x", 0.5).toFloat().coerceIn(0.02f, 0.98f),
                normY = item.optDouble("y", 0.5).toFloat().coerceIn(0.02f, 0.98f),
                radius = item.optDouble("r", 0.06).toFloat().coerceIn(0.025f, 0.35f),
                keyCode = item.optInt("k", 0),
                label = item.optString("l", ""),
            )
        }
        return GameKeymapProfile(
            packageName, sens, gacha, toggle,
            if (nodes.isEmpty()) GameKeymapProfile.defaultNodes() else nodes,
            showKeyHints = hints,
        )
    }
}

/**
 * Multi-touch pointer state manager (up to 10 simultaneous fingers, pointer IDs strictly 0..9
 * so Android InputDispatcher never drops them).
 */
internal class MultiTouchState(private val maxPointers: Int = 10) {
    data class Finger(val id: Int, var x: Float, var y: Float)

    private val fingers = ArrayList<Finger>(maxPointers)

    val count: Int get() = fingers.size
    fun fingerAt(index: Int): Finger = fingers[index]
    fun activeFingers(): List<Finger> = fingers.toList()
    fun hasFinger(id: Int): Boolean = fingers.any { it.id == id }
    fun positionOf(id: Int): Pair<Float, Float>? = fingers.firstOrNull { it.id == id }?.let { it.x to it.y }

    fun down(id: Int, x: Float, y: Float): Int? {
        val existing = fingers.indexOfFirst { it.id == id }
        if (existing >= 0) {
            fingers[existing].x = x
            fingers[existing].y = y
            return MotionEvent.ACTION_MOVE
        }
        if (fingers.size >= maxPointers) return null
        val index = fingers.size
        fingers.add(Finger(id, x, y))
        return if (fingers.size == 1) {
            MotionEvent.ACTION_DOWN
        } else {
            (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or MotionEvent.ACTION_POINTER_DOWN
        }
    }

    fun move(id: Int, x: Float, y: Float): Int? {
        val existing = fingers.firstOrNull { it.id == id } ?: return null
        existing.x = x
        existing.y = y
        return MotionEvent.ACTION_MOVE
    }

    fun prepareUp(id: Int): Int? {
        val index = fingers.indexOfFirst { it.id == id }
        if (index < 0) return null
        return if (fingers.size == 1) {
            MotionEvent.ACTION_UP
        } else {
            (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or MotionEvent.ACTION_POINTER_UP
        }
    }

    fun commitUp(id: Int) {
        val index = fingers.indexOfFirst { it.id == id }
        if (index >= 0) fingers.removeAt(index)
    }

    fun clear() {
        fingers.clear()
    }
}

/**
 * Low-latency Game Capture engine:
 * - **Crosshair Prison**: captures mouse while locked; moving the mouse sends click-hold (`DOWN`)
 *   at the Crosshair center and drags (`MOVE`) in the direction of movement, auto-recentering at
 *   the drag boundary, and **automatically releasing (`UP`) after 500 ms of mouse stillness**.
 * - **Hold `Alt`**: temporarily frees the mouse from the Crosshair prison so you can interact with
 *   the game as direct touch; releasing `Alt` instantly snaps the mouse back into the prison.
 * - **WASD Circle**: single key moves straight N/S/E/W to the circle edge; two adjacent keys
 *   (`W+A`, `W+D`, `S+A`, `S+D`) move to the exact 45-degree diagonal (`0.7071`). When
 *   `gachaDragJoystick` is ON, touches center first and drags out to the edge in 4 ms.
 * - **Simultaneous Multi-Touch & Hold**: WASD, Crosshair, LMB, RMB, and custom key buttons each
 *   own a distinct pointer ID (`0..9`) with a shared gesture `downTime` and hold until key/button release.
 */
internal class GameCaptureEngine(
    private val injectTouch: (MotionEvent) -> Unit,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val onCaptureLockChanged: (Boolean) -> Unit = {},
) {
    companion object {
        // Distinct pointer IDs strictly within Android MAX_POINTER_ID (0..31)
        private const val POINTER_WASD = 0
        private const val POINTER_CROSSHAIR = 1
        private const val POINTER_LMB = 2
        private const val POINTER_RMB = 3
        private const val POINTER_KEY_BASE = 4
        private const val MAX_KEY_SLOTS = 5 // IDs 4..8 (ID 9 reserved for touch pass-through)

        private const val DIAG_45 = 0.70710678f
        private const val AIM_IDLE_RELEASE_MS = 500L
        private const val GACHA_DRAG_STEP_MS = 1L

        // Linux evdev mouse button codes from native EVIOCGRAB reader
        const val EVDEV_BTN_LEFT = 0x110
        const val EVDEV_BTN_RIGHT = 0x111
        const val EVDEV_BTN_MIDDLE = 0x112

        private val fastScheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
                runnable.run()
            }, "VdexGameFastTouch").apply { isDaemon = true }
        }
    }

    private val touch = MultiTouchState(10)
    private var profile: GameKeymapProfile = GameKeymapProfile("")
    private var displayWidth = 1920
    private var displayHeight = 1200
    private var gestureDownTime = 0L

    /** True when Capture is armed and mouse is imprisoned (unless Alt is held or toggled paused). */
    var captureArmed: Boolean = false
        private set

    /** True while the user is holding Alt to temporarily free the cursor for direct touch. */
    var altFreeCursor: Boolean = false
        private set

    /** True when toggled off via the Capture toggle key (~) to use mouse as touch without disarming Capture. */
    var toggleFreeCursor: Boolean = false
        private set

    /** True whenever Capture is armed but temporarily freed for Mouse-as-Touch (via Alt hold OR toggle key). */
    val freeCursorForTouch: Boolean get() = captureArmed && (altFreeCursor || toggleFreeCursor)

    /** Effective mouse prison state: true iff Capture is armed AND neither Alt nor toggle-free is active. */
    val mouseLocked: Boolean get() = captureArmed && !altFreeCursor && !toggleFreeCursor

    private var wDown = false
    private var aDown = false
    private var sDown = false
    private var dDown = false
    private var wasdGeneration = 0
    private val heldKeyPointers = HashMap<Int, Int>()
    private val keyNodeByCode = HashMap<Int, GameKeymapNode>()
    private var cachedWasdNode: GameKeymapNode? = null
    private var cachedCrosshairNode: GameKeymapNode =
        GameKeymapNode(1, GameNodeType.CROSSHAIR, 0.50f, 0.50f, radius = 0.22f)

    private var aimX = 0f
    private var aimY = 0f
    private val aimArea = RectF()
    private var lastRawMouseX = Float.NaN
    private var lastRawMouseY = Float.NaN

    private val releaseAimOnIdle = Runnable {
        synchronized(this@GameCaptureEngine) {
            if (touch.hasFinger(POINTER_CROSSHAIR)) {
                releasePointer(POINTER_CROSSHAIR)
            }
        }
    }

    @Synchronized
    fun configure(profile: GameKeymapProfile, width: Int, height: Int) {
        this.profile = profile
        this.displayWidth = width.coerceAtLeast(1)
        this.displayHeight = height.coerceAtLeast(1)
        keyNodeByCode.clear()
        cachedWasdNode = null
        cachedCrosshairNode = GameKeymapNode(1, GameNodeType.CROSSHAIR, 0.50f, 0.50f, radius = 0.22f)
        for (node in profile.nodes) {
            when (node.type) {
                GameNodeType.KEY -> keyNodeByCode[node.keyCode] = node
                GameNodeType.WASD -> if (cachedWasdNode == null) cachedWasdNode = node
                GameNodeType.CROSSHAIR -> cachedCrosshairNode = node
            }
        }
        recomputeAimArea()
    }

    @Synchronized
    fun updateDisplaySize(width: Int, height: Int) {
        if (this.displayWidth == width && this.displayHeight == height) return
        this.displayWidth = width.coerceAtLeast(1)
        this.displayHeight = height.coerceAtLeast(1)
        recomputeAimArea()
    }

    private fun crosshairNode(): GameKeymapNode = cachedCrosshairNode

    private fun recomputeAimArea() {
        val node = crosshairNode()
        val cx = node.normX * displayWidth
        val cy = node.normY * displayHeight
        val r = (node.radius * minOf(displayWidth, displayHeight)).coerceAtLeast(64f)
        aimArea.set(
            (cx - r).coerceAtLeast(16f),
            (cy - r).coerceAtLeast(16f),
            (cx + r).coerceAtMost((displayWidth - 16f).coerceAtLeast(16f)),
            (cy + r).coerceAtMost((displayHeight - 16f).coerceAtLeast(16f)),
        )
    }

    @Synchronized
    fun setMouseLocked(locked: Boolean) {
        val prevEffective = mouseLocked
        captureArmed = locked
        if (!locked) {
            altFreeCursor = false
            toggleFreeCursor = false
        } else {
            toggleFreeCursor = false
        }
        applyLockTransition(prevEffective, mouseLocked)
    }

    /** Temporarily toggles mouse capture ON/OFF without disarming Capture (keeps titlebar menu ticked). */
    @Synchronized
    fun toggleMouseLock(): Boolean {
        if (!captureArmed) return false
        val prevEffective = mouseLocked
        toggleFreeCursor = !toggleFreeCursor
        applyLockTransition(prevEffective, mouseLocked)
        return mouseLocked
    }

    private fun applyLockTransition(prevEffective: Boolean, nowEffective: Boolean) {
        if (prevEffective == nowEffective) return
        lastRawMouseX = Float.NaN
        lastRawMouseY = Float.NaN
        handler.removeCallbacks(releaseAimOnIdle)
        if (!nowEffective) {
            releasePointer(POINTER_CROSSHAIR)
            releaseKey(GameKeymapProfile.KEYCODE_MOUSE_LEFT)
            releaseKey(GameKeymapProfile.KEYCODE_MOUSE_RIGHT)
        } else {
            recomputeAimArea()
            val node = crosshairNode()
            aimX = node.normX * displayWidth
            aimY = node.normY * displayHeight
        }
        onCaptureLockChanged(nowEffective)
    }

    @Synchronized
    fun releaseAll() {
        wasdGeneration++
        handler.removeCallbacksAndMessages(null)
        wDown = false; aDown = false; sDown = false; dDown = false
        lastRawMouseX = Float.NaN; lastRawMouseY = Float.NaN
        heldKeyPointers.clear()
        touch.activeFingers().map { it.id }.forEach { releasePointer(it) }
        touch.clear()
        gestureDownTime = 0L
        val wasLocked = mouseLocked
        captureArmed = false
        altFreeCursor = false
        toggleFreeCursor = false
        if (wasLocked) onCaptureLockChanged(false)
    }

    /** Handles a hardware keyboard event; returns true if consumed. */
    @Synchronized
    fun handleKey(keyCode: Int, action: Int, repeatCount: Int = 0): Boolean {
        // Hold Alt to temporarily free mouse from Aim prison; release Alt to snap back immediately
        if (keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            if (!captureArmed) return false
            val isDown = action == KeyEvent.ACTION_DOWN
            if (isDown && repeatCount > 0) return true
            val prev = mouseLocked
            altFreeCursor = isDown
            applyLockTransition(prev, mouseLocked)
            return true
        }

        if (keyCode == profile.toggleKeyCode) {
            if (!captureArmed) return false
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) toggleMouseLock()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && captureArmed && mouseLocked) {
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) toggleMouseLock()
            return true
        }

        // WASD circle (exact N/S/E/W + exact 45-degree diagonals + optional Gacha center-to-edge drag)
        if (keyCode == KeyEvent.KEYCODE_W || keyCode == KeyEvent.KEYCODE_A ||
            keyCode == KeyEvent.KEYCODE_S || keyCode == KeyEvent.KEYCODE_D
        ) {
            val wasdNode = cachedWasdNode ?: return false
            val isDown = action == KeyEvent.ACTION_DOWN
            if (isDown && repeatCount > 0) return true
            when (keyCode) {
                KeyEvent.KEYCODE_W -> wDown = isDown
                KeyEvent.KEYCODE_A -> aDown = isDown
                KeyEvent.KEYCODE_S -> sDown = isDown
                KeyEvent.KEYCODE_D -> dDown = isDown
            }
            updateWasdFinger(wasdNode)
            return true
        }

        // Mapped custom key buttons (supports hold until release)
        return handleMappedKey(keyCode, action, repeatCount)
    }

    private fun allocateKeyPointer(keyCode: Int): Int? = when (keyCode) {
        GameKeymapProfile.KEYCODE_MOUSE_LEFT -> POINTER_LMB
        GameKeymapProfile.KEYCODE_MOUSE_RIGHT -> POINTER_RMB
        else -> {
            val used = heldKeyPointers.values
            (POINTER_KEY_BASE until POINTER_KEY_BASE + MAX_KEY_SLOTS).firstOrNull { it !in used }
        }
    }

    private fun handleMappedKey(keyCode: Int, action: Int, repeatCount: Int = 0): Boolean {
        val node = keyNodeByCode[keyCode] ?: return false
        if (action == KeyEvent.ACTION_DOWN) {
            if (repeatCount > 0 || heldKeyPointers.containsKey(keyCode)) return true
            val pointerId = allocateKeyPointer(keyCode) ?: return true
            heldKeyPointers[keyCode] = pointerId
            pressPointer(pointerId, node.normX * displayWidth, node.normY * displayHeight)
            return true
        }
        if (action == KeyEvent.ACTION_UP) {
            releaseKey(keyCode)
            return true
        }
        return false
    }

    private fun releaseKey(keyCode: Int) {
        val pointerId = heldKeyPointers.remove(keyCode) ?: return
        releasePointer(pointerId)
    }

    /**
     * Handles raw Linux evdev mouse events from Shizuku's `EVIOCGRAB` jail reader:
     * - `REL_X` / `REL_Y` (`dx`, `dy`) -> click-hold-drag from Crosshair center + 500ms idle release
     * - `BTN_LEFT` (0x110) / `BTN_RIGHT` (0x111) -> triggers mapped LMB / RMB overlay buttons (with hold)
     * - `BTN_MIDDLE` (0x112) -> toggles Capture jail ON/OFF
     */
    @Synchronized
    fun handleRawMouse(dx: Int, dy: Int, buttonCode: Int, buttonValue: Int): Boolean {
        if (buttonCode == EVDEV_BTN_MIDDLE && buttonValue == 1) {
            toggleMouseLock()
            return true
        }
        if (!mouseLocked) return false
        when (buttonCode) {
            EVDEV_BTN_LEFT -> {
                val act = if (buttonValue != 0) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
                if (!handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_LEFT, act)) {
                    // Fallback: if user deleted the LMB button, tap/hold the Crosshair center
                    val node = crosshairNode()
                    if (act == KeyEvent.ACTION_DOWN) {
                        pressPointer(POINTER_LMB, node.normX * displayWidth, node.normY * displayHeight)
                    } else {
                        releasePointer(POINTER_LMB)
                    }
                }
                return true
            }
            EVDEV_BTN_RIGHT -> {
                val act = if (buttonValue != 0) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
                handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_RIGHT, act)
                return true
            }
        }
        if (dx != 0 || dy != 0) {
            applyCrosshairDelta(dx.toFloat(), dy.toFloat())
            return true
        }
        return false
    }

    /** Handles mouse events while mouse is locked in the Crosshair prison. */
    @Synchronized
    fun handleMouse(event: MotionEvent, isCaptured: Boolean): Boolean {
        val action = event.actionMasked
        if ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_DOWN) &&
            (event.actionButton == MotionEvent.BUTTON_TERTIARY || (event.buttonState and MotionEvent.BUTTON_TERTIARY) != 0)
        ) {
            toggleMouseLock()
            return true
        }
        if (!mouseLocked) return false

        when (action) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_LEFT, KeyEvent.ACTION_DOWN)
                    MotionEvent.BUTTON_SECONDARY -> handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_RIGHT, KeyEvent.ACTION_DOWN)
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_LEFT, KeyEvent.ACTION_UP)
                    MotionEvent.BUTTON_SECONDARY -> handleMappedKey(GameKeymapProfile.KEYCODE_MOUSE_RIGHT, KeyEvent.ACTION_UP)
                }
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                val rmb = (event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
                handleMappedKey(
                    if (rmb) GameKeymapProfile.KEYCODE_MOUSE_RIGHT else GameKeymapProfile.KEYCODE_MOUSE_LEFT,
                    KeyEvent.ACTION_DOWN,
                )
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                releaseKey(GameKeymapProfile.KEYCODE_MOUSE_LEFT)
                releaseKey(GameKeymapProfile.KEYCODE_MOUSE_RIGHT)
                return true
            }
            MotionEvent.ACTION_HOVER_ENTER -> {
                lastRawMouseX = event.x
                lastRawMouseY = event.y
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                lastRawMouseX = Float.NaN
                lastRawMouseY = Float.NaN
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                val dx: Float
                val dy: Float
                if (relX != 0f || relY != 0f) {
                    dx = relX; dy = relY
                } else if (isCaptured) {
                    dx = event.x; dy = event.y
                } else {
                    if (lastRawMouseX.isNaN() || lastRawMouseY.isNaN()) {
                        lastRawMouseX = event.x; lastRawMouseY = event.y
                        return true
                    }
                    dx = event.x - lastRawMouseX
                    dy = event.y - lastRawMouseY
                    lastRawMouseX = event.x
                    lastRawMouseY = event.y
                }
                if (dx != 0f || dy != 0f) applyCrosshairDelta(dx, dy)
                return true
            }
        }
        return false
    }

    /**
     * Click-hold-drag from the Crosshair center when mouse moves; auto-recenters seamlessly at
     * drag bounds, and releases the hold after 500 ms of mouse stillness.
     */
    @Synchronized
    internal fun applyCrosshairDelta(rawDx: Float, rawDy: Float) {
        if (!mouseLocked) return
        val node = crosshairNode()
        val cx = node.normX * displayWidth
        val cy = node.normY * displayHeight
        val sens = profile.aimSensitivity.coerceIn(0.25f, 4.0f)
        val dx = rawDx * sens
        val dy = rawDy * sens

        if (!touch.hasFinger(POINTER_CROSSHAIR)) {
            aimX = cx
            aimY = cy
            pressPointer(POINTER_CROSSHAIR, aimX, aimY)
        }

        val nextX = aimX + dx
        val nextY = aimY + dy
        if (nextX < aimArea.left || nextX > aimArea.right || nextY < aimArea.top || nextY > aimArea.bottom) {
            releasePointer(POINTER_CROSSHAIR)
            aimX = cx
            aimY = cy
            pressPointer(POINTER_CROSSHAIR, aimX, aimY)
            aimX = (cx + dx).coerceIn(aimArea.left, aimArea.right)
            aimY = (cy + dy).coerceIn(aimArea.top, aimArea.bottom)
            movePointer(POINTER_CROSSHAIR, aimX, aimY)
        } else {
            aimX = nextX
            aimY = nextY
            movePointer(POINTER_CROSSHAIR, aimX, aimY)
        }

        // Release the click-hold if the mouse stops moving for 500 ms
        handler.removeCallbacks(releaseAimOnIdle)
        handler.postDelayed(releaseAimOnIdle, AIM_IDLE_RELEASE_MS)
    }

    /** Computes exact unit direction vector for WASD: 0/±1 cardinal, ±0.70710678 exact 45° diagonal. */
    internal fun computeWasdUnitVector(): Pair<Float, Float> {
        val ix = (if (dDown) 1 else 0) - (if (aDown) 1 else 0)
        val iy = (if (sDown) 1 else 0) - (if (wDown) 1 else 0)
        return when {
            ix == 0 && iy == 0 -> 0f to 0f
            ix != 0 && iy != 0 -> (ix * DIAG_45) to (iy * DIAG_45)
            else -> ix.toFloat() to iy.toFloat()
        }
    }

    private fun updateWasdFinger(node: GameKeymapNode) {
        val (nx, ny) = computeWasdUnitVector()
        val gen = ++wasdGeneration
        if (nx == 0f && ny == 0f) {
            releasePointer(POINTER_WASD)
            return
        }

        val cx = node.normX * displayWidth
        val cy = node.normY * displayHeight
        val r = (node.radius * minOf(displayWidth, displayHeight)).coerceAtLeast(28f)
        val maxW = (displayWidth - 4f).coerceAtLeast(4f)
        val maxH = (displayHeight - 4f).coerceAtLeast(4f)
        val targetX = (cx + nx * r).coerceIn(4f, maxW)
        val targetY = (cy + ny * r).coerceIn(4f, maxH)

        if (!touch.hasFinger(POINTER_WASD)) {
            if (profile.gachaDragJoystick) {
                // Touch center first, then drag to circle edge in 1 ms on urgent thread (zero UI looper lag)
                pressPointer(POINTER_WASD, cx, cy)
                fastScheduler.schedule({
                    synchronized(this@GameCaptureEngine) {
                        if (wasdGeneration == gen && touch.hasFinger(POINTER_WASD)) {
                            movePointer(POINTER_WASD, targetX, targetY)
                        }
                    }
                }, GACHA_DRAG_STEP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } else {
                pressPointer(POINTER_WASD, targetX, targetY)
            }
        } else {
            movePointer(POINTER_WASD, targetX, targetY)
        }
    }

    private fun pressPointer(id: Int, x: Float, y: Float) {
        val wasEmpty = touch.count == 0
        val action = touch.down(id, x, y) ?: return
        if (wasEmpty) gestureDownTime = SystemClock.uptimeMillis()
        dispatchTouch(action)
    }

    private fun movePointer(id: Int, x: Float, y: Float) {
        val action = touch.move(id, x, y) ?: return
        dispatchTouch(action)
    }

    private fun releasePointer(id: Int) {
        val action = touch.prepareUp(id) ?: return
        dispatchTouch(action)
        touch.commitUp(id)
        if (touch.count == 0) gestureDownTime = 0L
    }

    private val scratchProps = Array(10) {
        MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }
    }
    private val scratchCoords = Array(10) {
        MotionEvent.PointerCoords().apply {
            pressure = 1.0f
            size = 1.0f
        }
    }

    private fun dispatchTouch(action: Int) {
        val count = touch.count.coerceAtMost(scratchProps.size)
        if (count == 0) return
        val now = SystemClock.uptimeMillis()
        if (gestureDownTime == 0L) gestureDownTime = now
        for (i in 0 until count) {
            val f = touch.fingerAt(i)
            val p = scratchProps[i]
            p.id = f.id
            p.toolType = MotionEvent.TOOL_TYPE_FINGER
            val c = scratchCoords[i]
            c.x = f.x
            c.y = f.y
            c.pressure = 1.0f
            c.size = 1.0f
        }
        val event = MotionEvent.obtain(
            gestureDownTime, now, action, count, scratchProps, scratchCoords,
            0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        injectTouch(event)
    }
}
