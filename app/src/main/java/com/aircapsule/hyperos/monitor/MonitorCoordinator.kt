package com.aircapsule.hyperos.monitor

import android.content.Context

/**
 * Reference-counted coordinator shared by AirCapsuleAccessibilityService and
 * KeepAliveForegroundService so Call, Torch, and Hotspot monitors stay continuously
 * active without duplicate registrations even if HyperOS restarts one service.
 *
 * Strictly excludes any Wi-Fi monitoring.
 */
object MonitorCoordinator {

    private val lock = Any()
    private var refCount = 0

    private var callMonitor: CallMonitor? = null
    private var torchMonitor: TorchMonitor? = null
    private var hotspotMonitor: HotspotMonitor? = null

    fun acquire(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            refCount++
            if (callMonitor == null) {
                callMonitor = CallMonitor(appContext).also { it.start() }
            } else {
                callMonitor?.retryStartIfPermitted()
            }
            if (torchMonitor == null) {
                torchMonitor = TorchMonitor(appContext).also { it.start() }
            }
            if (hotspotMonitor == null) {
                hotspotMonitor = HotspotMonitor(appContext).also { it.start() }
            }
        }
    }

    fun refreshPermissions() {
        synchronized(lock) {
            callMonitor?.retryStartIfPermitted()
        }
    }

    fun release() {
        synchronized(lock) {
            if (refCount > 0) refCount--
            if (refCount == 0) {
                callMonitor?.stop()
                callMonitor = null
                torchMonitor?.stop()
                torchMonitor = null
                hotspotMonitor?.stop()
                hotspotMonitor = null
            }
        }
    }
}
