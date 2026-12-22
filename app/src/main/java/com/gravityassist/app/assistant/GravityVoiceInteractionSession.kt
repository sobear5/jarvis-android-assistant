package com.gravityassist.app.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import com.gravityassist.app.live.AssistScreenBridge
import com.gravityassist.app.ui.AssistantOverlayActivity

/**
 * Invoked by Android when the user long-holds the power button or swipes from the corner.
 * Captures the OS screenshot automatically (no permission dialog needed) and launches the
 * translucent floating AssistantOverlayActivity straight into a Gemini 4 Live conversation.
 */
class GravityVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        if (screenshot != null) {
            // Make an immutable copy safe to read after the session closes
            val copy = runCatching {
                screenshot.copy(Bitmap.Config.ARGB_8888, false)
            }.getOrNull()
            AssistScreenBridge.setInitialScreenshot(copy ?: screenshot)
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val openOverlay = Intent(context, AssistantOverlayActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AssistantOverlayActivity.EXTRA_AUTO_START_LIVE, true)
        }
        context.startActivity(openOverlay)
        // Finish/hide the empty system session window shortly after launching our overlay
        hide()
    }
}
