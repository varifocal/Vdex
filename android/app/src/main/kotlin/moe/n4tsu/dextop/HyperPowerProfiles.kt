package moe.n4tsu.dextop

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

/**
 * Dynamically probes real CPU cpufreq policies, Qualcomm `msm_performance` FREQ_QOS clamps,
 * `core_ctl` pausing, WALT/schedutil hispeed_freq, EAS uclamp, WALT sched_boost, GPU
 * devfreq/KGSL nodes, VM swappiness, and display refresh rates from the current device and
 * builds reversible power profiles.
 *
 * Key kernel ordering invariant:
 * - On Linux 5.x/6.x Qualcomm kernels, `/sys/kernel/msm_performance/parameters/cpu_max_freq`
 *   holds a `FREQ_QOS_MAX` constraint that silently overrides `policyN/scaling_max_freq`.
 *   Writing `scaling_max_freq` alone does NOTHING while `msm_performance` is clamped, and
 *   writing `msm_performance` alone leaves `user_policy.max` clamped. Always write
 *   `msm_performance/parameters/cpu_max_freq` FIRST, then `policyN/scaling_max_freq` SECOND,
 *   then `scaling_min_freq` THIRD.
 * - Never enable AOSP `set-fixed-performance-mode-enabled true` during gaming: AOSP
 *   `Mode::FIXED_PERFORMANCE` is a benchmark repeatability mode that clamps CPU clocks DOWN
 *   to a reduced sustained ceiling instead of boosting peak performance.
 */
internal object HyperPowerProfiles {

    const val PROFILE_ECO = "eco"
    const val PROFILE_BALANCED = "balanced"
    const val PROFILE_PERFORMANCE = "performance"
    const val PROFILE_OVERCLOCK = "overclock"

    private const val UNLIMITED_KHZ = 2_147_483_647L
    private const val THERMAL_BACKOFF_MILLIC = 82_000

    internal data class CpuPolicyInfo(
        val dir: String,
        val relatedCpus: List<Int>,
        val minFreqKhz: Long,
        val maxFreqKhz: Long,
        val savedMinKhz: Long,
        val savedMaxKhz: Long,
        val savedGovernor: String,
        val availableGovernors: Set<String>,
        val availableFreqsKhz: List<Long>,
        val hispeedPath: String? = null,
        val savedHispeedFreq: String = "",
    )

    internal data class CoreCtlInfo(
        val dir: String,
        val savedEnable: String,
        val savedMinCpus: String,
        val maxCpus: Int,
    )

    internal data class GpuNodeInfo(
        val dir: String,
        val savedGovernor: String,
        val availableGovernors: Set<String>,
        val savedMinFreq: Long,
        val savedMaxFreq: Long,
        val availableFreqs: List<Long>,
        val kgslRoot: String? = null,
        val savedForceClkOn: String? = null,
        val savedForceBusOn: String? = null,
        val savedForceRailOn: String? = null,
    )

    internal data class HardwareProfileSnapshot(
        val cpuPolicies: List<CpuPolicyInfo>,
        val gpuNodes: List<GpuNodeInfo>,
        val coreCtlClusters: List<CoreCtlInfo>,
        val hasMsmPerfMax: Boolean,
        val savedMsmPerfMax: String,
        val hasMsmPerfMin: Boolean,
        val savedMsmPerfMin: String,
        val savedTopAppUclampMin: String,
        val savedTopAppLatencySensitive: String,
        val savedWaltSchedBoost: String,
        val savedSwappiness: String,
        val savedVfsCachePressure: String,
        val maxPanelHz: Int,
        val minPanelHz: Int,
    )

    internal data class DynamicProfile(
        val id: String,
        val title: String,
        val shortTitle: String,
        val subtitle: String,
        val specBadge: String,
        val symbol: String,
    )

    /** Reads actual CPU/msm_performance/core_ctl/GPU/scheduler/VM/display capabilities in one batched root call. */
    fun probe(context: Context): HardwareProfileSnapshot {
        val (minHz, maxHz) = detectPanelHzRange(context)
        val probeScript = """
            printf '__CPU__\n'
            for p in /sys/devices/system/cpu/cpufreq/policy*; do
              [ -f "${'$'}p/scaling_governor" ] || continue
              rcpu=${'$'}(cat "${'$'}p/related_cpus" 2>/dev/null || cat "${'$'}p/affected_cpus" 2>/dev/null || true)
              cmin=${'$'}(cat "${'$'}p/cpuinfo_min_freq" 2>/dev/null || echo 0)
              cmax=${'$'}(cat "${'$'}p/cpuinfo_max_freq" 2>/dev/null || echo 0)
              smin=${'$'}(cat "${'$'}p/scaling_min_freq" 2>/dev/null || echo 0)
              smax=${'$'}(cat "${'$'}p/scaling_max_freq" 2>/dev/null || echo 0)
              gov=${'$'}(cat "${'$'}p/scaling_governor" 2>/dev/null || true)
              agov=${'$'}(cat "${'$'}p/scaling_available_governors" 2>/dev/null || true)
              afreq=${'$'}(cat "${'$'}p/scaling_available_frequencies" 2>/dev/null || true)
              hsp=""
              hsv=""
              if [ -f "${'$'}p/walt/hispeed_freq" ]; then
                hsp="${'$'}p/walt/hispeed_freq"
                hsv=${'$'}(cat "${'$'}hsp" 2>/dev/null || true)
              elif [ -f "${'$'}p/schedutil/hispeed_freq" ]; then
                hsp="${'$'}p/schedutil/hispeed_freq"
                hsv=${'$'}(cat "${'$'}hsp" 2>/dev/null || true)
              fi
              printf '%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\n' "${'$'}p" "${'$'}rcpu" "${'$'}cmin" "${'$'}cmax" "${'$'}smin" "${'$'}smax" "${'$'}gov" "${'$'}agov" "${'$'}afreq" "${'$'}hsp" "${'$'}hsv"
            done
            printf '__MSMPERF__\n'
            if [ -f /sys/kernel/msm_performance/parameters/cpu_max_freq ]; then
              printf 'max=%s\n' "${'$'}(cat /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true)"
            fi
            if [ -f /sys/kernel/msm_performance/parameters/cpu_min_freq ]; then
              printf 'min=%s\n' "${'$'}(cat /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true)"
            fi
            printf '__CORECTL__\n'
            for cc in /sys/devices/system/cpu/cpu*/core_ctl; do
              [ -f "${'$'}cc/enable" ] || continue
              en=${'$'}(cat "${'$'}cc/enable" 2>/dev/null || true)
              mn=${'$'}(cat "${'$'}cc/min_cpus" 2>/dev/null || true)
              mx=${'$'}(cat "${'$'}cc/max_cpus" 2>/dev/null || echo 0)
              printf '%s|%s|%s|%s\n' "${'$'}cc" "${'$'}en" "${'$'}mn" "${'$'}mx"
            done
            printf '__GPU__\n'
            for g in /sys/class/kgsl/kgsl-3d0/devfreq /sys/class/misc/mali0/device/devfreq/* /sys/devices/platform/*.gpu/devfreq/* /sys/class/devfreq/*gpu*; do
              [ -d "${'$'}g" ] || continue
              [ -f "${'$'}g/min_freq" ] || [ -f "${'$'}g/governor" ] || continue
              gov=${'$'}(cat "${'$'}g/governor" 2>/dev/null || true)
              agov=${'$'}(cat "${'$'}g/available_governors" 2>/dev/null || true)
              minf=${'$'}(cat "${'$'}g/min_freq" 2>/dev/null || echo 0)
              maxf=${'$'}(cat "${'$'}g/max_freq" 2>/dev/null || echo 0)
              afreq=${'$'}(cat "${'$'}g/available_frequencies" 2>/dev/null || true)
              kgsl=""
              fclk=""; fbus=""; frail=""
              if [ -f "/sys/class/kgsl/kgsl-3d0/force_clk_on" ] && [ "${'$'}g" = "/sys/class/kgsl/kgsl-3d0/devfreq" ]; then
                kgsl="/sys/class/kgsl/kgsl-3d0"
                fclk=${'$'}(cat "${'$'}kgsl/force_clk_on" 2>/dev/null || true)
                fbus=${'$'}(cat "${'$'}kgsl/force_bus_on" 2>/dev/null || true)
                frail=${'$'}(cat "${'$'}kgsl/force_rail_on" 2>/dev/null || true)
              fi
              printf '%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\n' "${'$'}g" "${'$'}gov" "${'$'}agov" "${'$'}minf" "${'$'}maxf" "${'$'}afreq" "${'$'}kgsl" "${'$'}fclk" "${'$'}fbus" "${'$'}frail"
            done
            printf '__SCHED__\n'
            printf 'uclamp_min=%s\n' "${'$'}(cat /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true)"
            printf 'latency_sensitive=%s\n' "${'$'}(cat /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true)"
            printf 'walt_boost=%s\n' "${'$'}(cat /proc/sys/walt/sched_boost 2>/dev/null || true)"
            printf '__VM__\n'
            printf 'swappiness=%s\n' "${'$'}(cat /proc/sys/vm/swappiness 2>/dev/null || true)"
            printf 'vfs_cache_pressure=%s\n' "${'$'}(cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true)"
        """.trimIndent()
        val out = RootSuBridge.executeScript(probeScript, timeoutSeconds = 6L).output
        return parseProbeOutput(out, minHz, maxHz)
    }

    internal fun parseProbeOutput(output: String, minHz: Int, maxHz: Int): HardwareProfileSnapshot {
        val cpus = ArrayList<CpuPolicyInfo>()
        val coreCtl = ArrayList<CoreCtlInfo>()
        val gpus = ArrayList<GpuNodeInfo>()
        var hasMsmMax = false
        var savedMsmMax = ""
        var hasMsmMin = false
        var savedMsmMin = ""
        var uclampMin = ""
        var latencySens = ""
        var waltBoost = ""
        var swappiness = ""
        var vfsPressure = ""
        var section = ""
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line == "__CPU__" || line == "__MSMPERF__" || line == "__CORECTL__" ||
                line == "__GPU__" || line == "__SCHED__" || line == "__VM__"
            ) {
                section = line
                return@forEach
            }
            if (line.isEmpty()) return@forEach
            when (section) {
                "__CPU__" -> {
                    val p = line.split('|')
                    if (p.size >= 11 && p[0].startsWith("/sys/")) {
                        val relCpus = p[1].trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                        val freqs = p[8].trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.sorted()
                        val minK = p[2].toLongOrNull()?.takeIf { it > 0 } ?: freqs.firstOrNull() ?: 0L
                        val maxK = p[3].toLongOrNull()?.takeIf { it > 0 } ?: freqs.lastOrNull() ?: 0L
                        val sMin = p[4].toLongOrNull() ?: minK
                        val sMax = p[5].toLongOrNull() ?: maxK
                        val govs = p[7].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
                        val hsPath = p[9].trim().ifEmpty { null }
                        val hsVal = p[10].trim()
                        cpus.add(
                            CpuPolicyInfo(
                                dir = p[0],
                                relatedCpus = relCpus,
                                minFreqKhz = minK,
                                maxFreqKhz = maxK,
                                savedMinKhz = sMin,
                                savedMaxKhz = sMax,
                                savedGovernor = p[6].trim(),
                                availableGovernors = govs,
                                availableFreqsKhz = freqs,
                                hispeedPath = hsPath,
                                savedHispeedFreq = hsVal,
                            ),
                        )
                    }
                }
                "__MSMPERF__" -> {
                    if (line.startsWith("max=")) {
                        hasMsmMax = true
                        savedMsmMax = line.substringAfter('=').trim()
                    } else if (line.startsWith("min=")) {
                        hasMsmMin = true
                        savedMsmMin = line.substringAfter('=').trim()
                    }
                }
                "__CORECTL__" -> {
                    val p = line.split('|')
                    if (p.size >= 4 && p[0].startsWith("/sys/")) {
                        coreCtl.add(
                            CoreCtlInfo(
                                dir = p[0].trim(),
                                savedEnable = p[1].trim(),
                                savedMinCpus = p[2].trim(),
                                maxCpus = p[3].trim().toIntOrNull() ?: 0,
                            ),
                        )
                    }
                }
                "__GPU__" -> {
                    val p = line.split('|')
                    if (p.size >= 10 && p[0].startsWith("/sys/")) {
                        val freqs = p[5].trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.sorted()
                        val minF = p[3].toLongOrNull() ?: freqs.firstOrNull() ?: 0L
                        val maxF = p[4].toLongOrNull()?.takeIf { it > 0 } ?: freqs.lastOrNull() ?: 0L
                        val govs = p[2].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
                        gpus.add(
                            GpuNodeInfo(
                                dir = p[0],
                                savedGovernor = p[1].trim(),
                                availableGovernors = govs,
                                savedMinFreq = minF,
                                savedMaxFreq = maxF,
                                availableFreqs = freqs,
                                kgslRoot = p[6].trim().ifEmpty { null },
                                savedForceClkOn = p[7].trim().ifEmpty { null },
                                savedForceBusOn = p[8].trim().ifEmpty { null },
                                savedForceRailOn = p[9].trim().ifEmpty { null },
                            ),
                        )
                    }
                }
                "__SCHED__" -> {
                    if (line.startsWith("uclamp_min=")) uclampMin = line.substringAfter('=').trim()
                    if (line.startsWith("latency_sensitive=")) latencySens = line.substringAfter('=').trim()
                    if (line.startsWith("walt_boost=")) waltBoost = line.substringAfter('=').trim()
                }
                "__VM__" -> {
                    if (line.startsWith("swappiness=")) swappiness = line.substringAfter('=').trim()
                    if (line.startsWith("vfs_cache_pressure=")) vfsPressure = line.substringAfter('=').trim()
                }
            }
        }
        return HardwareProfileSnapshot(
            cpuPolicies = cpus,
            gpuNodes = gpus,
            coreCtlClusters = coreCtl,
            hasMsmPerfMax = hasMsmMax,
            savedMsmPerfMax = savedMsmMax,
            hasMsmPerfMin = hasMsmMin,
            savedMsmPerfMin = savedMsmMin,
            savedTopAppUclampMin = uclampMin,
            savedTopAppLatencySensitive = latencySens,
            savedWaltSchedBoost = waltBoost,
            savedSwappiness = swappiness,
            savedVfsCachePressure = vfsPressure,
            maxPanelHz = maxHz,
            minPanelHz = minHz,
        )
    }

    /** Dynamically builds profile list with real CPU/GPU frequencies from [hw]. */
    fun buildDynamicProfiles(hw: HardwareProfileSnapshot): List<DynamicProfile> {
        val peakCpuMhz = (hw.cpuPolicies.maxOfOrNull { it.maxFreqKhz } ?: 0L) / 1000L
        val ecoCpuMhz = (hw.cpuPolicies.maxOfOrNull { nearestFreq(it, 0.65) } ?: 0L) / 1000L
        val perfMinMhz = (hw.cpuPolicies.maxOfOrNull { nearestFreq(it, 0.50) } ?: 0L) / 1000L
        val gpuMaxMhz = formatGpuMhz(hw.gpuNodes.maxOfOrNull { it.savedMaxFreq } ?: 0L)
        val gpuMidMhz = formatGpuMhz(hw.gpuNodes.maxOfOrNull { nearestGpuFreq(it, 0.68) } ?: 0L)

        val ecoSpec = buildString {
            if (ecoCpuMhz > 0) append("CPU <= ${ecoCpuMhz}MHz · ")
            append("${hw.minPanelHz}Hz")
        }
        val balSpec = buildString {
            if (peakCpuMhz > 0) append("Unlocked ${peakCpuMhz}MHz · ")
            append("${hw.maxPanelHz}Hz")
        }
        val perfSpec = buildString {
            if (perfMinMhz > 0 && peakCpuMhz > 0) append("CPU ${perfMinMhz}-${peakCpuMhz}MHz")
            if (gpuMidMhz > 0) append(" · GPU ${gpuMidMhz}MHz+")
            append(" · ${hw.maxPanelHz}Hz")
        }
        val ocSpec = buildString {
            if (peakCpuMhz > 0) append("CPU ${peakCpuMhz}MHz")
            if (gpuMaxMhz > 0) append(" · GPU ${gpuMaxMhz}MHz")
            append(" · All Cores · ${hw.maxPanelHz}Hz")
        }

        return listOf(
            DynamicProfile(
                id = PROFILE_ECO,
                title = "Cool / Eco",
                shortTitle = "Eco",
                subtitle = "Low heat, capped clocks, lower refresh",
                specBadge = ecoSpec,
                symbol = "battery_saver",
            ),
            DynamicProfile(
                id = PROFILE_BALANCED,
                title = "Balanced",
                shortTitle = "Balanced",
                subtitle = "Unlocked ceiling with dynamic WALT/EAS scaling",
                specBadge = balSpec,
                symbol = "tune",
            ),
            DynamicProfile(
                id = PROFILE_PERFORMANCE,
                title = "Performance",
                shortTitle = "Perf",
                subtitle = "All cores unpaused, EAS uclamp boost, high floors",
                specBadge = perfSpec,
                symbol = "bolt",
            ),
            DynamicProfile(
                id = PROFILE_OVERCLOCK,
                title = "Max Boost",
                shortTitle = "Max",
                subtitle = "Full clock ceiling, performance gov, peak GPU & uclamp",
                specBadge = ocSpec,
                symbol = "sports_esports",
            ),
        )
    }

    /** Formats a Qualcomm `msm_performance` per-CPU pair string (e.g. `0:2147483647 1:2147483647 ...`). */
    internal fun formatMsmCpuPairs(
        hw: HardwareProfileSnapshot,
        freqForPolicy: (CpuPolicyInfo) -> Long,
    ): String {
        val pairs = ArrayList<String>()
        for (cpu in hw.cpuPolicies) {
            val f = freqForPolicy(cpu)
            if (f < 0L) continue
            val ids = cpu.relatedCpus.ifEmpty {
                val idx = cpu.dir.substringAfterLast("policy").toIntOrNull()
                if (idx != null) listOf(idx) else emptyList()
            }
            for (id in ids) {
                pairs.add("$id:$f")
            }
        }
        return pairs.joinToString(" ")
    }

    /** Builds root shell commands to apply [profileId] immediately and safely. */
    fun buildApplyScript(
        profileId: String,
        hw: HardwareProfileSnapshot,
        sdkInt: Int,
        targetPackage: String? = null,
    ): String = buildString {
        // Never enable AOSP FIXED_PERFORMANCE during gaming: it lowers CPU ceilings to a
        // reduced benchmark floor on Qualcomm/Samsung PowerHAL.
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled false 2>/dev/null || true")
        }
        // Lift Android/OEM 70% CPU speed limiter and battery saver cap.
        if (profileId != PROFILE_ECO) {
            appendLine("settings put global restricted_device_performance 0,0 2>/dev/null || true")
            appendLine("settings put global low_power 0 2>/dev/null || true")
        }

        when (profileId) {
            PROFILE_ECO -> {
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode standard ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 0 2>/dev/null || true")
                for (cc in hw.coreCtlClusters) {
                    if (cc.savedMinCpus.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(cc.savedMinCpus)} > ${RootSuBridge.shellQuote("${cc.dir}/min_cpus")} 2>/dev/null || true")
                    }
                    if (cc.savedEnable.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(cc.savedEnable)} > ${RootSuBridge.shellQuote("${cc.dir}/enable")} 2>/dev/null || true")
                    }
                }
                if (hw.hasMsmPerfMin) {
                    val zeroMin = formatMsmCpuPairs(hw) { 0L }
                    if (zeroMin.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(zeroMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
                    }
                }
                if (hw.hasMsmPerfMax) {
                    val ecoMax = formatMsmCpuPairs(hw) { nearestFreq(it, 0.65).coerceAtLeast(it.minFreqKhz) }
                    if (ecoMax.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(ecoMax)} > /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true")
                    }
                }
                for (cpu in hw.cpuPolicies) {
                    val gov = when {
                        "schedutil" in cpu.availableGovernors -> "schedutil"
                        "walt" in cpu.availableGovernors -> "walt"
                        "powersave" in cpu.availableGovernors -> "powersave"
                        else -> cpu.savedGovernor
                    }
                    val cap = nearestFreq(cpu, 0.65).coerceAtLeast(cpu.minFreqKhz)
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    if (cpu.minFreqKhz > 0) appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    if (cap > 0) appendLine("echo $cap > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (cpu.hispeedPath != null && cpu.savedHispeedFreq.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(cpu.savedHispeedFreq)} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
                    }
                }
                for (gpu in hw.gpuNodes) {
                    if (gpu.savedGovernor.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(gpu.savedGovernor)} > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
                    }
                    if (gpu.savedMinFreq > 0) {
                        appendLine("echo ${gpu.savedMinFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
                    }
                    gpu.kgslRoot?.let { root ->
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
                    }
                }
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.minPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.minPanelHz} 2>/dev/null || true")
            }

            PROFILE_BALANCED -> {
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode standard ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendUnpauseCores(hw)
                // Always unlock msm_performance FREQ_QOS_MAX BEFORE policy scaling_max_freq!
                appendUnlockMsmMax(hw)
                if (hw.hasMsmPerfMin) {
                    val zeroMin = formatMsmCpuPairs(hw) { 0L }
                    if (zeroMin.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(zeroMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
                    }
                }
                for (cpu in hw.cpuPolicies) {
                    if (cpu.maxFreqKhz > 0) appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (cpu.savedGovernor.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(cpu.savedGovernor)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    }
                    if (cpu.minFreqKhz > 0) appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    if (cpu.hispeedPath != null && cpu.maxFreqKhz > 0) {
                        appendLine("echo ${nearestFreq(cpu, 0.75)} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
                    }
                }
                for (gpu in hw.gpuNodes) {
                    if (gpu.savedGovernor.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(gpu.savedGovernor)} > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
                    }
                    if (gpu.savedMaxFreq > 0) appendLine("echo ${gpu.savedMaxFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
                    if (gpu.savedMinFreq > 0) appendLine("echo ${gpu.savedMinFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
                    gpu.kgslRoot?.let { root ->
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
                    }
                }
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 20 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }

            PROFILE_PERFORMANCE -> {
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode performance ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 1 2>/dev/null || true")
                appendUnpauseCores(hw)
                // Step 1: Unlock Qualcomm FREQ_QOS_MAX BEFORE policy scaling_max_freq & scaling_min_freq!
                appendUnlockMsmMax(hw)
                for (cpu in hw.cpuPolicies) {
                    val gov = when {
                        "walt" in cpu.availableGovernors -> "walt"
                        "schedutil" in cpu.availableGovernors -> "schedutil"
                        "performance" in cpu.availableGovernors -> "performance"
                        else -> cpu.savedGovernor
                    }
                    val floor = nearestFreq(cpu, 0.50).coerceAtLeast(cpu.minFreqKhz)
                    if (cpu.maxFreqKhz > 0) appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    if (floor > 0) appendLine("echo $floor > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    if (cpu.hispeedPath != null && cpu.maxFreqKhz > 0) {
                        appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
                    }
                }
                if (hw.hasMsmPerfMin) {
                    val perfMin = formatMsmCpuPairs(hw) { nearestFreq(it, 0.50).coerceAtLeast(it.minFreqKhz) }
                    if (perfMin.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(perfMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
                    }
                }
                for (gpu in hw.gpuNodes) {
                    val mid = nearestGpuFreq(gpu, 0.68)
                    if (gpu.savedMaxFreq > 0) appendLine("echo ${gpu.savedMaxFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
                    if (mid > 0) appendLine("echo $mid > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
                    gpu.kgslRoot?.let { root ->
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
                    }
                }
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 45 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 1 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("echo 20 > /proc/sys/vm/swappiness 2>/dev/null || true")
                appendLine("echo 60 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }

            else -> {
                // PROFILE_OVERCLOCK ("Max Boost"): unlock msm_performance FREQ_QOS_MAX first,
                // unpause every core, full policy ceiling, performance gov, high floor, peak GPU & uclamp.
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode performance ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 1 2>/dev/null || true")
                appendUnpauseCores(hw)
                // Step 1: Unlock Qualcomm FREQ_QOS_MAX BEFORE policy scaling_max_freq & scaling_min_freq!
                appendUnlockMsmMax(hw)
                for (cpu in hw.cpuPolicies) {
                    if (cpu.maxFreqKhz > 0) {
                        appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    }
                    if ("performance" in cpu.availableGovernors) {
                        appendLine("echo performance > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    }
                    val highFloor = nearestFreq(cpu, 0.80).coerceAtLeast(cpu.minFreqKhz)
                    if (highFloor > 0) {
                        appendLine("echo $highFloor > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    }
                    if (cpu.hispeedPath != null && cpu.maxFreqKhz > 0) {
                        appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
                    }
                }
                if (hw.hasMsmPerfMin) {
                    val ocMin = formatMsmCpuPairs(hw) { nearestFreq(it, 0.80).coerceAtLeast(it.minFreqKhz) }
                    if (ocMin.isNotEmpty()) {
                        appendLine("echo ${RootSuBridge.shellQuote(ocMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
                    }
                }
                for (gpu in hw.gpuNodes) {
                    if ("performance" in gpu.availableGovernors) {
                        appendLine("echo performance > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
                    }
                    if (gpu.savedMaxFreq > 0) {
                        appendLine("echo ${gpu.savedMaxFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
                        appendLine("echo ${gpu.savedMaxFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
                    }
                    gpu.kgslRoot?.let { root ->
                        appendLine("echo 1 > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                        appendLine("echo 1 > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                        appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
                    }
                }
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 85 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 2 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("echo 10 > /proc/sys/vm/swappiness 2>/dev/null || true")
                appendLine("echo 50 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }
        }
    }

    /**
     * Thermally safe mid-game guard that detects and clears OEM daemon re-clamping
     * (`sdhms` / `gos` / `perf2-hal` rewriting `msm_performance/cpu_max_freq`,
     * `scaling_max_freq`, `core_ctl/enable`, or zeroing `uclamp.min`) while backing off
     * completely if CPU thermal sensors reach [THERMAL_BACKOFF_MILLIC] (82°C).
     */
    fun buildClampGuardScript(
        profileId: String,
        hw: HardwareProfileSnapshot,
        targetPackage: String?,
    ): String {
        if (profileId == PROFILE_ECO) return ""
        val minRatio = when (profileId) {
            PROFILE_OVERCLOCK -> 0.80
            PROFILE_PERFORMANCE -> 0.50
            else -> 0.0
        }
        val targetUclamp = when (profileId) {
            PROFILE_OVERCLOCK -> 85
            PROFILE_PERFORMANCE -> 45
            else -> 20
        }
        val targetWalt = when (profileId) {
            PROFILE_OVERCLOCK -> 2
            PROFILE_PERFORMANCE -> 1
            else -> 0
        }
        return buildString {
            // Respect genuine hardware thermal throttling: read ONLY known cpu/cpuss thermal_zone scalars.
            appendLine(
                "MAX_T=0; for z in /sys/class/thermal/thermal_zone*; do " +
                    "[ -r \"\$z/type\" ] || continue; " +
                    "t=\$(cat \"\$z/type\" 2>/dev/null || true); " +
                    "case \"\$t\" in cpu*|cpuss*) " +
                    "v=\$(cat \"\$z/temp\" 2>/dev/null || echo 0); " +
                    "case \"\$v\" in ''|*[!0-9]*) v=0 ;; esac; " +
                    "[ \"\$v\" -gt \"\$MAX_T\" ] && MAX_T=\"\$v\" ;; esac; done",
            )
            appendLine("[ \"\$MAX_T\" -ge $THERMAL_BACKOFF_MILLIC ] && exit 0")

            // Check if any policy ceiling or core_ctl was silently clamped back down.
            appendLine("CLAMPED=0")
            for (cpu in hw.cpuPolicies) {
                if (cpu.maxFreqKhz > 0) {
                    val qMax = RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")
                    appendLine("_cur=\$(cat $qMax 2>/dev/null || echo 0); [ \"\$_cur\" -lt ${cpu.maxFreqKhz} ] && CLAMPED=1")
                }
            }
            for (cc in hw.coreCtlClusters) {
                val qEn = RootSuBridge.shellQuote("${cc.dir}/enable")
                appendLine("_en=\$(cat $qEn 2>/dev/null || echo 0); [ \"\$_en\" = \"1\" ] && CLAMPED=1")
            }
            appendLine(
                "_uc=\$(cat /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true); " +
                    "_uc=\${_uc%%.*}; case \"\$_uc\" in ''|*[!0-9]*) _uc=$targetUclamp ;; esac; " +
                    "[ \"\$_uc\" -lt $targetUclamp ] && CLAMPED=1",
            )
            appendLine("if [ \"\$CLAMPED\" = \"1\" ]; then")
            appendUnpauseCores(hw, indent = "  ")
            appendUnlockMsmMax(hw, indent = "  ")
            for (cpu in hw.cpuPolicies) {
                if (cpu.maxFreqKhz > 0) {
                    appendLine("  echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                }
                if (profileId == PROFILE_OVERCLOCK && "performance" in cpu.availableGovernors) {
                    appendLine("  echo performance > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                }
                if (minRatio > 0.0) {
                    val floor = nearestFreq(cpu, minRatio).coerceAtLeast(cpu.minFreqKhz)
                    if (floor > 0) {
                        appendLine("  echo $floor > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    }
                }
            }
            if (hw.hasMsmPerfMin && minRatio > 0.0) {
                val msmMin = formatMsmCpuPairs(hw) { nearestFreq(it, minRatio).coerceAtLeast(it.minFreqKhz) }
                if (msmMin.isNotEmpty()) {
                    appendLine("  echo ${RootSuBridge.shellQuote(msmMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
                }
            }
            appendLine("  echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
            appendLine("  echo $targetUclamp > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
            appendLine("  echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
            if (targetWalt > 0) {
                appendLine("  echo $targetWalt > /proc/sys/walt/sched_boost 2>/dev/null || true")
            }
            appendLine("fi")

            // Keep game PID in top-app cpuset/cpuctl if it spawned child/render processes.
            if (!targetPackage.isNullOrBlank()) {
                val qTarget = RootSuBridge.shellQuote(targetPackage)
                appendLine(
                    "_gpid=\$(pidof $qTarget 2>/dev/null | awk '{print \$1}'); " +
                        "if [ -n \"\$_gpid\" ]; then " +
                        "for _cg in /dev/cpuset/top-app/cgroup.procs /dev/cpuctl/top-app/cgroup.procs; do " +
                        "[ -w \"\$_cg\" ] && echo \"\$_gpid\" > \"\$_cg\" 2>/dev/null || true; done; fi",
                )
            }
        }
    }

    /** Restores exact pre-session CPU/msm_performance/GPU/core_ctl/uclamp/WALT/VM values captured in [hw]. */
    fun buildRestoreHardwareScript(hw: HardwareProfileSnapshot, sdkInt: Int): String = buildString {
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled false 2>/dev/null || true")
        }
        // Restore msm_performance FIRST so policy scaling_max_freq writes succeed cleanly.
        if (hw.hasMsmPerfMax) {
            val targetMax = hw.savedMsmPerfMax.ifBlank { formatMsmCpuPairs(hw) { UNLIMITED_KHZ } }
            if (targetMax.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(targetMax)} > /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true")
            }
        }
        if (hw.hasMsmPerfMin) {
            val targetMin = hw.savedMsmPerfMin.ifBlank { formatMsmCpuPairs(hw) { 0L } }
            if (targetMin.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(targetMin)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
            }
        }
        for (cc in hw.coreCtlClusters) {
            if (cc.savedMinCpus.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cc.savedMinCpus)} > ${RootSuBridge.shellQuote("${cc.dir}/min_cpus")} 2>/dev/null || true")
            }
            if (cc.savedEnable.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cc.savedEnable)} > ${RootSuBridge.shellQuote("${cc.dir}/enable")} 2>/dev/null || true")
            }
        }
        for (cpu in hw.cpuPolicies) {
            if (cpu.savedGovernor.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cpu.savedGovernor)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
            }
            if (cpu.savedMaxKhz > 0) {
                appendLine("echo ${cpu.savedMaxKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
            }
            if (cpu.savedMinKhz > 0) {
                appendLine("echo ${cpu.savedMinKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
            }
            if (cpu.hispeedPath != null && cpu.savedHispeedFreq.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cpu.savedHispeedFreq)} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
            }
        }
        for (gpu in hw.gpuNodes) {
            gpu.kgslRoot?.let { root ->
                gpu.savedForceClkOn?.let { appendLine("echo $it > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true") }
                gpu.savedForceBusOn?.let { appendLine("echo $it > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true") }
                gpu.savedForceRailOn?.let { appendLine("echo $it > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true") }
            }
            if (gpu.savedMinFreq > 0) {
                appendLine("echo ${gpu.savedMinFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
            }
            if (gpu.savedMaxFreq > 0) {
                appendLine("echo ${gpu.savedMaxFreq} > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
            }
            if (gpu.savedGovernor.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(gpu.savedGovernor)} > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
            }
        }
        if (hw.savedTopAppUclampMin.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(hw.savedTopAppUclampMin)} > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
        }
        if (hw.savedTopAppLatencySensitive.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(hw.savedTopAppLatencySensitive)} > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
        }
        if (hw.savedWaltSchedBoost.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(hw.savedWaltSchedBoost)} > /proc/sys/walt/sched_boost 2>/dev/null || true")
        }
        if (hw.savedSwappiness.isNotEmpty() && hw.savedSwappiness.all(Char::isDigit)) {
            appendLine("echo ${hw.savedSwappiness} > /proc/sys/vm/swappiness 2>/dev/null || true")
        }
        if (hw.savedVfsCachePressure.isNotEmpty() && hw.savedVfsCachePressure.all(Char::isDigit)) {
            appendLine("echo ${hw.savedVfsCachePressure} > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendUnpauseCores(hw: HardwareProfileSnapshot, indent: String = "") {
        appendLine("${indent}for _c in /sys/devices/system/cpu/cpu*/online; do echo 1 > \"\$_c\" 2>/dev/null || true; done")
        for (cc in hw.coreCtlClusters) {
            if (cc.maxCpus > 0) {
                appendLine("${indent}echo ${cc.maxCpus} > ${RootSuBridge.shellQuote("${cc.dir}/min_cpus")} 2>/dev/null || true")
            }
            appendLine("${indent}echo 0 > ${RootSuBridge.shellQuote("${cc.dir}/enable")} 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendUnlockMsmMax(hw: HardwareProfileSnapshot, indent: String = "") {
        if (!hw.hasMsmPerfMax) return
        val unlimited = formatMsmCpuPairs(hw) { UNLIMITED_KHZ }
        if (unlimited.isNotEmpty()) {
            appendLine("${indent}echo ${RootSuBridge.shellQuote(unlimited)} > /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true")
        }
    }

    private fun nearestFreq(cpu: CpuPolicyInfo, fraction: Double): Long {
        if (cpu.availableFreqsKhz.isNotEmpty()) {
            val target = (cpu.maxFreqKhz * fraction).toLong()
            return cpu.availableFreqsKhz.minByOrNull { kotlin.math.abs(it - target) } ?: cpu.maxFreqKhz
        }
        return (cpu.maxFreqKhz * fraction).toLong()
    }

    private fun nearestGpuFreq(gpu: GpuNodeInfo, fraction: Double): Long {
        if (gpu.availableFreqs.isNotEmpty()) {
            val target = (gpu.savedMaxFreq * fraction).toLong()
            return gpu.availableFreqs.minByOrNull { kotlin.math.abs(it - target) } ?: gpu.savedMaxFreq
        }
        return (gpu.savedMaxFreq * fraction).toLong()
    }

    private fun formatGpuMhz(freq: Long): Long = when {
        freq >= 1_000_000_000L -> freq / 1_000_000L
        freq >= 10_000_000L -> freq / 1_000_000L
        freq >= 100_000L -> freq / 1_000L
        else -> freq
    }

    private fun detectPanelHzRange(context: Context): Pair<Int, Int> = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 60 to 60
        val cur = display.mode
        val rates = display.supportedModes
            .filter { cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight) }
            .map { it.refreshRate.toInt() }
            .filter { it >= 30 }
        val min = rates.minOrNull() ?: 60
        val max = rates.maxOrNull() ?: 60
        min to max
    }.getOrDefault(60 to 60)
}
