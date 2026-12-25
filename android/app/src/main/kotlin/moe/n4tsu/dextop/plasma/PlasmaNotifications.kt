package moe.n4tsu.dextop.plasma

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

/** Action button on an Android notification, including optional RemoteInput reply fields. */
internal data class DextopNotificationAction(
    val title: String,
    val actionIntent: PendingIntent,
    val remoteInputs: List<RemoteInput> = emptyList(),
)

/** One entry of the notification center and desktop popup feed. */
internal data class DextopNotification(
    val key: String,
    val linux: Boolean,
    val app: String,
    val title: String,
    val text: String,
    val time: Long,
    val icon: Drawable?,
    /** Android package, or the Linux container id. */
    val owner: String,
    val clearable: Boolean,
    val contentIntent: PendingIntent? = null,
    val actions: List<DextopNotificationAction> = emptyList(),
    val isOngoing: Boolean = false,
    val isSilent: Boolean = false,
    val groupKey: String = owner,
    val subText: String = "",
    val summaryText: String = "",
    val bigText: String = "",
    val lines: List<Pair<String?, String>> = emptyList(),
    val picture: Bitmap? = null,
    val progress: Int = 0,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
)

/** Android and Linux notifications shown by the desktop notification tray and popups. */
internal object NotificationCenter {
    private val handler = Handler(Looper.getMainLooper())
    private val items = LinkedHashMap<String, DextopNotification>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val popupListeners = CopyOnWriteArrayList<(DextopNotification) -> Unit>()

    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }
    fun addPopupListener(listener: (DextopNotification) -> Unit) { popupListeners += listener }
    fun removePopupListener(listener: (DextopNotification) -> Unit) { popupListeners -= listener }

    /** Newest first. */
    fun all(): List<DextopNotification> = synchronized(items) { items.values.sortedByDescending { it.time } }

    fun count(): Int = synchronized(items) { items.size }

    fun put(item: DextopNotification, notifyPopup: Boolean = true) {
        synchronized(items) { items[item.key] = item }
        changed()
        if (notifyPopup) handler.post { popupListeners.forEach { it(item) } }
    }

    fun remove(key: String) {
        val removed = synchronized(items) { items.remove(key) != null }
        if (removed) changed()
    }

    fun removeWhere(predicate: (DextopNotification) -> Boolean) {
        val removed = synchronized(items) { items.values.removeAll(predicate) }
        if (removed) changed()
    }

    private fun changed() = handler.post { listeners.forEach { it() } }
}

/**
 * Reads Android's notifications for Plasma. Plasma grants itself the
 * notification-listener permission through the privileged shell.
 */
class DextopNotificationListener : NotificationListenerService() {
    companion object {
        @Volatile private var instance: DextopNotificationListener? = null

        fun component(context: Context) = ComponentName(context, DextopNotificationListener::class.java)

        fun isConnected(): Boolean = instance != null

        fun requestRebindIfNeeded(context: Context) {
            if (instance != null) return
            runCatching { requestRebind(component(context)) }
        }

        /** Dismisses an Android notification from Plasma's list. */
        fun cancel(key: String) {
            val active = instance
            if (active != null) {
                runCatching { active.cancelNotification(key.removePrefix("android:")) }
            } else {
                NotificationCenter.remove(key)
            }
        }

        /** The notification's tap action, if it is still posted. */
        internal fun contentIntent(key: String) = runCatching {
            instance?.activeNotifications?.firstOrNull { "android:${it.key}" == key }?.notification?.contentIntent
        }.getOrNull()

        /** Fires a notification action button, attaching RemoteInput text when provided. */
        internal fun sendAction(action: DextopNotificationAction, replyText: CharSequence? = null): Boolean {
            val ctx = instance ?: return false
            val fillIn = Intent()
            if (replyText != null && action.remoteInputs.isNotEmpty()) {
                val results = Bundle()
                action.remoteInputs.forEach { ri -> results.putCharSequence(ri.resultKey, replyText) }
                RemoteInput.addResultsToIntent(action.remoteInputs.toTypedArray(), fillIn, results)
            }
            return runCatching {
                val opts = android.app.ActivityOptions.makeBasic().apply {
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                    }
                }.toBundle()
                action.actionIntent.send(ctx, 0, fillIn, null, null, null, opts)
                true
            }.recoverCatching {
                action.actionIntent.send(ctx, 0, fillIn)
                true
            }.getOrDefault(false)
        }
    }

    private val appMetaCache = android.util.LruCache<String, Pair<String, Drawable?>>(64)

    override fun onListenerConnected() {
        instance = this
        runCatching { activeNotifications }.getOrNull()?.forEach { publish(it, notifyPopup = false) }
    }

    override fun onListenerDisconnected() {
        instance = null
        appMetaCache.evictAll()
        NotificationCenter.removeWhere { !it.linux }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = publish(sbn, notifyPopup = true)

    override fun onNotificationRemoved(sbn: StatusBarNotification) = NotificationCenter.remove("android:${sbn.key}")

    private fun publish(sbn: StatusBarNotification, notifyPopup: Boolean) {
        val notification = sbn.notification
        if (sbn.packageName == packageName) return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras
        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString().orEmpty()

        // Extract MessagingStyle messages or InboxStyle text lines (AOSP / PixelOS formatting)
        val parsedLines = ArrayList<Pair<String?, String>>()
        @Suppress("DEPRECATION")
        val msgBundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!msgBundles.isNullOrEmpty()) {
            for (raw in msgBundles.takeLast(8)) {
                val b = raw as? Bundle ?: continue
                val msgText = b.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (msgText.isEmpty()) continue
                val sender = b.getCharSequence("sender")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: runCatching {
                        @Suppress("DEPRECATION")
                        (b.getParcelable("sender_person") as? android.app.Person)?.name?.toString()?.trim()
                    }.getOrNull()?.takeIf { it.isNotEmpty() }
                parsedLines.add(sender to msgText)
            }
        } else {
            val inboxLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (!inboxLines.isNullOrEmpty()) {
                for (line in inboxLines.take(8)) {
                    val s = line?.toString()?.trim().orEmpty()
                    if (s.isNotEmpty()) parsedLines.add(null to s)
                }
            }
        }

        val text = shortText.ifBlank { bigText }.ifBlank {
            parsedLines.lastOrNull()?.let { (sender, body) -> if (sender != null) "$sender: $body" else body }.orEmpty()
        }
        if (title.isBlank() && text.isBlank() && parsedLines.isEmpty()) return

        // Extract BigPictureStyle bitmap safely downscaled for QS shade preview
        val rawPic = runCatching {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_PICTURE) as? Bitmap
        }.getOrNull()
        val picture = rawPic?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { bmp ->
            val maxDim = 480
            if (bmp.width <= maxDim && bmp.height <= maxDim) bmp
            else {
                val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height)
                runCatching {
                    Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * scale).toInt().coerceAtLeast(1),
                        (bmp.height * scale).toInt().coerceAtLeast(1),
                        true,
                    )
                }.getOrDefault(bmp)
            }
        }
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val (label, icon) = appMetaCache.get(sbn.packageName) ?: run {
            val l = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault(sbn.packageName)
            val i = runCatching { packageManager.getApplicationIcon(sbn.packageName) }.getOrNull()
            (l to i).also { appMetaCache.put(sbn.packageName, it) }
        }
        val mappedActions = notification.actions?.mapNotNull { act ->
            val pending = act.actionIntent ?: return@mapNotNull null
            val actionTitle = act.title?.toString()?.trim().orEmpty()
            if (actionTitle.isEmpty()) return@mapNotNull null
            DextopNotificationAction(
                title = actionTitle,
                actionIntent = pending,
                remoteInputs = act.remoteInputs?.toList().orEmpty(),
            )
        }.orEmpty()
        val ongoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val silent = !ongoing && runCatching {
            val ranking = Ranking()
            currentRanking?.getRanking(sbn.key, ranking) == true &&
                ranking.importance <= android.app.NotificationManager.IMPORTANCE_LOW
        }.getOrDefault(notification.priority <= Notification.PRIORITY_LOW)
        NotificationCenter.put(DextopNotification(
            key = "android:${sbn.key}", linux = false, app = label, title = title, text = text,
            time = notification.`when`.takeIf { it > 0 } ?: sbn.postTime, icon = icon,
            owner = sbn.packageName, clearable = sbn.isClearable,
            contentIntent = notification.contentIntent,
            actions = mappedActions,
            isOngoing = ongoing,
            isSilent = silent,
            groupKey = sbn.groupKey ?: sbn.packageName,
            subText = subText,
            summaryText = summaryText,
            bigText = bigText,
            lines = parsedLines,
            picture = picture,
            progress = progress,
            progressMax = progressMax,
            progressIndeterminate = progressIndeterminate,
        ), notifyPopup = notifyPopup)
    }
}
