package com.aircapsule.hyperos.data

import android.content.Context
import android.content.SharedPreferences

class CapsulePrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var capsuleEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var offsetXDp: Float
        get() = prefs.getFloat(KEY_OFFSET_X_DP, DEFAULT_OFFSET_X_DP)
        set(value) = prefs.edit().putFloat(KEY_OFFSET_X_DP, value.coerceIn(MIN_OFFSET_X_DP, MAX_OFFSET_X_DP)).apply()

    var offsetYDp: Float
        get() = prefs.getFloat(KEY_OFFSET_Y_DP, DEFAULT_OFFSET_Y_DP)
        set(value) = prefs.edit().putFloat(KEY_OFFSET_Y_DP, value.coerceIn(MIN_OFFSET_Y_DP, MAX_OFFSET_Y_DP)).apply()

    var scalePercent: Int
        get() = prefs.getInt(KEY_SCALE_PERCENT, DEFAULT_SCALE_PERCENT)
        set(value) = prefs.edit().putInt(KEY_SCALE_PERCENT, value.coerceIn(MIN_SCALE_PERCENT, MAX_SCALE_PERCENT)).apply()

    fun resetPositionAndSize() {
        prefs.edit()
            .putFloat(KEY_OFFSET_X_DP, DEFAULT_OFFSET_X_DP)
            .putFloat(KEY_OFFSET_Y_DP, DEFAULT_OFFSET_Y_DP)
            .putInt(KEY_SCALE_PERCENT, DEFAULT_SCALE_PERCENT)
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "air_capsule_prefs"
        const val KEY_ENABLED = "capsule_enabled"
        const val KEY_OFFSET_X_DP = "offset_x_dp"
        const val KEY_OFFSET_Y_DP = "offset_y_dp"
        const val KEY_SCALE_PERCENT = "scale_percent"

        const val DEFAULT_OFFSET_X_DP = 0f
        const val MIN_OFFSET_X_DP = -120f
        const val MAX_OFFSET_X_DP = 120f

        const val DEFAULT_OFFSET_Y_DP = 8f
        const val MIN_OFFSET_Y_DP = 0f
        const val MAX_OFFSET_Y_DP = 80f

        const val DEFAULT_SCALE_PERCENT = 100
        const val MIN_SCALE_PERCENT = 70
        const val MAX_SCALE_PERCENT = 140
    }
}
