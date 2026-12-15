package moe.n4tsu.dextop.plasma

import kotlin.math.abs
import kotlin.math.roundToInt

/** Platform-independent integer rectangle for snap and dual-resize geometry. */
internal data class SnapBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/** Candidate window for shared-seam dual resizing. */
internal data class SnapCandidate(
    val id: Int,
    val bounds: SnapBounds,
    val tile: TileZone,
)

/** Edge direction for dual-resize computation (matches V2Edge). */
internal enum class ResizeAxisEdge { LEFT, RIGHT, TOP, BOTTOM, OTHER }

/**
 * Window snap zone detection (halves, 4 quadrants, thirds, center) and
 * Samsung DeX-style dual-resize math for side-by-side or stacked snapped windows.
 */
internal object WindowSnapPolicy {

    /**
     * Detects the snap zone under ([pointerX], [pointerY]) within [output].
     * Corners trigger 4-quadrant snapping; edge centers trigger maximize/left/right/bottom halves.
     */
    fun detectSnapZone(
        pointerX: Float,
        pointerY: Float,
        output: SnapBounds,
        edgeMarginPx: Float,
        blockedLeft: Boolean = false,
        blockedRight: Boolean = false,
        blockedTop: Boolean = false,
        blockedBottom: Boolean = false,
    ): TileZone {
        val cornerH = (output.height * 0.25f).coerceAtLeast(edgeMarginPx * 2f)
        val cornerW = (output.width * 0.16f).coerceAtLeast(edgeMarginPx * 2f)

        val atTop = !blockedTop && pointerY <= output.top + edgeMarginPx
        val atBottom = !blockedBottom && pointerY >= output.bottom - 1f - edgeMarginPx
        val atLeft = !blockedLeft && pointerX <= output.left + edgeMarginPx
        val atRight = !blockedRight && pointerX >= output.right - 1f - edgeMarginPx

        return when {
            (atTop && pointerX < output.left + cornerW) || (atLeft && pointerY < output.top + cornerH) ->
                TileZone.TOP_LEFT
            (atTop && pointerX > output.right - cornerW) || (atRight && pointerY < output.top + cornerH) ->
                TileZone.TOP_RIGHT
            (atBottom && pointerX < output.left + cornerW) || (atLeft && pointerY > output.bottom - cornerH) ->
                TileZone.BOTTOM_LEFT
            (atBottom && pointerX > output.right - cornerW) || (atRight && pointerY > output.bottom - cornerH) ->
                TileZone.BOTTOM_RIGHT
            atTop -> TileZone.MAXIMIZE
            atBottom -> TileZone.BOTTOM
            atLeft -> TileZone.LEFT
            atRight -> TileZone.RIGHT
            else -> TileZone.NONE
        }
    }

    /** Computes exact target bounds for [zone] inside work area [a]. */
    fun computeTileBounds(zone: TileZone, a: SnapBounds): SnapBounds {
        val cx = a.centerX
        val cy = a.centerY
        val oneThirdX = a.left + (a.width / 3f).roundToInt()
        val twoThirdX = a.left + (a.width * 2f / 3f).roundToInt()
        return when (zone) {
            TileZone.MAXIMIZE, TileZone.NONE -> a
            TileZone.LEFT -> SnapBounds(a.left, a.top, cx, a.bottom)
            TileZone.RIGHT -> SnapBounds(cx, a.top, a.right, a.bottom)
            TileZone.TOP -> SnapBounds(a.left, a.top, a.right, cy)
            TileZone.BOTTOM -> SnapBounds(a.left, cy, a.right, a.bottom)
            TileZone.TOP_LEFT -> SnapBounds(a.left, a.top, cx, cy)
            TileZone.TOP_RIGHT -> SnapBounds(cx, a.top, a.right, cy)
            TileZone.BOTTOM_LEFT -> SnapBounds(a.left, cy, cx, a.bottom)
            TileZone.BOTTOM_RIGHT -> SnapBounds(cx, cy, a.right, a.bottom)
            TileZone.LEFT_TWO_THIRDS -> SnapBounds(a.left, a.top, twoThirdX, a.bottom)
            TileZone.RIGHT_ONE_THIRD -> SnapBounds(twoThirdX, a.top, a.right, a.bottom)
            TileZone.LEFT_ONE_THIRD -> SnapBounds(a.left, a.top, oneThirdX, a.bottom)
            TileZone.RIGHT_TWO_THIRDS -> SnapBounds(oneThirdX, a.top, a.right, a.bottom)
            TileZone.CENTER_LARGE -> {
                val insetX = (a.width * 0.125f).roundToInt()
                val insetY = (a.height * 0.08f).roundToInt()
                SnapBounds(a.left + insetX, a.top + insetY, a.right - insetX, a.bottom - insetY)
            }
        }
    }

    private fun isLeftSide(zone: TileZone): Boolean = zone in setOf(
        TileZone.LEFT, TileZone.LEFT_TWO_THIRDS, TileZone.LEFT_ONE_THIRD,
        TileZone.TOP_LEFT, TileZone.BOTTOM_LEFT,
    )

    private fun isRightSide(zone: TileZone): Boolean = zone in setOf(
        TileZone.RIGHT, TileZone.RIGHT_ONE_THIRD, TileZone.RIGHT_TWO_THIRDS,
        TileZone.TOP_RIGHT, TileZone.BOTTOM_RIGHT,
    )

    private fun isTopSide(zone: TileZone): Boolean = zone in setOf(
        TileZone.TOP, TileZone.TOP_LEFT, TileZone.TOP_RIGHT,
    )

    private fun isBottomSide(zone: TileZone): Boolean = zone in setOf(
        TileZone.BOTTOM, TileZone.BOTTOM_LEFT, TileZone.BOTTOM_RIGHT,
    )

    /**
     * Finds a snapped partner window sharing the dragged seam with the primary window.
     * Supports side-by-side horizontal splits (LEFT/RIGHT, 2/3+1/3, adjacent quadrants)
     * and stacked vertical splits (TOP/BOTTOM, stacked quadrants).
     */
    fun findDualResizePartner(
        primaryId: Int,
        primaryBounds: SnapBounds,
        primaryZone: TileZone,
        edge: ResizeAxisEdge,
        candidates: List<SnapCandidate>,
        seamTolerancePx: Int,
    ): SnapCandidate? {
        if (primaryZone == TileZone.NONE || primaryZone == TileZone.MAXIMIZE) return null
        return when (edge) {
            ResizeAxisEdge.RIGHT -> {
                if (!isLeftSide(primaryZone)) return null
                candidates.firstOrNull { c ->
                    c.id != primaryId &&
                        isRightSide(c.tile) &&
                        abs(c.bounds.left - primaryBounds.right) <= seamTolerancePx &&
                        abs(c.bounds.top - primaryBounds.top) <= seamTolerancePx &&
                        abs(c.bounds.bottom - primaryBounds.bottom) <= seamTolerancePx
                }
            }
            ResizeAxisEdge.LEFT -> {
                if (!isRightSide(primaryZone)) return null
                candidates.firstOrNull { c ->
                    c.id != primaryId &&
                        isLeftSide(c.tile) &&
                        abs(c.bounds.right - primaryBounds.left) <= seamTolerancePx &&
                        abs(c.bounds.top - primaryBounds.top) <= seamTolerancePx &&
                        abs(c.bounds.bottom - primaryBounds.bottom) <= seamTolerancePx
                }
            }
            ResizeAxisEdge.BOTTOM -> {
                if (!isTopSide(primaryZone)) return null
                candidates.firstOrNull { c ->
                    c.id != primaryId &&
                        isBottomSide(c.tile) &&
                        abs(c.bounds.top - primaryBounds.bottom) <= seamTolerancePx &&
                        abs(c.bounds.left - primaryBounds.left) <= seamTolerancePx &&
                        abs(c.bounds.right - primaryBounds.right) <= seamTolerancePx
                }
            }
            ResizeAxisEdge.TOP -> {
                if (!isBottomSide(primaryZone)) return null
                candidates.firstOrNull { c ->
                    c.id != primaryId &&
                        isTopSide(c.tile) &&
                        abs(c.bounds.bottom - primaryBounds.top) <= seamTolerancePx &&
                        abs(c.bounds.left - primaryBounds.left) <= seamTolerancePx &&
                        abs(c.bounds.right - primaryBounds.right) <= seamTolerancePx
                }
            }
            ResizeAxisEdge.OTHER -> null
        }
    }

    /**
     * Computes synchronized frames for a primary snapped window and its seam-sharing partner,
     * keeping both windows at least [minW] x [minH] with zero gap or overlap along the seam.
     */
    fun computeDualResize(
        primaryStart: SnapBounds,
        partnerStart: SnapBounds,
        edge: ResizeAxisEdge,
        dx: Int,
        dy: Int,
        minW: Int,
        minH: Int,
    ): Pair<SnapBounds, SnapBounds> {
        return when (edge) {
            ResizeAxisEdge.RIGHT -> {
                val minSeam = primaryStart.left + minW
                val maxSeam = partnerStart.right - minW
                val seam = if (minSeam <= maxSeam) (primaryStart.right + dx).coerceIn(minSeam, maxSeam) else primaryStart.right
                primaryStart.copy(right = seam) to partnerStart.copy(left = seam)
            }
            ResizeAxisEdge.LEFT -> {
                val minSeam = partnerStart.left + minW
                val maxSeam = primaryStart.right - minW
                val seam = if (minSeam <= maxSeam) (primaryStart.left + dx).coerceIn(minSeam, maxSeam) else primaryStart.left
                primaryStart.copy(left = seam) to partnerStart.copy(right = seam)
            }
            ResizeAxisEdge.BOTTOM -> {
                val minSeam = primaryStart.top + minH
                val maxSeam = partnerStart.bottom - minH
                val seam = if (minSeam <= maxSeam) (primaryStart.bottom + dy).coerceIn(minSeam, maxSeam) else primaryStart.bottom
                primaryStart.copy(bottom = seam) to partnerStart.copy(top = seam)
            }
            ResizeAxisEdge.TOP -> {
                val minSeam = partnerStart.top + minH
                val maxSeam = primaryStart.bottom - minH
                val seam = if (minSeam <= maxSeam) (primaryStart.top + dy).coerceIn(minSeam, maxSeam) else primaryStart.top
                primaryStart.copy(top = seam) to partnerStart.copy(bottom = seam)
            }
            ResizeAxisEdge.OTHER -> primaryStart to partnerStart
        }
    }
}
