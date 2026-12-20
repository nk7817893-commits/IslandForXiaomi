package com.aircapsule.hyperos.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.aircapsule.hyperos.AirCapsuleApp
import com.aircapsule.hyperos.data.CapsuleItem
import com.aircapsule.hyperos.data.CapsuleStateManager
import com.aircapsule.hyperos.monitor.MonitorCoordinator
import com.aircapsule.hyperos.overlay.CapsuleOverlayController

/**
 * Primary decoupled overlay host for HyperOS 1 survival.
 * Renders the Air Capsule strictly via WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
 * so it persists even when MainActivity is swiped from Recent Apps or the screen is locked.
 */
class AirCapsuleAccessibilityService :
    AccessibilityService(),
    CapsuleStateManager.StateListener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private var overlayController: CapsuleOverlayController? = null
    private var monitorTokenHeld = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "AirCapsuleAccessibilityService connected")
        isRunning = true

        val prefs = AirCapsuleApp.instance.prefs
        prefs.registerListener(this)

        overlayController = CapsuleOverlayController(this, prefs).also {
            it.initialize()
        }

        if (!monitorTokenHeld) {
            MonitorCoordinator.acquire(applicationContext)
            monitorTokenHeld = true
        }

        CapsuleStateManager.addListener(this)

        if (prefs.capsuleEnabled) {
            KeepAliveForegroundService.start(applicationContext)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Deliberately lightweight — no window content scraping or event overhead
    }

    override fun onInterrupt() {
        Log.w(TAG, "AirCapsuleAccessibilityService interrupted")
    }

    override fun onCapsuleItemsChanged(items: List<CapsuleItem>) {
        overlayController?.updateItems(items)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            "offset_x_dp", "offset_y_dp", "scale_percent", "capsule_enabled" -> {
                overlayController?.applyPrefsUpdate()
                if (key == "capsule_enabled") {
                    val enabled = AirCapsuleApp.instance.prefs.capsuleEnabled
                    if (enabled) {
                        KeepAliveForegroundService.start(applicationContext)
                        overlayController?.updateItems(CapsuleStateManager.getCurrentItems())
                    } else {
                        KeepAliveForegroundService.stop(applicationContext)
                    }
                }
            }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        isRunning = false
        AirCapsuleApp.instance.prefs.unregisterListener(this)
        CapsuleStateManager.removeListener(this)
        overlayController?.release()
        overlayController = null
        if (monitorTokenHeld) {
            MonitorCoordinator.release()
            monitorTokenHeld = false
        }
    }

    companion object {
        private const val TAG = "AirCapsuleA11ySvc"

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
