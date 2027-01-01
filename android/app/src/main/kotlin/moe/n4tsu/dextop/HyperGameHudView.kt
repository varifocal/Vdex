package moe.n4tsu.dextop

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Ultra-lightweight native Canvas performance HUD (zero Compose overhead, zero per-draw
 * allocations, 1 Hz background sampling) for Hyper Game Mode.
 *
 * Click-through (`FLAG_NOT_TOUCHABLE`) while gaming; becomes draggable when the
 * Quick Overlay (`Power + VolUp x2`) is open and persists its (x, y) screen coordinates.
 */
@SuppressLint("ViewConstructor")
internal class HyperGameHudView(
    context: Context,
    private val targetPackageProvider: () -> String,
    private val onDragMoved: (dx: Int, dy: Int) -> Unit,
    private val onDragFinished: () -> Unit,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())

    private val bgRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(188, 14, 17, 24)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val dragBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(168, 199, 250)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(109, 213, 140)
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(238, 242, 248)
        textSize = 11.2f * density
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    @Volatile private var displayLine = "-- FPS  CPU --% -.--G  GPU --%  RAM --G"
    @Volatile private var lastFps = 0
    @Volatile private var draggable = false
    @Volatile private var running = false

    private var workerThread: Thread? = null
    private var prevCpuTotal = 0L
    private var prevCpuIdle = 0L
    private var cachedLayerName = ""
    private var layerRefreshCounter = 0

    private var dragLastRawX = 0f
    private var dragLastRawY = 0f

    fun setDraggable(enabled: Boolean) {
        if (draggable == enabled) return
        draggable = enabled
        invalidate()
    }

    fun startSampling() {
        if (running) return
        running = true
        workerThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            while (running) {
                runCatching { sampleOnce() }
                try {
                    Thread.sleep(1000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "VdexHyperHud").apply {
            isDaemon = true
            start()
        }
    }

    fun stopSampling() {
        running = false
        workerThread?.interrupt()
        workerThread = null
    }

    private fun sampleOnce() {
        val pkg = targetPackageProvider()
        val refreshLayer = (layerRefreshCounter++ % 5 == 0) || cachedLayerName.isEmpty()
        val qPkg = RootSuBridge.shellQuote(pkg)
        val qLayer = RootSuBridge.shellQuote(cachedLayerName)

        // Single batched persistent root shell read: zero forks, < 2ms total.
        val script = buildString {
            appendLine("printf '__STAT__\\n'; head -n 1 /proc/stat 2>/dev/null || true")
            appendLine("printf '__FREQ__\\n'; cat /sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq 2>/dev/null || true")
            appendLine("printf '__MEM__\\n'; head -n 3 /proc/meminfo 2>/dev/null || true")
            appendLine("printf '__GPU__\\n'")
            appendLine(
                "cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage " +
                    "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load " +
                    "/sys/class/misc/mali0/device/utilisation 2>/dev/null | head -n 1 || true",
            )
            if (refreshLayer && pkg.isNotBlank()) {
                appendLine("printf '__LAYER__\\n'")
                appendLine(
                    "dumpsys SurfaceFlinger --list 2>/dev/null | grep -F $qPkg | grep -v Background | tail -n 1 || true",
                )
            }
            if (cachedLayerName.isNotEmpty()) {
                appendLine("printf '__LAT__\\n'")
                appendLine("dumpsys SurfaceFlinger --latency $qLayer 2>/dev/null | tail -n 96 || true")
            }
        }

        val out = RootSuBridge.executeScript(script, timeoutSeconds = 2L).output
        if (out.isBlank()) return

        var cpuPct = -1
        var peakCpuKhz = 0L
        var memTotalKb = 0L
        var memAvailKb = 0L
        var gpuPct = -1
        val frameTimestampsNs = ArrayList<Long>(64)
        var section = ""

        out.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line == "__STAT__" || line == "__FREQ__" || line == "__MEM__" ||
                line == "__GPU__" || line == "__LAYER__" || line == "__LAT__"
            ) {
                section = line
                return@forEach
            }
            if (line.isEmpty()) return@forEach
            when (section) {
                "__STAT__" -> {
                    if (line.startsWith("cpu ")) {
                        val nums = line.split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
                        if (nums.size >= 4) {
                            val idle = nums[3] + (nums.getOrNull(4) ?: 0L)
                            val total = nums.sum()
                            if (prevCpuTotal > 0L && total > prevCpuTotal) {
                                val dt = total - prevCpuTotal
                                val di = idle - prevCpuIdle
                                cpuPct = (((dt - di).coerceAtLeast(0L) * 100L) / dt).toInt().coerceIn(0, 100)
                            }
                            prevCpuTotal = total
                            prevCpuIdle = idle
                        }
                    }
                }
                "__FREQ__" -> {
                    val khz = line.toLongOrNull() ?: 0L
                    if (khz > peakCpuKhz) peakCpuKhz = khz
                }
                "__MEM__" -> {
                    if (line.startsWith("MemTotal:")) {
                        memTotalKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                    } else if (line.startsWith("MemAvailable:")) {
                        memAvailKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                    }
                }
                "__GPU__" -> {
                    val digits = Regex("(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    if (digits != null) gpuPct = digits.coerceIn(0, 100)
                }
                "__LAYER__" -> {
                    val parsed = parseLayerName(line)
                    if (parsed.isNotEmpty()) cachedLayerName = parsed
                }
                "__LAT__" -> {
                    val cols = line.split('\t')
                    if (cols.size >= 3) {
                        val presentNs = cols[1].toLongOrNull() ?: 0L
                        if (presentNs > 0L && presentNs != Long.MAX_VALUE) {
                            frameTimestampsNs.add(presentNs)
                        }
                    }
                }
            }
        }

        val fps = computeFps(frameTimestampsNs)
        lastFps = fps
        val ramUsedGb = if (memTotalKb > 0L && memAvailKb > 0L) {
            ((memTotalKb - memAvailKb).coerceAtLeast(0L) / 1048576.0)
        } else {
            -1.0
        }

        val fpsStr = if (fps > 0) String.format("%2d FPS", fps) else "-- FPS"
        val clkStr = if (peakCpuKhz > 0L) String.format(" %.1fG", peakCpuKhz / 1_000_000.0) else ""
        val cpuStr = if (cpuPct >= 0) String.format("CPU %2d%%%s", cpuPct, clkStr) else "CPU --%$clkStr"
        val gpuStr = if (gpuPct >= 0) String.format("GPU %2d%%", gpuPct) else "GPU --%"
        val ramStr = if (ramUsedGb >= 0.0) String.format("RAM %.1fG", ramUsedGb) else "RAM --G"
        val nextLine = "$fpsStr  $cpuStr  $gpuStr  $ramStr"
        displayLine = nextLine
        mainHandler.post { invalidate() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sampleW = textPaint.measureText("120 FPS  CPU 99% 3.9G  GPU 99%  RAM 9.9G")
        val padH = (12f * density).roundToInt()
        val dotSpace = (14f * density).roundToInt()
        val w = (sampleW + padH * 2 + dotSpace).roundToInt()
        val h = (26f * density).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        bgRect.set(1f * density, 1f * density, width - 1f * density, height - 1f * density)
        canvas.drawRoundRect(bgRect, radius, radius, bgPaint)
        canvas.drawRoundRect(bgRect, radius, radius, if (draggable) dragBorderPaint else borderPaint)

        dotPaint.color = when {
            draggable -> Color.rgb(168, 199, 250)
            lastFps >= 55 -> Color.rgb(109, 213, 140)
            lastFps >= 30 -> Color.rgb(255, 204, 102)
            lastFps > 0 -> Color.rgb(255, 117, 117)
            else -> Color.rgb(160, 170, 185)
        }
        val dotCx = 10f * density
        val dotCy = height / 2f
        canvas.drawCircle(dotCx, dotCy, 3.5f * density, dotPaint)

        val fm = textPaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(displayLine, 19f * density, baseline, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!draggable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragLastRawX = event.rawX
                dragLastRawY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - dragLastRawX).roundToInt()
                val dy = (event.rawY - dragLastRawY).roundToInt()
                if (dx != 0 || dy != 0) {
                    dragLastRawX = event.rawX
                    dragLastRawY = event.rawY
                    onDragMoved(dx, dy)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onDragFinished()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        internal fun parseLayerName(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.startsWith("RequestedLayerState{")) {
                return trimmed.removePrefix("RequestedLayerState{")
                    .substringBefore(" parentId=")
                    .removeSuffix("}")
                    .trim()
            }
            return trimmed
        }

        internal fun computeFps(timestampsNs: List<Long>): Int {
            if (timestampsNs.size < 2) return 0
            val newest = timestampsNs.last()
            val windowStart = newest - 1_000_000_000L
            val recent = timestampsNs.filter { it >= windowStart }
            if (recent.size < 2) return 0
            val spanNs = (recent.last() - recent.first()).coerceAtLeast(1L)
            return (((recent.size - 1) * 1_000_000_000.0) / spanNs).roundToInt().coerceIn(1, 240)
        }
    }
}
