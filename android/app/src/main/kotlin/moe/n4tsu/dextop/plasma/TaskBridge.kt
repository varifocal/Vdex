package moe.n4tsu.dextop.plasma

import android.content.ComponentName
import android.graphics.Rect
import android.os.IBinder
import android.util.Log
import rikka.shizuku.ShizukuBinderWrapper
import java.lang.reflect.Method

/** One framework task observed on the Dextop display, top-most first. */
internal data class TaskSnapshot(
    val taskId: Int,
    val packageName: String,
    val component: ComponentName?,
    val label: String?,
    val bounds: Rect,
    val windowingMode: Int,
    val activityType: Int,
    val visible: Boolean,
    val focused: Boolean,
    val token: Any?,
    val zIndex: Int,
    val displayId: Int,
)

/**
 * Framework task control used by the Dextop window manager.
 *
 * Every call goes through the privileged runtime (embedded ADB runtime or
 * Shizuku).  Methods are resolved reflectively because their signatures
 * moved between Android 11 and 16; each operation has an ordered list of
 * fallbacks so a vendor fork that removed one path still has a usable one.
 */
internal class TaskBridge(
    private val serviceProvider: (String, String) -> Any,
    private val tag: String = "DextopPlasma",
    private val commandRunner: ((Array<out String>) -> String?)? = null,
) {
    private fun runShell(vararg args: String): String? =
        commandRunner?.let { runner -> runCatching { runner(args) }.getOrNull() }
    private val atmInterface by lazy { Class.forName("android.app.IActivityTaskManager") }
    private val methodCache = HashMap<String, Method?>()
    @Volatile private var organizer: Any? = null
    @Volatile private var organizerUnavailable = false

    private fun atm(): Any = serviceProvider("activity_task", "android.app.IActivityTaskManager")

    private fun method(name: String, predicate: (Method) -> Boolean = { true }): Method? =
        synchronized(methodCache) {
            val key = name + "#" + predicate.hashCode()
            methodCache.getOrPut(key) {
                atmInterface.methods.firstOrNull { it.name == name && predicate(it) }
            }
        }

    fun tasks(displayId: Int): List<TaskSnapshot> {
        val binderTasks = runCatching {
            val service = atm()
            val getTasks = method("getTasks") {
                it.parameterTypes.contentEquals(
                    arrayOf(
                        Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                    ),
                )
            }
            val raw = if (getTasks != null) {
                getTasks.invoke(service, 64, false, false, displayId) as? List<*>
            } else {
                val alternate = method("getTasks") { it.parameterTypes.size >= 3 }
                    ?: method("getTasks") { it.parameterTypes.size == 2 }
                    ?: method("getTasks") { it.parameterTypes.size == 1 }
                    ?: error(moe.n4tsu.dextop.InlineStrings.format(moe.n4tsu.dextop.localText("uiGetTasksUnavailable0"), atmInterface.methods.filter { it.name == "getTasks" }.toList()))
                val arguments = alternate.parameterTypes.mapIndexed { index, type ->
                    when (type) {
                        Int::class.javaPrimitiveType -> if (index == 0) 64 else if (index == 3) displayId else 0
                        Boolean::class.javaPrimitiveType -> false
                        else -> error(moe.n4tsu.dextop.InlineStrings.format(moe.n4tsu.dextop.localText("uiUnsupportedGetTasksSignature0"), alternate))
                    }
                }.toTypedArray()
                alternate.invoke(service, *arguments) as? List<*>
            } ?: emptyList<Any>()
            raw.filterNotNull().mapIndexedNotNull { index, task ->
                runCatching { snapshot(task, index) }.onFailure { log("snapshot", it) }.getOrNull()
            }.filter { it.displayId == displayId }
        }.onFailure { log("tasks.binder", it) }.getOrNull()
        if (binderTasks != null) return binderTasks

        // Universal shell fallback (Android 9-16+, any OEM ROM, pure SU without Shizuku).
        val stackOut = runShell("am", "stack", "list") ?: return emptyList()
        return parseStackListTasks(stackOut, displayId)
    }

    private fun snapshot(task: Any, index: Int): TaskSnapshot {
        val base = objectField(task, "baseActivity") as? ComponentName
        val top = objectField(task, "topActivity") as? ComponentName
        val component = base ?: top
        val description = objectField(task, "taskDescription")
        val label = description?.let {
            runCatching { it.javaClass.getMethod("getLabel").invoke(it) as? String }.getOrNull()
        }
        val configuration = objectField(task, "configuration")
        val windowConfiguration = configuration?.javaClass
            ?.getDeclaredField("windowConfiguration")?.apply { isAccessible = true }
            ?.get(configuration)
        val bounds = windowConfiguration?.let {
            runCatching { Rect(it.javaClass.getMethod("getBounds").invoke(it) as Rect) }.getOrNull()
        } ?: Rect()
        val mode = windowConfiguration?.let {
            runCatching { it.javaClass.getMethod("getWindowingMode").invoke(it) as Int }.getOrNull()
        } ?: 0
        val type = windowConfiguration?.let {
            runCatching { it.javaClass.getMethod("getActivityType").invoke(it) as Int }.getOrNull()
        } ?: 0
        return TaskSnapshot(
            taskId = intField(task, "taskId"),
            packageName = component?.packageName.orEmpty(),
            component = component,
            label = label,
            bounds = bounds,
            windowingMode = mode,
            activityType = type,
            visible = booleanField(task, "isVisible") ?: true,
            focused = booleanField(task, "isFocused") ?: false,
            token = objectField(task, "token"),
            zIndex = index,
            displayId = runCatching { intField(task, "displayId") }.getOrDefault(-1),
        )
    }

    /** Raises and focuses a task, including one parked behind the desktop or minimized. */
    fun focus(task: TaskSnapshot): Boolean {
        val binderOk = runCatching {
            val service = atm()
            val raised = listOf<() -> Unit>(
                { reorder(task, toTop = true) },
                {
                    checkNotNull(method("moveTaskToFront") { it.parameterTypes.size == 5 })
                        .invoke(service, null, "com.android.shell", task.taskId, 0, null)
                },
                {
                    checkNotNull(method("startActivityFromRecents") { it.parameterTypes.size == 2 })
                        .invoke(service, task.taskId, null)
                },
            ).any { attempt -> runCatching { attempt() }.onFailure { log("focus.raise", it) }.isSuccess }
            val focused = runCatching {
                checkNotNull(method("setFocusedTask") { it.parameterTypes.size == 1 }).invoke(service, task.taskId)
                true
            }.onFailure { log("focus", it) }.getOrDefault(false)
            raised || focused
        }.getOrDefault(false)
        if (binderOk) return true
        val comp = task.component?.flattenToShortString()
        if (!comp.isNullOrBlank()) {
            if (runShell("am", "start", "--display", task.displayId.toString(), "-n", comp) != null) return true
        }
        return false
    }

    /**
     * Makes [displayId] the top-focused display, so its focused window is the one the input
     * method serves. Without this every application display keeps a focus of its own and the
     * input method stays with whichever display was touched last.
     */
    fun focusDisplay(displayId: Int): Boolean =
        runCatching {
            checkNotNull(method("focusTopTask") { it.parameterTypes.size == 1 }).invoke(atm(), displayId)
            true
        }.onFailure { log("focusDisplay", it) }.getOrDefault(false)

    fun setBounds(task: TaskSnapshot, bounds: Rect): Boolean {
        val resize = runCatching { method("resizeTask") { it.parameterTypes.size == 3 } }.getOrNull()
        val direct = runCatching {
            checkNotNull(resize).invoke(atm(), task.taskId, Rect(bounds), RESIZE_MODE_SYSTEM) as? Boolean ?: true
        }.getOrDefault(false)
        if (direct) return true
        val wctOk = runCatching {
            applyTransaction { wct, token ->
                wct.javaClass.getMethod("setBounds", tokenClass, Rect::class.java).invoke(wct, token, Rect(bounds))
            }(task)
        }.onFailure { log("setBounds", it) }.getOrDefault(false)
        if (wctOk) return true
        return runShell(
            "am", "task", "resize", task.taskId.toString(),
            bounds.left.toString(), bounds.top.toString(), bounds.right.toString(), bounds.bottom.toString(),
        ) != null
    }

    /**
     * Converts a task to a caption-less multi-window root task.  Android draws
     * its own caption only for freeform tasks, so this is what lets Dextop's
     * Breeze decoration be the only title bar.
     */
    fun setWindowingMode(task: TaskSnapshot, mode: Int): Boolean {
        val organized = runCatching {
            applyTransaction { wct, token ->
                wct.javaClass.getMethod(
                    "setWindowingMode",
                    tokenClass,
                    Int::class.javaPrimitiveType,
                ).invoke(wct, token, mode)
            }(task)
        }.getOrDefault(false)
        if (organized) return true
        val directOk = runCatching {
            checkNotNull(method("setTaskWindowingMode") { it.parameterTypes.size == 3 })
                .invoke(atm(), task.taskId, mode, false)
            true
        }.onFailure { log("setWindowingMode", it) }.getOrDefault(false)
        if (directOk) return true
        return runShell("am", "task", "set-windowing-mode", task.taskId.toString(), mode.toString()) != null
    }

    /** Moves a task behind the desktop; used for minimize and virtual desktops. */
    fun sendToBack(task: TaskSnapshot): Boolean =
        runCatching { reorder(task, toTop = false) }.onFailure { log("sendToBack", it) }.isSuccess

    fun close(task: TaskSnapshot): Boolean {
        if (task.activityType == ACTIVITY_TYPE_HOME || task.packageName == "com.android.systemui") {
            return false
        }
        val binderOk = runCatching {
            checkNotNull(method("removeTask") { it.parameterTypes.size == 1 }).invoke(atm(), task.taskId)
            true
        }.onFailure { log("close", it) }.getOrDefault(false)
        if (binderOk) return true
        if (runShell("am", "stack", "remove", task.taskId.toString()) != null) return true
        if (task.packageName.isNotBlank()) {
            return runShell("am", "force-stop", task.packageName) != null
        }
        return false
    }

    /** Moves a task (with its root task) onto another display. */
    fun moveTaskToDisplay(task: TaskSnapshot, displayId: Int): Boolean {
        val binderOk = runCatching {
            val service = atm()
            val attempts = listOf<() -> Unit>(
                { checkNotNull(method("moveRootTaskToDisplay") { it.parameterTypes.size == 2 }).invoke(service, task.taskId, displayId) },
                { checkNotNull(method("moveStackToDisplay") { it.parameterTypes.size == 2 }).invoke(service, task.taskId, displayId) },
            )
            attempts.any { attempt -> runCatching { attempt() }.onFailure { log("moveTaskToDisplay", it) }.isSuccess }
        }.getOrDefault(false)
        if (binderOk) return true
        return runShell("am", "display", "move-stack", task.taskId.toString(), displayId.toString()) != null
    }

    /** Extract only the selected leaf, never move the phone's split root. */
    fun extractToDisplay(task: TaskSnapshot, displayId: Int): Boolean = runCatching {
        check(applyTransaction { wct, token ->
            wct.javaClass.getMethod("reparent", tokenClass, tokenClass, Boolean::class.javaPrimitiveType)
                .invoke(wct, token, null, true)
            wct.javaClass.getMethod("setWindowingMode", tokenClass, Int::class.javaPrimitiveType)
                .invoke(wct, token, WINDOWING_MODE_FREEFORM)
        }(task))
        moveTaskToDisplay(task, displayId)
    }.onFailure { log("extractToDisplay", it) }.getOrDefault(false)

    val supportsOrganizer: Boolean get() = runCatching { organizerController() != null }.getOrDefault(false)

    /** Applies multiple task bound updates in one atomic WindowContainerTransaction. */
    fun applyBatchBounds(updates: List<Pair<TaskSnapshot, Rect>>): Boolean {
        if (updates.isEmpty()) return true
        val controller = organizerController()
        if (controller != null) {
            val ok = runCatching {
                val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                val setBoundsMethod = wct.javaClass.getMethod("setBounds", tokenClass, Rect::class.java)
                var count = 0
                for ((task, rect) in updates) {
                    val token = task.token ?: continue
                    setBoundsMethod.invoke(wct, token, rect)
                    count++
                }
                if (count > 0) {
                    val apply = controller.javaClass.methods.first {
                        it.name == "applyTransaction" && it.parameterTypes.size == 1
                    }
                    apply.invoke(controller, wct)
                }
                count > 0
            }.onFailure { log("applyBatchBounds", it) }.getOrDefault(false)
            if (ok) return true
        }
        return updates.all { (task, rect) -> setBounds(task, rect) }
    }

    /** Registers a lightweight oneway Binder listener for task stack changes. */
    fun registerTaskStackListener(onChanged: () -> Unit): Any? = runCatching {
        val stubClass = Class.forName("android.app.ITaskStackListener\$Stub")
        val descriptor = "android.app.ITaskStackListener"
        val binder = object : android.os.Binder() {
            override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                if (code == INTERFACE_TRANSACTION) {
                    reply?.writeString(descriptor)
                    return true
                }
                if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) {
                    onChanged()
                    return true
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        val proxy = stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder) ?: return null
        val register = checkNotNull(method("registerTaskStackListener") { it.parameterTypes.size == 1 })
        register.invoke(atm(), proxy)
        proxy
    }.onFailure { log("registerTaskStackListener", it) }.getOrNull()

    fun unregisterTaskStackListener(listener: Any?) {
        if (listener == null) return
        runCatching {
            val unregister = checkNotNull(method("unregisterTaskStackListener") { it.parameterTypes.size == 1 })
            unregister.invoke(atm(), listener)
        }.onFailure { log("unregisterTaskStackListener", it) }
    }

    private fun reorder(task: TaskSnapshot, toTop: Boolean) {
        check(
            applyTransaction { wct, token ->
                wct.javaClass.getMethod(
                    "reorder",
                    tokenClass,
                    Boolean::class.javaPrimitiveType,
                ).invoke(wct, token, toTop)
            }(task),
        ) { moe.n4tsu.dextop.localText("uiWindowContainerTransactionUnavailable") }
    }

    private fun applyTransaction(build: (Any, Any) -> Unit): (TaskSnapshot) -> Boolean = { task ->
        val token = task.token ?: error(moe.n4tsu.dextop.localText("uiTaskTokenUnavailable"))
        val controller = organizerController() ?: error(moe.n4tsu.dextop.localText("uiWindowOrganizerUnavailable"))
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        build(wct, token)
        val apply = controller.javaClass.methods.first {
            it.name == "applyTransaction" && it.parameterTypes.size == 1
        }
        apply.invoke(controller, wct)
        true
    }

    private val tokenClass: Class<*> by lazy { Class.forName("android.window.WindowContainerToken") }

    private fun organizerController(): Any? {
        organizer?.let { return it }
        if (organizerUnavailable) return null
        val binder: IBinder? = runCatching {
            val controller = checkNotNull(method("getWindowOrganizerController")).invoke(atm())
            val raw = controller.javaClass.getMethod("asBinder").invoke(controller) as IBinder
            moe.n4tsu.dextop.PrivilegedAccess.wrapBinderGlobal(raw)
        }.onFailure { log("organizer", it) }.getOrNull()
        if (binder == null) {
            organizerUnavailable = true
            return null
        }
        return runCatching {
            Class.forName("android.window.IWindowOrganizerController\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        }.onFailure {
            organizerUnavailable = true
            log("organizer proxy", it)
        }.getOrNull()?.also { organizer = it }
    }

    /** Called when the privileged runtime changes so cached proxies are rebuilt. */
    fun reset() {
        organizer = null
        organizerUnavailable = false
    }

    private fun log(operation: String, error: Throwable) {
        Log.w(tag, "task bridge $operation failed: ${error.cause?.message ?: error.message}")
    }

    companion object {
        const val WINDOWING_MODE_UNDEFINED = 0
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val WINDOWING_MODE_PINNED = 2
        const val WINDOWING_MODE_FREEFORM = 5
        const val WINDOWING_MODE_MULTI_WINDOW = 6
        const val ACTIVITY_TYPE_UNDEFINED = 0
        const val ACTIVITY_TYPE_STANDARD = 1
        const val ACTIVITY_TYPE_HOME = 2
        const val ACTIVITY_TYPE_RECENTS = 3
        const val RESIZE_MODE_SYSTEM = 0
        const val EMBEDDED_ORGANIZER_SERVICE = "dextop.window_organizer"

        private fun intField(target: Any, name: String): Int = target.javaClass.getField(name).getInt(target)

        private fun booleanField(target: Any, name: String): Boolean? =
            runCatching { target.javaClass.getField(name).getBoolean(target) }.getOrNull()

        private fun objectField(target: Any, name: String): Any? =
            runCatching { target.javaClass.getField(name).get(target) }.getOrNull()

        private val ROOT_HEADER_RE = Regex("""(?:RootTask|Stack)\s+id=(\d+).*?displayId=(\d+)""")
        private val TASK_LINE_RE = Regex("""taskId=(\d+):\s*([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\](.*)""")

        /**
         * Parses `am stack list` output across Android 9-16+ (both `Stack id=` and `RootTask id=`)
         * as a ROM-agnostic fallback when Binder hidden APIs are unavailable.
         */
        internal fun parseStackListTasks(output: String, targetDisplayId: Int): List<TaskSnapshot> {
            val results = ArrayList<TaskSnapshot>()
            var currentDisplayId = -1
            var currentMode = WINDOWING_MODE_FULLSCREEN
            var currentActivityType = ACTIVITY_TYPE_STANDARD
            var z = 0
            for (rawLine in output.lineSequence()) {
                val line = rawLine.trim()
                val header = ROOT_HEADER_RE.find(line)
                if (header != null) {
                    currentDisplayId = header.groupValues[2].toIntOrNull() ?: -1
                    currentMode = WINDOWING_MODE_FULLSCREEN
                    currentActivityType = ACTIVITY_TYPE_STANDARD
                    continue
                }
                if (currentDisplayId != targetDisplayId) continue
                if (line.startsWith("configuration=")) {
                    currentMode = when {
                        line.contains("mWindowingMode=freeform") -> WINDOWING_MODE_FREEFORM
                        line.contains("mWindowingMode=multi-window") -> WINDOWING_MODE_MULTI_WINDOW
                        line.contains("mWindowingMode=pinned") -> WINDOWING_MODE_PINNED
                        else -> WINDOWING_MODE_FULLSCREEN
                    }
                    currentActivityType = when {
                        line.contains("mActivityType=home") -> ACTIVITY_TYPE_HOME
                        line.contains("mActivityType=recents") -> ACTIVITY_TYPE_RECENTS
                        line.contains("mActivityType=undefined") -> ACTIVITY_TYPE_UNDEFINED
                        else -> ACTIVITY_TYPE_STANDARD
                    }
                    continue
                }
                val taskMatch = TASK_LINE_RE.find(line) ?: continue
                val taskId = taskMatch.groupValues[1].toIntOrNull() ?: continue
                val compStr = taskMatch.groupValues[2]
                val comp = runCatching { ComponentName.unflattenFromString(compStr) }.getOrNull()
                val pkg = comp?.packageName?.takeIf { it.isNotBlank() } ?: compStr.substringBefore('/')
                val bounds = Rect(
                    taskMatch.groupValues[3].toIntOrNull() ?: 0,
                    taskMatch.groupValues[4].toIntOrNull() ?: 0,
                    taskMatch.groupValues[5].toIntOrNull() ?: 0,
                    taskMatch.groupValues[6].toIntOrNull() ?: 0,
                )
                val tail = taskMatch.groupValues[7]
                val visible = !tail.contains("visible=false")
                val mode = when {
                    tail.contains("freeform") -> WINDOWING_MODE_FREEFORM
                    tail.contains("multi-window") -> WINDOWING_MODE_MULTI_WINDOW
                    else -> currentMode
                }
                val activityType = if (tail.contains("home")) ACTIVITY_TYPE_HOME else currentActivityType
                results.add(
                    TaskSnapshot(
                        taskId = taskId,
                        packageName = pkg,
                        component = comp,
                        label = null,
                        bounds = bounds,
                        windowingMode = mode,
                        activityType = activityType,
                        visible = visible,
                        focused = z == 0 && visible,
                        token = null,
                        zIndex = z++,
                        displayId = targetDisplayId,
                    ),
                )
            }
            return results
        }
    }
}
