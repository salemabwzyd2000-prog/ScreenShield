package com.screenshield.privacy.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.screenshield.privacy.R
import com.screenshield.privacy.ScreenShieldApp
import com.screenshield.privacy.data.AlertReason
import com.screenshield.privacy.data.PrivacyPreferences
import com.screenshield.privacy.data.RuntimeStatus
import com.screenshield.privacy.overlay.FloatingHandleView
import com.screenshield.privacy.overlay.PrivacyOverlayView
import com.screenshield.privacy.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

class PrivacyOverlayService : LifecycleService(),
    SensorEventListener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var prefs: PrivacyPreferences
    private lateinit var windowManager: WindowManager
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private var gravitySensor: Sensor? = null

    private var overlayView: PrivacyOverlayView? = null
    private var handleView: FloatingHandleView? = null
    private var handleLayoutParams: WindowManager.LayoutParams? = null

    private var cameraDetector: CameraPeepDetector? = null
    private var isCameraRunning = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private var isManualActive = false
    private var isAutoActive = false
    private var autoReason: String? = null
    private var isPausedByHandle = false

    // Tilt tracking
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var smoothedRollDeg = 0f
    private var lastRawRollDeg = 0f
    private var hasRollSample = false
    private var isTiltAlertActive = false

    // Camera alert tracking
    private var detectedFaceCount = -1
    private var isPeepAlertActive = false
    private var isLookAwayAlertActive = false
    private var lastMultiFaceMs = 0L
    private var firstAwayMs = 0L
    private var lastVibrateMs = 0L

    private var screenHeightPx = 2200

    override fun onCreate() {
        super.onCreate()
        prefs = PrivacyPreferences(this)
        windowManager = getSystemService(WindowManager::class.java)
        sensorManager = getSystemService(SensorManager::class.java)
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        screenHeightPx = resources.displayMetrics.heightPixels

        prefs.registerListener(this)
        isManualActive = prefs.isServiceManuallyEnabled
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_REFRESH

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing, stopping service.")
            prefs.isServiceManuallyEnabled = false
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_START_MANUAL -> {
                isManualActive = true
                isPausedByHandle = false
                prefs.isServiceManuallyEnabled = true
            }
            ACTION_STOP_MANUAL -> {
                isManualActive = false
                prefs.isServiceManuallyEnabled = false
                if (!isAutoActive) {
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
            }
            ACTION_TOGGLE_MANUAL -> {
                if (isManualActive) {
                    isManualActive = false
                    prefs.isServiceManuallyEnabled = false
                    if (!isAutoActive) {
                        stopSelfCleanly()
                        return START_NOT_STICKY
                    }
                } else {
                    isManualActive = true
                    isPausedByHandle = false
                    prefs.isServiceManuallyEnabled = true
                }
            }
            ACTION_AUTO_TRIGGER_ON -> {
                isAutoActive = true
                isPausedByHandle = false
                autoReason = intent?.getStringExtra(EXTRA_REASON_LABEL)
                    ?: getString(R.string.auto_reason_sensitive)
            }
            ACTION_AUTO_TRIGGER_OFF -> {
                isAutoActive = false
                autoReason = null
                if (!isManualActive) {
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
            }
            ACTION_CALIBRATE_TILT -> {
                if (hasRollSample) {
                    prefs.calibratedRollDeg = lastRawRollDeg
                    isTiltAlertActive = false
                }
            }
            ACTION_CYCLE_MODE -> {
                prefs.mode = prefs.mode.next()
            }
            ACTION_REFRESH -> {
                if (!isManualActive && !isAutoActive) {
                    if (prefs.isServiceManuallyEnabled) {
                        isManualActive = true
                    } else {
                        stopSelfCleanly()
                        return START_NOT_STICKY
                    }
                }
            }
        }

        startForegroundSafely()
        ensureOverlayAttached()
        syncHandleVisibility()
        syncTiltSensor()
        syncCameraDetector()
        renderCurrentState()
        updateNotification()
        requestTileRefresh()

        return START_STICKY
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        val wantsCamera = prefs.cameraPeepEnabled && hasCameraPermission()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (wantsCamera) {
                    serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
                startForeground(NOTIFICATION_ID, notification, serviceType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed with camera type, falling back to specialUse", e)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
        }
    }

    private fun ensureOverlayAttached() {
        if (overlayView != null) return

        val view = PrivacyOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alpha = 1.0f
            }
        }

        try {
            windowManager.addView(view, params)
            overlayView = view
        } catch (e: Exception) {
            Log.e(TAG, "Could not attach overlay view", e)
        }
    }

    private fun syncHandleVisibility() {
        val shouldShow = prefs.showFloatingHandle
        if (shouldShow && handleView == null) {
            val view = FloatingHandleView(
                context = this,
                onDragYDelta = { rawY ->
                    val ratio = (rawY / screenHeightPx.coerceAtLeast(1)).coerceIn(0.12f, 0.88f)
                    prefs.spotlightCenterYRatio = ratio
                    updateHandlePosition(ratio)
                    renderCurrentState()
                },
                onTogglePause = {
                    isPausedByHandle = !isPausedByHandle
                    handleView?.setPausedState(isPausedByHandle)
                    renderCurrentState()
                },
                onCycleMode = {
                    prefs.mode = prefs.mode.next()
                    renderCurrentState()
                    updateNotification()
                },
                onOpenApp = {
                    val launch = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(launch)
                }
            )
            view.setPausedState(isPausedByHandle)

            val yPos = ((screenHeightPx * prefs.spotlightCenterYRatio) - dpToPx(56)).toInt()
                .coerceAtLeast(dpToPx(48))

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dpToPx(8)
                y = yPos
            }

            try {
                windowManager.addView(view, params)
                handleView = view
                handleLayoutParams = params
            } catch (e: Exception) {
                Log.e(TAG, "Could not attach floating handle", e)
            }
        } else if (!shouldShow && handleView != null) {
            removeHandleView()
        } else {
            handleView?.setPausedState(isPausedByHandle)
        }
    }

    private fun updateHandlePosition(yRatio: Float) {
        val view = handleView ?: return
        val params = handleLayoutParams ?: return
        params.y = ((screenHeightPx * yRatio) - dpToPx(56)).toInt()
            .coerceIn(dpToPx(48), (screenHeightPx - dpToPx(160)).coerceAtLeast(dpToPx(48)))
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun syncTiltSensor() {
        val sm = sensorManager ?: return
        sm.unregisterListener(this)
        if (prefs.tiltEnabled) {
            val sensor = rotationSensor ?: gravitySensor
            if (sensor != null) {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        } else {
            isTiltAlertActive = false
            hasRollSample = false
            smoothedRollDeg = 0f
        }
    }

    private fun syncCameraDetector() {
        val wantsCamera = prefs.cameraPeepEnabled && hasCameraPermission()
        if (wantsCamera && !isCameraRunning) {
            isCameraRunning = true
            detectedFaceCount = 0
            startForegroundSafely()
            val detector = CameraPeepDetector(
                context = this,
                onResult = { count, lookingAway ->
                    mainHandler.post { handleCameraResult(count, lookingAway) }
                },
                onError = { err ->
                    Log.w(TAG, "Camera detector stopped: $err")
                    mainHandler.post {
                        isCameraRunning = false
                        detectedFaceCount = -1
                        isPeepAlertActive = false
                        isLookAwayAlertActive = false
                        renderCurrentState()
                    }
                }
            )
            cameraDetector = detector
            detector.start(this)
        } else if (!wantsCamera && isCameraRunning) {
            stopCameraDetector()
        }
    }

    private fun stopCameraDetector() {
        cameraDetector?.stop()
        cameraDetector = null
        isCameraRunning = false
        detectedFaceCount = -1
        isPeepAlertActive = false
        isLookAwayAlertActive = false
        firstAwayMs = 0L
        lastMultiFaceMs = 0L
    }

    private fun handleCameraResult(count: Int, lookingAway: Boolean) {
        val now = SystemClock.elapsedRealtime()
        detectedFaceCount = count

        val wasAlert = currentAlertReason()

        if (count >= 2) {
            lastMultiFaceMs = now
            isPeepAlertActive = true
            isLookAwayAlertActive = false
            firstAwayMs = 0L
        } else {
            if (isPeepAlertActive && now - lastMultiFaceMs > PEEP_HOLD_MS) {
                isPeepAlertActive = false
            }

            if (prefs.hideOnLookAway && !isPeepAlertActive && (count == 0 || lookingAway)) {
                if (firstAwayMs == 0L) {
                    firstAwayMs = now
                } else if (now - firstAwayMs >= LOOK_AWAY_DELAY_MS) {
                    isLookAwayAlertActive = true
                }
            } else {
                firstAwayMs = 0L
                isLookAwayAlertActive = false
            }
        }

        val nowAlert = currentAlertReason()
        if (nowAlert == AlertReason.MULTIPLE_FACES && wasAlert != AlertReason.MULTIPLE_FACES) {
            triggerHapticWarning()
        }
        renderCurrentState()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!prefs.tiltEnabled) return

        val rawRoll = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                Math.toDegrees(orientationAngles[2].toDouble()).toFloat()
            }
            Sensor.TYPE_GRAVITY -> {
                val gx = event.values[0]
                val gz = event.values[2]
                Math.toDegrees(kotlin.math.atan2(gx.toDouble(), gz.toDouble())).toFloat()
            }
            else -> return
        }

        lastRawRollDeg = rawRoll
        smoothedRollDeg = if (!hasRollSample) {
            hasRollSample = true
            rawRoll
        } else {
            smoothedRollDeg * 0.78f + rawRoll * 0.22f
        }

        val delta = abs(normalizeAngleDiff(smoothedRollDeg, prefs.calibratedRollDeg))
        val threshold = prefs.tiltThresholdDeg.toFloat()
        val prevTilt = isTiltAlertActive
        isTiltAlertActive = if (isTiltAlertActive) {
            delta >= (threshold - TILT_HYSTERESIS_DEG).coerceAtLeast(6f)
        } else {
            delta >= threshold
        }

        if (prevTilt != isTiltAlertActive) {
            if (isTiltAlertActive) triggerHapticWarning()
            renderCurrentState()
        } else {
            // Update telemetry flow without unnecessary Canvas redraw
            emitStatus(delta)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == null) return
        mainHandler.post {
            when (key) {
                PrivacyPreferences.KEY_FLOATING_HANDLE -> syncHandleVisibility()
                PrivacyPreferences.KEY_TILT_ENABLED -> syncTiltSensor()
                PrivacyPreferences.KEY_CAMERA_PEEP_ENABLED -> syncCameraDetector()
                PrivacyPreferences.KEY_HIDE_LOOK_AWAY -> {
                    if (!prefs.hideOnLookAway) {
                        isLookAwayAlertActive = false
                        firstAwayMs = 0L
                    }
                }
            }
            renderCurrentState()
            updateNotification()
            requestTileRefresh()
        }
    }

    private fun currentAlertReason(): AlertReason = when {
        isPeepAlertActive -> AlertReason.MULTIPLE_FACES
        isTiltAlertActive -> AlertReason.TILT_AWAY
        isLookAwayAlertActive -> AlertReason.OWNER_LOOKING_AWAY
        else -> AlertReason.NONE
    }

    private fun renderCurrentState() {
        val alert = currentAlertReason()
        val snapshot = prefs.snapshot(
            isPausedByHandle = isPausedByHandle,
            activeAlert = alert,
            isAutoTriggered = isAutoActive && !isManualActive,
            autoTriggerLabel = autoReason
        )
        overlayView?.updateSnapshot(snapshot)
        handleView?.setPausedState(isPausedByHandle)
        val delta = if (hasRollSample) {
            abs(normalizeAngleDiff(smoothedRollDeg, prefs.calibratedRollDeg))
        } else {
            0f
        }
        emitStatus(delta)
    }

    private fun emitStatus(tiltDelta: Float) {
        _statusFlow.value = RuntimeStatus(
            isRunning = true,
            isManualActive = isManualActive,
            isAutoActive = isAutoActive,
            autoReason = autoReason,
            alertReason = currentAlertReason(),
            detectedFaces = if (isCameraRunning) detectedFaceCount else -1,
            currentTiltDeg = tiltDelta,
            isTiltTriggered = isTiltAlertActive
        )
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, PrivacyOverlayService::class.java).apply { action = ACTION_STOP_MANUAL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cycleIntent = PendingIntent.getService(
            this, 2,
            Intent(this, PrivacyOverlayService::class.java).apply { action = ACTION_CYCLE_MODE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val modeName = getString(prefs.mode.labelRes)
        val contentText = when {
            isPeepAlertActive -> getString(R.string.notif_peep_alert)
            isTiltAlertActive -> getString(R.string.notif_tilt_alert)
            isAutoActive && !isManualActive -> getString(R.string.notif_auto_active, autoReason ?: modeName)
            else -> getString(R.string.notif_active_mode, modeName)
        }

        return NotificationCompat.Builder(this, ScreenShieldApp.CHANNEL_PRIVACY_SERVICE)
            .setSmallIcon(R.drawable.ic_shield_tile)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notif_action_mode), cycleIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(android.app.NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun triggerHapticWarning() {
        if (!prefs.vibrateOnPeep) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVibrateMs < 2500L) return
        lastVibrateMs = now

        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(70L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun normalizeAngleDiff(a: Float, b: Float): Float {
        var diff = (a - b) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return diff
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun removeOverlayView() {
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
    }

    private fun removeHandleView() {
        handleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        handleView = null
        handleLayoutParams = null
    }

    private fun stopSelfCleanly() {
        stopCameraDetector()
        sensorManager?.unregisterListener(this)
        removeHandleView()
        removeOverlayView()
        _statusFlow.value = RuntimeStatus(isRunning = false)
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        prefs.unregisterListener(this)
        stopCameraDetector()
        sensorManager?.unregisterListener(this)
        removeHandleView()
        removeOverlayView()
        _statusFlow.value = RuntimeStatus(isRunning = false)
        requestTileRefresh()
        super.onDestroy()
    }

    private fun requestTileRefresh() {
        PrivacyTileService.requestTileUpdate(this)
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "PrivacyOverlayService"
        private const val NOTIFICATION_ID = 4101
        private const val TILT_HYSTERESIS_DEG = 6f
        private const val PEEP_HOLD_MS = 1600L
        private const val LOOK_AWAY_DELAY_MS = 1400L

        const val ACTION_START_MANUAL = "com.screenshield.privacy.START_MANUAL"
        const val ACTION_STOP_MANUAL = "com.screenshield.privacy.STOP_MANUAL"
        const val ACTION_TOGGLE_MANUAL = "com.screenshield.privacy.TOGGLE_MANUAL"
        const val ACTION_AUTO_TRIGGER_ON = "com.screenshield.privacy.AUTO_TRIGGER_ON"
        const val ACTION_AUTO_TRIGGER_OFF = "com.screenshield.privacy.AUTO_TRIGGER_OFF"
        const val ACTION_CALIBRATE_TILT = "com.screenshield.privacy.CALIBRATE_TILT"
        const val ACTION_CYCLE_MODE = "com.screenshield.privacy.CYCLE_MODE"
        const val ACTION_REFRESH = "com.screenshield.privacy.REFRESH"

        const val EXTRA_REASON_LABEL = "extra_reason_label"

        private val _statusFlow = MutableStateFlow(RuntimeStatus())
        val statusFlow: StateFlow<RuntimeStatus> = _statusFlow.asStateFlow()

        fun startAction(context: Context, action: String, reasonLabel: String? = null) {
            val intent = Intent(context, PrivacyOverlayService::class.java).apply {
                this.action = action
                if (reasonLabel != null) {
                    putExtra(EXTRA_REASON_LABEL, reasonLabel)
                }
            }
            if (action == ACTION_STOP_MANUAL || action == ACTION_AUTO_TRIGGER_OFF) {
                context.startService(intent)
            } else {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
