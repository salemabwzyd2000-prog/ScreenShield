package com.screenshield.privacy.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import com.screenshield.privacy.R
import kotlin.math.abs

/**
 * Compact touchable floating control pill docked on the screen edge.
 * Lets the user drag the Spotlight/Reading Strip smoothly without blocking
 * touches on the underlying apps, pause/resume in 1 tap, or cycle modes.
 */
@SuppressLint("ViewConstructor")
class FloatingHandleView(
    context: Context,
    private val onDragYDelta: (rawY: Float) -> Unit,
    private val onTogglePause: () -> Unit,
    private val onCycleMode: () -> Unit,
    private val onOpenApp: () -> Unit
) : LinearLayout(context) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downY = 0f
    private var isDragging = false

    private val pauseIcon: ImageView
    private val modeIcon: ImageView
    private val settingsIcon: ImageView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val padH = dp(6)
        val padV = dp(8)
        setPadding(padH, padV, padH, padV)

        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(Color.argb(225, 19, 26, 36))
            setStroke(dp(1), Color.argb(170, 0, 212, 170))
        }
        elevation = dp(8).toFloat()

        pauseIcon = createIconButton(R.drawable.ic_eye_off).apply {
            contentDescription = context.getString(R.string.cd_pause_resume)
            setOnClickListener { onTogglePause() }
        }
        modeIcon = createIconButton(R.drawable.ic_layers).apply {
            contentDescription = context.getString(R.string.cd_cycle_mode)
            setOnClickListener { onCycleMode() }
        }
        settingsIcon = createIconButton(R.drawable.ic_shield_small).apply {
            contentDescription = context.getString(R.string.cd_open_app)
            setOnClickListener { onOpenApp() }
        }

        addView(pauseIcon)
        addView(modeIcon)
        addView(settingsIcon)
    }

    fun setPausedState(isPaused: Boolean) {
        pauseIcon.setImageResource(if (isPaused) R.drawable.ic_eye_on else R.drawable.ic_eye_off)
        val strokeColor = if (isPaused) {
            Color.argb(160, 148, 163, 184)
        } else {
            Color.argb(190, 0, 212, 170)
        }
        (background as? GradientDrawable)?.setStroke(dp(1), strokeColor)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.rawY
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.rawY - downY) > touchSlop) {
                    isDragging = true
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    onDragYDelta(event.rawY)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val handled = isDragging
                isDragging = false
                if (handled) return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun createIconButton(iconRes: Int): ImageView = ImageView(context).apply {
        val size = dp(32)
        val pad = dp(6)
        layoutParams = LayoutParams(size, size).apply {
            bottomMargin = dp(2)
            topMargin = dp(2)
        }
        setPadding(pad, pad, pad, pad)
        setImageResource(iconRes)
        setColorFilter(Color.parseColor("#E2E8F0"))
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
