package com.crisptype.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var settings: SettingsStore
    private lateinit var historyStore: HistoryStore
    private lateinit var engine: DictationEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsStore(applicationContext)
        historyStore = HistoryStore.get(applicationContext)
        engine = DictationEngine(settings, lifecycleScope) { done ->
            historyStore.recordDictation(done)
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CrispTypeHome(
                    settings = settings,
                    historyStore = historyStore,
                    engine = engine,
                )
            }
        }
    }
}

@Composable
private fun CrispTypeHome(
    settings: SettingsStore,
    historyStore: HistoryStore,
    engine: DictationEngine,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val overlayVis by CrispStateCoordinator.visibility.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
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

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasMic = grants[Manifest.permission.RECORD_AUDIO] == true
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "Dictation") },
                    label = { Text("History") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Book, contentDescription = "Dictionary") },
                    label = { Text("Dictionary") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = "Style") },
                    label = { Text("Style") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Setup") },
                    label = { Text("Setup") },
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (selectedTab) {
                0 -> DictationAndHistoryTab(
                    settings = settings,
                    historyStore = historyStore,
                    engine = engine,
                    hasMic = hasMic,
                    hasOverlay = hasOverlay,
                    accessibilityReady = overlayVis.accessibilityConnected,
                    onRequestMic = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.toTypedArray()
                        permLauncher.launch(perms)
                    },
                    onGoToSetup = { selectedTab = 3 },
                )
                1 -> DictionaryTab(settings = settings)
                2 -> StyleTab(settings = settings)
                else -> SetupTab(
                    settings = settings,
                    hasMic = hasMic,
                    hasOverlay = hasOverlay,
                    accessibilityReady = overlayVis.accessibilityConnected,
                    onRequestMic = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.toTypedArray()
                        permLauncher.launch(perms)
                    },
                )
            }
        }
    }
}

@Composable
private fun DictationAndHistoryTab(
    settings: SettingsStore,
    historyStore: HistoryStore,
    engine: DictationEngine,
    hasMic: Boolean,
    hasOverlay: Boolean,
    accessibilityReady: Boolean,
    onRequestMic: () -> Unit,
    onGoToSetup: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by engine.state.collectAsState()
    val records by historyStore.records.collectAsState()

    var expandedRawId by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }
    var retranscribingId by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    fun stopAudio() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        playingId = null
    }

    DisposableEffect(Unit) {
        onDispose { stopAudio() }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("CrispType", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            if (!hasMic || !hasOverlay || !accessibilityReady) {
                OutlinedButton(onClick = onGoToSetup, modifier = Modifier.fillMaxWidth()) {
                    Text("Finish Setup (Mic / Overlay / Accessibility)")
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            val isListening = uiState is DictationUiState.Listening
            Button(
                onClick = {
                    if (!hasMic) {
                        onRequestMic()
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

            if (uiState is DictationUiState.Error) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = (uiState as DictationUiState.Error).message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Last ${records.size}/15 dictations (FIFO + local WAV audio)",
                style = MaterialTheme.typography.labelLarge,
            )
        }

        items(records, key = { it.id }) { entry ->
            val timeStr = remember(entry.timestampMs) {
                SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(entry.timestampMs))
            }
            val hasAudio = remember(entry.id, entry.audioFileName) {
                historyStore.getAudioFile(entry) != null
            }
            val isExpanded = expandedRawId == entry.id
            val isPlaying = playingId == entry.id
            val isRetranscribing = retranscribingId == entry.id

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "$timeStr · ${entry.appTag} · ${entry.styleUsed}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "${String.format(Locale.US, "%.1f", entry.durationMs / 1000.0)}s",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }

                    Text(entry.text, style = MaterialTheme.typography.bodyLarge)

                    if (isExpanded) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Raw speech:", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    "\"${entry.rawText}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontStyle = FontStyle.Italic,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { expandedRawId = if (isExpanded) null else entry.id }) {
                            Text(if (isExpanded) "Hide raw" else "View raw")
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                enabled = hasAudio,
                                onClick = {
                                    if (isPlaying) {
                                        stopAudio()
                                    } else {
                                        stopAudio()
                                        val wav = historyStore.getAudioFile(entry) ?: return@IconButton
                                        runCatching {
                                            val mp = MediaPlayer().apply {
                                                setDataSource(wav.absolutePath)
                                                prepare()
                                                setOnCompletionListener { stopAudio() }
                                                start()
                                            }
                                            mediaPlayer = mp
                                            playingId = entry.id
                                        }.onFailure {
                                            stopAudio()
                                            Toast.makeText(context, "Unable to play audio", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Stop" else "Play",
                                )
                            }

                            IconButton(
                                enabled = hasAudio && !isRetranscribing,
                                onClick = {
                                    retranscribingId = entry.id
                                    scope.launch {
                                        val res = historyStore.retranscribe(entry, settings)
                                        retranscribingId = null
                                        res.onSuccess {
                                            Toast.makeText(context, "Re-transcribed", Toast.LENGTH_SHORT).show()
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.message ?: "Re-transcribe failed",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                },
                            ) {
                                if (isRetranscribing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Re-transcribe")
                                }
                            }

                            IconButton(
                                onClick = {
                                    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clip?.setPrimaryClip(ClipData.newPlainText("CrispType", entry.text))
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                            }

                            IconButton(
                                onClick = {
                                    if (isPlaying) stopAudio()
                                    historyStore.deleteRecord(entry.id)
                                },
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DictionaryTab(settings: SettingsStore) {
    var items by remember { mutableStateOf(settings.getDictionary()) }
    var triggerInput by remember { mutableStateOf("") }
    var replacementInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Custom Dictionary", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Exact names, jargon, or auto-replacements sent to Layer 2.",
            style = MaterialTheme.typography.bodySmall,
        )

        OutlinedTextField(
            value = triggerInput,
            onValueChange = { triggerInput = it },
            label = { Text("Word or Spoken Trigger (e.g. Antigravity)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = replacementInput,
            onValueChange = { replacementInput = it },
            label = { Text("Replacement (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = triggerInput.isNotBlank(),
            onClick = {
                val trig = triggerInput.trim()
                val rep = replacementInput.trim()
                val newItem = DictionaryItem(
                    id = "dict-${System.currentTimeMillis()}",
                    type = if (rep.isNotEmpty()) "replacement" else "word",
                    trigger = trig,
                    replacement = rep,
                )
                val next = listOf(newItem) + items
                items = next
                settings.saveDictionary(next)
                triggerInput = ""
                replacementInput = ""
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add Dictionary Entry")
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.trigger, style = MaterialTheme.typography.bodyLarge)
                            if (entry.replacement.isNotBlank()) {
                                Text("→ ${entry.replacement}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        IconButton(onClick = {
                            val next = items.filterNot { it.id == entry.id }
                            items = next
                            settings.saveDictionary(next)
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Remove")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleTab(settings: SettingsStore) {
    val contexts = listOf(
        "email" to "Email (Gmail / Outlook)",
        "work" to "Work (Slack / Docs / Teams)",
        "personal" to "Personal (WhatsApp / Telegram)",
        "other" to "Browser & Other Apps",
    )
    val presets = listOf("standard", "formal", "casual", "very_casual", "excited")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("App-Aware Styles", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Automatically switches tone based on which app is in the foreground.",
            style = MaterialTheme.typography.bodySmall,
        )

        contexts.forEach { (cat, title) ->
            var selected by remember { mutableStateOf(settings.getStyleForCategory(cat)) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.take(3).forEach { preset ->
                            FilterChip(
                                selected = selected == preset,
                                onClick = {
                                    selected = preset
                                    settings.setStyleForCategory(cat, preset)
                                },
                                label = { Text(preset.replace('_', ' ')) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.drop(3).forEach { preset ->
                            FilterChip(
                                selected = selected == preset,
                                onClick = {
                                    selected = preset
                                    settings.setStyleForCategory(cat, preset)
                                },
                                label = { Text(preset.replace('_', ' ')) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTab(
    settings: SettingsStore,
    hasMic: Boolean,
    hasOverlay: Boolean,
    accessibilityReady: Boolean,
    onRequestMic: () -> Unit,
) {
    val context = LocalContext.current
    var serverUrl by remember { mutableStateOf(settings.serverUrl) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var overlayEnabled by remember { mutableStateOf(settings.overlayEnabled) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Setup & Server", style = MaterialTheme.typography.headlineSmall)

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
                Text("Permissions (Android 14+)", style = MaterialTheme.typography.titleMedium)

                OutlinedButton(
                    onClick = onRequestMic,
                    enabled = !hasMic,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hasMic) "Microphone: Granted" else "1. Grant Microphone Permission")
                }

                OutlinedButton(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        context.startActivity(intent)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hasOverlay) "Display Over Apps: Granted" else "2. Allow Display Over Other Apps")
                }

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (accessibilityReady) {
                            "Accessibility: Connected"
                        } else {
                            "3. Enable CrispType in Accessibility Settings"
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("System-wide Floating Bubble")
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
    }
}
