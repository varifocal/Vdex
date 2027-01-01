package moe.n4tsu.dextop

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display
import moe.n4tsu.dextop.plasma.SystemUiCuller
import moe.n4tsu.dextop.plasma.SystemUiCuller.SettingSpec
import moe.n4tsu.dextop.plasma.SystemUiCuller.appendRestoreSetting
import java.io.File

/**
 * Standalone root-only single-app Hyper Game Mode.
 *
 * Completely independent of desktop sessions (BookShell / RootPlasmaShell):
 * stops Vdex overlays, culls SystemUI chrome/blur, enables total-silence DND to
 * block calls and heads-up popups, stops Play Store and non-essential user apps
 * while keeping Google Sign-In, audio, networking, and active IME alive, frees
 * RAM caches, boosts CPU/GPU/refresh/game-mode clocks, and launches one target
 * app fullscreen on Display 0. Exit is exclusively via `vdex_panicd` (3x
 * Power + VolUp + VolDown), which closes the app and restores the entire device.
 */
internal object HyperGameModeController {
    private const val TAG = "VdexHyperGame"
    private const val PREFS = "vdex_hyper_game_state"
    private const val ACTIVE_MARKER = "/data/adb/vdex/hyper_game.active"

    private const val KEY_ACTIVE = "active"
    private const val KEY_TARGET_PKG = "target_pkg"
    private const val KEY_MUTATED_OEM_KEYS = "mutated_oem_keys"
    private const val KEY_SAVED_CPU_GOVS = "saved_cpu_govs"
    private const val KEY_SAVED_GPU_STATE = "saved_gpu_state"
    private const val KEY_DEMOTED_HOME_PKG = "demoted_home_pkg"
    private const val KEY_POLICY_CONTROL_APPLIED = "policy_control_applied"

    /** Packages required for Google Sign-In, OAuth, WebView, and Play Games auth. */
    internal val ESSENTIAL_AUTH_AND_WEB_PACKAGES: Set<String> = setOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.gsf.login",
        "com.google.android.play.games",
        "com.google.android.webview",
        "com.android.webview",
    )

    /** Store / background-heavy packages explicitly stopped and restricted during gaming. */
    internal val EXPLICIT_STOP_PACKAGES: Set<String> = setOf(
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.sec.android.app.gamehome",
        "com.samsung.android.game.gamehome",
        "com.samsung.android.game.gametools",
    )

    private val CORE_SPECS: List<SettingSpec> = listOf(
        SettingSpec("saved_zen_mode", "global", "zen_mode"),
        SettingSpec("saved_heads_up", "global", "heads_up_notifications_enabled"),
        SettingSpec("saved_immersive_confirm", "secure", "immersive_mode_confirmations"),
        SettingSpec("saved_win_anim_scale", "global", "window_animation_scale"),
        SettingSpec("saved_trans_anim_scale", "global", "transition_animation_scale"),
        SettingSpec("saved_min_refresh_rate", "system", "min_refresh_rate"),
        SettingSpec("saved_peak_refresh_rate", "system", "peak_refresh_rate"),
        SettingSpec("saved_monitor_phantom_procs", "global", "settings_enable_monitor_phantom_procs"),
        SettingSpec("saved_disable_window_blurs", "global", "disable_window_blurs"),
        SettingSpec("saved_policy_control", "global", "policy_control"),
        SettingSpec("saved_show_touches", "system", "show_touches"),
        SettingSpec("saved_pointer_location", "system", "pointer_location"),
    )

    private val ALL_SPECS: List<SettingSpec> =
        CORE_SPECS + SystemUiCuller.OEM_CHROME_SPECS + SystemUiCuller.OEM_DESKTOP_SPECS

    internal data class LaunchableApp(
        val packageName: String,
        val label: String,
        val component: ComponentName,
        val isGame: Boolean,
        val icon: Drawable?,
    )

    internal data class LaunchResult(
        val ok: Boolean,
        val message: String,
    )

    /** Lists launchable apps with games sorted first, excluding Vdex itself. */
    fun loadLaunchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val selfPkg = context.packageName
        return runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .asSequence()
                .filter { it.activityInfo != null && it.activityInfo.packageName != selfPkg }
                .distinctBy { it.activityInfo.packageName }
                .map { ri ->
                    val ai = ri.activityInfo
                    val appInfo = ai.applicationInfo
                    val isGame = (appInfo.category == ApplicationInfo.CATEGORY_GAME) ||
                        @Suppress("DEPRECATION")
                        ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0)
                    LaunchableApp(
                        packageName = ai.packageName,
                        label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(ai.packageName),
                        component = ComponentName(ai.packageName, ai.name),
                        isGame = isGame,
                        icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                    )
                }
                .sortedWith(compareByDescending<LaunchableApp> { it.isGame }.thenBy { it.label.lowercase() })
                .toList()
        }.getOrDefault(emptyList())
    }

    /**
     * Computes which third-party packages should be force-stopped, protecting the target app,
     * Vdex itself, Google Sign-In/Auth/Play Games/WebView, active IME, and Home launcher.
     */
    internal fun computePackagesToStop(
        thirdPartyPackages: Collection<String>,
        targetPackage: String,
        selfPackage: String,
        homePackage: String?,
        activeImePackage: String?,
    ): List<String> {
        val protectedPkgs = HashSet<String>(ESSENTIAL_AUTH_AND_WEB_PACKAGES).apply {
            add(targetPackage)
            add(selfPackage)
            if (!homePackage.isNullOrBlank()) add(homePackage)
            if (!activeImePackage.isNullOrBlank()) add(activeImePackage)
        }
        val toStop = LinkedHashSet<String>()
        for (pkg in EXPLICIT_STOP_PACKAGES) {
            if (pkg !in protectedPkgs && isValidPackageName(pkg)) {
                toStop.add(pkg)
            }
        }
        for (pkg in thirdPartyPackages) {
            val clean = pkg.trim()
            if (clean.isNotEmpty() && clean !in protectedPkgs && isValidPackageName(clean)) {
                toStop.add(clean)
            }
        }
        return toStop.toList()
    }

    /**
     * Engages Hyper Game Mode for [targetPackage] / [component]. Must be called off the main thread.
     * Refuses to proceed unless `vdex_panicd` is armed and verified alive so exit is guaranteed.
     */
    fun engage(context: Context, targetPackage: String, component: ComponentName): LaunchResult {
        val appCtx = context.applicationContext
        if (!RootSuBridge.isSuModeActive()) {
            return LaunchResult(false, "Enable Root (SU) mode in Home first.")
        }
        if (!isValidPackageName(targetPackage)) {
            return LaunchResult(false, "Invalid package name.")
        }

        // 1. Stop any running Vdex desktop session so zero Vdex overlays exist.
        if (MirrorService.isActive()) {
            MirrorService.stopActive()
            runCatching { Thread.sleep(350L) }
        }

        // 2. Snapshot settings + CPU/GPU governors + third-party packages.
        val snapshot = SystemUiCuller.readSettingsBatch(ALL_SPECS, timeoutSeconds = 10L)
        if (snapshot.isEmpty()) {
            return LaunchResult(false, "Failed to read baseline system settings via root.")
        }
        val hwSnapshot = readHardwareAndPackageSnapshot()
        val homePkg = resolveDefaultHomePackage(appCtx)
        val activeImePkg = resolveActiveImePackage(appCtx)
        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val maxHz = detectMaxPanelHz(appCtx)

        val (_, mutatedOem) = SystemUiCuller.buildCullScript(
            sdkInt = Build.VERSION.SDK_INT,
            snapshot = snapshot,
            disengageOemDesktop = true,
            isSamsung = isSamsung,
        )

        val packagesToStop = computePackagesToStop(
            thirdPartyPackages = hwSnapshot.thirdPartyPackages,
            targetPackage = targetPackage,
            selfPackage = appCtx.packageName,
            homePackage = homePkg,
            activeImePackage = activeImePkg,
        )

        // 3. Build deterministic restore script & persist state BEFORE mutating anything.
        val restoreScript = buildRestoreScript(
            sdkInt = Build.VERSION.SDK_INT,
            targetPackage = targetPackage,
            snapshot = snapshot,
            mutatedOemIds = mutatedOem,
            savedCpuGovs = hwSnapshot.cpuGovernors,
            savedGpuNodes = hwSnapshot.gpuNodes,
            demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
            policyControlApplied = Build.VERSION.SDK_INT <= 30,
        )

        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        savePrefsSnapshot(
            prefs = prefs,
            targetPackage = targetPackage,
            snapshot = snapshot,
            mutatedOem = mutatedOem,
            cpuGovs = hwSnapshot.cpuGovernors,
            gpuNodes = hwSnapshot.gpuNodes,
            demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
        )

        // 4. Arm vdex_panicd FIRST and verify it is alive before hiding any UI!
        PanicDaemonController.arm(appCtx, restoreScript)
        if (!verifyPanicDaemonAlive()) {
            prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
            return LaunchResult(
                false,
                "Refused to start: 3-button exit daemon (vdex_panicd) did not start cleanly.",
            )
        }

        // 5. Apply full culling, RAM reclamation, performance tuning, and launch game fullscreen.
        val engageScript = buildEngageScript(
            sdkInt = Build.VERSION.SDK_INT,
            targetPackage = targetPackage,
            componentShort = component.flattenToShortString(),
            snapshot = snapshot,
            isSamsung = isSamsung,
            maxHz = maxHz,
            homePackage = homePkg?.takeIf { it != appCtx.packageName },
            packagesToStop = packagesToStop,
            cpuGovernors = hwSnapshot.cpuGovernors,
            gpuNodes = hwSnapshot.gpuNodes,
        )

        val res = RootSuBridge.executeScript(engageScript, timeoutSeconds = 25L)
        if (!res.succeeded) {
            Log.w(TAG, "engage script returned rc=${res.exitCode} err=${res.error}")
        }
        OperationLog.i(
            appCtx,
            TAG,
            "Hyper Game Mode active pkg=$targetPackage stopped=${packagesToStop.size} maxHz=$maxHz",
        )
        return LaunchResult(
            true,
            "Hyper Game Mode active. Press Power + Vol Up + Vol Down 3x to exit.",
        )
    }

    /** Restores device state if Hyper Game Mode was interrupted (e.g. unexpected reboot). */
    fun recoverIfDirty(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        if (!RootSuBridge.isSuModeActive()) return

        Thread({
            runCatching {
                val markerExists = RootSuBridge.executeScript(
                    "[ -f $ACTIVE_MARKER ] && echo PRESENT || echo ABSENT",
                    timeoutSeconds = 4L,
                ).output.contains("PRESENT")
                if (!markerExists) {
                    prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
                    return@runCatching
                }
                val snapshot = LinkedHashMap<String, String>(ALL_SPECS.size)
                for (spec in ALL_SPECS) {
                    snapshot[spec.id] = prefs.getString(spec.id, "").orEmpty()
                }
                val targetPkg = prefs.getString(KEY_TARGET_PKG, "").orEmpty()
                val mutated = prefs.getStringSet(KEY_MUTATED_OEM_KEYS, emptySet()) ?: emptySet()
                val cpuGovs = decodeKeyValueMap(prefs.getString(KEY_SAVED_CPU_GOVS, "").orEmpty())
                val gpuNodes = decodeGpuMap(prefs.getString(KEY_SAVED_GPU_STATE, "").orEmpty())
                val demotedHome = prefs.getString(KEY_DEMOTED_HOME_PKG, "").orEmpty().ifBlank { null }
                val restoreScript = buildRestoreScript(
                    sdkInt = Build.VERSION.SDK_INT,
                    targetPackage = targetPkg,
                    snapshot = snapshot,
                    mutatedOemIds = mutated,
                    savedCpuGovs = cpuGovs,
                    savedGpuNodes = gpuNodes,
                    demotedHomePkg = demotedHome,
                    policyControlApplied = prefs.getBoolean(KEY_POLICY_CONTROL_APPLIED, false),
                )
                RootSuBridge.executeScript(restoreScript, timeoutSeconds = 15L)
                PanicDaemonController.disarm()
                prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
                Log.i(TAG, "Recovered dirty Hyper Game Mode state cleanly")
            }.onFailure {
                Log.w(TAG, "recoverIfDirty failed: ${it.message}")
            }
        }, "VdexHyperGameRecover").apply { isDaemon = true }.start()
    }

    internal data class GpuNodeState(
        val dir: String,
        val governor: String,
        val minFreq: String,
        val maxFreq: String,
        val supportsPerformanceGov: Boolean,
    )

    private data class HardwareSnapshot(
        val thirdPartyPackages: List<String>,
        val cpuGovernors: Map<String, String>,
        val gpuNodes: List<GpuNodeState>,
    )

    private fun readHardwareAndPackageSnapshot(): HardwareSnapshot {
        val probeScript = """
            printf '__PKGS__\n'
            pm list packages -3 2>/dev/null || true
            printf '__CPU__\n'
            for p in /sys/devices/system/cpu/cpufreq/policy*; do
              [ -f "${'$'}p/scaling_governor" ] || continue
              cur=${'$'}(cat "${'$'}p/scaling_governor" 2>/dev/null || true)
              avail=${'$'}(cat "${'$'}p/scaling_available_governors" 2>/dev/null || true)
              case " ${'$'}avail " in *" performance "*) printf '%s=%s\n' "${'$'}p" "${'$'}cur" ;; esac
            done
            printf '__GPU__\n'
            for g in /sys/class/kgsl/kgsl-3d0/devfreq /sys/class/misc/mali0/device/devfreq/* /sys/devices/platform/*.gpu/devfreq/* /sys/class/devfreq/*gpu*; do
              [ -d "${'$'}g" ] || continue
              [ -f "${'$'}g/min_freq" ] || [ -f "${'$'}g/governor" ] || continue
              gov=${'$'}(cat "${'$'}g/governor" 2>/dev/null || true)
              avail=${'$'}(cat "${'$'}g/available_governors" 2>/dev/null || true)
              minf=${'$'}(cat "${'$'}g/min_freq" 2>/dev/null || true)
              maxf=${'$'}(cat "${'$'}g/max_freq" 2>/dev/null || true)
              perf=0
              case " ${'$'}avail " in *" performance "*) perf=1 ;; esac
              printf '%s|%s|%s|%s|%s\n' "${'$'}g" "${'$'}gov" "${'$'}minf" "${'$'}maxf" "${'$'}perf"
            done
        """.trimIndent()
        val out = RootSuBridge.executeScript(probeScript, timeoutSeconds = 8L).output
        val pkgs = ArrayList<String>()
        val cpus = LinkedHashMap<String, String>()
        val gpus = ArrayList<GpuNodeState>()
        var section = ""
        out.lineSequence().forEach { raw ->
            val line = raw.trim()
            when (line) {
                "__PKGS__", "__CPU__", "__GPU__" -> {
                    section = line
                    return@forEach
                }
            }
            if (line.isEmpty()) return@forEach
            when (section) {
                "__PKGS__" -> {
                    val pkg = line.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) pkgs.add(pkg)
                }
                "__CPU__" -> {
                    val eq = line.indexOf('=')
                    if (eq > 0) {
                        val path = line.substring(0, eq).trim()
                        val gov = line.substring(eq + 1).trim()
                        if (path.startsWith("/sys/") && gov.isNotEmpty()) cpus[path] = gov
                    }
                }
                "__GPU__" -> {
                    val parts = line.split('|')
                    if (parts.size >= 5 && parts[0].startsWith("/sys/")) {
                        gpus.add(
                            GpuNodeState(
                                dir = parts[0],
                                governor = parts[1],
                                minFreq = parts[2],
                                maxFreq = parts[3],
                                supportsPerformanceGov = parts[4] == "1",
                            ),
                        )
                    }
                }
            }
        }
        return HardwareSnapshot(pkgs, cpus, gpus)
    }

    internal fun buildEngageScript(
        sdkInt: Int,
        targetPackage: String,
        componentShort: String,
        snapshot: Map<String, String>,
        isSamsung: Boolean,
        maxHz: Int,
        homePackage: String?,
        packagesToStop: List<String>,
        cpuGovernors: Map<String, String>,
        gpuNodes: List<GpuNodeState>,
    ): String = buildString {
        val qTarget = RootSuBridge.shellQuote(targetPackage)
        val qComp = RootSuBridge.shellQuote(componentShort)

        appendLine("mkdir -p /data/adb/vdex && touch $ACTIVE_MARKER && chmod 600 $ACTIVE_MARKER")

        // 1. Block calls, rings, and heads-up popups via Total Silence DND.
        appendLine("cmd notification set_dnd none 2>/dev/null || true")
        appendLine("settings put global zen_mode 2 2>/dev/null || true")
        appendLine("settings put global heads_up_notifications_enabled 0 2>/dev/null || true")
        appendLine("settings put secure immersive_mode_confirmations confirmed 2>/dev/null || true")

        // 2. Cull all SystemUI bars, navigation buttons (including back/home/recents), blur, and OEM chrome.
        val (cullScript, _) = SystemUiCuller.buildCullScript(
            sdkInt = sdkInt,
            snapshot = snapshot,
            disengageOemDesktop = true,
            isSamsung = isSamsung,
        )
        append(cullScript)
        if (sdkInt >= 30) {
            appendLine(
                "cmd statusbar send-disable-flag back home recents search notification-peek " +
                    "statusbar-expansion system-icons clock notification-icons quick-settings 2>/dev/null || true",
            )
        }
        if (sdkInt >= 31) {
            appendLine("settings put global disable_window_blurs 1 2>/dev/null || true")
        }
        if (isSamsung) {
            appendLine("settings put global desktop_windowing_force_hide_taskbar 1 2>/dev/null || true")
        }

        // Touch-only visual hygiene (never draw pointer/touch debug overlays).
        appendLine("settings put system show_touches 0 2>/dev/null || true")
        appendLine("settings put system pointer_location 0 2>/dev/null || true")

        // Trim and demote OEM Home launcher without killing it so restore stays instant.
        if (!homePackage.isNullOrBlank()) {
            val qHome = RootSuBridge.shellQuote(homePackage)
            appendLine("am send-trim-memory $qHome COMPLETE 2>/dev/null || true")
            appendLine(
                "for _hpid in $(pidof $qHome 2>/dev/null); do " +
                    "for _cg in /dev/cpuset/background/cgroup.procs /sys/fs/cgroup/cpuset/background/cgroup.procs " +
                    "/sys/fs/cgroup/background/cgroup.procs; do " +
                    "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                    "renice -n 10 -p \"\$_hpid\" 2>/dev/null || true; done || true",
            )
        }

        // 3. Stop Play Store + non-essential user apps and prevent Play Store background wakeups.
        for (pkg in packagesToStop) {
            val qPkg = RootSuBridge.shellQuote(pkg)
            appendLine("am force-stop $qPkg 2>/dev/null || true")
        }
        if ("com.android.vending" in packagesToStop) {
            appendLine("cmd appops set com.android.vending RUN_IN_BACKGROUND ignore 2>/dev/null || true")
        }
        appendLine("am kill-all 2>/dev/null || true")
        appendLine("sync 2>/dev/null || true")
        appendLine("echo 3 > /proc/sys/vm/drop_caches 2>/dev/null || true")

        // 4. Fullest performance tuning (reversible).
        appendLine("settings put global window_animation_scale 0 2>/dev/null || true")
        appendLine("settings put global transition_animation_scale 0 2>/dev/null || true")
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled true 2>/dev/null || true")
        }
        if (sdkInt >= 31) {
            appendLine("cmd game mode performance $qTarget 2>/dev/null || true")
            appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
            appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
            appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
        }
        if (maxHz > 60) {
            appendLine("settings put system min_refresh_rate $maxHz 2>/dev/null || true")
            appendLine("settings put system peak_refresh_rate $maxHz 2>/dev/null || true")
        }
        for (policyDir in cpuGovernors.keys) {
            val qGov = RootSuBridge.shellQuote("$policyDir/scaling_governor")
            appendLine("echo performance > $qGov 2>/dev/null || true")
        }
        for (gpu in gpuNodes) {
            if (gpu.supportsPerformanceGov) {
                val qGov = RootSuBridge.shellQuote("${gpu.dir}/governor")
                appendLine("echo performance > $qGov 2>/dev/null || true")
            }
            if (gpu.maxFreq.isNotEmpty() && gpu.maxFreq.all(Char::isDigit)) {
                val qMin = RootSuBridge.shellQuote("${gpu.dir}/min_freq")
                appendLine("echo ${gpu.maxFreq} > $qMin 2>/dev/null || true")
            }
        }

        // 5. Launch the single target app fullscreen on Display 0 and pin its process to top-app.
        appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
        appendLine(
            "am start --user current --display 0 --windowingMode 1 " +
                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                "-n $qComp 2>/dev/null || monkey -p $qTarget -c android.intent.category.LAUNCHER 1 2>/dev/null || true",
        )
        // Pin the launched game PID to top-app cpuset, high scheduler priority, and LMKD protection.
        appendLine(
            "(i=0; while [ \"\$i\" -lt 25 ]; do " +
                "_gpid=\$(pidof $qTarget 2>/dev/null | awk '{print \$1}'); " +
                "if [ -n \"\$_gpid\" ]; then " +
                "for _cg in /dev/cpuset/top-app/cgroup.procs /sys/fs/cgroup/cpuset/top-app/cgroup.procs /sys/fs/cgroup/top-app/cgroup.procs; do " +
                "[ -w \"\$_cg\" ] && echo \"\$_gpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                "renice -n -15 -p \"\$_gpid\" 2>/dev/null || true; " +
                "ionice -c 1 -n 0 -p \"\$_gpid\" 2>/dev/null || true; " +
                "echo -500 > \"/proc/\$_gpid/oom_score_adj\" 2>/dev/null || true; " +
                "break; fi; sleep 0.2; i=\$((i+1)); done) >/dev/null 2>&1 &",
        )
    }

    /**
     * Builds the complete atomic restore script executed by `vdex_panicd` on 3x(Power+VolUp+VolDown).
     * Closes the launched game and restores every single modified setting, governor, and UI element.
     */
    internal fun buildRestoreScript(
        sdkInt: Int,
        targetPackage: String,
        snapshot: Map<String, String>,
        mutatedOemIds: Set<String>,
        savedCpuGovs: Map<String, String>,
        savedGpuNodes: List<GpuNodeState>,
        demotedHomePkg: String?,
        policyControlApplied: Boolean,
    ): String = buildString {
        // 1. Close the single game app immediately.
        if (targetPackage.isNotBlank() && isValidPackageName(targetPackage)) {
            val qTarget = RootSuBridge.shellQuote(targetPackage)
            appendLine("am force-stop $qTarget 2>/dev/null || true")
            if (sdkInt >= 31) {
                appendLine("cmd game reset $qTarget 2>/dev/null || true")
            }
        }

        // 2. Restore power, CPU governors, GPU devfreq, and Play Store background permission.
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled false 2>/dev/null || true")
        }
        for ((policyDir, gov) in savedCpuGovs) {
            if (gov.isNotBlank()) {
                val qGovFile = RootSuBridge.shellQuote("$policyDir/scaling_governor")
                appendLine("echo ${RootSuBridge.shellQuote(gov)} > $qGovFile 2>/dev/null || true")
            }
        }
        for (gpu in savedGpuNodes) {
            if (gpu.minFreq.isNotEmpty() && gpu.minFreq.all(Char::isDigit)) {
                val qMin = RootSuBridge.shellQuote("${gpu.dir}/min_freq")
                appendLine("echo ${gpu.minFreq} > $qMin 2>/dev/null || true")
            }
            if (gpu.governor.isNotBlank()) {
                val qGov = RootSuBridge.shellQuote("${gpu.dir}/governor")
                appendLine("echo ${RootSuBridge.shellQuote(gpu.governor)} > $qGov 2>/dev/null || true")
            }
        }
        appendLine("cmd appops set com.android.vending RUN_IN_BACKGROUND allow 2>/dev/null || true")

        // 3. Restore DND / calls / notifications.
        val savedZen = snapshot["saved_zen_mode"].orEmpty()
        if (savedZen.isBlank() || savedZen == "0") {
            appendLine("cmd notification set_dnd off 2>/dev/null || true")
        }
        appendRestoreSetting("global", "zen_mode", savedZen.ifBlank { "0" })
        appendRestoreSetting("global", "heads_up_notifications_enabled", snapshot["saved_heads_up"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("secure", "immersive_mode_confirmations", snapshot["saved_immersive_confirm"])

        // 4. Restore SystemUI chrome, blur, OEM keys, and SystemUI + Home foreground cgroups.
        append(
            SystemUiCuller.buildRestoreScript(
                sdkInt = sdkInt,
                snapshot = snapshot,
                mutatedIds = mutatedOemIds,
                policyControlApplied = policyControlApplied,
                savedPolicyControl = snapshot["saved_policy_control"],
            ),
        )
        appendLine("settings put global desktop_windowing_force_hide_taskbar 0 2>/dev/null || true")
        if (!demotedHomePkg.isNullOrBlank()) {
            val qHome = RootSuBridge.shellQuote(demotedHomePkg)
            appendLine(
                "for _hpid in $(pidof $qHome 2>/dev/null); do " +
                    "for _cg in /dev/cpuset/foreground/cgroup.procs /sys/fs/cgroup/cpuset/foreground/cgroup.procs " +
                    "/sys/fs/cgroup/foreground/cgroup.procs /dev/cpuset/top-app/cgroup.procs; do " +
                    "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                    "renice -n 0 -p \"\$_hpid\" 2>/dev/null || true; done || true",
            )
        }

        // 5. Restore animations, refresh rates, device_config, and touch debug settings.
        appendRestoreSetting("global", "window_animation_scale", snapshot["saved_win_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("global", "transition_animation_scale", snapshot["saved_trans_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("system", "min_refresh_rate", snapshot["saved_min_refresh_rate"])
        appendRestoreSetting("system", "peak_refresh_rate", snapshot["saved_peak_refresh_rate"])
        appendRestoreSetting("system", "show_touches", snapshot["saved_show_touches"])
        appendRestoreSetting("system", "pointer_location", snapshot["saved_pointer_location"])
        if (sdkInt >= 31) {
            appendLine("device_config set_sync_disabled_for_tests none 2>/dev/null || true")
            appendLine("device_config delete activity_manager max_phantom_processes 2>/dev/null || true")
            appendRestoreSetting("global", "settings_enable_monitor_phantom_procs", snapshot["saved_monitor_phantom_procs"])
            appendRestoreSetting("global", "disable_window_blurs", snapshot["saved_disable_window_blurs"])
        }

        appendLine("rm -f $ACTIVE_MARKER")
        appendLine("am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 2>/dev/null || true")
    }

    private fun verifyPanicDaemonAlive(): Boolean {
        val checkScript = """
            i=0
            while [ "${'$'}i" -lt 12 ]; do
              if [ -f ${PanicDaemonController.PID_FILE_PATH} ] && [ ! -L ${PanicDaemonController.PID_FILE_PATH} ]; then
                pid=${'$'}(cat ${PanicDaemonController.PID_FILE_PATH} 2>/dev/null || true)
                case "${'$'}pid" in ''|*[!0-9]*) pid='' ;; esac
                if [ -n "${'$'}pid" ] && kill -0 "${'$'}pid" 2>/dev/null && grep -q 'vdex_panicd' "/proc/${'$'}pid/cmdline" 2>/dev/null; then
                  echo PANICD_OK
                  exit 0
                fi
              fi
              sleep 0.1
              i=${'$'}((i+1))
            done
            echo PANICD_FAIL
            exit 1
        """.trimIndent()
        return RootSuBridge.executeScript(checkScript, timeoutSeconds = 5L).output.contains("PANICD_OK")
    }

    private fun savePrefsSnapshot(
        prefs: SharedPreferences,
        targetPackage: String,
        snapshot: Map<String, String>,
        mutatedOem: Set<String>,
        cpuGovs: Map<String, String>,
        gpuNodes: List<GpuNodeState>,
        demotedHomePkg: String?,
    ) {
        val editor = prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_TARGET_PKG, targetPackage)
            .putStringSet(KEY_MUTATED_OEM_KEYS, mutatedOem)
            .putString(KEY_SAVED_CPU_GOVS, cpuGovs.entries.joinToString("\n") { "${it.key}=${it.value}" })
            .putString(KEY_SAVED_GPU_STATE, gpuNodes.joinToString("\n") { "${it.dir}|${it.governor}|${it.minFreq}|${it.maxFreq}|${if (it.supportsPerformanceGov) 1 else 0}" })
            .putString(KEY_DEMOTED_HOME_PKG, demotedHomePkg.orEmpty())
            .putBoolean(KEY_POLICY_CONTROL_APPLIED, Build.VERSION.SDK_INT <= 30)
        for (spec in ALL_SPECS) {
            editor.putString(spec.id, snapshot[spec.id].orEmpty())
        }
        editor.commit()
    }

    private fun decodeKeyValueMap(raw: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        raw.lineSequence().forEach { line ->
            val eq = line.indexOf('=')
            if (eq > 0) map[line.substring(0, eq)] = line.substring(eq + 1)
        }
        return map
    }

    private fun decodeGpuMap(raw: String): List<GpuNodeState> =
        raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size >= 5) {
                GpuNodeState(parts[0], parts[1], parts[2], parts[3], parts[4] == "1")
            } else {
                null
            }
        }.toList()

    private fun resolveDefaultHomePackage(context: Context): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }.getOrNull()

    private fun resolveActiveImePackage(context: Context): String? = runCatching {
        val flat = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        flat?.let { ComponentName.unflattenFromString(it)?.packageName }
    }.getOrNull()

    private fun detectMaxPanelHz(context: Context): Int = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 60
        val cur = display.mode
        (display.supportedModes
            .filter { cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight) }
            .maxOfOrNull { it.refreshRate } ?: 60f).toInt()
    }.getOrDefault(60)

    private fun isValidPackageName(pkg: String): Boolean =
        pkg.isNotEmpty() && pkg.length <= 128 &&
            pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
}
