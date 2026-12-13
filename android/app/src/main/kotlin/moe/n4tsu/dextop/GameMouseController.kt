package moe.n4tsu.dextop

/**
 * Tracks Direct Game Mouse Mode (raw relative mouse passthrough for 3D/FPS games)
 * with subpixel delta accumulation so fractional sensitivity movements are never lost.
 */
internal class GameMouseController {
    @Volatile var enabled: Boolean = false
        private set

    private var accumX = 0f
    private var accumY = 0f

    fun toggle(): Boolean {
        setEnabled(!enabled)
        return enabled
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        accumX = 0f
        accumY = 0f
    }

    fun accumulate(dx: Float, dy: Float): Pair<Int, Int> {
        if (!enabled) return 0 to 0
        accumX += dx
        accumY += dy
        val ix = accumX.toInt()
        val iy = accumY.toInt()
        accumX -= ix.toFloat()
        accumY -= iy.toFloat()
        return ix to iy
    }
}
