package com.screenshield.privacy.data

import android.content.Context
import android.content.SharedPreferences

class PrivacyPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isServiceManuallyEnabled: Boolean
        get() = prefs.getBoolean(KEY_MANUAL_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_MANUAL_ENABLED, value).apply()

    var mode: PrivacyMode
        get() = PrivacyMode.fromId(prefs.getString(KEY_MODE, PrivacyMode.PRIVACY_FILTER.id))
        set(value) = prefs.edit().putString(KEY_MODE, value.id).apply()

    var pattern: StripePattern
        get() = StripePattern.fromId(prefs.getString(KEY_PATTERN, StripePattern.VERTICAL_LOUVERS.id))
        set(value) = prefs.edit().putString(KEY_PATTERN, value.id).apply()

    var tintColor: TintColor
        get() = TintColor.fromId(prefs.getString(KEY_TINT, TintColor.OBSIDIAN.id))
        set(value) = prefs.edit().putString(KEY_TINT, value.id).apply()

    /** Opacity kept in 15..78 so Android 12+ allows safe touch pass-through to apps underneath. */
    var opacityPercent: Int
        get() = prefs.getInt(KEY_OPACITY, 55).coerceIn(15, 78)
        set(value) = prefs.edit().putInt(KEY_OPACITY, value.coerceIn(15, 78)).apply()

    var patternStrengthPercent: Int
        get() = prefs.getInt(KEY_PATTERN_STRENGTH, 65).coerceIn(0, 100)
        set(value) = prefs.edit().putInt(KEY_PATTERN_STRENGTH, value.coerceIn(0, 100)).apply()

    var stripeDensity: Int
        get() = prefs.getInt(KEY_STRIPE_DENSITY, 5).coerceIn(2, 12)
        set(value) = prefs.edit().putInt(KEY_STRIPE_DENSITY, value.coerceIn(2, 12)).apply()

    var spotlightSizeDp: Int
        get() = prefs.getInt(KEY_SPOTLIGHT_SIZE, 115).coerceIn(55, 220)
        set(value) = prefs.edit().putInt(KEY_SPOTLIGHT_SIZE, value.coerceIn(55, 220)).apply()

    var spotlightCenterYRatio: Float
        get() = prefs.getFloat(KEY_SPOTLIGHT_Y, 0.50f).coerceIn(0.12f, 0.88f)
        set(value) = prefs.edit().putFloat(KEY_SPOTLIGHT_Y, value.coerceIn(0.12f, 0.88f)).apply()

    var notificationZonePercent: Int
        get() = prefs.getInt(KEY_NOTIF_ZONE, 16).coerceIn(8, 32)
        set(value) = prefs.edit().putInt(KEY_NOTIF_ZONE, value.coerceIn(8, 32)).apply()

    var showFloatingHandle: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_HANDLE, true)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING_HANDLE, value).apply()

    // --- Tilt Sensor Trigger ---
    var tiltEnabled: Boolean
        get() = prefs.getBoolean(KEY_TILT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TILT_ENABLED, value).apply()

    var tiltThresholdDeg: Int
        get() = prefs.getInt(KEY_TILT_THRESHOLD, 26).coerceIn(12, 55)
        set(value) = prefs.edit().putInt(KEY_TILT_THRESHOLD, value.coerceIn(12, 55)).apply()

    var calibratedRollDeg: Float
        get() = prefs.getFloat(KEY_CALIBRATED_ROLL, 0f)
        set(value) = prefs.edit().putFloat(KEY_CALIBRATED_ROLL, value).apply()

    // --- Anti-Peep Front Camera Detection ---
    var cameraPeepEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_PEEP_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CAMERA_PEEP_ENABLED, value).apply()

    var hideOnLookAway: Boolean
        get() = prefs.getBoolean(KEY_HIDE_LOOK_AWAY, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_LOOK_AWAY, value).apply()

    var vibrateOnPeep: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE_PEEP, true)
        set(value) = prefs.edit().putBoolean(KEY_VIBRATE_PEEP, value).apply()

    // --- Auto-activation via Accessibility ---
    var autoOnPassword: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PASSWORD, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PASSWORD, value).apply()

    var autoOnSensitiveApps: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APPS, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_APPS, value).apply()

    var blockScreenshotsInApp: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_SCREENSHOTS, false)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_SCREENSHOTS, value).apply()

    var sensitiveApps: Set<String>
        get() = prefs.getStringSet(KEY_SENSITIVE_APPS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_SENSITIVE_APPS, value.toSet()).apply()

    fun snapshot(
        isPausedByHandle: Boolean = false,
        activeAlert: AlertReason = AlertReason.NONE,
        isAutoTriggered: Boolean = false,
        autoTriggerLabel: String? = null
    ): PrivacySnapshot = PrivacySnapshot(
        mode = mode,
        pattern = pattern,
        tint = tintColor,
        opacityPercent = opacityPercent,
        patternStrengthPercent = patternStrengthPercent,
        stripeDensity = stripeDensity,
        spotlightSizeDp = spotlightSizeDp,
        spotlightCenterYRatio = spotlightCenterYRatio,
        notificationZonePercent = notificationZonePercent,
        showFloatingHandle = showFloatingHandle,
        isPausedByHandle = isPausedByHandle,
        activeAlert = activeAlert,
        isAutoTriggered = isAutoTriggered,
        autoTriggerLabel = autoTriggerLabel
    )

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val PREFS_NAME = "screenshield_prefs"

        const val KEY_MANUAL_ENABLED = "manual_enabled"
        const val KEY_MODE = "mode"
        const val KEY_PATTERN = "pattern"
        const val KEY_TINT = "tint_color"
        const val KEY_OPACITY = "opacity_percent"
        const val KEY_PATTERN_STRENGTH = "pattern_strength"
        const val KEY_STRIPE_DENSITY = "stripe_density"
        const val KEY_SPOTLIGHT_SIZE = "spotlight_size_dp"
        const val KEY_SPOTLIGHT_Y = "spotlight_center_y"
        const val KEY_NOTIF_ZONE = "notif_zone_percent"
        const val KEY_FLOATING_HANDLE = "floating_handle"

        const val KEY_TILT_ENABLED = "tilt_enabled"
        const val KEY_TILT_THRESHOLD = "tilt_threshold_deg"
        const val KEY_CALIBRATED_ROLL = "calibrated_roll_deg"

        const val KEY_CAMERA_PEEP_ENABLED = "camera_peep_enabled"
        const val KEY_HIDE_LOOK_AWAY = "hide_look_away"
        const val KEY_VIBRATE_PEEP = "vibrate_on_peep"

        const val KEY_AUTO_PASSWORD = "auto_on_password"
        const val KEY_AUTO_APPS = "auto_on_sensitive_apps"
        const val KEY_BLOCK_SCREENSHOTS = "block_screenshots_in_app"
        const val KEY_SENSITIVE_APPS = "sensitive_apps"
    }
}
