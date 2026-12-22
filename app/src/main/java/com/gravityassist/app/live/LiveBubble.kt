package com.gravityassist.app.live

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.gravityassist.app.ui.AssistantOverlayActivity
import kotlin.math.abs

/**
 * Small floating pill shown while Jarvis works in other apps. It never takes focus, so the app
 * underneath stays fully usable. Tap it to open Jarvis, drag it out of the way, or press Stop.
 */
@SuppressLint("ClickableViewAccessibility")
class LiveBubble(private val service: AccessibilityService, private val session: LiveSessionController) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var attached = false

    private val status = TextView(service).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        maxLines = 1
        maxWidth = dp(210)
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(16), dp(12), dp(8), dp(12))
    }

    private val stop = TextView(service).apply {
        text = "Stop"
        contentDescription = "Stop Jarvis"
        setTextColor(Color.parseColor("#FF8A80"))
        textSize = 13f
        minWidth = dp(56)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(12), dp(16), dp(12))
        setOnClickListener { session.stop() }
    }

    private val view = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#F0141824"))
            setStroke(dp(1), Color.parseColor("#7C5CFF"))
        }
        addView(status)
        addView(stop)
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = dp(48)
    }

    init {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        status.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = (startY + dy.toInt()).coerceAtLeast(0)
                        update()
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) openSheet()
            }
            true
        }
    }

    fun show() {
        if (attached) return
        attached = runCatching { windowManager.addView(view, params) }.isSuccess
    }

    fun hide() {
        if (!attached) return
        attached = false
        runCatching { windowManager.removeView(view) }
    }

    fun setTouchable(touchable: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (touchable) params.flags and flag.inv() else params.flags or flag
        update()
    }

    fun render(state: LiveOverlayUiState) {
        val text = when {
            state.connectionState == LiveConnectionState.CONNECTING -> state.statusLabel
            state.assistantTranscript.isNotBlank() -> state.assistantTranscript.takeLast(60).trim()
            state.isMuted -> "Muted"
            state.userTranscript.isNotBlank() -> state.userTranscript.takeLast(60).trim()
            else -> state.toolBadges.lastOrNull()?.summary ?: "Listening..."
        }
        if (status.text.toString() != text) status.text = text
    }

    private fun openSheet() {
        service.startActivity(
            Intent(service, AssistantOverlayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun update() {
        if (attached) runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()
}
