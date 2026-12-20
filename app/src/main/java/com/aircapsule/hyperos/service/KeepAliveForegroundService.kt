package com.aircapsule.hyperos.service

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aircapsule.hyperos.AirCapsuleApp
import com.aircapsule.hyperos.R
import com.aircapsule.hyperos.monitor.MonitorCoordinator
import com.aircapsule.hyperos.receiver.KeepAliveRestartReceiver
import com.aircapsule.hyperos.ui.MainActivity

/**
 * HyperOS 1 anti-kill Foreground Service using foregroundServiceType="specialUse".
 * Automatically schedules a 100ms AlarmManager revival inside onTaskRemoved() and onDestroy().
 */
class KeepAliveForegroundService : Service() {

    private var monitorTokenHeld = false

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "KeepAliveForegroundService onCreate")
        startForegroundSafely()
        if (!monitorTokenHeld) {
            MonitorCoordinator.acquire(applicationContext)
            monitorTokenHeld = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely()
        if (!monitorTokenHeld) {
            MonitorCoordinator.acquire(applicationContext)
            monitorTokenHeld = true
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.w(TAG, "Task removed — scheduling 100ms HyperOS revival")
        scheduleRevivalAlarm(applicationContext, REVIVAL_DELAY_MS)
        sendImmediateRevivalBroadcast(applicationContext)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        Log.w(TAG, "KeepAliveForegroundService onDestroy — scheduling 100ms revival")
        if (monitorTokenHeld) {
            MonitorCoordinator.release()
            monitorTokenHeld = false
        }
        val shouldStayAlive = AirCapsuleApp.instance.prefs.capsuleEnabled
        if (shouldStayAlive) {
            scheduleRevivalAlarm(applicationContext, REVIVAL_DELAY_MS)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to enter foreground state", t)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, AirCapsuleApp.CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_capsule_status)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_keep_alive_text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "KeepAliveFGS"
        private const val NOTIFICATION_ID = 7001
        private const val REVIVAL_REQUEST_CODE = 7002
        const val REVIVAL_DELAY_MS = 100L
        const val ACTION_REVIVE_SERVICE = "com.aircapsule.hyperos.ACTION_REVIVE_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, KeepAliveForegroundService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (t: Throwable) {
                Log.w(TAG, "startForegroundService failed; scheduling alarm fallback", t)
                scheduleRevivalAlarm(context, REVIVAL_DELAY_MS)
            }
        }

        fun stop(context: Context) {
            cancelRevivalAlarm(context)
            context.stopService(Intent(context, KeepAliveForegroundService::class.java))
        }

        fun scheduleRevivalAlarm(context: Context, delayMs: Long = REVIVAL_DELAY_MS) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val revivalIntent = Intent(context, KeepAliveRestartReceiver::class.java).apply {
                action = ACTION_REVIVE_SERVICE
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REVIVAL_REQUEST_CODE,
                revivalIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pendingIntent
                        )
                    } else {
                        alarmManager.setAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pendingIntent
                        )
                    }
                } else {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                }
            } catch (se: SecurityException) {
                Log.w(TAG, "Exact alarm denied; falling back to setAndAllowWhileIdle", se)
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
        }

        private fun sendImmediateRevivalBroadcast(context: Context) {
            val broadcastIntent = Intent(context, KeepAliveRestartReceiver::class.java).apply {
                action = ACTION_REVIVE_SERVICE
            }
            context.sendBroadcast(broadcastIntent)
        }

        fun cancelRevivalAlarm(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val revivalIntent = Intent(context, KeepAliveRestartReceiver::class.java).apply {
                action = ACTION_REVIVE_SERVICE
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REVIVAL_REQUEST_CODE,
                revivalIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }
}
