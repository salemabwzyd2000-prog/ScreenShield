package com.screenshield.privacy.service

import android.accessibilityservice.AccessibilityService
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.screenshield.privacy.R
import com.screenshield.privacy.data.PrivacyPreferences

/**
 * Optional AccessibilityService that automatically activates ScreenShield when:
 * 1) The user opens an app they marked as sensitive (banking, chats, gallery, etc.)
 * 2) A password / PIN / secret input field gains focus (like S26 Ultra's password condition)
 */
class SensitiveAppAccessibilityService : AccessibilityService() {

    private lateinit var prefs: PrivacyPreferences
    private var lastAutoActive = false
    private var lastReason: String? = null
    private var currentForegroundPkg: String? = null
    private var passwordFocused = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = PrivacyPreferences(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::prefs.isInitialized) return
        if (!Settings.canDrawOverlays(this)) return

        val pkg = event.packageName?.toString() ?: return

        // Ignore transient system UI bars/keyboards when tracking active app
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg != "com.android.systemui" &&
                    !pkg.contains("inputmethod", ignoreCase = true) &&
                    !pkg.contains("keyboard", ignoreCase = true)
                ) {
                    currentForegroundPkg = pkg
                    // Reset password flag when leaving the window unless newly focused node is password
                    passwordFocused = isSourceOrRootPassword(event.source)
                }
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val isPwd = event.source?.isPassword == true || event.isPassword
                passwordFocused = isPwd
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (prefs.autoOnPassword && !passwordFocused) {
                    if (event.source?.isPassword == true) {
                        passwordFocused = true
                    }
                }
            }
        }

        evaluateTrigger()
    }

    private fun isSourceOrRootPassword(source: AccessibilityNodeInfo?): Boolean {
        if (source == null) return false
        return try {
            if (source.isPassword) return true
            val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            focused?.isPassword == true
        } catch (_: Exception) {
            false
        }
    }

    private fun evaluateTrigger() {
        val pkg = currentForegroundPkg
        if (pkg == packageName) {
            // Never auto-shield while inside ScreenShield's own settings screen
            setAutoState(false, null)
            return
        }

        val sensitiveApps = prefs.sensitiveApps
        val shouldTriggerForApp =
            prefs.autoOnSensitiveApps && pkg != null && sensitiveApps.contains(pkg)
        val shouldTriggerForPassword =
            prefs.autoOnPassword && passwordFocused

        when {
            shouldTriggerForPassword -> {
                setAutoState(true, getString(R.string.auto_reason_password))
            }
            shouldTriggerForApp -> {
                val appLabel = resolveAppLabel(pkg!!)
                setAutoState(true, getString(R.string.auto_reason_app, appLabel))
            }
            else -> {
                setAutoState(false, null)
            }
        }
    }

    private fun setAutoState(active: Boolean, reason: String?) {
        if (active == lastAutoActive && reason == lastReason) return
        lastAutoActive = active
        lastReason = reason

        if (active) {
            PrivacyOverlayService.startAction(
                this,
                PrivacyOverlayService.ACTION_AUTO_TRIGGER_ON,
                reason
            )
        } else {
            PrivacyOverlayService.startAction(
                this,
                PrivacyOverlayService.ACTION_AUTO_TRIGGER_OFF
            )
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    override fun onInterrupt() {
        setAutoState(false, null)
    }

    override fun onDestroy() {
        if (lastAutoActive) {
            PrivacyOverlayService.startAction(
                this,
                PrivacyOverlayService.ACTION_AUTO_TRIGGER_OFF
            )
        }
        super.onDestroy()
    }
}
