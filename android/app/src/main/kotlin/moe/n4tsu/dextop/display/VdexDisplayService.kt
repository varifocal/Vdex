package moe.n4tsu.dextop.display

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import moe.n4tsu.dextop.MainActivity
import moe.n4tsu.dextop.R

/**
 * Foreground service keeping [VdexDisplayHost]'s TCP listener and USB OTG loop alive
 * when the Vdex app is backgrounded or the host screen dims (prevents Android 14-16
 * cached-app freezing from silently dropping inbound TCP connections on port 47920).
 */
class VdexDisplayService : Service() {

    companion object {
        private const val TAG = "VdexDisplayService"
        private const val CHANNEL_ID = "vdex_display_host"
        private const val NOTIFICATION_ID = 47920

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, VdexDisplayService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Unable to start VdexDisplayService: ${err.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, VdexDisplayService::class.java))
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            Log.w(TAG, "startForeground failed: ${err.message}")
        }
        acquireLocks()
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vdex:display-host")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
        if (wifiLock == null) {
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "vdex:display-wifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Vdex Display", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Keeps the Vdex Display streaming server reachable over Wi-Fi and USB"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val status = VdexDisplayHost.currentStatus(this)
        val addrs = (status["addresses"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        val port = (status["port"] as? Int) ?: VdexDisplayProtocol.DEFAULT_PORT
        val hostText = addrs.firstOrNull()?.let { "$it:$port" } ?: "port $port"
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Vdex Display active")
            .setContentText("Listening on $hostText")
            .setSmallIcon(R.drawable.ic_qs_dextop_display)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }
}
