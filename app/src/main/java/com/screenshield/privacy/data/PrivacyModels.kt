package com.screenshield.privacy.data

import androidx.annotation.StringRes
import com.screenshield.privacy.R

enum class PrivacyMode(
    val id: String,
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int
) {
    PRIVACY_FILTER(
        "privacy_filter",
        R.string.mode_privacy_filter,
        R.string.mode_privacy_filter_desc
    ),
    SPOTLIGHT(
        "spotlight",
        R.string.mode_spotlight,
        R.string.mode_spotlight_desc
    ),
    READING_STRIP(
        "reading_strip",
        R.string.mode_reading_strip,
        R.string.mode_reading_strip_desc
    ),
    MAXIMUM_SHIELD(
        "maximum_shield",
        R.string.mode_maximum_shield,
        R.string.mode_maximum_shield_desc
    ),
    PARTIAL_NOTIFICATIONS(
        "partial_notifications",
        R.string.mode_partial_notifications,
        R.string.mode_partial_notifications_desc
    );

    fun next(): PrivacyMode {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }

    companion object {
        fun fromId(id: String?): PrivacyMode =
            entries.firstOrNull { it.id == id } ?: PRIVACY_FILTER
    }
}

enum class StripePattern(
    val id: String,
    @StringRes val labelRes: Int
) {
    VERTICAL_LOUVERS("vertical", R.string.pattern_vertical),
    OLED_CHECKERBOARD("checkerboard", R.string.pattern_checkerboard),
    DIAGONAL_MESH("diagonal", R.string.pattern_diagonal),
    SOLID_TINT("solid", R.string.pattern_solid);

    companion object {
        fun fromId(id: String?): StripePattern =
            entries.firstOrNull { it.id == id } ?: VERTICAL_LOUVERS
    }
}

enum class TintColor(
    val id: String,
    val colorInt: Int,
    @StringRes val labelRes: Int
) {
    OBSIDIAN("obsidian", 0xFF000000.toInt(), R.string.tint_obsidian),
    MIDNIGHT_BLUE("midnight", 0xFF04111F.toInt(), R.string.tint_midnight),
    DEEP_TEAL("teal", 0xFF021A18.toInt(), R.string.tint_teal),
    WARM_CHARCOAL("warm", 0xFF1A1208.toInt(), R.string.tint_warm);

    companion object {
        fun fromId(id: String?): TintColor =
            entries.firstOrNull { it.id == id } ?: OBSIDIAN
    }
}

enum class AlertReason {
    NONE,
    TILT_AWAY,
    MULTIPLE_FACES,
    OWNER_LOOKING_AWAY
}

data class PrivacySnapshot(
    val mode: PrivacyMode = PrivacyMode.PRIVACY_FILTER,
    val pattern: StripePattern = StripePattern.VERTICAL_LOUVERS,
    val tint: TintColor = TintColor.OBSIDIAN,
    val opacityPercent: Int = 55,           // 15..78 (capped for Android 12+ touch pass-through)
    val patternStrengthPercent: Int = 65,   // 0..100
    val stripeDensity: Int = 5,             // 2..12 px spacing multiplier
    val spotlightSizeDp: Int = 110,         // radius for spotlight / half-height for strip
    val spotlightCenterYRatio: Float = 0.50f,
    val spotlightCenterXRatio: Float = 0.50f,
    val notificationZonePercent: Int = 16,  // 8..32% top screen area
    val showFloatingHandle: Boolean = true,
    val isPausedByHandle: Boolean = false,
    val activeAlert: AlertReason = AlertReason.NONE,
    val isAutoTriggered: Boolean = false,
    val autoTriggerLabel: String? = null
)

data class RuntimeStatus(
    val isRunning: Boolean = false,
    val isManualActive: Boolean = false,
    val isAutoActive: Boolean = false,
    val autoReason: String? = null,
    val alertReason: AlertReason = AlertReason.NONE,
    val detectedFaces: Int = -1,            // -1 means camera detection off
    val currentTiltDeg: Float = 0f,
    val isTiltTriggered: Boolean = false
)
