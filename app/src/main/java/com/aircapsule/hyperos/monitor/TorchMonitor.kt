package com.aircapsule.hyperos.monitor

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aircapsule.hyperos.data.CapsuleStateManager

/**
 * Monitors flashlight/torch state via CameraManager.TorchCallback
 * and provides direct turn-off via setTorchMode(cameraId, false).
 */
class TorchMonitor(context: Context) : CapsuleStateManager.TorchActionBridge {

    private val appContext = context.applicationContext
    private val cameraManager =
        appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isStarted = false

    @Volatile
    private var activeTorchCameraId: String? = null

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            super.onTorchModeChanged(cameraId, enabled)
            Log.d(TAG, "Torch changed cameraId=$cameraId enabled=$enabled")
            if (enabled) {
                activeTorchCameraId = cameraId
                CapsuleStateManager.updateTorch(true, cameraId)
            } else if (activeTorchCameraId == null || activeTorchCameraId == cameraId) {
                activeTorchCameraId = null
                CapsuleStateManager.updateTorch(false, null)
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            super.onTorchModeUnavailable(cameraId)
            if (activeTorchCameraId == cameraId) {
                activeTorchCameraId = null
                CapsuleStateManager.updateTorch(false, null)
            }
        }
    }

    fun start() {
        if (isStarted) return
        val cm = cameraManager ?: return
        isStarted = true
        CapsuleStateManager.torchBridge = this
        try {
            cm.registerTorchCallback(torchCallback, mainHandler)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to register TorchCallback", t)
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        if (CapsuleStateManager.torchBridge === this) {
            CapsuleStateManager.torchBridge = null
        }
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "Error unregistering TorchCallback", t)
        }
        activeTorchCameraId = null
        CapsuleStateManager.updateTorch(false, null)
    }

    override fun turnOffTorch(): Boolean {
        val cm = cameraManager ?: return false
        val targetCameraId = activeTorchCameraId ?: findDefaultFlashCameraId(cm) ?: return false
        return try {
            cm.setTorchMode(targetCameraId, false)
            activeTorchCameraId = null
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to turn off torch for cameraId=$targetCameraId", t)
            false
        }
    }

    private fun findDefaultFlashCameraId(cm: CameraManager): String? {
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val characteristics = cm.getCameraCharacteristics(id)
                val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = characteristics.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed querying camera flash IDs", t)
            null
        }
    }

    companion object {
        private const val TAG = "TorchMonitor"
    }
}
