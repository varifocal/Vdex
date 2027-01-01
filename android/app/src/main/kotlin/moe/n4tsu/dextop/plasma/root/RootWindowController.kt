package moe.n4tsu.dextop.plasma.root

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.util.Log
import moe.n4tsu.dextop.RootSuBridge
import moe.n4tsu.dextop.plasma.TaskBridge
import moe.n4tsu.dextop.plasma.TaskSnapshot
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Universal AOSP system-API window & task manager for [RootPlasmaShell].
 *
 * Drives real Android freeform tasks via `IActivityTaskManager`, `WindowContainerTransaction`,
 * `ITaskStackListener`, and `ActivityOptions` freeform bounds, with universal `am`/`cmd window`
 * fallbacks when hidden Binder signatures vary across Android releases or OEM skins.
 */
internal class RootWindowController(
    private val context: Context,
    private val displayId: Int,
    privilegedService: ((String, String) -> Any)? = null,
    private val privilegedCommand: ((Array<out String>) -> String?)? = null,
) {
    companion object {
        private const val TAG = "VdexRootWM"
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val WINDOWING_MODE_FREEFORM = 5
    }

    private val bridge: TaskBridge? = privilegedService?.let { svc ->
        TaskBridge(svc, TAG) { args -> privilegedCommand?.invoke(args) }
    }
    private val cachedSnapshots = ConcurrentHashMap<Int, TaskSnapshot>()
    private val appLabelCache = ConcurrentHashMap<String, String>()
    private val restoreBounds = ConcurrentHashMap<Int, Rect>()
    private val minimizedTasks: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())

    @Volatile
    private var taskStackListenerToken: Any? = null

    val hasBinderBridge: Boolean
        get() = bridge != null

    val hasLiveTaskStackListener: Boolean
        get() = taskStackListenerToken != null

    /** Registers an event-driven `ITaskStackListener` via Binder when available. */
    fun registerTaskListener(onChanged: () -> Unit): Boolean {
        if (taskStackListenerToken != null) return true
        val b = bridge ?: return false
        val listener = runCatching { b.registerTaskStackListener(onChanged) }.getOrNull()
        taskStackListenerToken = listener
        return listener != null
    }

    fun unregisterTaskListener() {
        val token = taskStackListenerToken ?: return
        taskStackListenerToken = null
        runCatching { bridge?.unregisterTaskStackListener(token) }
    }

    /** Launches [packageName] natively onto [displayId] in freeform bounds inside [workArea]. */
    fun launchApp(
        packageName: String,
        workArea: Rect,
        cascadeIndex: Int,
        explicitBounds: Rect? = null,
    ): Boolean {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        val bounds = explicitBounds ?: RootWorkspaceGeometry.cascadeBounds(workArea, cascadeIndex)

        val directOk = runCatching {
            val opts = buildFreeformActivityOptions(displayId, bounds)
            context.startActivity(launchIntent, opts.toBundle())
            true
        }.onFailure {
            Log.w(TAG, "direct freeform launch failed for $packageName: ${it.message}")
        }.getOrDefault(false)

        if (directOk) return true

        val component = launchIntent.component?.flattenToShortString() ?: return false
        val cmdRes = runPrivileged(
            "am", "start",
            "--display", displayId.toString(),
            "--windowingMode", WINDOWING_MODE_FREEFORM.toString(),
            "-n", component,
        )
        return cmdRes != null
    }

    /** Queries visible user tasks currently hosted on [displayId], excluding Vdex's own backdrop. */
    fun queryTasks(
        excludePackage: String = context.packageName,
        workArea: Rect? = null,
    ): List<RootPlasmaWindow> {
        val rawTasks: List<TaskSnapshot> = bridge?.let { runCatching { it.tasks(displayId) }.getOrNull() }
            ?: parseTasksFromShell(displayId)
        cachedSnapshots.clear()

        val liveIds = HashSet<Int>(rawTasks.size)
        val pm = context.packageManager
        val windows = ArrayList<RootPlasmaWindow>(rawTasks.size)

        for (task in rawTasks) {
            cachedSnapshots[task.taskId] = task
            liveIds.add(task.taskId)
            if (task.packageName == excludePackage) continue
            val label = task.label?.takeIf { it.isNotBlank() } ?: resolveAppLabel(pm, task.packageName)
            val b = task.bounds
            val isMin = minimizedTasks.contains(task.taskId)
            val isMax = workArea != null && RootWorkspaceGeometry.isEffectivelyMaximized(b, workArea)
            windows.add(
                RootPlasmaWindow(
                    taskId = task.taskId,
                    packageName = task.packageName,
                    label = label,
                    left = b.left,
                    top = b.top,
                    right = b.right,
                    bottom = b.bottom,
                    focused = task.focused && !isMin,
                    maximized = isMax,
                    minimized = isMin,
                )
            )
        }

        // Prune stale restore/minimized entries for closed tasks.
        restoreBounds.keys.retainAll(liveIds)
        minimizedTasks.retainAll(liveIds)
        return windows
    }

    fun focusTask(taskId: Int): Boolean {
        if (taskId < 0) return false
        val wasMinimized = minimizedTasks.remove(taskId)
        val b = bridge
        val snap = cachedSnapshots[taskId]
        val viaBridge = if (b != null && snap != null) {
            runCatching { b.focus(snap) }.getOrDefault(false)
        } else {
            false
        }
        val ok = viaBridge || focusViaShell(snap)
        if (wasMinimized) {
            restoreBounds[taskId]?.let { saved ->
                if (!saved.isEmpty) resizeTask(taskId, saved)
            }
        }
        return ok
    }

    private fun focusViaShell(snap: TaskSnapshot?): Boolean {
        val comp = snap?.component?.flattenToShortString()
            ?: snap?.packageName?.takeIf { it.isNotBlank() }?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToShortString()
            }
            ?: return false
        return runPrivileged(
            "am", "start",
            "--display", displayId.toString(),
            "--windowingMode", WINDOWING_MODE_FREEFORM.toString(),
            "--activity-reorder-to-front",
            "-n", comp,
        ) != null
    }

    fun resizeTask(taskId: Int, bounds: Rect): Boolean {
        if (taskId < 0 || bounds.isEmpty) return false
        val b = bridge
        val snap = cachedSnapshots[taskId]
        val viaBridge = if (b != null && snap != null) {
            runCatching { b.setBounds(snap, bounds) }.getOrDefault(false)
        } else {
            false
        }
        if (viaBridge) return true
        return runPrivileged(
            "am", "task", "resize",
            taskId.toString(),
            bounds.left.toString(),
            bounds.top.toString(),
            bounds.right.toString(),
            bounds.bottom.toString(),
        ) != null
    }

    /**
     * Applies multiple task bound updates atomically via `WindowContainerTransaction` when
     * `TaskBridge`'s organizer controller is available, or in one batched shell script otherwise.
     */
    fun applyBatchBounds(updates: List<Pair<Int, Rect>>): Boolean {
        if (updates.isEmpty()) return true
        val b = bridge
        if (b != null) {
            val paired = updates.mapNotNull { (id, rect) ->
                val snap = cachedSnapshots[id] ?: return@mapNotNull null
                snap to rect
            }
            if (paired.size == updates.size && runCatching { b.applyBatchBounds(paired) }.getOrDefault(false)) {
                return true
            }
        }

        val script = buildString {
            for ((id, r) in updates) {
                appendLine("(am task resize $id ${r.left} ${r.top} ${r.right} ${r.bottom} 2>/dev/null || true) &")
            }
            appendLine("wait")
        }
        if (RootSuBridge.isSuModeActive()) {
            return RootSuBridge.executeWmScript(script, timeoutSeconds = 6L).succeeded
        }
        return updates.all { (id, r) -> resizeTask(id, r) }
    }

    /** Toggles between maximized [workArea] and the task's remembered freeform bounds. */
    fun toggleMaximize(taskId: Int, currentBounds: Rect, workArea: Rect): Boolean {
        if (taskId < 0) return false
        minimizedTasks.remove(taskId)
        val currentlyMax = RootWorkspaceGeometry.isEffectivelyMaximized(currentBounds, workArea)
        val target = if (currentlyMax) {
            restoreBounds.remove(taskId)?.takeIf { !it.isEmpty }
                ?: RootWorkspaceGeometry.cascadeBounds(workArea, taskId % 4)
        } else {
            if (!currentBounds.isEmpty) {
                restoreBounds[taskId] = Rect(currentBounds)
            }
            Rect(workArea)
        }
        val resized = resizeTask(taskId, target)
        focusTask(taskId)
        return resized
    }

    /** Snaps [taskId] to [snapZone] while remembering pre-snap bounds for later restore. */
    fun snapTask(taskId: Int, currentBounds: Rect, workArea: Rect, snapZone: Int): Boolean {
        if (taskId < 0) return false
        val target = RootWorkspaceGeometry.snapBounds(workArea, snapZone) ?: return false
        if (!currentBounds.isEmpty && !RootWorkspaceGeometry.isEffectivelyMaximized(currentBounds, workArea)) {
            restoreBounds.putIfAbsent(taskId, Rect(currentBounds))
        }
        minimizedTasks.remove(taskId)
        val ok = resizeTask(taskId, target)
        focusTask(taskId)
        return ok
    }

    /** Tiles two windows side-by-side atomically using [applyBatchBounds]. */
    fun tileSideBySide(leftTaskId: Int, rightTaskId: Int, workArea: Rect): Boolean {
        val leftRect = RootWorkspaceGeometry.snapBounds(workArea, VdexNativeBridge.SNAP_LEFT) ?: return false
        val rightRect = RootWorkspaceGeometry.snapBounds(workArea, VdexNativeBridge.SNAP_RIGHT) ?: return false
        minimizedTasks.remove(leftTaskId)
        minimizedTasks.remove(rightTaskId)
        return applyBatchBounds(listOf(leftTaskId to leftRect, rightTaskId to rightRect))
    }

    /** Minimizes [taskId] behind the Plasma backdrop while keeping it live in the dock. */
    fun minimizeTask(taskId: Int, currentBounds: Rect): Boolean {
        if (taskId < 0) return false
        if (!currentBounds.isEmpty) {
            restoreBounds[taskId] = Rect(currentBounds)
        }
        minimizedTasks.add(taskId)
        val b = bridge
        val snap = cachedSnapshots[taskId]
        if (b != null && snap != null && runCatching { b.sendToBack(snap) }.getOrDefault(false)) {
            return true
        }
        return false
    }

    fun isMinimized(taskId: Int): Boolean = minimizedTasks.contains(taskId)

    fun savedRestoreBounds(taskId: Int): Rect? = restoreBounds[taskId]?.let(::Rect)

    fun closeTask(taskId: Int): Boolean {
        if (taskId < 0) return false
        minimizedTasks.remove(taskId)
        restoreBounds.remove(taskId)
        val b = bridge
        val snap = cachedSnapshots[taskId]
        val viaBridge = if (b != null && snap != null) {
            runCatching { b.close(snap) }.getOrDefault(false)
        } else {
            false
        }
        if (viaBridge) return true
        // Prefer `am task remove` on modern Android, falling back to `am stack remove`.
        if (runPrivileged("am", "task", "remove", taskId.toString()) != null) return true
        if (runPrivileged("am", "stack", "remove", taskId.toString()) != null) return true
        val pkg = snap?.packageName
        if (!pkg.isNullOrBlank()) {
            return runPrivileged("am", "force-stop", pkg) != null
        }
        return false
    }

    /** Clamps all open freeform windows back inside [workArea] after display rotation or resize. */
    fun clampAllToWorkArea(windows: List<RootPlasmaWindow>, workArea: Rect): Boolean {
        val updates = ArrayList<Pair<Int, Rect>>()
        for (w in windows) {
            if (w.minimized) continue
            val cur = Rect(w.left, w.top, w.right, w.bottom)
            if (cur.isEmpty) continue
            val clamped = RootWorkspaceGeometry.clampToWorkArea(cur, workArea)
            if (clamped != cur) {
                updates.add(w.taskId to clamped)
            }
        }
        return applyBatchBounds(updates)
    }

    /** Queries launchable installed apps sorted by label (off the main thread). */
    fun loadLaunchableApps(): List<RootPlasmaAppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = HashSet<String>(resolved.size)
        val out = ArrayList<RootPlasmaAppEntry>(resolved.size)
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg.substringAfterLast('.')
            out.add(RootPlasmaAppEntry(packageName = pkg, label = label))
        }
        out.sortBy { it.label.lowercase() }
        return out
    }

    private fun buildFreeformActivityOptions(targetDisplayId: Int, bounds: Rect): ActivityOptions {
        val options = ActivityOptions.makeBasic()
        options.setLaunchDisplayId(targetDisplayId)
        options.setLaunchBounds(bounds)
        runCatching {
            val setMode = ActivityOptions::class.java.getMethod(
                "setLaunchWindowingMode",
                Int::class.javaPrimitiveType,
            )
            setMode.invoke(options, WINDOWING_MODE_FREEFORM)
        }
        return options
    }

    private fun runPrivileged(vararg args: String): String? {
        privilegedCommand?.invoke(args)?.let { return it }
        if (RootSuBridge.isSuModeActive()) {
            val res = RootSuBridge.executeWm(*args, timeoutSeconds = 5L)
            if (res.succeeded) return res.output
        }
        return null
    }

    internal fun parseTasksFromShell(targetDisplayId: Int): List<TaskSnapshot> {
        val output = runPrivileged("am", "stack", "list") ?: return emptyList()
        return parseStackListOutput(output, targetDisplayId)
    }

    internal fun parseStackListOutput(output: String, targetDisplayId: Int): List<TaskSnapshot> {
        val tasks = ArrayList<TaskSnapshot>()
        var currentDisplay = -1
        val displayRegex = Regex("""displayId=(\d+)""")
        val taskRegex = Regex("""taskId=(\d+):\s+([a-zA-Z0-9_.\$]+)/[^\s]+\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
        for (line in output.lineSequence()) {
            displayRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { currentDisplay = it }
            if (currentDisplay != targetDisplayId) continue
            val m = taskRegex.find(line) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val pkg = m.groupValues[2]
            val rect = Rect(
                m.groupValues[3].toInt(),
                m.groupValues[4].toInt(),
                m.groupValues[5].toInt(),
                m.groupValues[6].toInt(),
            )
            tasks.add(
                TaskSnapshot(
                    taskId = id,
                    packageName = pkg,
                    component = null,
                    label = null,
                    bounds = rect,
                    windowingMode = WINDOWING_MODE_FREEFORM,
                    activityType = 1,
                    visible = true,
                    focused = tasks.isEmpty(),
                    token = null,
                    zIndex = tasks.size,
                    displayId = targetDisplayId,
                )
            )
        }
        return tasks
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String =
        appLabelCache.computeIfAbsent(packageName) { pkg ->
            runCatching {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
            }.getOrNull() ?: pkg.substringAfterLast('.')
        }
}
