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
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct AOSP system-API window & task controller for [RootPlasmaShell].
 *
 * Launches apps natively onto the target hardware display in freeform windowing mode
 * (zero outer VirtualDisplay, zero SurfaceView/TextureView mirroring) and manages
 * task focus, bounds, maximize, and close off the main thread.
 */
internal class RootWindowController(
    private val context: Context,
    private val displayId: Int,
    privilegedService: ((String, String) -> Any)? = null,
    private val privilegedCommand: ((Array<out String>) -> String?)? = null,
) {
    companion object {
        private const val TAG = "VdexRootWM"
        private const val WINDOWING_MODE_FREEFORM = 5
    }

    private val bridge: TaskBridge? = privilegedService?.let { svc ->
        TaskBridge(svc, TAG) { args -> privilegedCommand?.invoke(args) }
    }
    private val cachedSnapshots = ConcurrentHashMap<Int, TaskSnapshot>()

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
    fun queryTasks(excludePackage: String = context.packageName): List<RootPlasmaWindow> {
        val rawTasks: List<TaskSnapshot> = bridge?.let { runCatching { it.tasks(displayId) }.getOrNull() }
            ?: parseTasksFromShell(displayId)
        cachedSnapshots.clear()
        if (rawTasks.isEmpty()) return emptyList()

        val pm = context.packageManager
        val windows = ArrayList<RootPlasmaWindow>(rawTasks.size)
        for (task in rawTasks) {
            cachedSnapshots[task.taskId] = task
            if (task.packageName == excludePackage) continue
            val label = task.label?.takeIf { it.isNotBlank() } ?: resolveAppLabel(pm, task.packageName)
            val b = task.bounds
            windows.add(
                RootPlasmaWindow(
                    taskId = task.taskId,
                    packageName = task.packageName,
                    label = label,
                    left = b.left,
                    top = b.top,
                    right = b.right,
                    bottom = b.bottom,
                    focused = task.focused,
                )
            )
        }
        return windows
    }

    fun focusTask(taskId: Int): Boolean {
        if (taskId < 0) return false
        val b = bridge
        val snap = cachedSnapshots[taskId]
        val viaBridge = if (b != null && snap != null) {
            runCatching { b.focus(snap) }.getOrDefault(false)
        } else {
            false
        }
        if (viaBridge) return true
        return runPrivileged("am", "task", "focus", taskId.toString()) != null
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

    fun closeTask(taskId: Int): Boolean {
        if (taskId < 0) return false
        val b = bridge
        val snap = cachedSnapshots[taskId]
        val viaBridge = if (b != null && snap != null) {
            runCatching { b.close(snap) }.getOrDefault(false)
        } else {
            false
        }
        if (viaBridge) return true
        return runPrivileged("am", "task", "remove", taskId.toString()) != null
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
            val res = RootSuBridge.execute(*args, timeoutSeconds = 5L)
            if (res.succeeded) return res.output
        }
        return null
    }

    private fun parseTasksFromShell(targetDisplayId: Int): List<TaskSnapshot> {
        val output = runPrivileged("am", "stack", "list") ?: return emptyList()
        val tasks = ArrayList<TaskSnapshot>()
        var currentDisplay = -1
        val displayRegex = Regex("""displayId=(\d+)""")
        val taskRegex = Regex("""taskId=(\d+):\s+([a-zA-Z0-9_.\$]+)/[^\s]+\s+bounds=\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")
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

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String = runCatching {
        val appInfo = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
    }.getOrNull() ?: packageName.substringAfterLast('.')
}
