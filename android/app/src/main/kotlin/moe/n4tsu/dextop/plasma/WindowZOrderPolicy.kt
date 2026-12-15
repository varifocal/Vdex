package moe.n4tsu.dextop.plasma

/**
 * Pure Z-order sorting for desktop windows supporting Always-On-Top pinning.
 *
 * Unpinned windows are ordered below all pinned windows, each tier sorted by
 * [lastActivated] ascending (so bringing views to front in iteration order
 * places the most recently active window of each tier highest in that tier,
 * while pinned windows never drop beneath unpinned windows).
 */
internal object WindowZOrderPolicy {
    data class Entry(
        val id: Int,
        val alwaysOnTop: Boolean,
        val lastActivated: Long,
    )

    fun orderedIds(entries: List<Entry>, activeId: Int): List<Int> {
        val unpinned = entries.filter { !it.alwaysOnTop }
            .sortedWith(compareBy<Entry>({ it.id == activeId }, { it.lastActivated }, { it.id }))
        val pinned = entries.filter { it.alwaysOnTop }
            .sortedWith(compareBy<Entry>({ it.id == activeId }, { it.lastActivated }, { it.id }))
        return (unpinned + pinned).map { it.id }
    }
}
