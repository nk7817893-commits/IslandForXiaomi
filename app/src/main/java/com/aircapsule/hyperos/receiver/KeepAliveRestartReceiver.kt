package com.aircapsule.hyperos.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aircapsule.hyperos.AirCapsuleApp
import com.aircapsule.hyperos.service.KeepAliveForegroundService

/**
 * Triggered by AlarmManager / direct broadcast 100ms after onTaskRemoved() or kill.
 */
class KeepAliveRestartReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == KeepAliveForegroundService.ACTION_REVIVE_SERVICE) {
            val app = context.applicationContext as? AirCapsuleApp
            val enabled = app?.prefs?.capsuleEnabled ?: true
            if (enabled) {
                Log.d(TAG, "Reviving KeepAliveForegroundService")
                KeepAliveForegroundService.start(context.applicationContext)
            }
        }
    }

    companion object {
        private const val TAG = "KeepAliveRestartRx"
    }
}
