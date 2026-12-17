package com.example.muxmaster.cast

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.muxmaster.MainActivity
import com.example.muxmaster.R

object CastServiceBus {
    @Volatile
    var onStopRequested: (() -> Unit)? = null
}

/**
 * Cast yayını süresince `mediaPlayback` tipinde Foreground Service olarak çalışır.
 * Yayın boyunca Wi-Fi'ın uyku moduna geçip hız düşürmesini engellemek için
 * `WifiLock` (WIFI_MODE_FULL_LOW_LATENCY / WIFI_MODE_FULL_HIGH_PERF) ve
 * `PARTIAL_WAKE_LOCK` tutar; yayın durduğunda tüm kilitleri temizler.
 */
class CastForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannelIfNeeded()
        val initialNotif = buildNotification(
            title = "MuxMaster Cast",
            text = "Yayın hazırlanıyor..."
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    initialNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIF_ID, initialNotif)
            }
        } catch (_: Exception) {
            runCatching { startForeground(NOTIF_ID, initialNotif) }
        }
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_UPDATE -> {
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "TV"
                val mediaTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE) ?: "Medya yayını"
                acquireLocks()
                val notif = buildNotification(
                    title = "TV'de Oynatılıyor · $deviceName",
                    text = mediaTitle
                )
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                try {
                    nm?.notify(NOTIF_ID, notif)
                } catch (_: SecurityException) {
                }
            }

            ACTION_STOP_FROM_NOTIF -> {
                CastServiceBus.onStopRequested?.invoke()
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            ACTION_STOP -> {
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "MuxMaster:CastWakeLock"
                ).apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
            }
        }

        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "MuxMaster:CastWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null

        runCatching {
            wifiLock?.let { if (it.isHeld) it.release() }
        }
        wifiLock = null
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_CAST_CONTROLS
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPendingIntent = PendingIntent.getActivity(this, 10, openIntent, piFlags)

        val stopIntent = Intent(this, CastForegroundService::class.java).apply {
            action = ACTION_STOP_FROM_NOTIF
        }
        val stopPendingIntent = PendingIntent.getService(this, 11, stopIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast_tv)
            .setColor(0xFF66C2B4.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Durdur",
                stopPendingIntent
            )
            .build()
    }

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Cast Yayını",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "TV'ye kablosuz video yayını sırasında bağlantıyı korur"
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    companion object {
        const val ACTION_OPEN_CAST_CONTROLS = "com.example.muxmaster.cast.ACTION_OPEN_CAST_CONTROLS"
        private const val CHANNEL_ID = "cast_playback_channel"
        private const val NOTIF_ID = 4243
        private const val ACTION_START = "com.example.muxmaster.cast.ACTION_START"
        private const val ACTION_UPDATE = "com.example.muxmaster.cast.ACTION_UPDATE"
        private const val ACTION_STOP = "com.example.muxmaster.cast.ACTION_STOP"
        private const val ACTION_STOP_FROM_NOTIF = "com.example.muxmaster.cast.ACTION_STOP_FROM_NOTIF"
        private const val EXTRA_DEVICE_NAME = "extra_device_name"
        private const val EXTRA_MEDIA_TITLE = "extra_media_title"

        fun start(context: Context, deviceName: String, mediaTitle: String) {
            val intent = Intent(context, CastForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DEVICE_NAME, deviceName)
                putExtra(EXTRA_MEDIA_TITLE, mediaTitle)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun update(context: Context, deviceName: String, mediaTitle: String) {
            val intent = Intent(context, CastForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_DEVICE_NAME, deviceName)
                putExtra(EXTRA_MEDIA_TITLE, mediaTitle)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CastForegroundService::class.java))
            }
        }
    }
}
