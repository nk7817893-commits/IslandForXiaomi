package com.aircapsule.hyperos.data

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Centralized, thread-safe state hub shared across AccessibilityService,
 * ForegroundService monitors, and Media NotificationListenerService.
 * Strictly tracks only: Calls, Active Media, Torch, Hotspot, and UI Alignment Preview.
 */
object CapsuleStateManager {

    interface StateListener {
        fun onCapsuleItemsChanged(items: List<CapsuleItem>)
    }

    interface CallActionBridge {
        fun endCall(): Boolean
        fun toggleSpeakerphone(): Boolean
        fun isSpeakerphoneOn(): Boolean
    }

    interface MediaActionBridge {
        fun skipToPrevious()
        fun togglePlayPause()
        fun skipToNext()
    }

    interface TorchActionBridge {
        fun turnOffTorch(): Boolean
    }

    interface HotspotActionBridge {
        fun turnOffOrOpenHotspotSettings()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<StateListener>()
    private val lock = Any()

    @Volatile
    private var callItem: CapsuleItem.CallItem? = null

    @Volatile
    private var mediaItem: CapsuleItem.MediaItem? = null

    @Volatile
    private var torchItem: CapsuleItem.TorchItem? = null

    @Volatile
    private var hotspotItem: CapsuleItem.HotspotItem? = null

    @Volatile
    private var previewItem: CapsuleItem.PreviewItem? = null

    private var previewExpireRunnable: Runnable? = null

    @Volatile
    var callBridge: CallActionBridge? = null

    @Volatile
    var mediaBridge: MediaActionBridge? = null

    @Volatile
    var torchBridge: TorchActionBridge? = null

    @Volatile
    var hotspotBridge: HotspotActionBridge? = null

    fun addListener(listener: StateListener) {
        listeners.add(listener)
        val snapshot = buildSortedItems()
        mainHandler.post { listener.onCapsuleItemsChanged(snapshot) }
    }

    fun removeListener(listener: StateListener) {
        listeners.remove(listener)
    }

    fun getCurrentItems(): List<CapsuleItem> = buildSortedItems()

    fun updateCall(item: CapsuleItem.CallItem?) {
        synchronized(lock) {
            if (callItem == item) return
            callItem = item
        }
        notifyListenersImmediate()
    }

    fun clearCall() {
        synchronized(lock) {
            if (callItem == null) return
            callItem = null
        }
        notifyListenersImmediate()
    }

    fun updateMedia(item: CapsuleItem.MediaItem?) {
        val next = if (item != null && item.isPlaying) item else null
        synchronized(lock) {
            if (mediaItem == next) return
            mediaItem = next
        }
        notifyListenersImmediate()
    }

    fun clearMedia() {
        synchronized(lock) {
            if (mediaItem == null) return
            mediaItem = null
        }
        notifyListenersImmediate()
    }

    fun updateTorch(isOn: Boolean, cameraId: String?) {
        val next = if (isOn) CapsuleItem.TorchItem(cameraId) else null
        synchronized(lock) {
            if (torchItem == next) return
            torchItem = next
        }
        notifyListenersImmediate()
    }

    fun updateHotspot(isOn: Boolean) {
        val next = if (isOn) CapsuleItem.HotspotItem(true) else null
        synchronized(lock) {
            if (hotspotItem == next) return
            hotspotItem = next
        }
        notifyListenersImmediate()
    }

    /**
     * Shows a temporary alignment preview pill around the punch-hole camera
     * while the user adjusts X/Y/Scale sliders in MainActivity.
     */
    fun showPreview(durationMs: Long = 3500L) {
        val expiresAt = SystemClock.elapsedRealtime() + durationMs
        synchronized(lock) {
            previewItem = CapsuleItem.PreviewItem(expiresAt)
        }
        previewExpireRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            synchronized(lock) {
                previewItem = null
            }
            notifyListenersImmediate()
        }
        previewExpireRunnable = runnable
        mainHandler.postDelayed(runnable, durationMs)
        notifyListenersImmediate()
    }

    fun clearPreview() {
        previewExpireRunnable?.let { mainHandler.removeCallbacks(it) }
        previewExpireRunnable = null
        synchronized(lock) {
            if (previewItem == null) return
            previewItem = null
        }
        notifyListenersImmediate()
    }

    fun endCall(): Boolean = callBridge?.endCall() ?: false

    fun toggleSpeakerphone(): Boolean {
        val newSpeaker = callBridge?.toggleSpeakerphone() ?: return false
        synchronized(lock) {
            val current = callItem ?: return newSpeaker
            callItem = current.copy(isSpeakerOn = newSpeaker)
        }
        notifyListenersImmediate()
        return newSpeaker
    }

    fun mediaPrevious() {
        mediaBridge?.skipToPrevious()
    }

    fun mediaPlayPause() {
        mediaBridge?.togglePlayPause()
    }

    fun mediaNext() {
        mediaBridge?.skipToNext()
    }

    fun turnOffTorch(): Boolean {
        val result = torchBridge?.turnOffTorch() ?: false
        if (result) {
            updateTorch(false, null)
        }
        return result
    }

    fun turnOffOrOpenHotspotSettings() {
        hotspotBridge?.turnOffOrOpenHotspotSettings()
    }

    private fun buildSortedItems(): List<CapsuleItem> {
        synchronized(lock) {
            val result = ArrayList<CapsuleItem>(4)
            callItem?.let(result::add)
            mediaItem?.let(result::add)
            torchItem?.let(result::add)
            hotspotItem?.let(result::add)
            if (result.isEmpty()) {
                previewItem?.let(result::add)
            }
            result.sortByDescending { it.priority }
            return result
        }
    }

    private fun notifyListenersImmediate() {
        val snapshot = buildSortedItems()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it.onCapsuleItemsChanged(snapshot) }
        } else {
            mainHandler.postAtFrontOfQueue {
                listeners.forEach { it.onCapsuleItemsChanged(snapshot) }
            }
        }
    }
}
