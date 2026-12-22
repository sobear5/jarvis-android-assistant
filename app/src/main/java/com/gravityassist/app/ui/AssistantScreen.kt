package com.gravityassist.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.rounded.History
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.gravityassist.app.data.ChatMessage
import com.gravityassist.app.data.MessageRole
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.ui.theme.CoralError
import com.gravityassist.app.ui.theme.CosmicViolet
import com.gravityassist.app.ui.theme.ElectricBlue
import com.gravityassist.app.ui.theme.MintSuccess
import com.gravityassist.app.ui.theme.ObsidianBg
import com.gravityassist.app.ui.theme.SurfaceCard
import com.gravityassist.app.ui.theme.SurfaceElevated
import com.gravityassist.app.ui.theme.TextMuted
import com.gravityassist.app.ui.theme.TextPrimary

private val QUICK_PROMPTS = listOf(
    "Directions to the nearest coffee shop",
    "Set a 5 minute timer for pasta",
    "What's my battery level and time?",
    "Open Spotify",
    "Create a calendar event for dinner tomorrow at 7pm",
    "Open Wi-Fi settings"
)

@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel,
    onRequestMicAndListen: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val listState = rememberLazyListState()
    var showMemory by remember { mutableStateOf(false) }
    if (showMemory) MemorySheet(memory = viewModel.memory, onDismiss = { showMemory = false })

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.clickable { viewModel.cycleBackendMode() },
                shape = RoundedCornerShape(999.dp),
                color = SurfaceElevated,
                border = BorderStroke(1.dp, CosmicViolet.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (settings.backendMode.isAntigravityAgent) CosmicViolet else ElectricBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = settings.backendMode.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            val context = androidx.compose.ui.platform.LocalContext.current
            Surface(
                modifier = Modifier.clickable {
                    context.startActivity(
                        android.content.Intent(context, AssistantOverlayActivity::class.java).apply {
                            putExtra(AssistantOverlayActivity.EXTRA_AUTO_START_LIVE, true)
                            putExtra(AssistantOverlayActivity.EXTRA_PROMPT_LIVE_SCREEN, true)
                        }
                    )
                },
                shape = RoundedCornerShape(999.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier
                        .background(Brush.horizontalGradient(listOf(ElectricBlue.copy(alpha = 0.25f), CosmicViolet.copy(alpha = 0.35f))))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = ElectricBlue,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Live",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                }
            }

            if (uiState.isSpeaking) {
                IconButton(onClick = { viewModel.stopSpeaking() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                        contentDescription = "Stop speaking",
                        tint = ElectricBlue
                    )
                }
            }

            IconButton(onClick = { showMemory = true }) {
                Icon(Icons.Rounded.History, contentDescription = "Memory and history", tint = TextPrimary)
            }

            IconButton(onClick = { viewModel.startNewChat() }) {
                Icon(Icons.Rounded.Add, contentDescription = "New conversation", tint = TextPrimary)
            }

            IconButton(onClick = { viewModel.toggleSettings(true) }) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = TextPrimary)
            }
        }

        // API key banner if not set yet
        AnimatedVisibility(visible = settings.apiKey.isBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable { viewModel.toggleSettings(true) },
                shape = RoundedCornerShape(14.dp),
                color = SurfaceElevated,
                border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "Tap here to add your free Gemini API key, enable \"Hey Jarvis\", and set Jarvis as your default assistant.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ElectricBlue,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Main conversation or empty state
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (uiState.messages.isEmpty()) {
                EmptyAssistantState(
                    onPromptClick = { viewModel.sendMessage(it) }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(uiState.messages, key = { it.id }) { message ->
                        MessageBubble(message = message)
                    }
                    if (uiState.isProcessing) {
                        item(key = "status_indicator") {
                            ProcessingRow(statusText = uiState.statusText)
                        }
                    }
                }
            }
        }

        // Live voice transcript / hint banner
        AnimatedVisibility(visible = uiState.partialTranscript.isNotBlank() || !uiState.voiceHint.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = SurfaceCard
            ) {
                Text(
                    text = uiState.partialTranscript.ifBlank { uiState.voiceHint.orEmpty() },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (uiState.partialTranscript.isNotBlank()) ElectricBlue else TextMuted,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        // Bottom input + animated Mic button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = uiState.inputText,
                onValueChange = { viewModel.onInputChanged(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask Jarvis anything...", color = TextMuted) },
                maxLines = 3,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = SurfaceCard,
                    unfocusedContainerColor = SurfaceCard,
                    focusedBorderColor = ElectricBlue,
                    unfocusedBorderColor = SurfaceElevated
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { viewModel.sendCurrentInput() }),
                trailingIcon = {
                    if (uiState.inputText.isNotBlank()) {
                        IconButton(
                            onClick = { viewModel.sendCurrentInput() },
                            enabled = !uiState.isProcessing
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send",
                                tint = ElectricBlue
                            )
                        }
                    }
                }
            )

            val micScale by animateFloatAsState(
                targetValue = if (uiState.isListening) 1.05f + uiState.voiceRms * 0.22f else 1f,
                label = "micScale"
            )

            Box(
                modifier = Modifier
                    .size(54.dp)
                    .scale(micScale)
                    .clip(CircleShape)
                    .background(
                        brush = Brush.linearGradient(
                            colors = if (uiState.isListening) {
                                listOf(CoralError, CosmicViolet)
                            } else {
                                listOf(ElectricBlue, CosmicViolet)
                            }
                        )
                    )
                    .clickable {
                        if (uiState.isListening) {
                            viewModel.stopVoiceListening()
                        } else {
                            onRequestMicAndListen()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (uiState.isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = if (uiState.isListening) "Stop listening" else "Speak",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }

    if (uiState.showSettings) {
        SettingsSheet(
            settings = settings,
            onUpdateSettings = { viewModel.updateSettings(it) },
            onDismiss = { viewModel.toggleSettings(false) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyAssistantState(onPromptClick: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(listOf(ElectricBlue.copy(alpha = 0.25f), CosmicViolet.copy(alpha = 0.35f)))
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = ElectricBlue,
                modifier = Modifier.size(36.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Jarvis",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = TextPrimary
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Tap the mic or try a command below",
            style = MaterialTheme.typography.bodyMedium,
            color = TextMuted
        )
        Spacer(Modifier.height(24.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QUICK_PROMPTS.forEach { prompt ->
                Surface(
                    modifier = Modifier.clickable { onPromptClick(prompt) },
                    shape = RoundedCornerShape(999.dp),
                    color = SurfaceCard,
                    border = BorderStroke(1.dp, SurfaceElevated)
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    val isError = message.role == MessageRole.ERROR

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (message.toolBadges.isNotEmpty()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                message.toolBadges.forEach { badge ->
                    ToolBadgeChip(badge)
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = when {
                isUser -> ElectricBlue.copy(alpha = 0.18f)
                isError -> CoralError.copy(alpha = 0.15f)
                else -> SurfaceCard
            },
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    isUser -> ElectricBlue.copy(alpha = 0.4f)
                    isError -> CoralError.copy(alpha = 0.5f)
                    else -> SurfaceElevated
                }
            )
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isError) CoralError else TextPrimary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun ToolBadgeChip(badge: ToolExecutionBadge) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SurfaceElevated
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (badge.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (badge.success) MintSuccess else CoralError,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = badge.summary,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun ProcessingRow(statusText: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 6.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = ElectricBlue
        )
        Text(
            text = statusText.ifBlank { "Thinking..." },
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted
        )
    }
}
