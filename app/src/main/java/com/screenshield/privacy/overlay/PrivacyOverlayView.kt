package com.screenshield.privacy.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.screenshield.privacy.R
import com.screenshield.privacy.data.AlertReason
import com.screenshield.privacy.data.PrivacyMode
import com.screenshield.privacy.data.PrivacySnapshot
import com.screenshield.privacy.data.StripePattern
import kotlin.math.roundToInt

/**
 * Hardware-accelerated privacy overlay canvas used both for the real
 * system-wide overlay window and for the live preview inside MainActivity.
 */
class PrivacyOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var snapshot: PrivacySnapshot = PrivacySnapshot()
    private var isPreviewMode: Boolean = false

    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val guideLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
        color = Color.argb(120, 0, 212, 170)
    }
    private val notifPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 19, 26, 36)
    }
    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
    }
    private val badgeTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgeSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 203, 213, 225)
        textAlign = Paint.Align.CENTER
    }

    private val layerBounds = RectF()
    private val badgeRect = RectF()

    private var cachedPatternBitmap: Bitmap? = null
    private var cachedPatternKey: String = ""

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setPreviewMode(preview: Boolean) {
        isPreviewMode = preview
        invalidate()
    }

    fun updateSnapshot(newSnapshot: PrivacySnapshot) {
        val prev = snapshot
        snapshot = newSnapshot
        if (prev.pattern != newSnapshot.pattern ||
            prev.stripeDensity != newSnapshot.stripeDensity ||
            prev.tint != newSnapshot.tint
        ) {
            rebuildPatternShader()
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cachedPatternBitmap?.recycle()
        cachedPatternBitmap = null
        cachedPatternKey = ""
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // If user temporarily paused via floating handle and no security alert is active
        if (snapshot.isPausedByHandle && snapshot.activeAlert == AlertReason.NONE) {
            return
        }

        // Priority 1: Security Alert Shield (multi-face peep / tilt away / look away)
        if (snapshot.activeAlert != AlertReason.NONE) {
            drawAlertShield(canvas, w, h, snapshot.activeAlert)
            return
        }

        ensurePatternShader()

        // Opacity cap of 0.78 prevents Android 12+ tapjacking touch blocking on interactive modes
        val baseAlphaFloat = (snapshot.opacityPercent.coerceIn(15, 78) / 100f)
        val maxInteractiveAlpha = if (isPreviewMode) 0.88f else 0.78f

        when (snapshot.mode) {
            PrivacyMode.PRIVACY_FILTER -> {
                drawFullPrivacyMask(canvas, w, h, baseAlphaFloat.coerceAtMost(maxInteractiveAlpha))
            }

            PrivacyMode.MAXIMUM_SHIELD -> {
                val boostAlpha = (baseAlphaFloat + 0.18f).coerceAtMost(maxInteractiveAlpha)
                drawFullPrivacyMask(canvas, w, h, boostAlpha, forceDensePattern = true)
                drawNotificationShade(canvas, w, h, extraDark = true)
            }

            PrivacyMode.SPOTLIGHT -> {
                drawSpotlightMask(canvas, w, h, (baseAlphaFloat + 0.15f).coerceAtMost(maxInteractiveAlpha))
            }

            PrivacyMode.READING_STRIP -> {
                drawReadingStripMask(canvas, w, h, (baseAlphaFloat + 0.14f).coerceAtMost(maxInteractiveAlpha))
            }

            PrivacyMode.PARTIAL_NOTIFICATIONS -> {
                drawNotificationShade(canvas, w, h, extraDark = false)
            }
        }
    }

    private fun drawFullPrivacyMask(
        canvas: Canvas,
        w: Float,
        h: Float,
        alphaFloat: Float,
        forceDensePattern: Boolean = false
    ) {
        val tint = snapshot.tint.colorInt
        val dimAlpha = (alphaFloat * 255f).roundToInt().coerceIn(0, 255)
        dimPaint.color = withAlpha(tint, dimAlpha)
        canvas.drawRect(0f, 0f, w, h, dimPaint)

        val patternStrength = if (forceDensePattern) {
            snapshot.patternStrengthPercent.coerceAtLeast(85)
        } else {
            snapshot.patternStrengthPercent
        }
        if (snapshot.pattern != StripePattern.SOLID_TINT && patternStrength > 0) {
            val patternAlpha = ((patternStrength / 100f) * alphaFloat * 255f)
                .roundToInt()
                .coerceIn(0, if (isPreviewMode) 245 else 200)
            patternPaint.alpha = patternAlpha
            canvas.drawRect(0f, 0f, w, h, patternPaint)
        }
    }

    private fun drawSpotlightMask(canvas: Canvas, w: Float, h: Float, veilAlpha: Float) {
        layerBounds.set(0f, 0f, w, h)
        val saved = canvas.saveLayer(layerBounds, null)

        drawFullPrivacyMask(canvas, w, h, veilAlpha)

        val cx = w * snapshot.spotlightCenterXRatio.coerceIn(0.15f, 0.85f)
        val cy = h * snapshot.spotlightCenterYRatio.coerceIn(0.10f, 0.90f)
        val radius = if (isPreviewMode) {
            (snapshot.spotlightSizeDp / 2.2f).let { dpToPx(it) }.coerceIn(dpToPx(36f), h * 0.42f)
        } else {
            dpToPx(snapshot.spotlightSizeDp.toFloat())
        }

        clearPaint.shader = RadialGradient(
            cx, cy, radius * 1.18f,
            intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 1.18f, clearPaint)
        clearPaint.shader = null

        canvas.restoreToCount(saved)

        // Subtle emerald halo around the clear area
        guideLinePaint.alpha = if (isPreviewMode) 170 else 95
        canvas.drawCircle(cx, cy, radius * 0.94f, guideLinePaint)
    }

    private fun drawReadingStripMask(canvas: Canvas, w: Float, h: Float, veilAlpha: Float) {
        layerBounds.set(0f, 0f, w, h)
        val saved = canvas.saveLayer(layerBounds, null)

        drawFullPrivacyMask(canvas, w, h, veilAlpha)

        val cy = h * snapshot.spotlightCenterYRatio.coerceIn(0.12f, 0.88f)
        val halfHeight = if (isPreviewMode) {
            dpToPx((snapshot.spotlightSizeDp / 3.0f)).coerceIn(dpToPx(24f), h * 0.28f)
        } else {
            dpToPx((snapshot.spotlightSizeDp * 0.72f))
        }
        val feather = dpToPx(if (isPreviewMode) 14f else 28f)
        val top = (cy - halfHeight - feather).coerceAtLeast(0f)
        val bottom = (cy + halfHeight + feather).coerceAtMost(h)
        val total = (bottom - top).coerceAtLeast(1f)
        val fRatio = (feather / total).coerceIn(0.05f, 0.35f)

        clearPaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, fRatio, 1f - fRatio, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, top, w, bottom, clearPaint)
        clearPaint.shader = null

        canvas.restoreToCount(saved)

        // Subtle horizontal framing guides
        guideLinePaint.alpha = if (isPreviewMode) 170 else 90
        canvas.drawLine(0f, cy - halfHeight, w, cy - halfHeight, guideLinePaint)
        canvas.drawLine(0f, cy + halfHeight, w, cy + halfHeight, guideLinePaint)
    }

    private fun drawNotificationShade(canvas: Canvas, w: Float, h: Float, extraDark: Boolean) {
        val zoneHeight = h * (snapshot.notificationZonePercent.coerceIn(8, 32) / 100f)
        val feather = dpToPx(if (isPreviewMode) 18f else 36f)
        val tint = snapshot.tint.colorInt
        val maxAlpha = if (extraDark) {
            if (isPreviewMode) 245 else 200
        } else {
            ((snapshot.opacityPercent.coerceIn(30, 78) / 100f) * 255f).roundToInt()
        }

        notifPaint.shader = LinearGradient(
            0f, 0f, 0f, zoneHeight + feather,
            intArrayOf(
                withAlpha(tint, maxAlpha),
                withAlpha(tint, maxAlpha),
                withAlpha(tint, 0)
            ),
            floatArrayOf(0f, (zoneHeight / (zoneHeight + feather)).coerceIn(0.5f, 0.92f), 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, zoneHeight + feather, notifPaint)
        notifPaint.shader = null

        if (!extraDark && snapshot.pattern != StripePattern.SOLID_TINT) {
            val saved = canvas.save()
            canvas.clipRect(0f, 0f, w, zoneHeight)
            patternPaint.alpha = (maxAlpha * 0.65f).roundToInt().coerceIn(0, 190)
            canvas.drawRect(0f, 0f, w, zoneHeight, patternPaint)
            canvas.restoreToCount(saved)
        }

        if (!extraDark) {
            guideLinePaint.alpha = if (isPreviewMode) 160 else 75
            canvas.drawLine(0f, zoneHeight, w, zoneHeight, guideLinePaint)
        }
    }

    private fun drawAlertShield(canvas: Canvas, w: Float, h: Float, reason: AlertReason) {
        val tint = snapshot.tint.colorInt
        // In active peep/tilt lock, cover strongly so onlookers see nothing
        dimPaint.color = withAlpha(tint, if (isPreviewMode) 242 else 245)
        canvas.drawRect(0f, 0f, w, h, dimPaint)

        ensurePatternShader()
        if (snapshot.pattern != StripePattern.SOLID_TINT) {
            patternPaint.alpha = 95
            canvas.drawRect(0f, 0f, w, h, patternPaint)
        }

        val (title, subtitle, accent) = when (reason) {
            AlertReason.MULTIPLE_FACES -> Triple(
                context.getString(R.string.alert_peep_title),
                context.getString(R.string.alert_peep_subtitle),
                Color.parseColor("#FF4D6D")
            )
            AlertReason.TILT_AWAY -> Triple(
                context.getString(R.string.alert_tilt_title),
                context.getString(R.string.alert_tilt_subtitle),
                Color.parseColor("#FFB547")
            )
            AlertReason.OWNER_LOOKING_AWAY -> Triple(
                context.getString(R.string.alert_away_title),
                context.getString(R.string.alert_away_subtitle),
                Color.parseColor("#00D4AA")
            )
            AlertReason.NONE -> return
        }

        val scale = if (isPreviewMode) 0.72f else 1f
        val padH = dpToPx(24f * scale)
        val padV = dpToPx(18f * scale)
        badgeTitlePaint.textSize = spToPx(18f * scale)
        badgeSubPaint.textSize = spToPx(13f * scale)

        val textWidth = maxOf(
            badgeTitlePaint.measureText(title),
            badgeSubPaint.measureText(subtitle)
        )
        val boxW = (textWidth + padH * 2f).coerceAtMost(w * 0.88f)
        val boxH = badgeTitlePaint.textSize + badgeSubPaint.textSize + padV * 2.4f

        val cx = w / 2f
        val cy = h / 2f
        badgeRect.set(cx - boxW / 2f, cy - boxH / 2f, cx + boxW / 2f, cy + boxH / 2f)

        val corner = dpToPx(22f * scale)
        canvas.drawRoundRect(badgeRect, corner, corner, badgeBgPaint)
        badgeBorderPaint.color = accent
        canvas.drawRoundRect(badgeRect, corner, corner, badgeBorderPaint)

        canvas.drawText(title, cx, badgeRect.top + padV + badgeTitlePaint.textSize * 0.85f, badgeTitlePaint)
        canvas.drawText(subtitle, cx, badgeRect.bottom - padV, badgeSubPaint)
    }

    private fun ensurePatternShader() {
        val key = "${snapshot.pattern.id}_${snapshot.stripeDensity}_${snapshot.tint.id}"
        if (key != cachedPatternKey || cachedPatternBitmap == null) {
            rebuildPatternShader()
        }
    }

    private fun rebuildPatternShader() {
        cachedPatternBitmap?.recycle()
        cachedPatternBitmap = null

        val pattern = snapshot.pattern
        if (pattern == StripePattern.SOLID_TINT) {
            patternPaint.shader = null
            cachedPatternKey = "${pattern.id}_${snapshot.stripeDensity}_${snapshot.tint.id}"
            return
        }

        // Convert density slider (2..12): higher density = finer, tighter grid
        val spacing = (14 - snapshot.stripeDensity).coerceIn(2, 12)
        val darkColor = snapshot.tint.colorInt

        val bitmap: Bitmap = when (pattern) {
            StripePattern.VERTICAL_LOUVERS -> {
                val tileW = spacing * 2
                val bmp = Bitmap.createBitmap(tileW, 4, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val p = Paint().apply { color = darkColor }
                c.drawRect(0f, 0f, spacing.toFloat().coerceAtLeast(1.5f), 4f, p)
                bmp
            }

            StripePattern.OLED_CHECKERBOARD -> {
                val cell = (spacing / 2).coerceIn(2, 6)
                val tile = cell * 2
                val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val p = Paint().apply { color = darkColor }
                c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
                c.drawRect(cell.toFloat(), cell.toFloat(), tile.toFloat(), tile.toFloat(), p)
                bmp
            }

            StripePattern.DIAGONAL_MESH -> {
                val tile = (spacing * 2).coerceIn(8, 28)
                val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = darkColor
                    strokeWidth = (spacing * 0.35f).coerceIn(1.2f, 3.5f)
                    style = Paint.Style.STROKE
                }
                c.drawLine(0f, 0f, tile.toFloat(), tile.toFloat(), p)
                c.drawLine(tile.toFloat(), 0f, 0f, tile.toFloat(), p)
                bmp
            }

            StripePattern.SOLID_TINT -> return
        }

        cachedPatternBitmap = bitmap
        patternPaint.shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        cachedPatternKey = "${pattern.id}_${snapshot.stripeDensity}_${snapshot.tint.id}"
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
}
