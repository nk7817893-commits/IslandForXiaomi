package com.aircapsule.hyperos

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.aircapsule.hyperos.data.CapsulePrefs

class AirCapsuleApp : Application() {

    lateinit var prefs: CapsulePrefs
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = CapsulePrefs(this)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_KEEP_ALIVE = "air_capsule_keep_alive"

        @Volatile
        lateinit var instance: AirCapsuleApp
            private set
    }
}
