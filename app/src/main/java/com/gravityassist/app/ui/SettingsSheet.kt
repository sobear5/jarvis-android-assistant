package com.gravityassist.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.gravityassist.app.data.AssistantBackendMode
import com.gravityassist.app.data.AssistantSettings
import com.gravityassist.app.data.McpServerConfig
import com.gravityassist.app.ui.theme.CoralError
import com.gravityassist.app.ui.theme.CosmicViolet
import com.gravityassist.app.ui.theme.ElectricBlue
import com.gravityassist.app.ui.theme.SurfaceCard
import com.gravityassist.app.ui.theme.SurfaceElevated
import com.gravityassist.app.ui.theme.TextMuted

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    settings: AssistantSettings,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showKey by remember { mutableStateOf(false) }
    var newMcpName by remember { mutableStateOf("") }
    var newMcpUrl by remember { mutableStateOf("") }
    var newMcpAuth by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "GravityAssist Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // API Key section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Gemini API Key",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = settings.apiKey,
                    onValueChange = { key -> onUpdateSettings { it.copy(apiKey = key) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Paste key from aistudio.google.com") },
                    leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp)
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                        context.startActivity(intent)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Get a free API key in Google AI Studio")
                }
            }

            HorizontalDivider(color = SurfaceElevated)

            // AI Engine Mode selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = CosmicViolet)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "AI Engine",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                AssistantBackendMode.entries.forEach { mode ->
                    val selected = settings.backendMode == mode
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(backendMode = mode) } },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) SurfaceElevated else SurfaceCard,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) ElectricBlue else SurfaceElevated
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = mode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = ElectricBlue
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = SurfaceElevated)

            // Remote MCP Servers section
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Hub, contentDescription = null, tint = ElectricBlue)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Remote MCP Servers",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Connect hosted MCP tools (Zapier, Notion, Home Assistant, GitHub) with no PC required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                }

                settings.mcpServers.forEach { server ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceElevated
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = server.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = server.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    maxLines = 1
                                )
                            }
                            Switch(
                                checked = server.enabled,
                                onCheckedChange = { checked ->
                                    onUpdateSettings { current ->
                                        current.copy(
                                            mcpServers = current.mcpServers.map {
                                                if (it.id == server.id) it.copy(enabled = checked) else it
                                            }
                                        )
                                    }
                                }
                            )
                            IconButton(
                                onClick = {
                                    onUpdateSettings { current ->
                                        current.copy(mcpServers = current.mcpServers.filterNot { it.id == server.id })
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Remove MCP server",
                                    tint = CoralError
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = newMcpName,
                    onValueChange = { newMcpName = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Server name (e.g., zapier, notion, home_assistant)") },
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = newMcpUrl,
                    onValueChange = { newMcpUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Streamable HTTP URL (https://.../mcp)") },
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = newMcpAuth,
                    onValueChange = { newMcpAuth = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Optional Authorization header (e.g., Bearer ...)") },
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedButton(
                    onClick = {
                        val name = newMcpName.trim()
                        val url = newMcpUrl.trim()
                        if (name.isNotBlank() && url.startsWith("http")) {
                            onUpdateSettings { current ->
                                current.copy(
                                    mcpServers = current.mcpServers + McpServerConfig(
                                        name = name,
                                        url = url,
                                        authHeader = newMcpAuth.trim(),
                                        enabled = true
                                    )
                                )
                            }
                            newMcpName = ""
                            newMcpUrl = ""
                            newMcpAuth = ""
                        }
                    },
                    enabled = newMcpName.isNotBlank() && newMcpUrl.trim().startsWith("http"),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Add Remote MCP Server")
                }
            }

            HorizontalDivider(color = SurfaceElevated)

            // Voice, Live & Wake Word section
            val wakeWordActive by com.gravityassist.app.voice.JarvisWakeWordService.isRunning.collectAsState()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Jarvis Live Voice & Wake Word",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                // Natural Gemini 4 Live voice picker
                Text(
                    text = "Gemini 4 Live Voice",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    com.gravityassist.app.live.GeminiLiveClient.PRESET_VOICES.forEach { (voiceName, _) ->
                        val selected = settings.liveVoiceName == voiceName
                        Surface(
                            modifier = Modifier.clickable {
                                onUpdateSettings { it.copy(liveVoiceName = voiceName) }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) ElectricBlue.copy(alpha = 0.22f) else SurfaceElevated,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) ElectricBlue else SurfaceElevated
                            )
                        ) {
                            Text(
                                text = voiceName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) ElectricBlue else com.gravityassist.app.ui.theme.TextPrimary,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("\"Hey Jarvis\" hands-free wake word", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Listen in the background for \"Hey Jarvis\" or \"Jarvis, ...\" to launch live mode",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = wakeWordActive,
                        onCheckedChange = { enable ->
                            if (enable) {
                                val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                                    context,
                                    android.Manifest.permission.RECORD_AUDIO
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    com.gravityassist.app.voice.JarvisWakeWordService.start(context)
                                } else {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Tap the mic button once to grant microphone permission first.",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            } else {
                                com.gravityassist.app.voice.JarvisWakeWordService.stop(context)
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-share live screen", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Automatically share screen context when starting Jarvis Live",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = settings.autoStartLiveScreenShare,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(autoStartLiveScreenShare = checked) } }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Speak text-chat replies aloud", style = MaterialTheme.typography.bodyMedium)
                        Text("Read non-live chat replies using Text-to-Speech", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                    Switch(
                        checked = settings.autoSpeakResponses,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSpeakResponses = checked) } }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Save conversation history", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Kept on this phone. Recent parts are sent to Gemini so Jarvis has context.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
                Switch(
                    checked = settings.saveHistory,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(saveHistory = checked) } }
                )
            }

            HorizontalDivider(color = SurfaceElevated)

            // Custom instructions
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Custom Instructions (Optional)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = settings.customInstructions,
                    onValueChange = { text -> onUpdateSettings { it.copy(customInstructions = text) } },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    placeholder = { Text("e.g., My home address is ..., prefer Spotify for music, keep replies super brief") },
                    shape = RoundedCornerShape(14.dp)
                )
            }

            ContactsAccessButton()

            // Accessibility Screen Touch Control button
            val accessibilityEnabled by com.gravityassist.app.assistant.JarvisAccessibilityService.isEnabled.collectAsState()
            OutlinedButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (accessibilityEnabled) com.gravityassist.app.ui.theme.MintSuccess else TextMuted
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (accessibilityEnabled) {
                        "Screen Touch Control Enabled (Accessibility)"
                    } else {
                        "Enable Screen Touch Control (Accessibility)"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Set as Default Assistant button
            Button(
                onClick = {
                    val intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
            ) {
                Icon(Icons.Rounded.PhoneAndroid, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Set Jarvis as Default Assistant", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ContactsAccessButton() {
    val context = LocalContext.current
    fun isGranted() = androidx.core.content.ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.READ_CONTACTS
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(isGranted()) }
    val request = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { allowed ->
        granted = allowed
        if (!allowed) {
            // After two refusals Android stops showing the prompt, so go to the page that can fix it.
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        }
    }
    OutlinedButton(
        onClick = { if (isGranted()) granted = true else request.launch(android.Manifest.permission.READ_CONTACTS) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = if (granted) com.gravityassist.app.ui.theme.MintSuccess else TextMuted
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (granted) "Contacts Access Allowed" else "Allow Contacts Access",
            fontWeight = FontWeight.SemiBold
        )
    }
}
