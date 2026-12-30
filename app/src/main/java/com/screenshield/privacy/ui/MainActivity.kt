package com.screenshield.privacy.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.screenshield.privacy.R
import com.screenshield.privacy.data.AlertReason
import com.screenshield.privacy.data.PrivacyMode
import com.screenshield.privacy.data.PrivacyPreferences
import com.screenshield.privacy.data.RuntimeStatus
import com.screenshield.privacy.data.StripePattern
import com.screenshield.privacy.data.TintColor
import com.screenshield.privacy.databinding.ActivityMainBinding
import com.screenshield.privacy.service.PrivacyOverlayService
import com.screenshield.privacy.service.SensitiveAppAccessibilityService
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrivacyPreferences
    private var isUpdatingUi = false
    private var previewCenterXRatio = 0.5f

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissionCards() }

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionCards()
        if (granted) {
            prefs.cameraPeepEnabled = true
            isUpdatingUi = true
            binding.switchCameraPeep.isChecked = true
            isUpdatingUi = false
            notifyServiceRefreshIfRunning()
        } else {
            prefs.cameraPeepEnabled = false
            isUpdatingUi = true
            binding.switchCameraPeep.isChecked = false
            isUpdatingUi = false
            Toast.makeText(this, R.string.toast_need_camera_perm, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrivacyPreferences(this)
        binding.previewOverlay.setPreviewMode(true)
        applyScreenshotProtection()

        setupControls()
        setupPreviewTouch()
        bindPreferencesToUi()
        observeServiceStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionCards()
        binding.btnPickApps.text = getString(R.string.btn_pick_apps, prefs.sensitiveApps.size)
        updatePreview()
    }

    private fun setupControls() {
        // Hero toggle button
        binding.btnToggleShield.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, R.string.toast_need_overlay_perm, Toast.LENGTH_LONG).show()
                openOverlayPermissionSettings()
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_TOGGLE_MANUAL)
        }

        // Modes
        binding.chipGroupModes.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val mode = when (checkedIds.first()) {
                R.id.chipModeFilter -> PrivacyMode.PRIVACY_FILTER
                R.id.chipModeSpotlight -> PrivacyMode.SPOTLIGHT
                R.id.chipModeStrip -> PrivacyMode.READING_STRIP
                R.id.chipModeMax -> PrivacyMode.MAXIMUM_SHIELD
                R.id.chipModeNotif -> PrivacyMode.PARTIAL_NOTIFICATIONS
                else -> PrivacyMode.PRIVACY_FILTER
            }
            prefs.mode = mode
            binding.tvModeDescription.setText(mode.descriptionRes)
            updatePreview()
        }

        // Pattern style
        binding.chipGroupPatterns.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val pattern = when (checkedIds.first()) {
                R.id.chipPatternVertical -> StripePattern.VERTICAL_LOUVERS
                R.id.chipPatternChecker -> StripePattern.OLED_CHECKERBOARD
                R.id.chipPatternDiagonal -> StripePattern.DIAGONAL_MESH
                R.id.chipPatternSolid -> StripePattern.SOLID_TINT
                else -> StripePattern.VERTICAL_LOUVERS
            }
            prefs.pattern = pattern
            updatePreview()
        }

        // Tint color
        binding.chipGroupTints.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val tint = when (checkedIds.first()) {
                R.id.chipTintObsidian -> TintColor.OBSIDIAN
                R.id.chipTintMidnight -> TintColor.MIDNIGHT_BLUE
                R.id.chipTintTeal -> TintColor.DEEP_TEAL
                R.id.chipTintWarm -> TintColor.WARM_CHARCOAL
                else -> TintColor.OBSIDIAN
            }
            prefs.tintColor = tint
            updatePreview()
        }

        // Sliders
        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            binding.tvOpacityVal.text = "${value.toInt()}%"
            if (fromUser) {
                prefs.opacityPercent = value.toInt()
                updatePreview()
            }
        }
        binding.sliderPatternStrength.addOnChangeListener { _, value, fromUser ->
            binding.tvPatternStrengthVal.text = "${value.toInt()}%"
            if (fromUser) {
                prefs.patternStrengthPercent = value.toInt()
                updatePreview()
            }
        }
        binding.sliderDensity.addOnChangeListener { _, value, fromUser ->
            binding.tvDensityVal.text = "${value.toInt()}"
            if (fromUser) {
                prefs.stripeDensity = value.toInt()
                updatePreview()
            }
        }
        binding.sliderSpotlightSize.addOnChangeListener { _, value, fromUser ->
            binding.tvSpotlightVal.text = "${value.toInt()}dp"
            if (fromUser) {
                prefs.spotlightSizeDp = value.toInt()
                updatePreview()
            }
        }
        binding.sliderNotifZone.addOnChangeListener { _, value, fromUser ->
            binding.tvNotifZoneVal.text = "${value.toInt()}%"
            if (fromUser) {
                prefs.notificationZonePercent = value.toInt()
                updatePreview()
            }
        }

        // Floating handle & screenshot block
        binding.switchFloatingHandle.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.showFloatingHandle = checked
        }
        binding.switchBlockScreenshots.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) {
                prefs.blockScreenshotsInApp = checked
                applyScreenshotProtection()
            }
        }

        // Tilt controls
        binding.switchTilt.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.tiltEnabled = checked
        }
        binding.sliderTiltThreshold.addOnChangeListener { _, value, fromUser ->
            binding.tvTiltThresholdVal.text = "${value.toInt()}°"
            if (fromUser) prefs.tiltThresholdDeg = value.toInt()
        }
        binding.btnCalibrateTilt.setOnClickListener {
            if (PrivacyOverlayService.statusFlow.value.isRunning) {
                PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_CALIBRATE_TILT)
            } else {
                prefs.calibratedRollDeg = 0f
            }
            Toast.makeText(this, R.string.toast_calibrated, Toast.LENGTH_SHORT).show()
        }

        // Front camera anti-peep controls
        binding.switchCameraPeep.setOnCheckedChangeListener { _, checked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (checked && !hasCameraPermission()) {
                isUpdatingUi = true
                binding.switchCameraPeep.isChecked = false
                isUpdatingUi = false
                cameraPermLauncher.launch(Manifest.permission.CAMERA)
                return@setOnCheckedChangeListener
            }
            prefs.cameraPeepEnabled = checked
            notifyServiceRefreshIfRunning()
        }
        binding.switchHideLookAway.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.hideOnLookAway = checked
        }
        binding.switchVibratePeep.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.vibrateOnPeep = checked
        }

        // Accessibility auto-trigger controls
        binding.switchAutoPassword.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.autoOnPassword = checked
        }
        binding.switchAutoApps.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) prefs.autoOnSensitiveApps = checked
        }
        binding.btnPickApps.setOnClickListener {
            startActivity(Intent(this, AppPickerActivity::class.java))
        }

        // Permission buttons
        binding.btnPermOverlay.setOnClickListener { openOverlayPermissionSettings() }
        binding.btnPermNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        binding.btnPermCamera.setOnClickListener {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
        binding.btnPermAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPreviewTouch() {
        binding.previewContainer.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    val xRatio = (event.x / v.width.coerceAtLeast(1)).coerceIn(0.15f, 0.85f)
                    val yRatio = (event.y / v.height.coerceAtLeast(1)).coerceIn(0.12f, 0.88f)
                    previewCenterXRatio = xRatio
                    prefs.spotlightCenterYRatio = yRatio
                    updatePreview()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
    }

    private fun bindPreferencesToUi() {
        isUpdatingUi = true
        try {
            val modeChipId = when (prefs.mode) {
                PrivacyMode.PRIVACY_FILTER -> R.id.chipModeFilter
                PrivacyMode.SPOTLIGHT -> R.id.chipModeSpotlight
                PrivacyMode.READING_STRIP -> R.id.chipModeStrip
                PrivacyMode.MAXIMUM_SHIELD -> R.id.chipModeMax
                PrivacyMode.PARTIAL_NOTIFICATIONS -> R.id.chipModeNotif
            }
            binding.chipGroupModes.check(modeChipId)
            binding.tvModeDescription.setText(prefs.mode.descriptionRes)

            val patternChipId = when (prefs.pattern) {
                StripePattern.VERTICAL_LOUVERS -> R.id.chipPatternVertical
                StripePattern.OLED_CHECKERBOARD -> R.id.chipPatternChecker
                StripePattern.DIAGONAL_MESH -> R.id.chipPatternDiagonal
                StripePattern.SOLID_TINT -> R.id.chipPatternSolid
            }
            binding.chipGroupPatterns.check(patternChipId)

            val tintChipId = when (prefs.tintColor) {
                TintColor.OBSIDIAN -> R.id.chipTintObsidian
                TintColor.MIDNIGHT_BLUE -> R.id.chipTintMidnight
                TintColor.DEEP_TEAL -> R.id.chipTintTeal
                TintColor.WARM_CHARCOAL -> R.id.chipTintWarm
            }
            binding.chipGroupTints.check(tintChipId)

            binding.sliderOpacity.value = prefs.opacityPercent.toFloat()
            binding.tvOpacityVal.text = "${prefs.opacityPercent}%"

            binding.sliderPatternStrength.value = prefs.patternStrengthPercent.toFloat()
            binding.tvPatternStrengthVal.text = "${prefs.patternStrengthPercent}%"

            binding.sliderDensity.value = prefs.stripeDensity.toFloat()
            binding.tvDensityVal.text = "${prefs.stripeDensity}"

            binding.sliderSpotlightSize.value = prefs.spotlightSizeDp.toFloat()
            binding.tvSpotlightVal.text = "${prefs.spotlightSizeDp}dp"

            binding.sliderNotifZone.value = prefs.notificationZonePercent.toFloat()
            binding.tvNotifZoneVal.text = "${prefs.notificationZonePercent}%"

            binding.switchFloatingHandle.isChecked = prefs.showFloatingHandle
            binding.switchBlockScreenshots.isChecked = prefs.blockScreenshotsInApp

            binding.switchTilt.isChecked = prefs.tiltEnabled
            binding.sliderTiltThreshold.value = prefs.tiltThresholdDeg.toFloat()
            binding.tvTiltThresholdVal.text = "${prefs.tiltThresholdDeg}°"

            binding.switchCameraPeep.isChecked = prefs.cameraPeepEnabled && hasCameraPermission()
            binding.switchHideLookAway.isChecked = prefs.hideOnLookAway
            binding.switchVibratePeep.isChecked = prefs.vibrateOnPeep

            binding.switchAutoPassword.isChecked = prefs.autoOnPassword
            binding.switchAutoApps.isChecked = prefs.autoOnSensitiveApps
            binding.btnPickApps.text = getString(R.string.btn_pick_apps, prefs.sensitiveApps.size)
        } finally {
            isUpdatingUi = false
        }
        updatePreview()
    }

    private fun updatePreview() {
        val snap = prefs.snapshot().copy(spotlightCenterXRatio = previewCenterXRatio)
        binding.previewOverlay.updateSnapshot(snap)
    }

    private fun observeServiceStatus() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PrivacyOverlayService.statusFlow.collect { status ->
                    renderStatus(status)
                }
            }
        }
    }

    private fun renderStatus(status: RuntimeStatus) {
        val dotBg = binding.statusDot.background.mutate() as? GradientDrawable

        val teal = ContextCompat.getColor(this, R.color.accent_teal)
        val coral = ContextCompat.getColor(this, R.color.accent_coral)
        val amber = ContextCompat.getColor(this, R.color.accent_amber)
        val muted = ContextCompat.getColor(this, R.color.text_muted)
        val darkText = ContextCompat.getColor(this, R.color.text_on_accent)

        if (!status.isRunning) {
            dotBg?.setColor(muted)
            binding.tvStatusTitle.setText(R.string.status_off)
            binding.tvStatusDesc.setText(R.string.status_off_desc)
            binding.btnToggleShield.setText(R.string.btn_enable_shield)
            binding.btnToggleShield.backgroundTintList = ColorStateList.valueOf(teal)
            binding.btnToggleShield.setTextColor(darkText)
            binding.btnToggleShield.iconTint = ColorStateList.valueOf(darkText)
            binding.layoutTelemetry.visibility = View.GONE
            return
        }

        when (status.alertReason) {
            AlertReason.MULTIPLE_FACES -> {
                dotBg?.setColor(coral)
                binding.tvStatusTitle.setText(R.string.status_alert_peep)
                binding.tvStatusDesc.setText(R.string.alert_peep_subtitle)
            }
            AlertReason.TILT_AWAY -> {
                dotBg?.setColor(amber)
                binding.tvStatusTitle.setText(R.string.status_alert_tilt)
                binding.tvStatusDesc.setText(R.string.alert_tilt_subtitle)
            }
            AlertReason.OWNER_LOOKING_AWAY -> {
                dotBg?.setColor(amber)
                binding.tvStatusTitle.setText(R.string.status_alert_away)
                binding.tvStatusDesc.setText(R.string.alert_away_subtitle)
            }
            AlertReason.NONE -> {
                dotBg?.setColor(teal)
                if (status.isManualActive) {
                    binding.tvStatusTitle.setText(R.string.status_active_manual)
                    binding.tvStatusDesc.text = getString(prefs.mode.labelRes)
                } else {
                    binding.tvStatusTitle.setText(R.string.status_active_auto)
                    binding.tvStatusDesc.text = status.autoReason ?: getString(prefs.mode.labelRes)
                }
            }
        }

        binding.btnToggleShield.setText(
            if (status.isManualActive) R.string.btn_disable_shield else R.string.btn_enable_shield
        )
        val btnBg = if (status.isManualActive) coral else teal
        binding.btnToggleShield.backgroundTintList = ColorStateList.valueOf(btnBg)
        val btnFg = if (status.isManualActive) ContextCompat.getColor(this, android.R.color.white) else darkText
        binding.btnToggleShield.setTextColor(btnFg)
        binding.btnToggleShield.iconTint = ColorStateList.valueOf(btnFg)

        binding.layoutTelemetry.visibility = View.VISIBLE
        binding.tvTelemetryTilt.visibility = if (prefs.tiltEnabled) View.VISIBLE else View.GONE
        binding.tvTelemetryTilt.text = getString(R.string.telemetry_tilt, status.currentTiltDeg.roundToInt())

        if (status.detectedFaces >= 0) {
            binding.tvTelemetryFaces.visibility = View.VISIBLE
            binding.tvTelemetryFaces.text = getString(R.string.telemetry_faces, status.detectedFaces)
        } else {
            binding.tvTelemetryFaces.visibility = View.GONE
        }
    }

    private fun refreshPermissionCards() {
        applyPermButtonState(binding.btnPermOverlay, Settings.canDrawOverlays(this))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            binding.rowPermNotif.visibility = View.VISIBLE
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            applyPermButtonState(binding.btnPermNotif, granted)
        } else {
            binding.rowPermNotif.visibility = View.GONE
        }

        applyPermButtonState(binding.btnPermCamera, hasCameraPermission())
        applyPermButtonState(binding.btnPermAccessibility, isAccessibilityEnabled())
    }

    private fun applyPermButtonState(button: MaterialButton, granted: Boolean) {
        val teal = ContextCompat.getColor(this, R.color.accent_teal)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)
        if (granted) {
            button.setText(R.string.perm_granted)
            button.setTextColor(teal)
            button.strokeColor = ColorStateList.valueOf(teal)
            button.isEnabled = false
        } else {
            button.setText(R.string.perm_grant)
            button.setTextColor(muted)
            button.strokeColor = ColorStateList.valueOf(muted)
            button.isEnabled = true
        }
    }

    private fun applyScreenshotProtection() {
        if (prefs.blockScreenshotsInApp) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${SensitiveAppAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun notifyServiceRefreshIfRunning() {
        if (PrivacyOverlayService.statusFlow.value.isRunning) {
            PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_REFRESH)
        }
    }
}
