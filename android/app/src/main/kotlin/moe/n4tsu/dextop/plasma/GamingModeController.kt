package moe.n4tsu.dextop.plasma

import android.content.Context
import android.provider.Settings
import java.util.concurrent.Executor

/**
 * Coordinates Vdex Book's Gaming Mode: saves and disables Android system animations,
 * trims cached background processes, and requests Android Game Mode (`performance`)
 * via privileged shell, with crash-safe persistent restoration.
 */
internal class GamingModeController(
    private val context: Context,
    private val executor: Executor,
    private val readSetting: (String) -> String = { key ->
        runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" } ?: "1.0"
    },
    private val command: (Array<String>) -> String?,
) {
    companion object {
        private const val PREFS = "vdex_gaming_mode"
        private const val KEY_DIRTY = "dirty"
        private const val KEY_PKG = "active_pkg"
        private const val KEY_WIN_ANIM = "saved_window_anim"
        private const val KEY_TRANS_ANIM = "saved_transition_anim"
        private const val KEY_ANIMATOR = "saved_animator_anim"
        private const val KEY_BOOSTED = "boosted"
        private val SAFE_PKG_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_.]*$")
    }

    @Volatile
    var activeWindowId: Int = -1
        private set

    @Volatile
    var activePackage: String? = null
        private set

    val isActive: Boolean get() = activeWindowId >= 0

    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Restores any system animation scales / performance clocks left dirty after a crash. */
    fun recoverIfDirty() {
        val p = prefs
        if (!p.getBoolean(KEY_DIRTY, false)) return
        val win = p.getString(KEY_WIN_ANIM, "1.0") ?: "1.0"
        val trans = p.getString(KEY_TRANS_ANIM, "1.0") ?: "1.0"
        val anim = p.getString(KEY_ANIMATOR, "1.0") ?: "1.0"
        val pkg = p.getString(KEY_PKG, null)
        val boosted = p.getBoolean(KEY_BOOSTED, false)
        p.edit().putBoolean(KEY_DIRTY, false).remove(KEY_PKG).putBoolean(KEY_BOOSTED, false).apply()
        executor.execute {
            restoreSystemState(win, trans, anim, pkg, boosted)
        }
    }

    fun enter(
        windowId: Int,
        packageName: String,
        disableAnimations: Boolean,
        clearRam: Boolean,
        boostClocks: Boolean,
    ) {
        activeWindowId = windowId
        activePackage = packageName
        val p = prefs
        val alreadyDirty = p.getBoolean(KEY_DIRTY, false)
        val savedWin = if (alreadyDirty) p.getString(KEY_WIN_ANIM, "1.0") ?: "1.0" else readSetting("window_animation_scale")
        val savedTrans = if (alreadyDirty) p.getString(KEY_TRANS_ANIM, "1.0") ?: "1.0" else readSetting("transition_animation_scale")
        val savedAnim = if (alreadyDirty) p.getString(KEY_ANIMATOR, "1.0") ?: "1.0" else readSetting("animator_duration_scale")
        p.edit()
            .putBoolean(KEY_DIRTY, disableAnimations || boostClocks)
            .putString(KEY_PKG, packageName)
            .putString(KEY_WIN_ANIM, savedWin)
            .putString(KEY_TRANS_ANIM, savedTrans)
            .putString(KEY_ANIMATOR, savedAnim)
            .putBoolean(KEY_BOOSTED, boostClocks)
            .apply()

        executor.execute {
            if (disableAnimations) {
                runCatching { command(arrayOf("settings", "put", "global", "window_animation_scale", "0")) }
                runCatching { command(arrayOf("settings", "put", "global", "transition_animation_scale", "0")) }
                runCatching { command(arrayOf("settings", "put", "global", "animator_duration_scale", "0")) }
            }
            if (clearRam) {
                // Kills only cached background processes; never touches foreground apps, Vdex, or Shizuku.
                runCatching { command(arrayOf("am", "kill-all")) }
            }
            if (boostClocks) {
                // Never enable fixed-performance mode: on Qualcomm/Samsung PowerHALs it clamps
                // peak CPU clocks down to a lower benchmark ceiling instead of boosting.
                if (SAFE_PKG_REGEX.matches(packageName)) {
                    runCatching { command(arrayOf("cmd", "game", "mode", "performance", packageName)) }
                }
            }
        }
    }

    fun exit() {
        val wasActive = activeWindowId >= 0
        val p = prefs
        val dirty = p.getBoolean(KEY_DIRTY, false)
        if (!wasActive && !dirty) return
        val pkg = activePackage ?: p.getString(KEY_PKG, null)
        val win = p.getString(KEY_WIN_ANIM, "1.0") ?: "1.0"
        val trans = p.getString(KEY_TRANS_ANIM, "1.0") ?: "1.0"
        val anim = p.getString(KEY_ANIMATOR, "1.0") ?: "1.0"
        val boosted = p.getBoolean(KEY_BOOSTED, false)
        activeWindowId = -1
        activePackage = null
        p.edit().putBoolean(KEY_DIRTY, false).remove(KEY_PKG).putBoolean(KEY_BOOSTED, false).apply()
        executor.execute {
            restoreSystemState(win, trans, anim, pkg, boosted)
        }
    }

    private fun restoreSystemState(
        winAnim: String,
        transAnim: String,
        animatorAnim: String,
        packageName: String?,
        boosted: Boolean,
    ) {
        runCatching { command(arrayOf("settings", "put", "global", "window_animation_scale", winAnim)) }
        runCatching { command(arrayOf("settings", "put", "global", "transition_animation_scale", transAnim)) }
        runCatching { command(arrayOf("settings", "put", "global", "animator_duration_scale", animatorAnim)) }
        if (boosted) {
            runCatching { command(arrayOf("cmd", "power", "set-fixed-performance-mode-enabled", "false")) }
            if (!packageName.isNullOrBlank() && SAFE_PKG_REGEX.matches(packageName)) {
                runCatching { command(arrayOf("cmd", "game", "mode", "standard", packageName)) }
            }
        }
    }
}
