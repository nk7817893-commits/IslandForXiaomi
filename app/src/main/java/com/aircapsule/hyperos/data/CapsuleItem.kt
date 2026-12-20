package com.aircapsule.hyperos.data

import android.graphics.Bitmap
import android.telephony.TelephonyManager

/**
 * Represents live activities rendered inside the Air Capsule ViewPager2.
 * Note: Wi-Fi is strictly excluded by design.
 */
sealed class CapsuleItem {
    abstract val id: String
    abstract val priority: Int

    data class CallItem(
        val callState: Int,
        val displayTitle: String,
        val startTimeElapsedMs: Long,
        val isIncoming: Boolean,
        val isSpeakerOn: Boolean
    ) : CapsuleItem() {
        override val id: String = ID
        override val priority: Int = if (callState == TelephonyManager.CALL_STATE_RINGING) 110 else 100

        companion object {
            const val ID = "capsule_call"
        }
    }

    data class MediaItem(
        val title: String,
        val artist: String,
        val albumArt: Bitmap?,
        val positionMs: Long,
        val durationMs: Long,
        val isPlaying: Boolean,
        val playbackSpeed: Float,
        val lastPositionUpdateElapsedMs: Long,
        val packageName: String
    ) : CapsuleItem() {
        override val id: String = ID
        override val priority: Int = 60

        companion object {
            const val ID = "capsule_media"
        }
    }

    data class TorchItem(
        val cameraId: String?
    ) : CapsuleItem() {
        override val id: String = ID
        override val priority: Int = 40

        companion object {
            const val ID = "capsule_torch"
        }
    }

    data class HotspotItem(
        val isEnabled: Boolean = true
    ) : CapsuleItem() {
        override val id: String = ID
        override val priority: Int = 20

        companion object {
            const val ID = "capsule_hotspot"
        }
    }

    data class PreviewItem(
        val expiresAtElapsedMs: Long
    ) : CapsuleItem() {
        override val id: String = ID
        override val priority: Int = 1

        companion object {
            const val ID = "capsule_preview"
        }
    }
}
