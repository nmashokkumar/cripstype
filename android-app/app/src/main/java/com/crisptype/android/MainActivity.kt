package com.crisptype.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope

class MainActivity : ComponentActivity() {
    private lateinit var settings: SettingsStore
    private lateinit var engine: DictationEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsStore(applicationContext)
        engine = DictationEngine(settings, lifecycleScope)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CrispTypeSetupScreen(settings = settings, engine = engine)
                }
            }
        }
    }
}

@Composable
private fun CrispTypeSetupScreen(
    settings: SettingsStore,
    engine: DictationEngine,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by engine.state.collectAsState()
    val overlayVis by CrispStateCoordinator.visibility.collectAsState()

    var serverUrl by remember { mutableStateOf(settings.serverUrl) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var overlayEnabled by remember { mutableStateOf(settings.overlayEnabled) }
    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                hasOverlay = Settings.canDrawOverlays(context)
                if (hasOverlay && settings.overlayEnabled) {
                    CrispOverlayService.start(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasMic = grants[Manifest.permission.RECORD_AUDIO] == true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("CrispType Android", style = MaterialTheme.typography.headlineMedium)
        Text(
            "System-wide voice dictation (auto-hides in banking & password screens).",
            style = MaterialTheme.typography.bodyMedium,
        )

        OutlinedTextField(
            value = serverUrl,
            onValueChange = {
                serverUrl = it
                settings.serverUrl = it
            },
            label = { Text("Server URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                settings.apiKey = it
            },
            label = { Text("API Key (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("System Permissions", style = MaterialTheme.typography.titleMedium)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val perms = buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= 33) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                            micLauncher.launch(perms)
                        },
                        enabled = !hasMic,
                    ) {
                        Text(if (hasMic) "Mic Ready" else "Grant Mic")
                    }

                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            )
                            context.startActivity(intent)
                        }
                    ) {
                        Text(if (hasOverlay) "Overlay Ready" else "Allow Overlay")
                    }
                }

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (overlayVis.accessibilityConnected) {
                            "Accessibility Connected (WhatsApp / Gmail / Chrome)"
                        } else {
                            "Enable CrispType in Accessibility Settings"
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Floating Dictation Bubble")
                    Switch(
                        checked = overlayEnabled,
                        onCheckedChange = { enabled ->
                            overlayEnabled = enabled
                            settings.overlayEnabled = enabled
                            CrispStateCoordinator.setOverlayEnabled(enabled)
                            if (enabled && hasOverlay) {
                                CrispOverlayService.start(context)
                            } else {
                                context.stopService(Intent(context, CrispOverlayService::class.java))
                            }
                        },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        val isListening = uiState is DictationUiState.Listening
        Button(
            onClick = {
                if (!hasMic) {
                    micLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                } else if (isListening) {
                    engine.stop()
                } else {
                    engine.start(context.packageName)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when (uiState) {
                    is DictationUiState.Listening -> "Stop & Transcribe"
                    is DictationUiState.Transcribing -> "Polishing…"
                    else -> "Test Dictation"
                }
            )
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (val s = uiState) {
                    is DictationUiState.Idle -> Text("Ready. Enable Overlay + Accessibility to use in any app.")
                    is DictationUiState.Listening -> Text("Listening (16kHz PCM streaming)…")
                    is DictationUiState.Transcribing -> Text("Polishing transcript on server…")
                    is DictationUiState.Done -> {
                        Text(s.result.formattedText, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Raw: ${s.result.rawText}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    is DictationUiState.Error -> Text(
                        "Error: ${s.message}",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
