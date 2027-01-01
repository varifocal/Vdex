package moe.n4tsu.dextop.plasma

import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.core.view.WindowCompat
import moe.n4tsu.dextop.RootSuBridge

/**
 * Universal SystemUI and OEM skin chrome culling with batched root snapshots.
 *
 * Keeps `com.android.systemui` alive (never killed or frozen so WM Shell, Keyguard,
 * notifications, audio, and IME keep working) while hiding visible bars, gesture hints,
 * and OEM taskbars/edge panels reversibly across AOSP and vendor skins.
 */
internal object SystemUiCuller {

    internal data class SettingSpec(
        val id: String,
        val namespace: String,
        val key: String,
        val hideValue: String? = null,
        val oemDesktop: Boolean = false,
    )

    internal val OEM_CHROME_SPECS: List<SettingSpec> = listOf(
        SettingSpec("oem_global_task_bar", "global", "task_bar", "0"),
        SettingSpec("oem_secure_edge_enable", "secure", "edge_enable", "0"),
        SettingSpec("oem_global_nav_gesture_hint", "global", "navigation_bar_gesture_hint", "0"),
        SettingSpec("oem_global_force_fsg_nav", "global", "force_fsg_nav_bar", "1"),
        SettingSpec("oem_global_hide_gesture_line", "global", "hide_gesture_line", "1"),
        SettingSpec("oem_secure_hide_navbar_enable", "secure", "hide_navigationbar_enable", "3"),
        SettingSpec("oem_global_navbar_hide_bar", "global", "navigationbar_hide_bar_enabled", "1"),
    )

    internal val OEM_DESKTOP_SPECS: List<SettingSpec> = listOf(
        SettingSpec("oem_desk_global_desktop_mode", "global", "desktop_mode", "0", oemDesktop = true),
        SettingSpec("oem_desk_system_dex_on_screen", "system", "dex_on_screen", "0", oemDesktop = true),
        SettingSpec("oem_desk_system_miui_dkt_mode", "system", "miui_dkt_mode", "0", oemDesktop = true),
        SettingSpec("oem_desk_global_ready_for", "global", "desktop_mode_enabled", "0", oemDesktop = true),
    )

    /**
     * Builds a single POSIX shell script that dumps each needed `settings` namespace once
     * (`settings list <ns>`) instead of spawning `settings get` per key (~6x faster).
     */
    internal fun buildBatchedSnapshotScript(specs: List<SettingSpec>): String = buildString {
        val namespaces = specs.map { it.namespace }.distinct()
        for (ns in namespaces) {
            appendLine("printf '__NS__=%s\\n' '$ns'")
            appendLine("settings list $ns 2>/dev/null || true")
        }
    }

    /** Parses `settings list` sections from [buildBatchedSnapshotScript] into `[SettingSpec.id] -> value`. */
    internal fun parseBatchedSnapshotOutput(
        output: String,
        specs: List<SettingSpec>,
    ): Map<String, String> {
        val lookup = HashMap<Pair<String, String>, SettingSpec>(specs.size)
        for (spec in specs) {
            lookup[spec.namespace to spec.key] = spec
        }
        val result = LinkedHashMap<String, String>(specs.size)
        for (spec in specs) {
            result[spec.id] = ""
        }
        var currentNs = ""
        output.lineSequence().forEach { rawLine ->
            if (rawLine.startsWith("__NS__=")) {
                currentNs = rawLine.substring("__NS__=".length).trim()
                return@forEach
            }
            if (currentNs.isEmpty()) return@forEach
            val sep = rawLine.indexOf('=')
            if (sep <= 0) return@forEach
            val key = rawLine.substring(0, sep).trim()
            val spec = lookup[currentNs to key] ?: return@forEach
            val value = rawLine.substring(sep + 1).trim()
            result[spec.id] = if (value.isEmpty() || value == "null") "" else value
        }
        return result
    }

    /** Executes a single batched `su` read for all [specs]. */
    fun readSettingsBatch(specs: List<SettingSpec>, timeoutSeconds: Long = 8L): Map<String, String> {
        if (specs.isEmpty()) return emptyMap()
        val res = RootSuBridge.executeScript(buildBatchedSnapshotScript(specs), timeoutSeconds)
        return if (res.succeeded || res.output.isNotBlank()) {
            parseBatchedSnapshotOutput(res.output, specs)
        } else {
            emptyMap()
        }
    }

    /**
     * Builds shell commands to hide SystemUI status/nav chrome and any existing OEM bars.
     * Returns the script plus the set of [SettingSpec.id] values actually mutated.
     */
    internal fun buildCullScript(
        sdkInt: Int,
        snapshot: Map<String, String>,
        disengageOemDesktop: Boolean,
        isSamsung: Boolean,
    ): Pair<String, Set<String>> {
        val mutated = LinkedHashSet<String>()
        val script = buildString {
            appendLine("cmd statusbar collapse 2>/dev/null || true")
            if (sdkInt >= 30) {
                appendLine("cmd statusbar disable-for-setup true 2>/dev/null || true")
                // Stop SystemUI from rendering clock, status icons, notification icons,
                // heads-up peeks, shade expansion, QS, home, and recents while Plasma owns the display.
                appendLine(
                    "cmd statusbar send-disable-flag search home recents notification-peek " +
                        "statusbar-expansion system-icons clock notification-icons quick-settings 2>/dev/null || true",
                )
            }
            if (sdkInt >= 31) {
                appendLine("wm disable-blur true 2>/dev/null || true")
            }
            if (sdkInt <= 30) {
                appendLine("settings put global policy_control immersive.full=* 2>/dev/null || true")
            }
            for (spec in OEM_CHROME_SPECS) {
                val existing = snapshot[spec.id].orEmpty()
                val hideVal = spec.hideValue
                if (existing.isNotEmpty() && !hideVal.isNullOrEmpty() && existing != hideVal) {
                    appendLine("settings put ${spec.namespace} ${spec.key} $hideVal 2>/dev/null || true")
                    mutated.add(spec.id)
                }
            }
            if (disengageOemDesktop) {
                for (spec in OEM_DESKTOP_SPECS) {
                    val existing = snapshot[spec.id].orEmpty()
                    val hideVal = spec.hideValue
                    if (existing.isNotEmpty() && !hideVal.isNullOrEmpty() && existing != hideVal) {
                        appendLine("settings put ${spec.namespace} ${spec.key} $hideVal 2>/dev/null || true")
                        mutated.add(spec.id)
                    }
                }
                val hadDex = snapshot["oem_desk_global_desktop_mode"] == "1" ||
                    snapshot["oem_desk_system_dex_on_screen"] == "1"
                if (isSamsung || hadDex) {
                    appendLine("am broadcast -a com.samsung.android.desktopmode.action.EXIT_DESKTOP_MODE 2>/dev/null || true")
                    appendLine("am send-trim-memory com.sec.android.desktopmode.uiservice COMPLETE 2>/dev/null || true")
                }
            }
            // Flush SystemUI & OEM edge GPU caches and move idle ticks off big cores.
            // Binder priority inheritance still boosts synchronous WM Shell / TaskOrganizer calls.
            appendLine("am send-trim-memory com.android.systemui COMPLETE 2>/dev/null || true")
            if (isSamsung) {
                appendLine("am send-trim-memory com.samsung.android.app.cocktailbarservice COMPLETE 2>/dev/null || true")
            }
            appendLine(
                "for _spid in $(pidof com.android.systemui 2>/dev/null); do " +
                    "for _cg in /dev/cpuset/background/cgroup.procs /sys/fs/cgroup/cpuset/background/cgroup.procs " +
                    "/sys/fs/cgroup/background/cgroup.procs; do " +
                    "[ -w \"\$_cg\" ] && echo \"\$_spid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                    "renice -n 10 -p \"\$_spid\" 2>/dev/null || true; done || true",
            )
        }
        return script to mutated
    }

    /** Builds deterministic restore commands for everything mutated by [buildCullScript]. */
    internal fun buildRestoreScript(
        sdkInt: Int,
        snapshot: Map<String, String>,
        mutatedIds: Set<String>,
        policyControlApplied: Boolean,
        savedPolicyControl: String?,
    ): String = buildString {
        if (sdkInt >= 30) {
            appendLine("cmd statusbar send-disable-flag none 2>/dev/null || true")
            appendLine("cmd statusbar disable-for-setup false 2>/dev/null || true")
        }
        if (sdkInt >= 31 && snapshot["saved_disable_window_blurs"] != "1") {
            appendLine("wm disable-blur false 2>/dev/null || true")
        }
        if (policyControlApplied) {
            appendRestoreSetting("global", "policy_control", savedPolicyControl)
        }
        val allSpecs = OEM_CHROME_SPECS + OEM_DESKTOP_SPECS
        for (spec in allSpecs) {
            if (mutatedIds.contains(spec.id)) {
                appendRestoreSetting(spec.namespace, spec.key, snapshot[spec.id])
            }
        }
        appendLine(
            "for _spid in $(pidof com.android.systemui 2>/dev/null); do " +
                "for _cg in /dev/cpuset/foreground/cgroup.procs /sys/fs/cgroup/cpuset/foreground/cgroup.procs " +
                "/sys/fs/cgroup/foreground/cgroup.procs /dev/cpuset/top-app/cgroup.procs; do " +
                "[ -w \"\$_cg\" ] && echo \"\$_spid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                "renice -n 0 -p \"\$_spid\" 2>/dev/null || true; done || true",
        )
    }

    internal fun StringBuilder.appendRestoreSetting(namespace: String, key: String, saved: String?) {
        if (namespace !in setOf("global", "secure", "system")) return
        if (key.isEmpty() || !key.all { it.isLetterOrDigit() || it == '_' || it == '.' || it == '-' }) return
        if (saved.isNullOrBlank()) {
            appendLine("settings delete $namespace $key 2>/dev/null || true")
        } else {
            appendLine("settings put $namespace $key ${RootSuBridge.shellQuote(saved)} 2>/dev/null || true")
        }
    }

    /** Hides status and navigation bars edge-to-edge on an Activity window without killing SystemUI. */
    fun applyImmersiveChrome(window: Window) {
        runCatching {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= 30) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                window.insetsController?.let { controller ->
                    controller.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                }
            }
        }
    }

    /** Hides status and navigation bars on an attached root overlay view. */
    fun applyImmersiveChrome(view: View) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            view.windowInsetsController?.let { controller ->
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        }
    }
}
