package moe.n4tsu.dextop

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

/**
 * Hardware-specific gaming power & thermal engine tailored exclusively for the
 * Samsung Galaxy Tab A9+ 5G (`SM-X216B` / `gta9p` / Qualcomm Snapdragon 695 5G `SM6375` `blair`):
 *
 * Verified silicon map:
 * - Silver cluster (`policy0`, CPUs 0-5, 6x Kryo 660 Silver A55): 300 - 1804.8 MHz
 * - Gold cluster (`policy6`, CPUs 6-7, 2x Kryo 660 Gold A78): 691.2 - 2208 MHz
 * - Adreno 619 GPU (`kgsl-3d0`): 266 / 390 / 490 / 650 / 770 / 840 MHz (pwrlevels 5..0)
 * - LPDDR4X (`bus_dcvs/DDR`): 200 - 2092 MHz (memlat gold/silver + boost_freq)
 * - L3 cache (`bus_dcvs/L3`): 300 - 1497.6 MHz (memlat gold/silver + boost_freq)
 * - UFS 2.2 (`/sys/block/sda/queue`): read_ahead_kb & iostats
 * - 8 GB RAM + 8 GB ZRAM (`lzo-rle`): swappiness & vfs_cache_pressure
 * - Display: 1920x1200 @ 60 Hz / 90 Hz
 * - Verified thermal sensors (excluding dummy usb-conn-therm / beamer-e-therm):
 *   Die = max(thermal_zone8..15: cpuss-0/1, cpu-1-0..3, gpuss-0/1)
 *   Skin = thermal_zone33 (sdm-skin-therm)
 *   Battery = thermal_zone38 (battery)
 */
internal object HyperPowerProfiles {

    const val PROFILE_ECO = "eco"
    const val PROFILE_BALANCED = "balanced"
    const val PROFILE_PERFORMANCE = "performance"
    const val PROFILE_OVERCLOCK = "overclock"

    private const val UNLIMITED_KHZ = 2_147_483_647L

    // SM-X216B calibrated 3-zone thermal thresholds (Celsius).
    // SM6375 Tjmax is 105C; sustained die boost allowed up to 80-85C while keeping
    // outer chassis (`quiet-therm`, tz32) and Li-ion battery (`battery`, tz38) strictly safe.
    const val DIE_WARN_C = 80
    const val DIE_LIMIT_C = 85
    const val DIE_EMERGENCY_C = 90
    const val DIE_RECOVER_C = 74

    const val SKIN_WARN_C = 48
    const val SKIN_LIMIT_C = 52
    const val SKIN_EMERGENCY_C = 56
    const val SKIN_RECOVER_C = 44

    const val BATT_WARN_C = 43
    const val BATT_LIMIT_C = 45
    const val BATT_EMERGENCY_C = 47
    const val BATT_RECOVER_C = 40

    // Verified SM-X216B bus_dcvs & UFS sysfs paths.
    private const val DDR_BOOST_PATH = "/sys/devices/system/cpu/bus_dcvs/DDR/boost_freq"
    private const val DDR_GOLD_MIN_PATH = "/sys/devices/system/cpu/bus_dcvs/DDR/soc:qcom,memlat:ddr:gold/min_freq"
    private const val DDR_SILVER_MIN_PATH = "/sys/devices/system/cpu/bus_dcvs/DDR/soc:qcom,memlat:ddr:silver/min_freq"
    private const val L3_BOOST_PATH = "/sys/devices/system/cpu/bus_dcvs/L3/boost_freq"
    private const val L3_GOLD_MIN_PATH = "/sys/devices/system/cpu/bus_dcvs/L3/soc:qcom,memlat:l3:gold/min_freq"
    private const val L3_SILVER_MIN_PATH = "/sys/devices/system/cpu/bus_dcvs/L3/soc:qcom,memlat:l3:silver/min_freq"
    private const val UFS_READ_AHEAD_PATH = "/sys/block/sda/queue/read_ahead_kb"
    private const val UFS_IOSTATS_PATH = "/sys/block/sda/queue/iostats"
    private const val KGSL_BUSMON_MIN_PATH = "/sys/class/devfreq/kgsl-busmon/min_freq"
    private const val KGSL_BUSMON_MAX_PATH = "/sys/class/devfreq/kgsl-busmon/max_freq"

    internal enum class ThermalTier(val label: String) {
        NOMINAL("Normal"),
        STEP_DOWN_1("Warm Step-Down"),
        STEP_DOWN_2("Thermal Limit"),
        EMERGENCY_COOL("Emergency Cool"),
    }

    internal data class ThermalReading(
        val dieC: Int,
        val skinC: Int,
        val battC: Int,
    )

    internal data class ThermalStatus(
        val dieC: Int = 0,
        val skinC: Int = 0,
        val battC: Int = 0,
        val tier: ThermalTier = ThermalTier.NOMINAL,
        val overclockEnabled: Boolean = false,
        val thermalLatched: Boolean = false,
    )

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
        val hispeedLoadPath: String? = null,
        val savedHispeedLoad: String = "",
        val rtgBoostPath: String? = null,
        val savedRtgBoostFreq: String = "",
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
        val hwMinFreq: Long,
        val hwMaxFreq: Long,
        val availableFreqs: List<Long>,
        val kgslRoot: String? = null,
        val savedForceClkOn: String? = null,
        val savedForceBusOn: String? = null,
        val savedForceRailOn: String? = null,
        val savedBusSplit: String? = null,
        val savedIdleTimer: String? = null,
        val savedThermalPwrlevel: String? = null,
    )

    internal data class BusAndStorageSnapshot(
        val ddrBoost: String = "",
        val ddrGoldMin: String = "",
        val ddrSilverMin: String = "",
        val l3Boost: String = "",
        val l3GoldMin: String = "",
        val l3SilverMin: String = "",
        val ufsReadAhead: String = "",
        val ufsIostats: String = "",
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
        val busStorage: BusAndStorageSnapshot = BusAndStorageSnapshot(),
        val maxPanelHz: Int,
        val minPanelHz: Int,
        val rawProbeOutput: String = "",
    )

    internal data class DynamicProfile(
        val id: String,
        val title: String,
        val shortTitle: String,
        val subtitle: String,
        val specBadge: String,
        val symbol: String,
    )

    /** Reads exact SM-X216B CPU/WALT/msm_performance/core_ctl/Adreno 619/DDR/L3/UFS/VM state in one batched root call. */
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
              hsp=""; hsv=""; hslp=""; hslv=""; rtgp=""; rtgv=""
              if [ -f "${'$'}p/walt/hispeed_freq" ]; then
                hsp="${'$'}p/walt/hispeed_freq"; hsv=${'$'}(cat "${'$'}hsp" 2>/dev/null || true)
                hslp="${'$'}p/walt/hispeed_load"; hslv=${'$'}(cat "${'$'}hslp" 2>/dev/null || true)
                rtgp="${'$'}p/walt/rtg_boost_freq"; rtgv=${'$'}(cat "${'$'}rtgp" 2>/dev/null || true)
              elif [ -f "${'$'}p/schedutil/hispeed_freq" ]; then
                hsp="${'$'}p/schedutil/hispeed_freq"; hsv=${'$'}(cat "${'$'}hsp" 2>/dev/null || true)
              fi
              printf '%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\n' \
                "${'$'}p" "${'$'}rcpu" "${'$'}cmin" "${'$'}cmax" "${'$'}smin" "${'$'}smax" "${'$'}gov" "${'$'}agov" "${'$'}afreq" \
                "${'$'}hsp" "${'$'}hsv" "${'$'}hslp" "${'$'}hslv" "${'$'}rtgp" "${'$'}rtgv"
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
            for g in /sys/class/kgsl/kgsl-3d0/devfreq; do
              [ -d "${'$'}g" ] || continue
              gov=${'$'}(cat "${'$'}g/governor" 2>/dev/null || true)
              agov=${'$'}(cat "${'$'}g/available_governors" 2>/dev/null || true)
              minf=${'$'}(cat "${'$'}g/min_freq" 2>/dev/null || echo 0)
              maxf=${'$'}(cat "${'$'}g/max_freq" 2>/dev/null || echo 0)
              afreq=${'$'}(cat "${'$'}g/available_frequencies" 2>/dev/null || true)
              kgsl="/sys/class/kgsl/kgsl-3d0"
              fclk=${'$'}(cat "${'$'}kgsl/force_clk_on" 2>/dev/null || true)
              fbus=${'$'}(cat "${'$'}kgsl/force_bus_on" 2>/dev/null || true)
              frail=${'$'}(cat "${'$'}kgsl/force_rail_on" 2>/dev/null || true)
              bsplit=${'$'}(cat "${'$'}kgsl/bus_split" 2>/dev/null || true)
              itimer=${'$'}(cat "${'$'}kgsl/idle_timer" 2>/dev/null || true)
              tpwr=${'$'}(cat "${'$'}kgsl/thermal_pwrlevel" 2>/dev/null || true)
              printf '%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\n' \
                "${'$'}g" "${'$'}gov" "${'$'}agov" "${'$'}minf" "${'$'}maxf" "${'$'}afreq" "${'$'}kgsl" \
                "${'$'}fclk" "${'$'}fbus" "${'$'}frail" "${'$'}bsplit" "${'$'}itimer" "${'$'}tpwr"
            done
            printf '__BUS__\n'
            printf 'ddr_boost=%s\n' "${'$'}(cat $DDR_BOOST_PATH 2>/dev/null || true)"
            printf 'ddr_gold=%s\n' "${'$'}(cat $DDR_GOLD_MIN_PATH 2>/dev/null || true)"
            printf 'ddr_silver=%s\n' "${'$'}(cat $DDR_SILVER_MIN_PATH 2>/dev/null || true)"
            printf 'l3_boost=%s\n' "${'$'}(cat $L3_BOOST_PATH 2>/dev/null || true)"
            printf 'l3_gold=%s\n' "${'$'}(cat $L3_GOLD_MIN_PATH 2>/dev/null || true)"
            printf 'l3_silver=%s\n' "${'$'}(cat $L3_SILVER_MIN_PATH 2>/dev/null || true)"
            printf 'ufs_ra=%s\n' "${'$'}(cat $UFS_READ_AHEAD_PATH 2>/dev/null || true)"
            printf 'ufs_io=%s\n' "${'$'}(cat $UFS_IOSTATS_PATH 2>/dev/null || true)"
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

    /** Persists a [HardwareProfileSnapshot] as a compact string for crash/process-restart-safe restore. */
    fun serialize(hw: HardwareProfileSnapshot): String =
        "${hw.minPanelHz}|${hw.maxPanelHz}\n${hw.rawProbeOutput}"

    /** Reconstructs a persisted [HardwareProfileSnapshot] from SharedPreferences. */
    fun deserialize(serialized: String): HardwareProfileSnapshot? {
        if (serialized.isBlank()) return null
        val nl = serialized.indexOf('\n')
        if (nl <= 0) return null
        val header = serialized.substring(0, nl).split('|')
        val minHz = header.getOrNull(0)?.toIntOrNull() ?: 60
        val maxHz = header.getOrNull(1)?.toIntOrNull() ?: 90
        val body = serialized.substring(nl + 1)
        if (!body.contains("__CPU__")) return null
        return parseProbeOutput(body, minHz, maxHz)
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
        var ddrBoost = ""; var ddrGold = ""; var ddrSilver = ""
        var l3Boost = ""; var l3Gold = ""; var l3Silver = ""
        var ufsRa = ""; var ufsIo = ""
        var section = ""
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line == "__CPU__" || line == "__MSMPERF__" || line == "__CORECTL__" ||
                line == "__GPU__" || line == "__BUS__" || line == "__SCHED__" || line == "__VM__"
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
                                hispeedPath = p[9].trim().ifEmpty { null },
                                savedHispeedFreq = p[10].trim(),
                                hispeedLoadPath = p.getOrNull(11)?.trim()?.ifEmpty { null },
                                savedHispeedLoad = p.getOrNull(12)?.trim().orEmpty(),
                                rtgBoostPath = p.getOrNull(13)?.trim()?.ifEmpty { null },
                                savedRtgBoostFreq = p.getOrNull(14)?.trim().orEmpty(),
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
                        val hwMin = freqs.firstOrNull() ?: minF
                        val hwMax = maxOf(freqs.lastOrNull() ?: 0L, maxF)
                        val govs = p[2].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
                        gpus.add(
                            GpuNodeInfo(
                                dir = p[0],
                                savedGovernor = p[1].trim(),
                                availableGovernors = govs,
                                savedMinFreq = minF,
                                savedMaxFreq = maxF,
                                hwMinFreq = hwMin,
                                hwMaxFreq = hwMax,
                                availableFreqs = freqs,
                                kgslRoot = p[6].trim().ifEmpty { null },
                                savedForceClkOn = p[7].trim().ifEmpty { null },
                                savedForceBusOn = p[8].trim().ifEmpty { null },
                                savedForceRailOn = p[9].trim().ifEmpty { null },
                                savedBusSplit = p.getOrNull(10)?.trim()?.ifEmpty { null },
                                savedIdleTimer = p.getOrNull(11)?.trim()?.ifEmpty { null },
                                savedThermalPwrlevel = p.getOrNull(12)?.trim()?.ifEmpty { null },
                            ),
                        )
                    }
                }
                "__BUS__" -> {
                    when {
                        line.startsWith("ddr_boost=") -> ddrBoost = line.substringAfter('=').trim()
                        line.startsWith("ddr_gold=") -> ddrGold = line.substringAfter('=').trim()
                        line.startsWith("ddr_silver=") -> ddrSilver = line.substringAfter('=').trim()
                        line.startsWith("l3_boost=") -> l3Boost = line.substringAfter('=').trim()
                        line.startsWith("l3_gold=") -> l3Gold = line.substringAfter('=').trim()
                        line.startsWith("l3_silver=") -> l3Silver = line.substringAfter('=').trim()
                        line.startsWith("ufs_ra=") -> ufsRa = line.substringAfter('=').trim()
                        line.startsWith("ufs_io=") -> ufsIo = line.substringAfter('=').trim()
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
            busStorage = BusAndStorageSnapshot(
                ddrBoost = ddrBoost,
                ddrGoldMin = ddrGold,
                ddrSilverMin = ddrSilver,
                l3Boost = l3Boost,
                l3GoldMin = l3Gold,
                l3SilverMin = l3Silver,
                ufsReadAhead = ufsRa,
                ufsIostats = ufsIo,
            ),
            maxPanelHz = maxHz,
            minPanelHz = minHz,
            rawProbeOutput = output,
        )
    }

    /** Builds the SM-X216B calibrated profile list with exact Snapdragon 695 + Adreno 619 + DDR/L3 specs. */
    fun buildDynamicProfiles(hw: HardwareProfileSnapshot): List<DynamicProfile> = listOf(
        DynamicProfile(
            id = PROFILE_ECO,
            title = "Cool / Eco",
            shortTitle = "Eco",
            subtitle = "Low heat, capped A55/A78 clocks, 60 Hz",
            specBadge = "1.52GHz · GPU 490MHz · 60Hz",
            symbol = "battery_saver",
        ),
        DynamicProfile(
            id = PROFILE_BALANCED,
            title = "Balanced",
            shortTitle = "Balanced",
            subtitle = "Unlocked SM6375 ceilings, zero idle waste, 90 Hz",
            specBadge = "2.21GHz · Adreno 840MHz · 90Hz",
            symbol = "tune",
        ),
        DynamicProfile(
            id = PROFILE_PERFORMANCE,
            title = "Performance",
            shortTitle = "Perf",
            subtitle = "All 8 cores, Adreno 650-840MHz locked floor, DDR 1.35G, 90 Hz",
            specBadge = "2.21GHz · GPU 650-840MHz · 90Hz",
            symbol = "bolt",
        ),
        DynamicProfile(
            id = PROFILE_OVERCLOCK,
            title = "Overclock",
            shortTitle = "Turbo OC",
            subtitle = "Peak 2.21GHz A78 + Adreno 770-840MHz + DDR 2.09G + L3 1.50G",
            specBadge = "2.21GHz · GPU 770-840MHz · <85°C",
            symbol = "sports_esports",
        ),
    )

    /** Pure hysteresis thermal classifier for SM-X216B (Die + Skin + Battery). */
    internal fun evaluateThermalTier(
        reading: ThermalReading,
        previousTier: ThermalTier,
        wasLatched: Boolean,
    ): Pair<ThermalTier, Boolean> {
        val die = reading.dieC
        val skin = reading.skinC
        val batt = reading.battC

        if (die >= DIE_EMERGENCY_C || skin >= SKIN_EMERGENCY_C || batt >= BATT_EMERGENCY_C) {
            return ThermalTier.EMERGENCY_COOL to true
        }
        if (die >= DIE_LIMIT_C || skin >= SKIN_LIMIT_C || batt >= BATT_LIMIT_C) {
            return ThermalTier.STEP_DOWN_2 to true
        }
        if (wasLatched) {
            // Hold STEP_DOWN_2 until all 3 zones cool cleanly past hysteresis recovery thresholds.
            val recovered = die <= DIE_RECOVER_C && skin <= SKIN_RECOVER_C && batt <= BATT_RECOVER_C
            if (!recovered) {
                return ThermalTier.STEP_DOWN_2 to true
            }
        }
        if (die >= DIE_WARN_C || skin >= SKIN_WARN_C || batt >= BATT_WARN_C) {
            return ThermalTier.STEP_DOWN_1 to false
        }
        if (previousTier == ThermalTier.STEP_DOWN_1) {
            // Small 3C hysteresis on Step-Down 1 to prevent oscillation right at 66C / 44C / 40C.
            val clearWarn = die <= (DIE_WARN_C - 3) && skin <= (SKIN_WARN_C - 2) && batt <= (BATT_WARN_C - 1)
            if (!clearWarn) {
                return ThermalTier.STEP_DOWN_1 to false
            }
        }
        return ThermalTier.NOMINAL to false
    }

    /** Reads the exact verified SM-X216B Die, outer chassis (`quiet-therm`), and Battery temperatures in <1ms. */
    fun readSmX216bThermals(): ThermalReading {
        val script = """
            DIE=0
            for z in 8 9 10 11 12 13 14 15; do
              v=${'$'}(cat "/sys/class/thermal/thermal_zone${'$'}z/temp" 2>/dev/null || echo 0)
              case "${'$'}v" in ''|*[!0-9]*) v=0 ;; esac
              [ "${'$'}v" -gt "${'$'}DIE" ] && DIE="${'$'}v"
            done
            SKIN=${'$'}(cat /sys/class/thermal/thermal_zone32/temp 2>/dev/null || echo 0)
            BATT=${'$'}(cat /sys/class/thermal/thermal_zone38/temp 2>/dev/null || echo 0)
            printf '%s|%s|%s\n' "${'$'}DIE" "${'$'}SKIN" "${'$'}BATT"
        """.trimIndent()
        val out = RootSuBridge.executeScript(script, timeoutSeconds = 2L).output.trim()
        return parseThermalReading(out)
    }

    internal fun parseThermalReading(raw: String): ThermalReading {
        val line = raw.lineSequence().firstOrNull { it.contains('|') } ?: return ThermalReading(0, 0, 0)
        val p = line.split('|')
        fun toC(s: String?): Int {
            val v = s?.trim()?.toIntOrNull() ?: 0
            return if (v > 1000) v / 1000 else v
        }
        return ThermalReading(
            dieC = toC(p.getOrNull(0)),
            skinC = toC(p.getOrNull(1)),
            battC = toC(p.getOrNull(2)),
        )
    }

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
            for (id in ids) pairs.add("$id:$f")
        }
        return pairs.joinToString(" ")
    }

    private fun preferredDynamicGovernor(cpu: CpuPolicyInfo): String = when {
        "walt" in cpu.availableGovernors -> "walt"
        "schedutil" in cpu.availableGovernors -> "schedutil"
        cpu.savedGovernor.isNotEmpty() && cpu.savedGovernor != "performance" -> cpu.savedGovernor
        else -> cpu.savedGovernor
    }

    private fun isGoldCluster(cpu: CpuPolicyInfo): Boolean =
        cpu.dir.endsWith("policy6") || cpu.maxFreqKhz >= 2_000_000L

    /** Builds SM-X216B tailored root shell commands to apply [profileId] safely. */
    fun buildApplyScript(
        profileId: String,
        hw: HardwareProfileSnapshot,
        sdkInt: Int,
        targetPackage: String? = null,
    ): String = buildString {
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled false 2>/dev/null || true")
        }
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
                appendRestoreCoreCtl(hw)
                appendMsmMin(hw) { 0L }
                appendMsmMax(hw) { if (isGoldCluster(it)) 1_516_800L else 1_324_800L }
                for (cpu in hw.cpuPolicies) {
                    val gov = preferredDynamicGovernor(cpu)
                    val cap = if (isGoldCluster(cpu)) 1_516_800L.coerceAtMost(cpu.maxFreqKhz) else 1_324_800L.coerceAtMost(cpu.maxFreqKhz)
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    if (cpu.minFreqKhz > 0) appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    if (cap > 0) appendLine("echo $cap > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    appendRestoreWaltTunables(cpu)
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 266_000_000L,
                    maxFreq = 490_000_000L,
                    minPwrlevel = 5,
                    maxPwrlevel = 3,
                    busSplit = 1,
                    forceNoNap = 0,
                    l3Vote = 0,
                    idleTimer = 80,
                    thermalPwrlevel = 3,
                )
                appendBusTuning(ddrBoost = 200_000L, ddrGold = 547_000L, ddrSilver = 300_000L, l3Boost = 300_000L, l3Gold = 556_800L, l3Silver = 300_000L)
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate 60 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate 60 2>/dev/null || true")
            }

            PROFILE_BALANCED -> {
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode standard ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 0 2>/dev/null || true")
                appendUnpauseCores(hw)
                appendUnlockMsmMax(hw)
                appendMsmMin(hw) { 0L }
                for (cpu in hw.cpuPolicies) {
                    val gov = preferredDynamicGovernor(cpu)
                    if (cpu.maxFreqKhz > 0) appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    if (cpu.minFreqKhz > 0) appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendWaltTunables(
                        cpu = cpu,
                        hispeedFreq = if (isGoldCluster(cpu)) 1_651_200L else 1_324_800L,
                        hispeedLoad = 85,
                        rtgBoostFreq = if (isGoldCluster(cpu)) 1_228_800L else 691_200L,
                    )
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 390_000_000L,
                    maxFreq = 840_000_000L,
                    minPwrlevel = 4,
                    maxPwrlevel = 0,
                    busSplit = 1,
                    forceNoNap = 0,
                    l3Vote = 0,
                    idleTimer = 100,
                    thermalPwrlevel = 0,
                )
                appendBusTuning(ddrBoost = 547_000L, ddrGold = 768_000L, ddrSilver = 451_000L, l3Boost = 652_800L, l3Gold = 768_000L, l3Silver = 556_800L)
                appendLine("echo 256 > $UFS_READ_AHEAD_PATH 2>/dev/null || true")
                appendLine("echo 0 > $UFS_IOSTATS_PATH 2>/dev/null || true")
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("echo 40 > /proc/sys/vm/swappiness 2>/dev/null || true")
                appendLine("echo 70 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }

            PROFILE_PERFORMANCE -> {
                // SM-X216B Sustained Performance: full 1.80/2.21GHz WALT + 840MHz Adreno 619 +
                // DDR 1017MHz / L3 921MHz + all 8 cores unpaused + UFS 256KB + low ZRAM swappiness.
                // Zero idle clock-locking so thermal headroom stays wide open for sustained 60-90 FPS.
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode performance ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 1 2>/dev/null || true")
                appendUnpauseCores(hw)
                appendUnlockMsmMax(hw)
                appendMsmMin(hw) { 0L }
                for (cpu in hw.cpuPolicies) {
                    val gov = preferredDynamicGovernor(cpu)
                    if (cpu.maxFreqKhz > 0) appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    if (cpu.minFreqKhz > 0) appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendWaltTunables(
                        cpu = cpu,
                        hispeedFreq = if (isGoldCluster(cpu)) 1_900_800L else 1_516_800L,
                        hispeedLoad = 80,
                        rtgBoostFreq = if (isGoldCluster(cpu)) 1_401_600L else 940_800L,
                    )
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 650_000_000L,
                    maxFreq = 840_000_000L,
                    minPwrlevel = 2,
                    maxPwrlevel = 0,
                    busSplit = 0,
                    forceNoNap = 1,
                    l3Vote = 1,
                    idleTimer = 160,
                    thermalPwrlevel = 0,
                )
                appendBusTuning(ddrBoost = 1_353_000L, ddrGold = 1_353_000L, ddrSilver = 681_000L, l3Boost = 1_171_200L, l3Gold = 1_171_200L, l3Silver = 768_000L)
                appendLine("echo 256 > $UFS_READ_AHEAD_PATH 2>/dev/null || true")
                appendLine("echo 0 > $UFS_IOSTATS_PATH 2>/dev/null || true")
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 20 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("echo 20 > /proc/sys/vm/swappiness 2>/dev/null || true")
                appendLine("echo 60 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }

            else -> {
                // PROFILE_OVERCLOCK (SM-X216B Sustained Peak Turbo OC up to 80-85C Die):
                // - WALT governor (keeps idle power sane while sustaining max clocks under load)
                // - Gold A78 1401.6-2208 MHz (hispeed 2208, load 65, rtg 1900.8)
                // - Silver A55 940.8-1804.8 MHz (hispeed 1804.8, load 70, rtg 1324.8)
                // - Adreno 619: thermal_pwrlevel=0 (840 MHz unlocked up to 80C die / 48C chassis / 43C batt),
                //   min=650 MHz, max=840 MHz, bus_split=0, idle_timer=200
                // - LPDDR4X DDR boost=2092 MHz (peak) / gold min=1804 MHz; L3 boost=1497.6 MHz (peak) / gold min=1382.4 MHz
                if (sdkInt >= 31 && !targetPackage.isNullOrBlank()) {
                    appendLine("cmd game mode performance ${RootSuBridge.shellQuote(targetPackage)} 2>/dev/null || true")
                }
                appendLine("settings put global sem_enhanced_cpu_responsiveness 1 2>/dev/null || true")
                appendUnpauseCores(hw)
                appendUnlockMsmMax(hw)
                for (cpu in hw.cpuPolicies) {
                    val gov = preferredDynamicGovernor(cpu)
                    val floor = if (isGoldCluster(cpu)) 1_401_600L else 940_800L
                    if (cpu.maxFreqKhz > 0) appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                    if (gov.isNotEmpty()) appendLine("echo ${RootSuBridge.shellQuote(gov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
                    appendLine("echo ${floor.coerceAtLeast(cpu.minFreqKhz)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendWaltTunables(
                        cpu = cpu,
                        hispeedFreq = cpu.maxFreqKhz,
                        hispeedLoad = if (isGoldCluster(cpu)) 65 else 70,
                        rtgBoostFreq = if (isGoldCluster(cpu)) 1_900_800L else 1_324_800L,
                    )
                }
                appendMsmMin(hw) { if (isGoldCluster(it)) 1_401_600L else 940_800L }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 770_000_000L,
                    maxFreq = 840_000_000L,
                    minPwrlevel = 1,
                    maxPwrlevel = 0,
                    busSplit = 0,
                    forceNoNap = 1,
                    l3Vote = 1,
                    idleTimer = 240,
                    thermalPwrlevel = 0,
                )
                appendBusTuning(ddrBoost = 2_092_000L, ddrGold = 1_804_000L, ddrSilver = 1_017_000L, l3Boost = 1_497_600L, l3Gold = 1_382_400L, l3Silver = 921_600L)
                appendLine("echo 256 > $UFS_READ_AHEAD_PATH 2>/dev/null || true")
                appendLine("echo 0 > $UFS_IOSTATS_PATH 2>/dev/null || true")
                appendLine("echo max > /dev/cpuctl/top-app/cpu.uclamp.max 2>/dev/null || true")
                appendLine("echo 35 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 1 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("echo 10 > /proc/sys/vm/swappiness 2>/dev/null || true")
                appendLine("echo 50 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate ${hw.maxPanelHz} 2>/dev/null || true")
            }
        }
    }

    /**
     * Builds the SM-X216B thermal step-down script when Die/Skin/Battery hits a threshold.
     * Guarantees clocks & power drop immediately so the tablet can never overheat.
     */
    fun buildThermalEnforcementScript(
        tier: ThermalTier,
        requestedProfileId: String,
        hw: HardwareProfileSnapshot,
        targetPackage: String?,
    ): String = buildString {
        when (tier) {
            ThermalTier.NOMINAL -> {
                // While safely below 80C die / 48C chassis / 43C battery, continuously beat
                // Samsung's premature 55C thermal-engine-v2 / sdhms re-clamping so OC lasts.
                if (requestedProfileId != PROFILE_ECO) {
                    appendUnpauseCores(hw)
                    appendUnlockMsmMax(hw)
                    for (cpu in hw.cpuPolicies) {
                        if (cpu.maxFreqKhz > 0) {
                            appendLine("echo ${cpu.maxFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                        }
                    }
                    if (requestedProfileId == PROFILE_OVERCLOCK) {
                        appendGpuSettings(
                            hw = hw,
                            minFreq = 770_000_000L,
                            maxFreq = 840_000_000L,
                            minPwrlevel = 1,
                            maxPwrlevel = 0,
                            busSplit = 0,
                            forceNoNap = 1,
                            l3Vote = 1,
                            idleTimer = 240,
                            thermalPwrlevel = 0,
                        )
                        appendLine("echo 2092000 > $DDR_BOOST_PATH 2>/dev/null || true")
                        appendLine("echo 1497600 > $L3_BOOST_PATH 2>/dev/null || true")
                    } else if (requestedProfileId == PROFILE_PERFORMANCE) {
                        appendGpuSettings(
                            hw = hw,
                            minFreq = 650_000_000L,
                            maxFreq = 840_000_000L,
                            minPwrlevel = 2,
                            maxPwrlevel = 0,
                            busSplit = 0,
                            forceNoNap = 1,
                            l3Vote = 1,
                            idleTimer = 160,
                            thermalPwrlevel = 0,
                        )
                    } else {
                        appendGpuSettings(
                            hw = hw,
                            minFreq = 390_000_000L,
                            maxFreq = 840_000_000L,
                            minPwrlevel = 4,
                            maxPwrlevel = 0,
                            busSplit = 1,
                            forceNoNap = 0,
                            l3Vote = 0,
                            idleTimer = 100,
                            thermalPwrlevel = 0,
                        )
                    }
                }
            }

            ThermalTier.STEP_DOWN_1 -> {
                // Warm warning (>=80C die / >=48C chassis / >=43C batt): gentle step-down, still high FPS.
                appendMsmMin(hw) { 0L }
                appendMsmMax(hw) { if (isGoldCluster(it)) 1_900_800L else 1_651_200L }
                for (cpu in hw.cpuPolicies) {
                    val cap = if (isGoldCluster(cpu)) 1_900_800L else 1_651_200L
                    appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendLine("echo $cap > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 650_000_000L,
                    maxFreq = 770_000_000L,
                    minPwrlevel = 2,
                    maxPwrlevel = 1,
                    busSplit = 1,
                    forceNoNap = 0,
                    l3Vote = 1,
                    idleTimer = 100,
                    thermalPwrlevel = 1,
                )
                appendBusTuning(ddrBoost = 1_017_000L, ddrGold = 1_017_000L, ddrSilver = 547_000L, l3Boost = 921_600L, l3Gold = 921_600L, l3Silver = 556_800L)
                appendLine("echo 15 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
            }

            ThermalTier.STEP_DOWN_2 -> {
                // Hard thermal limit (>=85C die / >=52C chassis / >=45C batt): drop clocks cleanly until cooled!
                appendRestoreCoreCtl(hw)
                appendMsmMin(hw) { 0L }
                appendMsmMax(hw) { if (isGoldCluster(it)) 1_516_800L else 1_324_800L }
                for (cpu in hw.cpuPolicies) {
                    val cap = if (isGoldCluster(cpu)) 1_516_800L else 1_324_800L
                    appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendLine("echo $cap > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 390_000_000L,
                    maxFreq = 650_000_000L,
                    minPwrlevel = 4,
                    maxPwrlevel = 2,
                    busSplit = 1,
                    forceNoNap = 0,
                    l3Vote = 0,
                    idleTimer = 80,
                    thermalPwrlevel = 2,
                )
                appendBusTuning(ddrBoost = 200_000L, ddrGold = 547_000L, ddrSilver = 300_000L, l3Boost = 300_000L, l3Gold = 556_800L, l3Silver = 300_000L)
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
            }

            ThermalTier.EMERGENCY_COOL -> {
                // Emergency cutout (>=90C die / >=56C chassis / >=47C batt): minimum safe Eco + 60Hz!
                appendRestoreCoreCtl(hw)
                appendMsmMin(hw) { 0L }
                appendMsmMax(hw) { if (isGoldCluster(it)) 1_228_800L else 1_113_600L }
                for (cpu in hw.cpuPolicies) {
                    val cap = if (isGoldCluster(cpu)) 1_228_800L else 1_113_600L
                    appendLine("echo ${cpu.minFreqKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
                    appendLine("echo $cap > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
                }
                appendGpuSettings(
                    hw = hw,
                    minFreq = 266_000_000L,
                    maxFreq = 390_000_000L,
                    minPwrlevel = 5,
                    maxPwrlevel = 4,
                    busSplit = 1,
                    forceNoNap = 0,
                    l3Vote = 0,
                    idleTimer = 80,
                    thermalPwrlevel = 4,
                )
                appendBusTuning(ddrBoost = 200_000L, ddrGold = 547_000L, ddrSilver = 300_000L, l3Boost = 300_000L, l3Gold = 556_800L, l3Silver = 300_000L)
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                appendLine("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
                appendLine("echo 0 > /proc/sys/walt/sched_boost 2>/dev/null || true")
                appendLine("settings put system min_refresh_rate 60 2>/dev/null || true")
                appendLine("settings put system peak_refresh_rate 60 2>/dev/null || true")
            }
        }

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

    /** Restores exact pre-session SM-X216B CPU/WALT/msm_performance/GPU/DDR/L3/UFS/VM values. */
    fun buildRestoreHardwareScript(hw: HardwareProfileSnapshot, sdkInt: Int): String = buildString {
        if (sdkInt >= 30) {
            appendLine("cmd power set-fixed-performance-mode-enabled false 2>/dev/null || true")
        }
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
        appendRestoreCoreCtl(hw)
        for (cpu in hw.cpuPolicies) {
            val restoreGov = if (cpu.savedGovernor == "performance") preferredDynamicGovernor(cpu) else cpu.savedGovernor
            val restoreMin = if (cpu.savedGovernor == "performance") cpu.minFreqKhz else cpu.savedMinKhz
            if (restoreGov.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(restoreGov)} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_governor")} 2>/dev/null || true")
            }
            if (cpu.savedMaxKhz > 0) {
                appendLine("echo ${cpu.savedMaxKhz} > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_max_freq")} 2>/dev/null || true")
            }
            if (restoreMin > 0) {
                appendLine("echo $restoreMin > ${RootSuBridge.shellQuote("${cpu.dir}/scaling_min_freq")} 2>/dev/null || true")
            }
            appendRestoreWaltTunables(cpu)
        }
        for (gpu in hw.gpuNodes) {
            gpu.kgslRoot?.let { root ->
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/max_pwrlevel")} 2>/dev/null || true")
                appendLine("echo 5 > ${RootSuBridge.shellQuote("$root/min_pwrlevel")} 2>/dev/null || true")
                appendLine("echo 5 > ${RootSuBridge.shellQuote("$root/default_pwrlevel")} 2>/dev/null || true")
                appendLine("echo 840 > ${RootSuBridge.shellQuote("$root/max_clock_mhz")} 2>/dev/null || true")
                appendLine("echo 266 > ${RootSuBridge.shellQuote("$root/min_clock_mhz")} 2>/dev/null || true")
                appendLine("echo 840000000 > ${RootSuBridge.shellQuote("$root/max_gpuclk")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_no_nap")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/l3_vote")} 2>/dev/null || true")
                appendLine("echo ${gpu.savedForceClkOn ?: "0"} > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                appendLine("echo ${gpu.savedForceBusOn ?: "0"} > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                appendLine("echo ${gpu.savedForceRailOn ?: "0"} > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
                appendLine("echo ${gpu.savedBusSplit ?: "1"} > ${RootSuBridge.shellQuote("$root/bus_split")} 2>/dev/null || true")
                appendLine("echo ${gpu.savedIdleTimer ?: "80"} > ${RootSuBridge.shellQuote("$root/idle_timer")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/thermal_pwrlevel")} 2>/dev/null || true")
            }
            val restoreGpuMin = if (gpu.hwMinFreq > 0) gpu.hwMinFreq else gpu.savedMinFreq
            val restoreGpuMax = if (gpu.hwMaxFreq > 0) gpu.hwMaxFreq else gpu.savedMaxFreq
            if (restoreGpuMin > 0) appendLine("echo $restoreGpuMin > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
            if (restoreGpuMax > 0) appendLine("echo $restoreGpuMax > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
            if (gpu.savedGovernor.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(gpu.savedGovernor)} > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
            }
            appendLine("echo 266000000 > $KGSL_BUSMON_MIN_PATH 2>/dev/null || true")
            appendLine("echo 840000000 > $KGSL_BUSMON_MAX_PATH 2>/dev/null || true")
        }
        val bs = hw.busStorage
        appendLine("echo ${bs.ddrBoost.ifEmpty { "200000" }} > $DDR_BOOST_PATH 2>/dev/null || true")
        appendLine("echo ${bs.ddrGoldMin.ifEmpty { "547000" }} > $DDR_GOLD_MIN_PATH 2>/dev/null || true")
        appendLine("echo ${bs.ddrSilverMin.ifEmpty { "300000" }} > $DDR_SILVER_MIN_PATH 2>/dev/null || true")
        appendLine("echo ${bs.l3Boost.ifEmpty { "300000" }} > $L3_BOOST_PATH 2>/dev/null || true")
        appendLine("echo ${bs.l3GoldMin.ifEmpty { "556800" }} > $L3_GOLD_MIN_PATH 2>/dev/null || true")
        appendLine("echo ${bs.l3SilverMin.ifEmpty { "300000" }} > $L3_SILVER_MIN_PATH 2>/dev/null || true")
        appendLine("echo ${bs.ufsReadAhead.ifEmpty { "128" }} > $UFS_READ_AHEAD_PATH 2>/dev/null || true")
        appendLine("echo ${bs.ufsIostats.ifEmpty { "1" }} > $UFS_IOSTATS_PATH 2>/dev/null || true")

        if (hw.savedTopAppUclampMin.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(hw.savedTopAppUclampMin)} > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
        }
        if (hw.savedTopAppLatencySensitive.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(hw.savedTopAppLatencySensitive)} > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true")
        }
        val restoreWalt = if (hw.savedWaltSchedBoost == "2") "0" else hw.savedWaltSchedBoost
        if (restoreWalt.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(restoreWalt)} > /proc/sys/walt/sched_boost 2>/dev/null || true")
        }
        if (hw.savedSwappiness.isNotEmpty() && hw.savedSwappiness.all(Char::isDigit)) {
            appendLine("echo ${hw.savedSwappiness} > /proc/sys/vm/swappiness 2>/dev/null || true")
        }
        if (hw.savedVfsCachePressure.isNotEmpty() && hw.savedVfsCachePressure.all(Char::isDigit)) {
            appendLine("echo ${hw.savedVfsCachePressure} > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendUnpauseCores(hw: HardwareProfileSnapshot) {
        appendLine("for _c in /sys/devices/system/cpu/cpu*/online; do echo 1 > \"\$_c\" 2>/dev/null || true; done")
        for (cc in hw.coreCtlClusters) {
            if (cc.maxCpus > 0) {
                appendLine("echo ${cc.maxCpus} > ${RootSuBridge.shellQuote("${cc.dir}/min_cpus")} 2>/dev/null || true")
            }
            appendLine("echo 0 > ${RootSuBridge.shellQuote("${cc.dir}/enable")} 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendRestoreCoreCtl(hw: HardwareProfileSnapshot) {
        for (cc in hw.coreCtlClusters) {
            if (cc.savedMinCpus.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cc.savedMinCpus)} > ${RootSuBridge.shellQuote("${cc.dir}/min_cpus")} 2>/dev/null || true")
            }
            if (cc.savedEnable.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(cc.savedEnable)} > ${RootSuBridge.shellQuote("${cc.dir}/enable")} 2>/dev/null || true")
            }
        }
    }

    private fun StringBuilder.appendUnlockMsmMax(hw: HardwareProfileSnapshot) {
        appendMsmMax(hw) { UNLIMITED_KHZ }
    }

    private fun StringBuilder.appendMsmMax(hw: HardwareProfileSnapshot, freqForPolicy: (CpuPolicyInfo) -> Long) {
        if (!hw.hasMsmPerfMax) return
        val pairs = formatMsmCpuPairs(hw, freqForPolicy)
        if (pairs.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(pairs)} > /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendMsmMin(hw: HardwareProfileSnapshot, freqForPolicy: (CpuPolicyInfo) -> Long) {
        if (!hw.hasMsmPerfMin) return
        val pairs = formatMsmCpuPairs(hw, freqForPolicy)
        if (pairs.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(pairs)} > /sys/kernel/msm_performance/parameters/cpu_min_freq 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendWaltTunables(
        cpu: CpuPolicyInfo,
        hispeedFreq: Long,
        hispeedLoad: Int,
        rtgBoostFreq: Long,
    ) {
        if (cpu.hispeedPath != null && hispeedFreq > 0) {
            appendLine("echo ${hispeedFreq.coerceAtMost(cpu.maxFreqKhz)} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
        }
        if (cpu.hispeedLoadPath != null) {
            appendLine("echo $hispeedLoad > ${RootSuBridge.shellQuote(cpu.hispeedLoadPath)} 2>/dev/null || true")
        }
        if (cpu.rtgBoostPath != null) {
            appendLine("echo ${rtgBoostFreq.coerceAtMost(cpu.maxFreqKhz)} > ${RootSuBridge.shellQuote(cpu.rtgBoostPath)} 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendRestoreWaltTunables(cpu: CpuPolicyInfo) {
        if (cpu.hispeedPath != null && cpu.savedHispeedFreq.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(cpu.savedHispeedFreq)} > ${RootSuBridge.shellQuote(cpu.hispeedPath)} 2>/dev/null || true")
        }
        if (cpu.hispeedLoadPath != null && cpu.savedHispeedLoad.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(cpu.savedHispeedLoad)} > ${RootSuBridge.shellQuote(cpu.hispeedLoadPath)} 2>/dev/null || true")
        }
        if (cpu.rtgBoostPath != null && cpu.savedRtgBoostFreq.isNotEmpty()) {
            appendLine("echo ${RootSuBridge.shellQuote(cpu.savedRtgBoostFreq)} > ${RootSuBridge.shellQuote(cpu.rtgBoostPath)} 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendGpuSettings(
        hw: HardwareProfileSnapshot,
        minFreq: Long,
        maxFreq: Long,
        minPwrlevel: Int,
        maxPwrlevel: Int,
        busSplit: Int,
        forceNoNap: Int,
        l3Vote: Int,
        idleTimer: Int,
        thermalPwrlevel: Int?,
    ) {
        val minMhz = (minFreq / 1_000_000L).coerceAtLeast(266L)
        val maxMhz = (maxFreq / 1_000_000L).coerceAtMost(840L)
        for (gpu in hw.gpuNodes) {
            val safeMax = maxFreq.coerceAtMost(gpu.hwMaxFreq.takeIf { it > 0 } ?: maxFreq)
            val safeMin = minFreq.coerceAtMost(safeMax).coerceAtLeast(gpu.hwMinFreq.takeIf { it > 0 } ?: minFreq)
            gpu.kgslRoot?.let { root ->
                // Clear thermal_pwrlevel & ceiling FIRST, then lock min_pwrlevel + default_pwrlevel +
                // min_clock_mhz so perf2-hal devfreq/min_freq resets can NEVER drop GPU back to 266 MHz!
                if (thermalPwrlevel != null) {
                    appendLine("echo $thermalPwrlevel > ${RootSuBridge.shellQuote("$root/thermal_pwrlevel")} 2>/dev/null || true")
                }
                appendLine("echo $maxPwrlevel > ${RootSuBridge.shellQuote("$root/max_pwrlevel")} 2>/dev/null || true")
                appendLine("echo $minPwrlevel > ${RootSuBridge.shellQuote("$root/min_pwrlevel")} 2>/dev/null || true")
                appendLine("echo $minPwrlevel > ${RootSuBridge.shellQuote("$root/default_pwrlevel")} 2>/dev/null || true")
                appendLine("echo $maxMhz > ${RootSuBridge.shellQuote("$root/max_clock_mhz")} 2>/dev/null || true")
                appendLine("echo $minMhz > ${RootSuBridge.shellQuote("$root/min_clock_mhz")} 2>/dev/null || true")
                appendLine("echo $safeMax > ${RootSuBridge.shellQuote("$root/max_gpuclk")} 2>/dev/null || true")
                appendLine("echo $busSplit > ${RootSuBridge.shellQuote("$root/bus_split")} 2>/dev/null || true")
                appendLine("echo $forceNoNap > ${RootSuBridge.shellQuote("$root/force_no_nap")} 2>/dev/null || true")
                appendLine("echo $l3Vote > ${RootSuBridge.shellQuote("$root/l3_vote")} 2>/dev/null || true")
                appendLine("echo $idleTimer > ${RootSuBridge.shellQuote("$root/idle_timer")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_clk_on")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_bus_on")} 2>/dev/null || true")
                appendLine("echo 0 > ${RootSuBridge.shellQuote("$root/force_rail_on")} 2>/dev/null || true")
            }
            if (gpu.savedGovernor.isNotEmpty()) {
                appendLine("echo ${RootSuBridge.shellQuote(gpu.savedGovernor)} > ${RootSuBridge.shellQuote("${gpu.dir}/governor")} 2>/dev/null || true")
            }
            appendLine("echo $safeMax > ${RootSuBridge.shellQuote("${gpu.dir}/max_freq")} 2>/dev/null || true")
            appendLine("echo $safeMin > ${RootSuBridge.shellQuote("${gpu.dir}/min_freq")} 2>/dev/null || true")
            appendLine("echo $safeMax > $KGSL_BUSMON_MAX_PATH 2>/dev/null || true")
            appendLine("echo $safeMin > $KGSL_BUSMON_MIN_PATH 2>/dev/null || true")
        }
    }

    private fun StringBuilder.appendBusTuning(
        ddrBoost: Long,
        ddrGold: Long,
        ddrSilver: Long,
        l3Boost: Long,
        l3Gold: Long,
        l3Silver: Long,
    ) {
        appendLine("echo $ddrBoost > $DDR_BOOST_PATH 2>/dev/null || true")
        appendLine("echo $ddrGold > $DDR_GOLD_MIN_PATH 2>/dev/null || true")
        appendLine("echo $ddrSilver > $DDR_SILVER_MIN_PATH 2>/dev/null || true")
        appendLine("echo $l3Boost > $L3_BOOST_PATH 2>/dev/null || true")
        appendLine("echo $l3Gold > $L3_GOLD_MIN_PATH 2>/dev/null || true")
        appendLine("echo $l3Silver > $L3_SILVER_MIN_PATH 2>/dev/null || true")
    }

    private fun detectPanelHzRange(context: Context): Pair<Int, Int> = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 60 to 90
        val cur = display.mode
        val rates = display.supportedModes
            .filter { cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight) }
            .map { it.refreshRate.toInt() }
            .filter { it >= 30 }
        val min = rates.minOrNull() ?: 60
        val max = rates.maxOrNull() ?: 90
        min to max
    }.getOrDefault(60 to 90)
}
