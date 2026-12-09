package dev.kevin.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.kevin.android.MainActivity
import dev.kevin.android.R

/**
 * Lightweight opt-in foreground service that keeps Kevin's SSH / kevind connection alive
 * while backgrounded on Android and dispatches high-priority "Needs You" and "Error" alerts.
 */
class KevinMonitorService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                lastStatusKey = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                val hostName = intent?.getStringExtra(EXTRA_HOST_NAME) ?: "Mac"
                val blockedCount = intent?.getIntExtra(EXTRA_BLOCKED_COUNT, 0) ?: 0
                val notif = buildStatusNotification(this, hostName, blockedCount)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_ID_STATUS,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIF_ID_STATUS, notif)
                }
                isRunning = true
                lastStatusKey = hostName to blockedCount
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        lastStatusKey = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var isRunning: Boolean = false

        @Volatile
        private var lastStatusKey: Pair<String, Int>? = null

        private fun buildStatusNotification(context: Context, hostName: String, blockedCount: Int): Notification {
            val openIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val subtitle = if (blockedCount > 0) {
                "$blockedCount agent(s) waiting for input on $hostName"
            } else {
                "Connected to $hostName — watching for Needs You & Errors"
            }
            return NotificationCompat.Builder(context, CHANNEL_STATUS)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Kevin Active")
                .setContentText(subtitle)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(openIntent)
                .build()
        }
        const val CHANNEL_STATUS = "kevin_connection_status"
        const val CHANNEL_ALERTS = "kevin_agent_alerts"
        const val NOTIF_ID_STATUS = 1001
        const val ACTION_START_OR_UPDATE = "dev.kevin.android.MONITOR_UPDATE"
        const val ACTION_STOP = "dev.kevin.android.MONITOR_STOP"
        const val EXTRA_HOST_NAME = "host_name"
        const val EXTRA_BLOCKED_COUNT = "blocked_count"
        const val EXTRA_SURFACE_ID = "surface_id"

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val statusChannel = NotificationChannel(
                CHANNEL_STATUS,
                "Kevin Connection",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps Kevin connected to your Mac over SSH in the background"
            }
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS,
                "Agent Alerts (Needs You & Errors)",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when a coding agent is waiting for approval or hits an error"
            }
            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(alertChannel)
        }

        fun startOrUpdate(context: Context, hostName: String, blockedCount: Int) {
            ensureChannels(context)
            val key = hostName to blockedCount
            if (isRunning) {
                if (lastStatusKey == key) return
                lastStatusKey = key
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                runCatching { nm.notify(NOTIF_ID_STATUS, buildStatusNotification(context, hostName, blockedCount)) }
                return
            }
            val intent = Intent(context, KevinMonitorService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_HOST_NAME, hostName)
                putExtra(EXTRA_BLOCKED_COUNT, blockedCount)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            isRunning = false
            lastStatusKey = null
            runCatching {
                context.stopService(Intent(context, KevinMonitorService::class.java))
            }
        }

        fun postAgentAlert(
            context: Context,
            surfaceId: String,
            title: String,
            body: String,
        ) {
            ensureChannels(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val tapIntent = PendingIntent.getActivity(
                context,
                surfaceId.hashCode(),
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_SURFACE_ID, surfaceId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(tapIntent)
                .build()
            runCatching { nm.notify(2000 + (surfaceId.hashCode() and 0x7FFF), notif) }
        }
    }
}
