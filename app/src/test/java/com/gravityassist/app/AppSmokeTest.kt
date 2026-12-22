package com.gravityassist.app

import com.gravityassist.app.assistant.JarvisAccessibilityService
import com.gravityassist.app.live.LiveBubble
import com.gravityassist.app.live.LiveConnectionState
import com.gravityassist.app.live.LiveOverlayUiState
import com.gravityassist.app.tools.PhoneToolExecutor
import com.gravityassist.app.ui.AssistantOverlayActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Starts the real app classes, to catch crashes that compiling alone does not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSmokeTest {

    private val app get() = RuntimeEnvironment.getApplication() as GravityAssistApp

    @Test
    fun mainScreenOpens() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { assertFalse(it.get().isFinishing) }
    }

    @Test
    fun overlayOpens_andHasItsOwnTask() {
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        Robolectric.buildActivity(AssistantOverlayActivity::class.java).setup().use { controller ->
            assertFalse(controller.get().isFinishing)
            // No API key is saved, so it should explain that rather than start a session.
            assertEquals("API key required", app.liveSession.uiState.value.statusLabel)
        }
        val info = app.packageManager.getActivityInfo(
            android.content.ComponentName(app, AssistantOverlayActivity::class.java), 0
        )
        assertTrue(info.taskAffinity.isNullOrEmpty())
    }

    @Test
    fun accessibilityServiceConnects_andBubbleRenders() {
        val service = Robolectric.buildService(JarvisAccessibilityService::class.java).create().get()
        JarvisAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }
            .invoke(service)
        assertTrue(JarvisAccessibilityService.isEnabled.value)
        LiveBubble(service, app.liveSession).apply {
            show()
            render(LiveOverlayUiState(connectionState = LiveConnectionState.CONNECTED))
            setTouchable(false)
            setTouchable(true)
            hide()
        }
        service.onDestroy()
        assertFalse(JarvisAccessibilityService.isEnabled.value)
    }

    @Test
    fun screenToolsExplainWhenAccessIsOff() = runBlocking {
        val result = PhoneToolExecutor(app, app.memory).execute("tap_screen", JSONObject().put("element", 1))
        assertFalse(result.success)
        assertTrue(result.summary.contains("Enable Screen Touch Control"))
    }
}
