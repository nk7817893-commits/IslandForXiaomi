package com.aircapsule.hyperos.monitor

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.aircapsule.hyperos.R
import com.aircapsule.hyperos.data.CapsuleItem
import com.aircapsule.hyperos.data.CapsuleStateManager

/**
 * Monitors incoming (CALL_STATE_RINGING) and active/outgoing (CALL_STATE_OFFHOOK) phone calls.
 * Uses TelephonyCallback on Android 12+ with PhoneStateListener fallback on older versions,
 * plus an ACTION_PHONE_STATE_CHANGED broadcast fallback for HyperOS reliability.
 *
 * Enforces strict timer reset & immediate dismissal the exact millisecond CALL_STATE_IDLE fires.
 */
class CallMonitor(private val context: Context) : CapsuleStateManager.CallActionBridge {

    private val appContext = context.applicationContext
    private val telephonyManager =
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val telecomManager =
        appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isStarted = false

    @Volatile
    private var currentCallState: Int = TelephonyManager.CALL_STATE_IDLE

    @Volatile
    private var callStartElapsedMs: Long = 0L

    @Volatile
    private var wasRinging: Boolean = false

    @Volatile
    private var lastDisplayNumber: String? = null

    private var telephonyCallback: Any? = null

    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null

    private var phoneStateReceiverRegistered = false

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION")
            val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (!incomingNumber.isNullOrBlank()) {
                lastDisplayNumber = incomingNumber
            }
            val mappedState = when (stateStr) {
                TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
                TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
                TelephonyManager.EXTRA_STATE_IDLE -> TelephonyManager.CALL_STATE_IDLE
                else -> return
            }
            handleCallStateChanged(mappedState, lastDisplayNumber)
        }
    }

    fun start() {
        if (isStarted) return
        if (!hasReadPhoneStatePermission()) {
            Log.w(TAG, "READ_PHONE_STATE not granted; deferring CallMonitor registration")
            return
        }
        isStarted = true
        CapsuleStateManager.callBridge = this

        registerPhoneStateBroadcastFallback()
        mainHandler.post {
            registerTelephonyCallback()
            syncInitialCallState()
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        if (CapsuleStateManager.callBridge === this) {
            CapsuleStateManager.callBridge = null
        }

        mainHandler.removeCallbacksAndMessages(null)
        unregisterPhoneStateBroadcastFallback()
        mainHandler.post { unregisterTelephonyCallback() }
        resetAndDismissCall()
    }

    /**
     * Re-attempts registration after the user grants READ_PHONE_STATE while service is running.
     */
    fun retryStartIfPermitted() {
        if (!isStarted && hasReadPhoneStatePermission()) {
            start()
        }
    }

    private fun registerTelephonyCallback() {
        val tm = telephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback = CallStateCallbackApi31 { state ->
                    handleCallStateChanged(state, lastDisplayNumber)
                }
                telephonyCallback = callback
                tm.registerTelephonyCallback(appContext.mainExecutor, callback)
            } else {
                registerLegacyPhoneStateListener(tm)
            }
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException registering call state callback", se)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed registering TelephonyCallback; trying legacy listener", t)
            registerLegacyPhoneStateListener(tm)
        }
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyPhoneStateListener(tm: TelephonyManager) {
        try {
            val listener = object : PhoneStateListener() {
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    if (!phoneNumber.isNullOrBlank()) {
                        lastDisplayNumber = phoneNumber
                    }
                    handleCallStateChanged(state, lastDisplayNumber)
                }
            }
            legacyPhoneStateListener = listener
            tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException registering PhoneStateListener", se)
        }
    }

    @Suppress("DEPRECATION")
    private fun unregisterTelephonyCallback() {
        val tm = telephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let {
                    tm.unregisterTelephonyCallback(it)
                }
            }
            legacyPhoneStateListener?.let {
                tm.listen(it, PhoneStateListener.LISTEN_NONE)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Error unregistering telephony callback", t)
        } finally {
            telephonyCallback = null
            legacyPhoneStateListener = null
        }
    }

    private fun registerPhoneStateBroadcastFallback() {
        if (phoneStateReceiverRegistered) return
        try {
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            ContextCompat.registerReceiver(
                appContext,
                phoneStateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            phoneStateReceiverRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to register phone state broadcast fallback", t)
        }
    }

    private fun unregisterPhoneStateBroadcastFallback() {
        if (!phoneStateReceiverRegistered) return
        try {
            appContext.unregisterReceiver(phoneStateReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered
        } finally {
            phoneStateReceiverRegistered = false
        }
    }

    @Suppress("DEPRECATION")
    private fun syncInitialCallState() {
        val tm = telephonyManager ?: return
        if (!hasReadPhoneStatePermission()) return
        try {
            val initialState = tm.callState
            if (initialState != TelephonyManager.CALL_STATE_IDLE) {
                handleCallStateChanged(initialState, null)
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Cannot read initial callState", se)
        }
    }

    private fun handleCallStateChanged(newState: Int, number: String?) {
        when (newState) {
            TelephonyManager.CALL_STATE_IDLE -> {
                // Exact millisecond IDLE fires: flush callbacks, reset timer to 00:00, dismiss capsule
                resetAndDismissCall()
            }

            TelephonyManager.CALL_STATE_RINGING -> {
                val stateChanged = currentCallState != TelephonyManager.CALL_STATE_RINGING
                currentCallState = TelephonyManager.CALL_STATE_RINGING
                wasRinging = true
                if (stateChanged || callStartElapsedMs == 0L) {
                    callStartElapsedMs = SystemClock.elapsedRealtime()
                }
                val title = if (!number.isNullOrBlank()) {
                    number
                } else {
                    appContext.getString(R.string.call_incoming)
                }
                CapsuleStateManager.updateCall(
                    CapsuleItem.CallItem(
                        callState = TelephonyManager.CALL_STATE_RINGING,
                        displayTitle = title,
                        startTimeElapsedMs = callStartElapsedMs,
                        isIncoming = true,
                        isSpeakerOn = isSpeakerphoneOn()
                    )
                )
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                val wasAlreadyOffhook = currentCallState == TelephonyManager.CALL_STATE_OFFHOOK
                val incomingAnswered = wasRinging
                currentCallState = TelephonyManager.CALL_STATE_OFFHOOK
                if (!wasAlreadyOffhook || callStartElapsedMs == 0L) {
                    // Start fresh answered/outgoing duration timer from 00:00
                    callStartElapsedMs = SystemClock.elapsedRealtime()
                }
                val title = when {
                    !number.isNullOrBlank() -> number
                    incomingAnswered -> appContext.getString(R.string.call_active)
                    else -> appContext.getString(R.string.call_outgoing)
                }
                CapsuleStateManager.updateCall(
                    CapsuleItem.CallItem(
                        callState = TelephonyManager.CALL_STATE_OFFHOOK,
                        displayTitle = title,
                        startTimeElapsedMs = callStartElapsedMs,
                        isIncoming = incomingAnswered,
                        isSpeakerOn = isSpeakerphoneOn()
                    )
                )
            }
        }
    }

    private fun resetAndDismissCall() {
        mainHandler.removeCallbacksAndMessages(null)
        currentCallState = TelephonyManager.CALL_STATE_IDLE
        callStartElapsedMs = 0L
        wasRinging = false
        lastDisplayNumber = null
        CapsuleStateManager.clearCall()
    }

    override fun endCall(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ANSWER_PHONE_CALLS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "ANSWER_PHONE_CALLS not granted")
            return false
        }
        return try {
            @Suppress("DEPRECATION")
            val ended = telecomManager?.endCall() ?: false
            Log.d(TAG, "TelecomManager.endCall() -> $ended")
            ended
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to end call", t)
            false
        }
    }

    @Suppress("DEPRECATION")
    override fun toggleSpeakerphone(): Boolean {
        val am = audioManager ?: return false
        val targetOn = !isSpeakerphoneOn()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (targetOn) {
                    val speakerDevice = am.availableCommunicationDevices
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (speakerDevice != null) {
                        am.setCommunicationDevice(speakerDevice)
                    } else {
                        am.isSpeakerphoneOn = true
                    }
                } else {
                    am.clearCommunicationDevice()
                    am.isSpeakerphoneOn = false
                }
            } else {
                am.isSpeakerphoneOn = targetOn
            }
            targetOn
        } catch (t: Throwable) {
            Log.e(TAG, "Failed toggling speakerphone", t)
            try {
                am.isSpeakerphoneOn = targetOn
                targetOn
            } catch (_: Throwable) {
                isSpeakerphoneOn()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun isSpeakerphoneOn(): Boolean {
        val am = audioManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val activeDevice = am.communicationDevice
                activeDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || am.isSpeakerphoneOn
            } else {
                am.isSpeakerphoneOn
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasReadPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class CallStateCallbackApi31(
        private val onState: (Int) -> Unit
    ) : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            onState(state)
        }
    }

    companion object {
        private const val TAG = "CallMonitor"
    }
}
