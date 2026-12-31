package moe.n4tsu.dextop.plasma.root

import androidx.compose.runtime.Immutable

/**
 * Thin JNI bridge to `libvdex_native.so` with pure-Kotlin fallbacks for host JVM tests.
 */
internal object VdexNativeBridge {
    const val SNAP_NONE = 0
    const val SNAP_LEFT = 1
    const val SNAP_RIGHT = 2
    const val SNAP_MAXIMIZE = 3

    @Immutable
    data class FrameStats(
        val sampleCount: Int,
        val p50Ms: Float,
        val p95Ms: Float,
        val p99Ms: Float,
        val jankCount: Int,
    )

    private val loaded: Boolean = runCatching {
        System.loadLibrary("vdex_native")
        true
    }.getOrDefault(false)

    fun isNativeLoaded(): Boolean = loaded

    fun monotonicNanos(): Long = if (loaded) nativeMonotonicNanos() else System.nanoTime()

    fun resetFrameStats() {
        if (loaded) nativeResetFrameStats()
    }

    fun recordFrameDeltaNs(deltaNs: Long) {
        if (loaded) nativeRecordFrameDeltaNs(deltaNs)
    }

    fun snapshotFrameStats(jankThresholdMs: Float): FrameStats {
        if (!loaded) return FrameStats(0, 0f, 0f, 0f, 0)
        val out = LongArray(5)
        val thresholdNs = (jankThresholdMs * 1_000_000f).toLong().coerceAtLeast(1_000_000L)
        if (!nativeSnapshotFrameStats(thresholdNs, out)) {
            return FrameStats(0, 0f, 0f, 0f, 0)
        }
        return FrameStats(
            sampleCount = out[0].toInt(),
            p50Ms = out[1] / 1_000_000f,
            p95Ms = out[2] / 1_000_000f,
            p99Ms = out[3] / 1_000_000f,
            jankCount = out[4].toInt(),
        )
    }

    fun tuneRenderThread(niceValue: Int = -4): Boolean =
        if (loaded) nativeTuneRenderThread(niceValue) else false

    fun hitTestSnapZone(
        x: Int,
        y: Int,
        workLeft: Int,
        workTop: Int,
        workRight: Int,
        workBottom: Int,
        edgeSlopPx: Int = 24,
    ): Int {
        if (loaded) {
            return nativeHitTestSnapZone(x, y, workLeft, workTop, workRight, workBottom, edgeSlopPx)
        }
        val slop = edgeSlopPx.coerceAtLeast(4)
        return when {
            y <= workTop + slop -> SNAP_MAXIMIZE
            x <= workLeft + slop -> SNAP_LEFT
            x >= workRight - slop -> SNAP_RIGHT
            else -> SNAP_NONE
        }
    }

    @JvmStatic private external fun nativeMonotonicNanos(): Long
    @JvmStatic private external fun nativeResetFrameStats()
    @JvmStatic private external fun nativeRecordFrameDeltaNs(deltaNs: Long)
    @JvmStatic private external fun nativeSnapshotFrameStats(jankThresholdNs: Long, outStats: LongArray): Boolean
    @JvmStatic private external fun nativeTuneRenderThread(niceValue: Int): Boolean
    @JvmStatic private external fun nativeHitTestSnapZone(
        x: Int,
        y: Int,
        workLeft: Int,
        workTop: Int,
        workRight: Int,
        workBottom: Int,
        edgeSlopPx: Int,
    ): Int
}
