package com.aircapsule.hyperos.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aircapsule.hyperos.AirCapsuleApp
import com.aircapsule.hyperos.service.KeepAliveForegroundService

/**
 * Revives the keep-alive service after reboot, app update, or unlocking the screen
 * (helpful against Xiaomi HyperOS 1 aggressive post-sleep throttling).
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_USER_PRESENT -> {
                val app = context.applicationContext as? AirCapsuleApp
                val enabled = app?.prefs?.capsuleEnabled ?: true
                if (enabled) {
                    Log.d(TAG, "Reviving service on $action")
                    KeepAliveForegroundService.start(context.applicationContext)
                }
            }
        }
    }

    companion object {
        private const val TAG = "BootCompletedRx"
    }
}
