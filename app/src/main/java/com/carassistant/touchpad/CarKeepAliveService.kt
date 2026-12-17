package com.carassistant.touchpad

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
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Conditional foreground keep-alive service.
 *
 * Runs ONLY when ALL three conditions hold simultaneously:
 *   1. The user has opened the app in this session ([appSessionOpened] == true).
 *   2. Accessibility permission is enabled and connected ([CarTouchpadAccessibilityService.instance] != null).
 *   3. A car projection display (CarLife / CarWith / Car+ / etc.) is connected (targetDisplayInfo != null).
 *
 * Whenever any condition becomes false (car disconnected, accessibility turned off, or user exits /
 * swipes away the app), this service stops itself immediately so the OS is free to reclaim the process.
 */
class CarKeepAliveService : Service() {

    companion object {
        private const val CHANNEL_ID = "car_keep_alive_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_SYNC = "com.carassistant.touchpad.action.SYNC_KEEP_ALIVE"

        @Volatile
        var appSessionOpened: Boolean = false
            private set

        @Volatile
        var isRunning: Boolean = false
            private set

        fun markAppOpened(context: Context) {
            appSessionOpened = true
            syncState(context)
        }

        fun markAppClosed(context: Context) {
            appSessionOpened = false
            syncState(context)
        }

        fun shouldKeepAlive(): Boolean {
            if (!appSessionOpened) return false
            val service = CarTouchpadAccessibilityService.instance ?: return false
            return service.targetDisplayInfo != null
        }

        fun syncState(context: Context) {
            val appCtx = context.applicationContext
            val targetShouldRun = shouldKeepAlive()
            if (targetShouldRun) {
                val intent = Intent(appCtx, CarKeepAliveService::class.java).apply {
                    action = ACTION_SYNC
                }
                try {
                    ContextCompat.startForegroundService(appCtx, intent)
                } catch (e: Throwable) {
                    TouchpadLogger.error("启动前台保活服务失败: ${e.javaClass.simpleName}: ${e.message}")
                }
            } else if (isRunning) {
                try {
                    appCtx.stopService(Intent(appCtx, CarKeepAliveService::class.java))
                } catch (e: Throwable) {
                    TouchpadLogger.error("停止前台保活服务失败: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val display = CarTouchpadAccessibilityService.instance?.targetDisplayInfo
        val notification = buildNotification(display)

        // Always promote to foreground first on startForegroundService() to avoid
        // ForegroundServiceDidNotStartInTimeException, then stop immediately if state changed in transit.
        val startedForeground = promoteToForeground(notification)
        if (!startedForeground || !shouldKeepAlive()) {
            stopSelfSafely()
            return START_NOT_STICKY
        }

        if (!isRunning) {
            isRunning = true
            TouchpadLogger.log("前台保活服务已启动（息屏/锁屏防清理）")
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        TouchpadLogger.log("检测到应用从最近任务移除，停止前台保活服务")
        appSessionOpened = false
        stopSelfSafely()
    }

    override fun onDestroy() {
        if (isRunning) {
            isRunning = false
            TouchpadLogger.log("前台保活服务已停止")
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground(notification: Notification): Boolean {
        return try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
            true
        } catch (e: Throwable) {
            TouchpadLogger.error("进入前台服务状态失败: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    private fun stopSelfSafely() {
        isRunning = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.keep_alive_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.keep_alive_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(display: DisplayInfoModel?): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (display != null) {
            getString(
                R.string.keep_alive_notification_text_connected,
                display.name,
                display.width,
                display.height
            )
        } else {
            getString(R.string.keep_alive_notification_text_default)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_car)
            .setContentTitle(getString(R.string.keep_alive_notification_title))
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
