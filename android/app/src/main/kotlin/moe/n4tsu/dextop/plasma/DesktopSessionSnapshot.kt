package moe.n4tsu.dextop.plasma

/** Snapshot of one desktop window preserved across screen sleep/lock and unlock. */
internal data class SavedWindowState(
    val packageName: String,
    val frameLeft: Int,
    val frameTop: Int,
    val frameRight: Int,
    val frameBottom: Int,
    val restoreLeft: Int?,
    val restoreTop: Int?,
    val restoreRight: Int?,
    val restoreBottom: Int?,
    val maximized: Boolean,
    val fullscreen: Boolean,
    val minimized: Boolean,
    val alwaysOnTop: Boolean,
    val onAllDesktops: Boolean,
    val desktop: Int,
    val tile: TileZone,
    val lastActivated: Long,
    val active: Boolean,
)

/** Snapshot of the entire composited desktop session across sleep/lock cycles. */
internal data class SavedDesktopState(
    val currentDesktop: Int,
    val windows: List<SavedWindowState>,
)
