package com.aircapsule.hyperos.ui

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.aircapsule.hyperos.AirCapsuleApp
import com.aircapsule.hyperos.R
import com.aircapsule.hyperos.data.CapsulePrefs
import com.aircapsule.hyperos.data.CapsuleStateManager
import com.aircapsule.hyperos.databinding.ActivityMainBinding
import com.aircapsule.hyperos.monitor.MonitorCoordinator
import com.aircapsule.hyperos.service.KeepAliveForegroundService
import com.aircapsule.hyperos.util.HyperOSHelper
import com.aircapsule.hyperos.util.PermissionHelper
import com.google.android.material.button.MaterialButton
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: CapsulePrefs

    private val phonePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        MonitorCoordinator.refreshPermissions()
        refreshPermissionStates()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshPermissionStates()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = AirCapsuleApp.instance.prefs

        setupHeaderToggle()
        setupPermissionButtons()
        setupCalibrationSliders()
        setupHyperOsHelpers()

        if (prefs.capsuleEnabled) {
            KeepAliveForegroundService.start(applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
        if (prefs.capsuleEnabled) {
            KeepAliveForegroundService.start(applicationContext)
            MonitorCoordinator.refreshPermissions()
        }
    }

    private fun setupHeaderToggle() {
        binding.switchMasterEnabled.isChecked = prefs.capsuleEnabled
        binding.switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            prefs.capsuleEnabled = isChecked
            if (isChecked) {
                KeepAliveForegroundService.start(applicationContext)
            } else {
                KeepAliveForegroundService.stop(applicationContext)
                CapsuleStateManager.clearPreview()
            }
            refreshStatusBanner()
        }
    }

    private fun setupPermissionButtons() {
        binding.btnGrantAccessibility.setOnClickListener {
            launchSafe(PermissionHelper.buildAccessibilityIntent())
        }
        binding.btnGrantNotificationListener.setOnClickListener {
            launchSafe(PermissionHelper.buildNotificationListenerIntent())
        }
        binding.btnGrantOverlay.setOnClickListener {
            launchSafe(PermissionHelper.buildOverlayPermissionIntent(this))
        }
        binding.btnGrantPhone.setOnClickListener {
            val permissions = mutableListOf(
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ANSWER_PHONE_CALLS
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !PermissionHelper.isPostNotificationsGranted(this)
            ) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            phonePermissionsLauncher.launch(permissions.toTypedArray())
        }
        binding.btnGrantBattery.setOnClickListener {
            try {
                startActivity(PermissionHelper.buildBatteryOptimizationIntent(this))
            } catch (_: Throwable) {
                launchSafe(PermissionHelper.buildBatteryOptimizationListIntent())
            }
        }
        binding.btnGrantNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun setupCalibrationSliders() {
        binding.sliderOffsetX.valueFrom = CapsulePrefs.MIN_OFFSET_X_DP
        binding.sliderOffsetX.valueTo = CapsulePrefs.MAX_OFFSET_X_DP
        binding.sliderOffsetX.stepSize = 1f
        binding.sliderOffsetX.value = prefs.offsetXDp.coerceIn(
            CapsulePrefs.MIN_OFFSET_X_DP,
            CapsulePrefs.MAX_OFFSET_X_DP
        )
        binding.tvOffsetXValue.text = "${prefs.offsetXDp.roundToInt()} dp"

        binding.sliderOffsetY.valueFrom = CapsulePrefs.MIN_OFFSET_Y_DP
        binding.sliderOffsetY.valueTo = CapsulePrefs.MAX_OFFSET_Y_DP
        binding.sliderOffsetY.stepSize = 1f
        binding.sliderOffsetY.value = prefs.offsetYDp.coerceIn(
            CapsulePrefs.MIN_OFFSET_Y_DP,
            CapsulePrefs.MAX_OFFSET_Y_DP
        )
        binding.tvOffsetYValue.text = "${prefs.offsetYDp.roundToInt()} dp"

        binding.sliderScale.valueFrom = CapsulePrefs.MIN_SCALE_PERCENT.toFloat()
        binding.sliderScale.valueTo = CapsulePrefs.MAX_SCALE_PERCENT.toFloat()
        binding.sliderScale.stepSize = 1f
        binding.sliderScale.value = prefs.scalePercent.toFloat().coerceIn(
            CapsulePrefs.MIN_SCALE_PERCENT.toFloat(),
            CapsulePrefs.MAX_SCALE_PERCENT.toFloat()
        )
        binding.tvScaleValue.text = "${prefs.scalePercent}%"

        binding.sliderOffsetX.addOnChangeListener { _, value, fromUser ->
            prefs.offsetXDp = value
            binding.tvOffsetXValue.text = "${value.roundToInt()} dp"
            if (fromUser && PermissionHelper.isAccessibilityEnabled(this)) {
                CapsuleStateManager.showPreview(3000L)
            }
        }

        binding.sliderOffsetY.addOnChangeListener { _, value, fromUser ->
            prefs.offsetYDp = value
            binding.tvOffsetYValue.text = "${value.roundToInt()} dp"
            if (fromUser && PermissionHelper.isAccessibilityEnabled(this)) {
                CapsuleStateManager.showPreview(3000L)
            }
        }

        binding.sliderScale.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            prefs.scalePercent = pct
            binding.tvScaleValue.text = "$pct%"
            if (fromUser && PermissionHelper.isAccessibilityEnabled(this)) {
                CapsuleStateManager.showPreview(3000L)
            }
        }

        binding.btnPreviewCapsule.setOnClickListener {
            if (!PermissionHelper.isAccessibilityEnabled(this)) {
                Toast.makeText(
                    this,
                    getString(R.string.msg_enable_accessibility_first),
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            if (!prefs.capsuleEnabled) {
                binding.switchMasterEnabled.isChecked = true
            }
            CapsuleStateManager.showPreview(4500L)
        }

        binding.btnResetCalibration.setOnClickListener {
            prefs.resetPositionAndSize()
            binding.sliderOffsetX.value = CapsulePrefs.DEFAULT_OFFSET_X_DP
            binding.sliderOffsetY.value = CapsulePrefs.DEFAULT_OFFSET_Y_DP
            binding.sliderScale.value = CapsulePrefs.DEFAULT_SCALE_PERCENT.toFloat()
            binding.tvOffsetXValue.text = "${CapsulePrefs.DEFAULT_OFFSET_X_DP.roundToInt()} dp"
            binding.tvOffsetYValue.text = "${CapsulePrefs.DEFAULT_OFFSET_Y_DP.roundToInt()} dp"
            binding.tvScaleValue.text = "${CapsulePrefs.DEFAULT_SCALE_PERCENT}%"
            if (PermissionHelper.isAccessibilityEnabled(this)) {
                CapsuleStateManager.showPreview(3000L)
            }
        }
    }

    private fun setupHyperOsHelpers() {
        binding.btnOpenAutostart.setOnClickListener {
            HyperOSHelper.openAutostartSettings(this)
        }
        binding.btnOpenAppInfo.setOnClickListener {
            HyperOSHelper.openAppDetails(this)
        }
    }

    private fun refreshPermissionStates() {
        updatePermissionRow(
            granted = PermissionHelper.isAccessibilityEnabled(this),
            icon = binding.ivStatusAccessibility,
            statusLabel = binding.tvStatusAccessibility,
            button = binding.btnGrantAccessibility
        )
        updatePermissionRow(
            granted = PermissionHelper.isNotificationListenerEnabled(this),
            icon = binding.ivStatusNotificationListener,
            statusLabel = binding.tvStatusNotificationListener,
            button = binding.btnGrantNotificationListener
        )
        updatePermissionRow(
            granted = PermissionHelper.isOverlayPermissionGranted(this),
            icon = binding.ivStatusOverlay,
            statusLabel = binding.tvStatusOverlay,
            button = binding.btnGrantOverlay
        )
        updatePermissionRow(
            granted = PermissionHelper.isPhoneStateGranted(this),
            icon = binding.ivStatusPhone,
            statusLabel = binding.tvStatusPhone,
            button = binding.btnGrantPhone
        )
        updatePermissionRow(
            granted = PermissionHelper.isBatteryOptimizationIgnored(this),
            icon = binding.ivStatusBattery,
            statusLabel = binding.tvStatusBattery,
            button = binding.btnGrantBattery
        )
        updatePermissionRow(
            granted = PermissionHelper.isPostNotificationsGranted(this),
            icon = binding.ivStatusNotifications,
            statusLabel = binding.tvStatusNotifications,
            button = binding.btnGrantNotifications
        )
        refreshStatusBanner()
    }

    private fun updatePermissionRow(
        granted: Boolean,
        icon: ImageView,
        statusLabel: TextView,
        button: MaterialButton
    ) {
        if (granted) {
            icon.setImageResource(R.drawable.ic_check_circle)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.accent_green))
            statusLabel.text = getString(R.string.status_granted)
            statusLabel.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            button.text = getString(R.string.action_manage)
        } else {
            icon.setImageResource(R.drawable.ic_warning_circle)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.accent_amber))
            statusLabel.text = getString(R.string.status_required)
            statusLabel.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            button.text = getString(R.string.action_grant)
        }
    }

    private fun refreshStatusBanner() {
        val coreReady = PermissionHelper.areCorePermissionsGranted(this)
        val enabled = prefs.capsuleEnabled
        when {
            !enabled -> {
                binding.tvGlobalStatus.text = getString(R.string.status_paused)
                binding.tvGlobalStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                binding.ivGlobalStatusDot.setColorFilter(ContextCompat.getColor(this, R.color.text_secondary))
            }
            coreReady -> {
                binding.tvGlobalStatus.text = getString(R.string.status_active_protected)
                binding.tvGlobalStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
                binding.ivGlobalStatusDot.setColorFilter(ContextCompat.getColor(this, R.color.accent_green))
            }
            else -> {
                binding.tvGlobalStatus.text = getString(R.string.status_setup_incomplete)
                binding.tvGlobalStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
                binding.ivGlobalStatusDot.setColorFilter(ContextCompat.getColor(this, R.color.accent_amber))
            }
        }
    }

    private fun launchSafe(intent: android.content.Intent) {
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(
                this,
                getString(R.string.msg_cannot_open_settings),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
