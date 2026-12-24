package moe.n4tsu.dextop.plasma

import android.graphics.PointF
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.MotionEvent
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-window AOSP `IVirtualDevice` `VirtualMouse` bridge (Android 14+ / API 34+).
 *
 * Each Plasma v2 window created on Vdex's shell-owned `IVirtualDevice` gets a real
 * kernel `VirtualMouse` bound to its `displayId`. Moving the cursor calls
 * `sendRelativeEvent`, so Android's `InputReader` -> `CursorInputMapper` ->
 * `PointerController` -> `InputDispatcher` pipeline delivers genuine hardware-mouse
 * hover (`ACTION_HOVER_ENTER`/`MOVE`/`EXIT`, Chrome Blink CSS `:hover`, tooltips,
 * cursor icons), clicks, and wheel scroll natively on that virtual display.
 */
internal class VirtualMouseBridge {
    companion object {
        private const val TAG = "VdexVirtualMouse"
    }

    private class DeviceMethods(cls: Class<*>) {
        val createVirtualMouse: Method = cls.methods.first { it.name == "createVirtualMouse" && it.parameterTypes.size == 2 }
        val createTokenFirst: Boolean = IBinder::class.java.isAssignableFrom(createVirtualMouse.parameterTypes[0])
        val sendRelativeEvent: Method = cls.methods.first { it.name == "sendRelativeEvent" && it.parameterTypes.size == 2 }
        val sendButtonEvent: Method = cls.methods.first { it.name == "sendButtonEvent" && it.parameterTypes.size == 2 }
        val sendScrollEvent: Method = cls.methods.first { it.name == "sendScrollEvent" && it.parameterTypes.size == 2 }
        val unregisterInputDevice: Method = cls.methods.first { it.name == "unregisterInputDevice" && it.parameterTypes.size == 1 }
        val getCursorPosition: Method = cls.methods.first { it.name == "getCursorPosition" && it.parameterTypes.size == 1 }
    }

    private data class Handle(
        val device: Any,
        val token: IBinder,
        val methods: DeviceMethods,
        var cursorX: Float,
        var cursorY: Float,
        var needsSync: Boolean = true,
    )

    private val lock = Any()
    private val handles = ConcurrentHashMap<Int, Handle>()
    private val methodCache = ConcurrentHashMap<Class<*>, DeviceMethods>()
    private fun deviceMethods(device: Any): DeviceMethods =
        methodCache.getOrPut(device.javaClass) { DeviceMethods(device.javaClass) }

    // Resolved reflectively once on API 34+ so numeric constants are always exact.
    private val api by lazy { resolveApi() }

    private class ReflectedApi(
        val configBuilderClass: Class<*>,
        val setInputDeviceName: Method,
        val setAssociatedDisplayId: Method,
        val buildConfig: Method,
        val relBuilderClass: Class<*>,
        val setRelX: Method,
        val setRelY: Method,
        val buildRel: Method,
        val btnBuilderClass: Class<*>,
        val setBtnCode: Method,
        val setBtnAction: Method,
        val buildBtn: Method,
        val scrollBuilderClass: Class<*>,
        val setScrollX: Method,
        val setScrollY: Method,
        val buildScroll: Method,
        val actionPress: Int,
        val actionRelease: Int,
        val btnPrimary: Int,
        val btnSecondary: Int,
        val btnTertiary: Int,
        val btnBack: Int,
        val btnForward: Int,
    )

    private fun resolveApi(): ReflectedApi? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            val cfgBuilder = Class.forName("android.hardware.input.VirtualMouseConfig\$Builder")
            val relBuilder = Class.forName("android.hardware.input.VirtualMouseRelativeEvent\$Builder")
            val btnClass = Class.forName("android.hardware.input.VirtualMouseButtonEvent")
            val btnBuilder = Class.forName("android.hardware.input.VirtualMouseButtonEvent\$Builder")
            val scrollBuilder = Class.forName("android.hardware.input.VirtualMouseScrollEvent\$Builder")
            ReflectedApi(
                configBuilderClass = cfgBuilder,
                setInputDeviceName = cfgBuilder.getMethod("setInputDeviceName", String::class.java),
                setAssociatedDisplayId = cfgBuilder.getMethod("setAssociatedDisplayId", Int::class.javaPrimitiveType),
                buildConfig = cfgBuilder.getMethod("build"),
                relBuilderClass = relBuilder,
                setRelX = relBuilder.getMethod("setRelativeX", Float::class.javaPrimitiveType),
                setRelY = relBuilder.getMethod("setRelativeY", Float::class.javaPrimitiveType),
                buildRel = relBuilder.getMethod("build"),
                btnBuilderClass = btnBuilder,
                setBtnCode = btnBuilder.getMethod("setButtonCode", Int::class.javaPrimitiveType),
                setBtnAction = btnBuilder.getMethod("setAction", Int::class.javaPrimitiveType),
                buildBtn = btnBuilder.getMethod("build"),
                scrollBuilderClass = scrollBuilder,
                setScrollX = scrollBuilder.getMethod("setXAxisMovement", Float::class.javaPrimitiveType),
                setScrollY = scrollBuilder.getMethod("setYAxisMovement", Float::class.javaPrimitiveType),
                buildScroll = scrollBuilder.getMethod("build"),
                actionPress = btnClass.getField("ACTION_BUTTON_PRESS").getInt(null),
                actionRelease = btnClass.getField("ACTION_BUTTON_RELEASE").getInt(null),
                btnPrimary = btnClass.getField("BUTTON_PRIMARY").getInt(null),
                btnSecondary = btnClass.getField("BUTTON_SECONDARY").getInt(null),
                btnTertiary = btnClass.getField("BUTTON_TERTIARY").getInt(null),
                btnBack = btnClass.getField("BUTTON_BACK").getInt(null),
                btnForward = btnClass.getField("BUTTON_FORWARD").getInt(null),
            )
        }.onFailure { Log.w(TAG, "VirtualMouse API unavailable: ${it.message}") }.getOrNull()
    }

    fun hasMouse(displayId: Int): Boolean = handles.containsKey(displayId)

    fun attach(virtualDevice: Any, displayId: Int): Boolean {
        if (displayId < 0) return false
        val a = api ?: return false
        return synchronized(lock) {
            if (handles.containsKey(displayId)) return@synchronized true
            runCatching {
                val methods = deviceMethods(virtualDevice)
                val builder = a.configBuilderClass.getConstructor().newInstance()
                a.setInputDeviceName.invoke(builder, "VdexMouse-$displayId")
                a.setAssociatedDisplayId.invoke(builder, displayId)
                val config = a.buildConfig.invoke(builder)
                val token = Binder()
                if (methods.createTokenFirst) {
                    methods.createVirtualMouse.invoke(virtualDevice, token, config)
                } else {
                    methods.createVirtualMouse.invoke(virtualDevice, config, token)
                }
                val pos = queryCursorPosition(virtualDevice, token, methods)
                handles[displayId] = Handle(
                    device = virtualDevice,
                    token = token,
                    methods = methods,
                    cursorX = pos?.x ?: 0f,
                    cursorY = pos?.y ?: 0f,
                    needsSync = pos == null,
                )
                Log.i(TAG, "Attached VirtualMouse to displayId=$displayId initial=(${pos?.x}, ${pos?.y})")
                true
            }.onFailure { err ->
                Log.w(TAG, "Failed to attach VirtualMouse to displayId=$displayId: ${err.message}")
            }.getOrDefault(false)
        }
    }

    fun markNeedsSync(displayId: Int) {
        handles[displayId]?.let { h -> synchronized(h) { h.needsSync = true } }
    }

    fun moveTo(displayId: Int, targetX: Float, targetY: Float): Boolean {
        val h = handles[displayId] ?: return false
        val a = api ?: return false
        return synchronized(h) {
            runCatching {
                if (h.needsSync) {
                    queryCursorPosition(h.device, h.token, h.methods)?.let { pos ->
                        h.cursorX = pos.x
                        h.cursorY = pos.y
                    }
                    h.needsSync = false
                }
                val dx = targetX - h.cursorX
                val dy = targetY - h.cursorY
                if (kotlin.math.abs(dx) < 0.25f && kotlin.math.abs(dy) < 0.25f) return@synchronized true
                val b = a.relBuilderClass.getConstructor().newInstance()
                a.setRelX.invoke(b, dx)
                a.setRelY.invoke(b, dy)
                val ev = a.buildRel.invoke(b)
                h.methods.sendRelativeEvent.invoke(h.device, h.token, ev)
                h.cursorX = targetX
                h.cursorY = targetY
                true
            }.onFailure {
                h.needsSync = true
            }.getOrDefault(false)
        }
    }

    fun sendButton(displayId: Int, motionActionButton: Int, pressed: Boolean): Boolean {
        val h = handles[displayId] ?: return false
        val a = api ?: return false
        val code = when (motionActionButton) {
            MotionEvent.BUTTON_PRIMARY -> a.btnPrimary
            MotionEvent.BUTTON_SECONDARY -> a.btnSecondary
            MotionEvent.BUTTON_TERTIARY -> a.btnTertiary
            MotionEvent.BUTTON_BACK -> a.btnBack
            MotionEvent.BUTTON_FORWARD -> a.btnForward
            else -> return false
        }
        return runCatching {
            val b = a.btnBuilderClass.getConstructor().newInstance()
            a.setBtnCode.invoke(b, code)
            a.setBtnAction.invoke(b, if (pressed) a.actionPress else a.actionRelease)
            val ev = a.buildBtn.invoke(b)
            h.methods.sendButtonEvent.invoke(h.device, h.token, ev)
            true
        }.getOrDefault(false)
    }

    fun sendScroll(displayId: Int, hScroll: Float, vScroll: Float): Boolean {
        val h = handles[displayId] ?: return false
        val a = api ?: return false
        return runCatching {
            val b = a.scrollBuilderClass.getConstructor().newInstance()
            a.setScrollX.invoke(b, hScroll.coerceIn(-1f, 1f))
            a.setScrollY.invoke(b, vScroll.coerceIn(-1f, 1f))
            val ev = a.buildScroll.invoke(b)
            h.methods.sendScrollEvent.invoke(h.device, h.token, ev)
            true
        }.getOrDefault(false)
    }

    fun detach(displayId: Int) {
        synchronized(lock) {
            val h = handles.remove(displayId) ?: return
            runCatching { h.methods.unregisterInputDevice.invoke(h.device, h.token) }
                .onFailure { Log.w(TAG, "unregisterInputDevice failed for displayId=$displayId: ${it.message}") }
        }
    }

    fun releaseAll() {
        synchronized(lock) {
            handles.keys.toList().forEach(::detach)
        }
    }

    private fun queryCursorPosition(device: Any, token: IBinder, methods: DeviceMethods): PointF? = runCatching {
        methods.getCursorPosition.invoke(device, token) as? PointF
    }.getOrNull()
}
