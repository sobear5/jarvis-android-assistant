package com.gravityassist.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.gravityassist.app.GravityAssistApp
import com.gravityassist.app.MainActivity
import com.gravityassist.app.live.LiveConnectionState
import com.gravityassist.app.live.LiveSessionController
import com.gravityassist.app.live.ScreenCaptureService
import com.gravityassist.app.ui.theme.CoralError
import com.gravityassist.app.ui.theme.CosmicViolet
import com.gravityassist.app.ui.theme.ElectricBlue
import com.gravityassist.app.ui.theme.GravityAssistTheme
import com.gravityassist.app.ui.theme.MintSuccess
import com.gravityassist.app.ui.theme.SurfaceCard
import com.gravityassist.app.ui.theme.SurfaceElevated
import com.gravityassist.app.ui.theme.TextMuted
import com.gravityassist.app.ui.theme.TextPrimary
import kotlinx.coroutines.launch

/**
 * Translucent floating Assistant Overlay launched when the user long-holds the power button
 * or taps "Go Live". Immediately starts a Gemini 4 Live voice + screen-aware conversation
 * while keeping the user's current app visible behind it.
 */
class AssistantOverlayActivity : ComponentActivity() {

    private val session: LiveSessionController by lazy { (application as GravityAssistApp).liveSession }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startLiveAndOptionalScreenShare()
        } else {
            finish()
        }
    }

    private val screenProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.start(this, result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            GravityAssistTheme {
                BackHandler(onBack = ::minimizeOrEnd)
                AssistantOverlaySheet(
                    session = session,
                    onToggleLiveScreen = { toggleLiveScreenShare() },
                    onOpenFullApp = {
                        session.stop()
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                        finish()
                    },
                    onMinimize = ::minimizeOrEnd,
                    onEnd = {
                        session.stop()
                        finish()
                    }
                )
            }
        }

        lifecycleScope.launch { session.closeSheet.collect { finish() } }
        ensureMicAndStart()
    }

    override fun onStart() {
        super.onStart()
        session.setSheetVisible(true)
    }

    override fun onPause() {
        // onStop can arrive seconds after finish(), and Jarvis is waiting to use the app underneath.
        if (isFinishing) session.setSheetVisible(false)
        super.onPause()
    }

    override fun onStop() {
        if (!isChangingConfigurations) session.setSheetVisible(false)
        super.onStop()
    }

    /** Shrinks to the bubble when there is one, so tapping outside no longer cuts Jarvis off. */
    private fun minimizeOrEnd() {
        if (!session.canMinimize()) session.stop()
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ensureMicAndStart()
    }

    private fun ensureMicAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startLiveAndOptionalScreenShare()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startLiveAndOptionalScreenShare() {
        val initialUtterance = intent?.getStringExtra(EXTRA_INITIAL_UTTERANCE)
        intent?.removeExtra(EXTRA_INITIAL_UTTERANCE) // Don't repeat the request if the screen rotates.
        session.start(initialUtterance)
        // If user enabled continuous live screen share AND we aren't streaming yet, prompt MediaProjection
        val shouldPromptLiveScreen = session.settings.value.autoStartLiveScreenShare &&
            !session.uiState.value.isLiveScreenStreaming &&
            intent?.getBooleanExtra(EXTRA_PROMPT_LIVE_SCREEN, false) == true
        if (shouldPromptLiveScreen) {
            requestScreenCapture()
        }
    }

    private fun toggleLiveScreenShare() {
        if (session.uiState.value.isLiveScreenStreaming) {
            ScreenCaptureService.stop(this)
        } else {
            requestScreenCapture()
        }
    }

    private fun requestScreenCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenProjectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    companion object {
        const val EXTRA_AUTO_START_LIVE = "extra_auto_start_live"
        const val EXTRA_PROMPT_LIVE_SCREEN = "extra_prompt_live_screen"
        const val EXTRA_INITIAL_UTTERANCE = "extra_initial_utterance"
    }
}

@Composable
private fun AssistantOverlaySheet(
    session: LiveSessionController,
    onToggleLiveScreen: () -> Unit,
    onOpenFullApp: () -> Unit,
    onMinimize: () -> Unit,
    onEnd: () -> Unit
) {
    val uiState by session.uiState.collectAsState()
    val settings by session.settings.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onMinimize
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {} // Consume taps inside the floating sheet
                ),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = SurfaceCard.copy(alpha = 0.96f),
            border = BorderStroke(
                width = 1.25.dp,
                brush = Brush.horizontalGradient(listOf(ElectricBlue.copy(alpha = 0.7f), CosmicViolet.copy(alpha = 0.7f)))
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Drag handle
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(TextMuted.copy(alpha = 0.4f))
                )

                Spacer(Modifier.height(14.dp))

                // Header pills: Engine + Screen Share Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SurfaceElevated
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = CosmicViolet,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Jarvis Live · ${settings.liveVoiceName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary
                            )
                        }
                    }

                    val screenBadgeText = when {
                        uiState.isLiveScreenStreaming -> "Live Screen ON"
                        uiState.hasInitialScreen -> "Screen Captured"
                        else -> "Share Screen"
                    }
                    val screenBadgeColor = when {
                        uiState.isLiveScreenStreaming -> MintSuccess
                        uiState.hasInitialScreen -> ElectricBlue
                        else -> TextMuted
                    }

                    Surface(
                        modifier = Modifier.clickable { onToggleLiveScreen() },
                        shape = RoundedCornerShape(999.dp),
                        color = screenBadgeColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, screenBadgeColor.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (uiState.isLiveScreenStreaming) {
                                    Icons.Rounded.ScreenShare
                                } else {
                                    Icons.Rounded.ScreenShare
                                },
                                contentDescription = null,
                                tint = screenBadgeColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = screenBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = screenBadgeColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                // Audio-reactive glowing Gemini Live Orb
                val combinedEnergy = maxOf(uiState.inputLevel, uiState.outputLevel)
                val isAiSpeaking = uiState.outputLevel > 0.04f
                val orbScale by animateFloatAsState(
                    targetValue = when (uiState.connectionState) {
                        LiveConnectionState.CONNECTED -> 1f + combinedEnergy * 0.34f
                        else -> 0.96f
                    },
                    label = "liveOrbScale"
                )

                Box(
                    modifier = Modifier.size(110.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Outer halo
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .scale(orbScale * 1.12f)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        (if (isAiSpeaking) CosmicViolet else ElectricBlue).copy(alpha = 0.45f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    // Core orb
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .scale(orbScale)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = when {
                                        uiState.connectionState == LiveConnectionState.ERROR ->
                                            listOf(CoralError, CosmicViolet)
                                        isAiSpeaking ->
                                            listOf(CosmicViolet, ElectricBlue)
                                        else ->
                                            listOf(ElectricBlue, MintSuccess)
                                    }
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (uiState.connectionState == LiveConnectionState.CONNECTING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Status & Live Captions
                Text(
                    text = when {
                        uiState.errorMessage != null -> uiState.errorMessage!!
                        uiState.assistantTranscript.isNotBlank() -> uiState.assistantTranscript
                        uiState.userTranscript.isNotBlank() -> "\"${uiState.userTranscript}\""
                        uiState.connectionState == LiveConnectionState.CONNECTED ->
                            if (uiState.isMuted) "Mic muted" else "Listening... ask me anything about your screen or phone"
                        else -> uiState.statusLabel
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (uiState.errorMessage != null) CoralError else TextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )

                // Executed tool badges
                AnimatedVisibility(visible = uiState.toolBadges.isNotEmpty()) {
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        uiState.toolBadges.forEach { badge ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = SurfaceElevated
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (badge.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (badge.success) MintSuccess else CoralError,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = badge.summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                // Bottom controls: Mute, Live Screen Share, Full Chat, End
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverlayActionButton(
                        icon = if (uiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        label = if (uiState.isMuted) "Unmute" else "Mute",
                        tint = if (uiState.isMuted) CoralError else TextPrimary,
                        bg = if (uiState.isMuted) CoralError.copy(alpha = 0.2f) else SurfaceElevated,
                        onClick = { session.toggleMute() }
                    )

                    OverlayActionButton(
                        icon = if (uiState.isLiveScreenStreaming) {
                            Icons.Rounded.StopScreenShare
                        } else {
                            Icons.Rounded.ScreenShare
                        },
                        label = if (uiState.isLiveScreenStreaming) "Stop Share" else "Live Screen",
                        tint = if (uiState.isLiveScreenStreaming) MintSuccess else ElectricBlue,
                        bg = if (uiState.isLiveScreenStreaming) MintSuccess.copy(alpha = 0.18f) else SurfaceElevated,
                        onClick = onToggleLiveScreen
                    )

                    OverlayActionButton(
                        icon = Icons.Rounded.ChatBubbleOutline,
                        label = "Chat",
                        tint = TextPrimary,
                        bg = SurfaceElevated,
                        onClick = onOpenFullApp
                    )

                    OverlayActionButton(
                        icon = Icons.Rounded.Close,
                        label = "End",
                        tint = Color.White,
                        bg = CoralError.copy(alpha = 0.85f),
                        onClick = onEnd
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(bg)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = tint)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
        )
    }
}
