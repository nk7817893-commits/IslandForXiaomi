package com.aircapsule.hyperos.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.aircapsule.hyperos.data.CapsuleStateManager

/**
 * Monitors Portable Hotspot state ONLY via android.net.wifi.WIFI_AP_STATE_CHANGED.
 * Wi-Fi client connectivity/state is strictly excluded by design.
 */
class HotspotMonitor(context: Context) : CapsuleStateManager.HotspotActionBridge {

    private val appContext = context.applicationContext

    @Volatile
    private var isStarted = false

    private var receiverRegistered = false

    private val hotspotReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != ACTION_WIFI_AP_STATE_CHANGED) return
            val state = intent.getIntExtra(EXTRA_WIFI_AP_STATE, WIFI_AP_STATE_FAILED)
            Log.d(TAG, "WIFI_AP_STATE_CHANGED -> state=$state")
            when (state) {
                WIFI_AP_STATE_ENABLED -> CapsuleStateManager.updateHotspot(true)
                WIFI_AP_STATE_DISABLING,
                WIFI_AP_STATE_DISABLED,
                WIFI_AP_STATE_FAILED -> CapsuleStateManager.updateHotspot(false)
            }
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        CapsuleStateManager.hotspotBridge = this

        if (!receiverRegistered) {
            try {
                val filter = IntentFilter(ACTION_WIFI_AP_STATE_CHANGED)
                ContextCompat.registerReceiver(
                    appContext,
                    hotspotReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                receiverRegistered = true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed registering WIFI_AP_STATE_CHANGED receiver", t)
            }
        }

        // Check if Portable Hotspot is already enabled when monitor starts
        syncInitialHotspotState()
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        if (CapsuleStateManager.hotspotBridge === this) {
            CapsuleStateManager.hotspotBridge = null
        }
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(hotspotReceiver)
            } catch (_: IllegalArgumentException) {
                // Already unregistered
            } finally {
                receiverRegistered = false
            }
        }
        CapsuleStateManager.updateHotspot(false)
    }

    private fun syncInitialHotspotState() {
        try {
            val wifiManager =
                appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val method = wifiManager.javaClass.getMethod("getWifiApState")
            val state = method.invoke(wifiManager) as? Int ?: return
            CapsuleStateManager.updateHotspot(state == WIFI_AP_STATE_ENABLED)
        } catch (t: Throwable) {
            Log.d(TAG, "Initial hotspot state query unavailable: ${t.message}")
        }
    }

    /**
     * Attempts to disable Wi-Fi tethering directly when privileged/permitted,
     * otherwise gracefully opens the system Tethering & Hotspot settings panel.
     */
    override fun turnOffOrOpenHotspotSettings() {
        val stoppedDirectly = tryStopTetheringDirectly()
        if (!stoppedDirectly) {
            openTetheringSettings()
        }
    }

    private fun tryStopTetheringDirectly(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val stopMethod = cm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
            stopMethod.invoke(cm, TETHERING_WIFI)
            true
        } catch (t: Throwable) {
            Log.d(TAG, "Direct stopTethering unavailable on non-system app; opening settings")
            false
        }
    }

    private fun openTetheringSettings() {
        val candidates = listOf(
            Intent(ACTION_TETHER_SETTINGS),
            Intent().setClassName(
                "com.android.settings",
                "com.android.settings.TetherSettings"
            ),
            Intent(Settings.ACTION_WIRELESS_SETTINGS)
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                if (intent.resolveActivity(appContext.packageManager) != null) {
                    appContext.startActivity(intent)
                    return
                }
            } catch (_: Throwable) {
                // Try next fallback
            }
        }
        try {
            appContext.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to open hotspot settings", t)
        }
    }

    companion object {
        private const val TAG = "HotspotMonitor"
        const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
        private const val EXTRA_WIFI_AP_STATE = "wifi_state"
        private const val ACTION_TETHER_SETTINGS = "android.settings.TETHER_SETTINGS"

        // Standard hidden Android WifiManager AP state constants
        private const val WIFI_AP_STATE_DISABLING = 10
        private const val WIFI_AP_STATE_DISABLED = 11
        private const val WIFI_AP_STATE_ENABLING = 12
        private const val WIFI_AP_STATE_ENABLED = 13
        private const val WIFI_AP_STATE_FAILED = 14
        private const val TETHERING_WIFI = 0
    }
}
