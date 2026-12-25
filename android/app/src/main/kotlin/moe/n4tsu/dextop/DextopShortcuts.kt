package moe.n4tsu.dextop

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * Launcher shortcuts that toggle the Vdex virtual display without opening
 * the app first.
 */
internal object DextopShortcuts {
    private const val TAG = "DextopShortcuts"
    private const val SHORTCUT_ID = "dextop_start_display"
    private const val PIN_RESULT_ACTION = "moe.n4tsu.dextop.action.SHORTCUT_PIN_RESULT"
    private const val PIN_TIMEOUT_MS = 60_000L

    const val ACTION_START_DISPLAY = "app.freedextop.action.START_DISPLAY"
    private const val EXTRA_CLOSE_AFTER_START = "app.freedextop.extra.CLOSE_AFTER_START"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pinContext: Context? = null
    private var pinReceiver: BroadcastReceiver? = null
    private var pinCallback: ((Boolean?) -> Unit)? = null
    private val pinTimeout = Runnable {
        Log.i(TAG, "shortcut pin confirmation timed out")
        reportPinResult(null)
    }

    fun isStartDisplayAction(context: Context, intent: Intent?): Boolean =
        intent?.action == ACTION_START_DISPLAY && DextopIntentToken.isGenuine(context, intent)

    fun closesAfterStart(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_CLOSE_AFTER_START, false) == true

    fun startDisplayIntent(context: Context, closeAfterStart: Boolean = false): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_START_DISPLAY
            putExtra(EXTRA_CLOSE_AFTER_START, closeAfterStart)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            DextopIntentToken.attach(context, this)
        }

    fun publish(context: Context) {
        val shortcut = buildShortcut(context)
        val existing = ShortcutManagerCompat.getDynamicShortcuts(context)
            .firstOrNull { it.id == SHORTCUT_ID }
        runCatching {
            when {
                existing == null ->
                    ShortcutManagerCompat.setDynamicShortcuts(context, listOf(shortcut))
                existing.shortLabel != shortcut.shortLabel ||
                    existing.longLabel != shortcut.longLabel ||
                    DextopIntentToken.carriedBy(existing.intent) != DextopIntentToken.value(context) ->
                    ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))
            }
        }.onFailure { Log.w(TAG, "publishing the launcher shortcut failed", it) }
    }

    private fun buildShortcut(context: Context): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
            .setShortLabel(NativeStrings.text("nativeShortcutStartDisplay"))
            .setLongLabel(NativeStrings.text("nativeShortcutStartDisplayLong"))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_dextop))
            .setIntent(startDisplayIntent(context))
            .build()

    fun requestPin(activity: Activity, onResult: (Boolean?, String?) -> Unit) {
        val context = activity.applicationContext
        if (pinReceiver != null) {
            onResult(false, "A shortcut pin request is already waiting for confirmation.")
            return
        }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            onResult(false, "This launcher does not support pinned shortcuts.")
            return
        }
        val callback = pinCallbackIntent(context)
        pinContext = context
        pinCallback = { pinned -> onResult(pinned, null) }
        registerPinReceiver(context)
        mainHandler.postDelayed(pinTimeout, PIN_TIMEOUT_MS)
        val accepted = runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, buildShortcut(context), callback)
        }.getOrDefault(false)
        if (!accepted) {
            release()
            onResult(false, "The launcher rejected the pinned shortcut request.")
        }
    }

    fun release() {
        mainHandler.removeCallbacks(pinTimeout)
        val context = pinContext
        val receiver = pinReceiver
        if (context != null && receiver != null) {
            runCatching { context.unregisterReceiver(receiver) }
                .onFailure { Log.w(TAG, "unregistering the shortcut pin receiver failed", it) }
        }
        pinContext = null
        pinReceiver = null
        pinCallback = null
    }

    private fun registerPinReceiver(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                Log.i(TAG, "shortcut pinned")
                reportPinResult(true)
            }
        }
        val filter = IntentFilter(PIN_RESULT_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        pinReceiver = receiver
    }

    private fun pinCallbackIntent(context: Context): IntentSender {
        val intent = Intent(PIN_RESULT_ACTION).setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                },
        )
        return pending.intentSender
    }

    private fun reportPinResult(pinned: Boolean?) {
        val cb = pinCallback
        release()
        cb?.invoke(pinned)
    }
}
