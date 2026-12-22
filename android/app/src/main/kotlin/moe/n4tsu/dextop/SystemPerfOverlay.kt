package moe.n4tsu.dextop

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal data class CpuStatSample(val idle: Long, val total: Long)

internal object PerfMetricParser {
    private val primarySocZoneKeywords = listOf(
        "cpuss", "cpu-0-0", "cpu0", "cpu-1-0", "soc", "tsens", "ap_therm", "big", "prime", "cluster"
    )
    private val secondarySocZoneKeywords = listOf("gpu", "gpuss", "ddr", "xo-therm")
    private val fallbackZoneKeywords = listOf("skin", "quiet-therm", "shell_front")

    fun parseProcStat(line: String?): CpuStatSample? {
        if (line.isNullOrBlank()) return null
        val first = line.lineSequence().firstOrNull { it.startsWith("cpu ") } ?: return null
        val parts = first.trim().split(Regex("""\s+""")).drop(1).mapNotNull { it.toLongOrNull() }
        if (parts.size < 4) return null
        val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
        val total = parts.sum()
        return CpuStatSample(idle = idle, total = total)
    }

    fun cpuUsagePercent(previous: CpuStatSample?, current: CpuStatSample?): Int? {
        if (previous == null || current == null) return null
        val totalDelta = current.total - previous.total
        val idleDelta = current.idle - previous.idle
        if (totalDelta <= 0L) return null
        val busy = (totalDelta - idleDelta).coerceAtLeast(0L)
        return ((busy * 100L) / totalDelta).toInt().coerceIn(0, 100)
    }

    /** Parses Qualcomm Adreno /sys/class/kgsl/kgsl-3d0/gpubusy ("<busy> <total>"). */
    fun parseAdrenoGpuBusy(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split(Regex("""\s+""")).mapNotNull { it.toLongOrNull() }
        if (parts.size < 2 || parts[1] <= 0L) return null
        return ((parts[0] * 100L) / parts[1]).toInt().coerceIn(0, 100)
    }

    /** Parses a Linux thermal_zone temp file (millidegrees or degrees C) into rounded °C. */
    fun parseThermalTempCelsius(raw: String?): Int? {
        val value = raw?.trim()?.toDoubleOrNull() ?: return null
        val celsius = when {
            value >= 1_000.0 -> value / 1_000.0
            value >= 200.0 -> value / 10.0
            else -> value
        }
        val rounded = celsius.roundToInt()
        return rounded.takeIf { it in 15..115 }
    }

    /** Picks the best SoC temperature from (zoneType, rawTemp) pairs. */
    fun pickSocTempCelsius(zones: List<Pair<String, String>>): Int? {
        val parsed = zones.mapNotNull { (type, raw) ->
            val temp = parseThermalTempCelsius(raw) ?: return@mapNotNull null
            type.trim().lowercase(Locale.US) to temp
        }
        if (parsed.isEmpty()) return null
        for (keywords in listOf(primarySocZoneKeywords, secondarySocZoneKeywords, fallbackZoneKeywords)) {
            val match = parsed.firstOrNull { (type, _) -> keywords.any { kw -> type.contains(kw) } }
            if (match != null) return match.second
        }
        return parsed.firstOrNull { (type, _) -> !type.contains("batt") && !type.contains("chg") }?.second
    }

    /** Picks the best thermal_zone index from (path, zoneType, rawTemp) tuples for caching. */
    fun pickSocZonePath(zones: List<Triple<String, String, String>>): String? {
        val valid = zones.mapNotNull { (path, type, raw) ->
            parseThermalTempCelsius(raw) ?: return@mapNotNull null
            path to type.trim().lowercase(Locale.US)
        }
        if (valid.isEmpty()) return null
        for (keywords in listOf(primarySocZoneKeywords, secondarySocZoneKeywords, fallbackZoneKeywords)) {
            val match = valid.firstOrNull { (_, type) -> keywords.any { kw -> type.contains(kw) } }
            if (match != null) return match.first
        }
        return valid.firstOrNull { (_, type) -> !type.contains("batt") && !type.contains("chg") }?.first
    }
}

/**
 * Always-on-top Material 3 Expressive live performance overlay showing FPS,
 * CPU %, GPU % (Adreno KGSL), SoC temperature (°C), and RAM usage sampled off the UI thread.
 */
internal class SystemPerfOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val privilegedAccess: PrivilegedAccess,
) : Choreographer.FrameCallback {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sampler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "DextopPerfOverlay").apply { isDaemon = true }
    }
    private var sampleTask: ScheduledFuture<*>? = null
    private var rootView: View? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var rootOuterBg: GradientDrawable? = null
    private var normalStrokeColor = 0x54B7F1B9
    private var dragStrokeColor = 0xFF69F0AE.toInt()
    private var draggable = false
    private var fpsValue: TextView? = null
    private var cpuValue: TextView? = null
    private var gpuValue: TextView? = null
    private var tempValue: TextView? = null
    private var tempChipBg: GradientDrawable? = null
    private var ramValue: TextView? = null
    private var cachedSocThermalPath: String? = null
    private var thermalDiscoveryDone = false

    @Volatile private var visible = false
    private var frames = 0
    private var fpsWindowStart = 0L
    @Volatile private var currentFps = 0
    private var lastCpuSample: CpuStatSample? = null
    private var isDarkMode = true
    private var normalTempChipColor = 0xFF3A2D28.toInt()
    private var normalTempTextColor = 0xFFFFB59D.toInt()

    fun isEnabled(): Boolean =
        context.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
            .getBoolean(PREF_KEY, false)

    fun sync(sessionActive: Boolean) {
        if (!sessionActive || !isEnabled()) {
            hide()
            return
        }
        if (visible && rootView?.isAttachedToWindow == true) return
        if (visible) hide()
        show()
    }

    fun setDraggable(enabled: Boolean) {
        draggable = enabled
        val view = rootView ?: return
        val params = rootParams ?: return
        params.flags = if (enabled) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        val density = context.resources.displayMetrics.density
        rootOuterBg?.setStroke(
            ((if (enabled) 2.2f else 1.5f) * density).roundToInt(),
            if (enabled) dragStrokeColor else normalStrokeColor,
        )
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun resolveM3Color(resId: Int, fallback: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { context.getColor(resId) }.getOrDefault(fallback)
        } else {
            fallback
        }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun show() {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        isDarkMode = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
            Configuration.UI_MODE_NIGHT_NO

        // Material 3 Expressive dynamic tonal palette
        val surfaceContainer = if (isDarkMode) {
            withAlpha(resolveM3Color(android.R.color.system_neutral1_900, 0xFF1A1C1E.toInt()), 236)
        } else {
            withAlpha(resolveM3Color(android.R.color.system_neutral1_50, 0xFFF3F6F9.toInt()), 242)
        }
        val outlineVariant = if (isDarkMode) {
            withAlpha(resolveM3Color(android.R.color.system_accent1_300, 0xFFB7F1B9.toInt()), 84)
        } else {
            withAlpha(resolveM3Color(android.R.color.system_accent1_600, 0xFF2E6B38.toInt()), 72)
        }

        val primaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent1_800, 0xFF1E4D2B.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent1_100, 0xFFD4F5D6.toInt())
        }
        val onPrimaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent1_100, 0xFFD4F5D6.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent1_900, 0xFF0A2E14.toInt())
        }

        val secondaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent2_800, 0xFF2B3E4C.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent2_100, 0xFFD8E8F5.toInt())
        }
        val onSecondaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent2_100, 0xFFD8E8F5.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent2_900, 0xFF102533.toInt())
        }

        val tertiaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent3_800, 0xFF3E3256.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent3_100, 0xFFE9DDFF.toInt())
        }
        val onTertiaryContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_accent3_100, 0xFFE9DDFF.toInt())
        } else {
            resolveM3Color(android.R.color.system_accent3_900, 0xFF22153A.toInt())
        }

        normalTempChipColor = if (isDarkMode) 0xFF473026.toInt() else 0xFFFFE0D3.toInt()
        normalTempTextColor = if (isDarkMode) 0xFFFFCCB8.toInt() else 0xFF5D2512.toInt()

        val ramContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_neutral2_800, 0xFF2D3135.toInt())
        } else {
            resolveM3Color(android.R.color.system_neutral2_100, 0xFFE2E7EC.toInt())
        }
        val onRamContainer = if (isDarkMode) {
            resolveM3Color(android.R.color.system_neutral1_100, 0xFFE6EAEE.toInt())
        } else {
            resolveM3Color(android.R.color.system_neutral1_900, 0xFF1B1E21.toInt())
        }

        normalStrokeColor = outlineVariant
        dragStrokeColor = resolveM3Color(android.R.color.system_accent1_300, 0xFFFFB59D.toInt())
        val outerBg = GradientDrawable().apply {
            setColor(surfaceContainer)
            cornerRadius = dp(24).toFloat()
            setStroke((1.5f * density).roundToInt(), if (draggable) dragStrokeColor else normalStrokeColor)
        }
        rootOuterBg = outerBg

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = outerBg
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        fun metricChip(
            label: String,
            initial: String,
            chipColor: Int,
            textColor: Int,
            isFirst: Boolean = false,
        ): Pair<TextView, GradientDrawable> {
            val chipBg = GradientDrawable().apply {
                setColor(chipColor)
                cornerRadius = dp(16).toFloat()
            }
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = chipBg
                setPadding(dp(9), dp(4), dp(9), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (!isFirst) marginStart = dp(6)
                }
            }
            chip.addView(TextView(context).apply {
                text = label
                setTextColor(withAlpha(textColor, 205))
                textSize = 10f
                letterSpacing = 0.04f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setPadding(0, 0, dp(4), 0)
            })
            val valueView = TextView(context).apply {
                text = initial
                setTextColor(textColor)
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                fontFeatureSettings = "tnum"
            }
            chip.addView(valueView)
            row.addView(chip)
            return valueView to chipBg
        }

        fpsValue = metricChip("FPS", "--", primaryContainer, onPrimaryContainer, isFirst = true).first
        cpuValue = metricChip("CPU", "--%", secondaryContainer, onSecondaryContainer).first
        gpuValue = metricChip("GPU", "--%", tertiaryContainer, onTertiaryContainer).first
        val (tVal, tBg) = metricChip("SoC", "--°C", normalTempChipColor, normalTempTextColor)
        tempValue = tVal
        tempChipBg = tBg
        ramValue = metricChip("RAM", "--", ramContainer, onRamContainer).first

        val posPrefs = context.getSharedPreferences(POS_PREFS, Context.MODE_PRIVATE)
        val hasSavedPos = posPrefs.contains(PREF_X) && posPrefs.contains(PREF_Y)
        val displayW = context.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val initialX = if (hasSavedPos) posPrefs.getInt(PREF_X, dp(14)) else (displayW - dp(320)).coerceAtLeast(dp(14))
        val initialY = if (hasSavedPos) posPrefs.getInt(PREF_Y, dp(14)) else dp(14)

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (draggable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            baseFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }
        rootParams = params

        var dragStartRawX = 0f
        var dragStartRawY = 0f
        var dragStartX = 0
        var dragStartY = 0
        row.setOnTouchListener { v, ev ->
            if (!draggable) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawX = ev.rawX
                    dragStartRawY = ev.rawY
                    dragStartX = params.x
                    dragStartY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val maxX = (context.resources.displayMetrics.widthPixels - v.width).coerceAtLeast(0)
                    val maxY = (context.resources.displayMetrics.heightPixels - v.height).coerceAtLeast(0)
                    params.x = (dragStartX + (ev.rawX - dragStartRawX).roundToInt()).coerceIn(0, maxX)
                    params.y = (dragStartY + (ev.rawY - dragStartRawY).roundToInt()).coerceIn(0, maxY)
                    runCatching { windowManager.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    posPrefs.edit().putInt(PREF_X, params.x).putInt(PREF_Y, params.y).apply()
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(row, params)
            rootView = row
            visible = true
            frames = 0
            fpsWindowStart = SystemClock.elapsedRealtime()
            lastCpuSample = null
            Choreographer.getInstance().postFrameCallback(this)
            sampleTask?.cancel(false)
            sampleTask = sampler.scheduleWithFixedDelay(::sampleMetrics, 0L, 1_000L, TimeUnit.MILLISECONDS)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!visible) return
        frames += 1
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - fpsWindowStart
        if (elapsed >= 1_000L) {
            currentFps = ((frames * 1_000L) / elapsed).toInt().coerceAtLeast(0)
            frames = 0
            fpsWindowStart = now
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun readSocTempCelsius(): Int? {
        cachedSocThermalPath?.let { path ->
            val raw = runCatching { File(path).readText() }.getOrNull()
                ?: runCatching { privilegedAccess.execute("cat", path).output }.getOrNull()
            val parsed = PerfMetricParser.parseThermalTempCelsius(raw)
            if (parsed != null) return parsed
        }
        if (thermalDiscoveryDone) return null
        thermalDiscoveryDone = true

        // First try direct sysfs read
        val directZones = runCatching {
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
                ?.mapNotNull { dir ->
                    val type = runCatching { File(dir, "type").readText().trim() }.getOrNull() ?: return@mapNotNull null
                    val tempFile = File(dir, "temp")
                    val temp = runCatching { tempFile.readText().trim() }.getOrNull() ?: return@mapNotNull null
                    Triple(tempFile.absolutePath, type, temp)
                }
                .orEmpty()
        }.getOrDefault(emptyList())

        val directPath = PerfMetricParser.pickSocZonePath(directZones)
        if (directPath != null) {
            cachedSocThermalPath = directPath
            return PerfMetricParser.pickSocTempCelsius(directZones.map { it.second to it.third })
        }

        // Fall back to Shizuku privileged read on Android 16 SELinux-restricted sysfs
        val shellOut = runCatching {
            privilegedAccess.execute(
                "sh", "-c",
                "for z in /sys/class/thermal/thermal_zone*; do " +
                    "t=\$(cat \"\$z/type\" 2>/dev/null); v=\$(cat \"\$z/temp\" 2>/dev/null); " +
                    "[ -n \"\$t\" ] && [ -n \"\$v\" ] && echo \"\$z/temp|\$t|\$v\"; done"
            ).output
        }.getOrNull().orEmpty()
        val shellZones = shellOut.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size == 3) Triple(parts[0].trim(), parts[1].trim(), parts[2].trim()) else null
        }.toList()
        cachedSocThermalPath = PerfMetricParser.pickSocZonePath(shellZones)
        return PerfMetricParser.pickSocTempCelsius(shellZones.map { it.second to it.third })
    }

    private fun sampleMetrics() {
        if (!visible) return
        val procStatRaw = runCatching { File("/proc/stat").bufferedReader().use { it.readLine() } }
            .getOrNull()
            ?.takeIf { it.startsWith("cpu ") }
            ?: runCatching { privilegedAccess.execute("head", "-n", "1", "/proc/stat").output }.getOrNull()
        val cpuSample = PerfMetricParser.parseProcStat(procStatRaw)
        val cpuPct = PerfMetricParser.cpuUsagePercent(lastCpuSample, cpuSample)
        if (cpuSample != null) lastCpuSample = cpuSample

        val gpuRaw = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpubusy").readText() }
            .getOrNull()
            ?: runCatching { privilegedAccess.execute("cat", "/sys/class/kgsl/kgsl-3d0/gpubusy").output }.getOrNull()
        val gpuPct = PerfMetricParser.parseAdrenoGpuBusy(gpuRaw)

        val socTempC = readSocTempCelsius()

        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalGb = memInfo.totalMem / 1_073_741_824.0
        val usedGb = (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L) / 1_073_741_824.0
        val ramText = if (totalGb > 0.1) String.format(Locale.US, "%.1f/%.0fG", usedGb, totalGb) else "--"
        val fpsText = if (currentFps > 0) currentFps.toString() else "--"
        val cpuText = if (cpuPct != null) "$cpuPct%" else "--%"
        val gpuText = if (gpuPct != null) "$gpuPct%" else "--%"
        val tempText = if (socTempC != null) "${socTempC}°C" else "--°C"

        mainHandler.post {
            if (!visible) return@post
            fpsValue?.text = fpsText
            cpuValue?.text = cpuText
            gpuValue?.text = gpuText
            tempValue?.text = tempText
            if (socTempC != null) {
                val (bg, fg) = when {
                    socTempC >= 75 -> (if (isDarkMode) 0xFF690005.toInt() else 0xFFFFDAD6.toInt()) to
                        (if (isDarkMode) 0xFFFFDAD6.toInt() else 0xFF410002.toInt())
                    socTempC >= 60 -> (if (isDarkMode) 0xFF5C3D00.toInt() else 0xFFFFE08A.toInt()) to
                        (if (isDarkMode) 0xFFFFE08A.toInt() else 0xFF3E2800.toInt())
                    else -> normalTempChipColor to normalTempTextColor
                }
                tempChipBg?.setColor(bg)
                tempValue?.setTextColor(fg)
            }
            ramValue?.text = ramText
        }
    }

    fun hide() {
        visible = false
        sampleTask?.cancel(false)
        sampleTask = null
        Choreographer.getInstance().removeFrameCallback(this)
        val view = rootView ?: return
        rootView = null
        rootParams = null
        rootOuterBg = null
        fpsValue = null
        cpuValue = null
        gpuValue = null
        tempValue = null
        tempChipBg = null
        ramValue = null
        runCatching { windowManager.removeViewImmediate(view) }
    }

    fun close() {
        hide()
        sampler.shutdownNow()
    }

    companion object {
        const val PREF_KEY = "flutter.perf_overlay_enabled"
        private const val POS_PREFS = "vdex_perf_overlay_pos"
        private const val PREF_X = "pos_x"
        private const val PREF_Y = "pos_y"
    }
}
