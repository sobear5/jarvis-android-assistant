package com.gravityassist.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.gravityassist.app.ui.AssistantScreen
import com.gravityassist.app.ui.AssistantViewModel
import com.gravityassist.app.ui.theme.GravityAssistTheme

class MainActivity : ComponentActivity() {

    private val viewModel: AssistantViewModel by viewModels()

    private val requestMicPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceListening()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            GravityAssistTheme {
                AssistantScreen(
                    viewModel = viewModel,
                    onRequestMicAndListen = { ensureMicAndListen() }
                )
            }
        }

        handleAssistLaunch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAssistLaunch(intent)
    }

    private fun handleAssistLaunch(intent: Intent?) {
        val fromAssist = intent?.getBooleanExtra(EXTRA_FROM_ASSIST, false) == true ||
            intent?.action == Intent.ACTION_ASSIST ||
            intent?.action == Intent.ACTION_VOICE_COMMAND

        if (fromAssist && viewModel.settings.value.autoListenOnAssistLaunch && viewModel.settings.value.apiKey.isNotBlank()) {
            ensureMicAndListen()
        }
    }

    private fun ensureMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            viewModel.startVoiceListening()
        } else {
            requestMicPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    companion object {
        const val EXTRA_FROM_ASSIST = "extra_from_assist"
    }
}
