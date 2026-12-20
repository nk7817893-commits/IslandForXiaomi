package com.aircapsule.hyperos.service

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.aircapsule.hyperos.data.CapsuleItem
import com.aircapsule.hyperos.data.CapsuleStateManager

/**
 * Detects active media sessions via NotificationListenerService + MediaSessionManager.
 * Strict rule: publishes the Media capsule ONLY when PlaybackState.STATE_PLAYING is active.
 */
class MediaCapsuleNotificationListener :
    NotificationListenerService(),
    CapsuleStateManager.MediaActionBridge {

    private var mediaSessionManager: MediaSessionManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trackedControllers = LinkedHashMap<String, ControllerEntry>()

    @Volatile
    private var activePlayingPackage: String? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateTrackedControllers(controllers.orEmpty())
        }

    private data class ControllerEntry(
        val controller: MediaController,
        val callback: MediaController.Callback
    )

    override fun onCreate() {
        super.onCreate()
        CapsuleStateManager.mediaBridge = this
        mediaSessionManager =
            getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "NotificationListener connected — registering MediaSessionManager listener")
        CapsuleStateManager.mediaBridge = this
        registerActiveSessionsListener()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "NotificationListener disconnected")
        unregisterActiveSessionsListener()
        clearAllControllers()
        CapsuleStateManager.clearMedia()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Lightweight nudge in case a media app started playing after listener reconnect
        if (trackedControllers.isEmpty()) {
            refreshSessionsNow()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null && sbn.packageName == activePlayingPackage) {
            refreshSessionsNow()
        }
    }

    override fun onDestroy() {
        unregisterActiveSessionsListener()
        clearAllControllers()
        if (CapsuleStateManager.mediaBridge === this) {
            CapsuleStateManager.mediaBridge = null
        }
        CapsuleStateManager.clearMedia()
        super.onDestroy()
    }

    private fun registerActiveSessionsListener() {
        val msm = mediaSessionManager ?: return
        val component = ComponentName(this, MediaCapsuleNotificationListener::class.java)
        try {
            msm.addOnActiveSessionsChangedListener(sessionsChangedListener, component, mainHandler)
            updateTrackedControllers(msm.getActiveSessions(component))
        } catch (se: SecurityException) {
            Log.w(TAG, "Notification access not yet granted for active media sessions", se)
        } catch (t: Throwable) {
            Log.e(TAG, "Error registering active sessions listener", t)
        }
    }

    private fun refreshSessionsNow() {
        val msm = mediaSessionManager ?: return
        val component = ComponentName(this, MediaCapsuleNotificationListener::class.java)
        try {
            updateTrackedControllers(msm.getActiveSessions(component))
        } catch (_: Throwable) {
            // Permission revoked or service disconnected
        }
    }

    private fun unregisterActiveSessionsListener() {
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Throwable) {
            // Ignore
        }
    }

    private fun updateTrackedControllers(controllers: List<MediaController>) {
        val incomingKeys = controllers.map { controllerKey(it) }.toSet()

        // Remove stale controllers
        val iterator = trackedControllers.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            if (key !in incomingKeys) {
                try {
                    entry.controller.unregisterCallback(entry.callback)
                } catch (_: Throwable) {
                }
                iterator.remove()
            }
        }

        // Register new controllers
        for (controller in controllers) {
            val key = controllerKey(controller)
            if (trackedControllers.containsKey(key)) continue
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publishBestPlayingSession()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publishBestPlayingSession()
                }

                override fun onSessionDestroyed() {
                    mainHandler.post {
                        trackedControllers.remove(key)?.let {
                            try {
                                it.controller.unregisterCallback(it.callback)
                            } catch (_: Throwable) {
                            }
                        }
                        publishBestPlayingSession()
                    }
                }
            }
            try {
                controller.registerCallback(callback, mainHandler)
                trackedControllers[key] = ControllerEntry(controller, callback)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed registering MediaController callback for ${controller.packageName}", t)
            }
        }

        publishBestPlayingSession()
    }

    private fun clearAllControllers() {
        for (entry in trackedControllers.values) {
            try {
                entry.controller.unregisterCallback(entry.callback)
            } catch (_: Throwable) {
            }
        }
        trackedControllers.clear()
        activePlayingPackage = null
    }

    /**
     * Picks the currently PLAYING session (PlaybackState.STATE_PLAYING).
     * If nothing is actively playing, immediately clears the Media capsule.
     */
    private fun publishBestPlayingSession() {
        val playingEntries = trackedControllers.values.filter { entry ->
            entry.controller.playbackState?.state == PlaybackState.STATE_PLAYING
        }

        val chosen = playingEntries.firstOrNull {
            it.controller.packageName == activePlayingPackage
        } ?: playingEntries.firstOrNull()

        if (chosen == null) {
            activePlayingPackage = null
            CapsuleStateManager.clearMedia()
            return
        }

        val controller = chosen.controller
        val playbackState = controller.playbackState ?: run {
            CapsuleStateManager.clearMedia()
            return
        }

        if (playbackState.state != PlaybackState.STATE_PLAYING) {
            activePlayingPackage = null
            CapsuleStateManager.clearMedia()
            return
        }

        activePlayingPackage = controller.packageName
        val metadata = controller.metadata

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: "Playing Media"
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val scaledArt = rawArt?.let { scaleBitmapIfNeeded(it, MAX_ALBUM_ART_PX) }

        val lastUpdateElapsed = if (playbackState.lastPositionUpdateTime > 0L) {
            playbackState.lastPositionUpdateTime
        } else {
            SystemClock.elapsedRealtime()
        }

        CapsuleStateManager.updateMedia(
            CapsuleItem.MediaItem(
                title = title,
                artist = artist,
                albumArt = scaledArt,
                positionMs = playbackState.position.coerceAtLeast(0L),
                durationMs = duration,
                isPlaying = true,
                playbackSpeed = playbackState.playbackSpeed.takeIf { it > 0f } ?: 1f,
                lastPositionUpdateElapsedMs = lastUpdateElapsed,
                packageName = controller.packageName
            )
        )
    }

    private fun findTargetController(): MediaController? {
        val currentPkg = activePlayingPackage
        return trackedControllers.values.firstOrNull {
            it.controller.packageName == currentPkg &&
                it.controller.playbackState?.state == PlaybackState.STATE_PLAYING
        }?.controller ?: trackedControllers.values.firstOrNull {
            it.controller.playbackState?.state == PlaybackState.STATE_PLAYING
        }?.controller ?: trackedControllers.values.firstOrNull()?.controller
    }

    override fun skipToPrevious() {
        try {
            findTargetController()?.transportControls?.skipToPrevious()
        } catch (t: Throwable) {
            Log.w(TAG, "skipToPrevious failed", t)
        }
    }

    override fun togglePlayPause() {
        val controller = findTargetController() ?: return
        try {
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "togglePlayPause failed", t)
        }
    }

    override fun skipToNext() {
        try {
            findTargetController()?.transportControls?.skipToNext()
        } catch (t: Throwable) {
            Log.w(TAG, "skipToNext failed", t)
        }
    }

    private fun controllerKey(controller: MediaController): String {
        return "${controller.packageName}:${controller.sessionToken.hashCode()}"
    }

    private fun scaleBitmapIfNeeded(source: Bitmap, maxSizePx: Int): Bitmap {
        if (source.width <= maxSizePx && source.height <= maxSizePx) return source
        val ratio = minOf(
            maxSizePx.toFloat() / source.width.toFloat(),
            maxSizePx.toFloat() / source.height.toFloat()
        )
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    companion object {
        private const val TAG = "MediaCapsuleNLS"
        private const val MAX_ALBUM_ART_PX = 256
    }
}
