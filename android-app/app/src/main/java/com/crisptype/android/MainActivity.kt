package com.crisptype.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class CrispNavPage(val label: String, val icon: ImageVector) {
    Dictation("Dictation", Icons.Rounded.Mic),
    Insights("Insights", Icons.Rounded.BarChart),
    Dictionary("Dictionary", Icons.Rounded.Book),
    Style("Style", Icons.Rounded.Tune),
    Diagnostics("Diagnostics", Icons.Rounded.Terminal),
}

class MainActivity : ComponentActivity() {
    private lateinit var settings: SettingsStore
    private lateinit var historyStore: HistoryStore
    private lateinit var engine: DictationEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        settings = SettingsStore(applicationContext)
        historyStore = HistoryStore.get(applicationContext)
        CrispStateCoordinator.ensureBridgeBound(applicationContext)
        CrispStateCoordinator.setOverlayEnabled(settings.overlayEnabled)
        OverlayRecoveryJobService.schedulePeriodic(applicationContext)
        engine = DictationEngine(
            settings = settings,
            scope = lifecycleScope,
            isNetworkAvailable = { BackgroundPersistenceHelper.isNetworkAvailable(applicationContext) },
        ) { done ->
            historyStore.recordDictation(done)
        }

        setContent {
            var isDark by remember { mutableStateOf(settings.darkTheme) }
            val palette = if (isDark) DarkCrispPalette else LightCrispPalette

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            MaterialTheme(
                colorScheme = if (isDark) {
                    darkColorScheme(
                        background = palette.appBg,
                        surface = palette.panelBg,
                        primary = palette.accent,
                    )
                } else {
                    lightColorScheme(
                        background = palette.appBg,
                        surface = palette.panelBg,
                        primary = palette.accent,
                    )
                }
            ) {
                CrispTypeShell(
                    settings = settings,
                    historyStore = historyStore,
                    engine = engine,
                    palette = palette,
                    isDark = isDark,
                    onToggleTheme = { next ->
                        isDark = next
                        settings.darkTheme = next
                    },
                )
            }
        }
    }
}

@Composable
private fun CrispTypeShell(
    settings: SettingsStore,
    historyStore: HistoryStore,
    engine: DictationEngine,
    palette: CrispPalette,
    isDark: Boolean,
    onToggleTheme: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val overlayVis by CrispStateCoordinator.visibility.collectAsState()
    val records by historyStore.records.collectAsState()

    var activePage by remember { mutableStateOf(CrispNavPage.Dictation) }
    var settingsOpen by remember { mutableStateOf(false) }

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
                CrispStateCoordinator.ensureBridgeBound(context)
                hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                hasOverlay = Settings.canDrawOverlays(context)
                if (hasOverlay && settings.overlayEnabled) {
                    OverlayRecoveryJobService.schedulePeriodic(context)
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
        if (hasMic && hasOverlay && settings.overlayEnabled) {
            CrispOverlayService.start(context)
        }
    }

    val requestPermissions = {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
        permLauncher.launch(perms)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = palette.appBg,
                modifier = Modifier
                    .width(260.dp)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Image(
                            painter = painterResource(id = R.drawable.crisptype_logo_full),
                            contentDescription = "CrispType",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .height(40.dp)
                                .padding(horizontal = 8.dp),
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        CrispNavPage.entries.forEach { page ->
                            val selected = activePage == page
                            NavigationDrawerItem(
                                selected = selected,
                                onClick = {
                                    activePage = page
                                    scope.launch { drawerState.close() }
                                },
                                icon = {
                                    Icon(
                                        imageVector = page.icon,
                                        contentDescription = page.label,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        page.label,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    )
                                },
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = palette.navActive,
                                    selectedTextColor = palette.text,
                                    selectedIconColor = palette.text,
                                    unselectedTextColor = palette.textSecondary,
                                    unselectedIconColor = palette.textSecondary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            )
                        }
                    }

                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            settingsOpen = true
                        },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                        colors = NavigationDrawerItemDefaults.colors(
                            unselectedTextColor = palette.textSecondary,
                            unselectedIconColor = palette.textSecondary,
                        ),
                        shape = RoundedCornerShape(10.dp),
                    )
                }
            }
        },
    ) {
        Scaffold(
            containerColor = palette.appBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Menu", tint = palette.textSecondary)
                        }
                        Image(
                            painter = painterResource(id = R.drawable.crisptype_icon),
                            contentDescription = "CrispType Logo",
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                        Text(
                            text = activePage.label,
                            color = palette.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onToggleTheme(!isDark) }) {
                            Icon(
                                imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "Toggle theme",
                                tint = palette.textSecondary,
                            )
                        }
                        IconButton(onClick = { settingsOpen = true }) {
                            Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = palette.textSecondary)
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(palette.panelBg)
                    .border(1.dp, palette.border, RoundedCornerShape(22.dp)),
            ) {
                when (activePage) {
                    CrispNavPage.Dictation -> DictationPageScreen(
                        settings = settings,
                        historyStore = historyStore,
                        engine = engine,
                        records = records,
                        palette = palette,
                        hasMic = hasMic,
                        hasOverlay = hasOverlay,
                        accessibilityReady = overlayVis.accessibilityConnected,
                        onRequestMic = requestPermissions,
                        onOpenSettings = { settingsOpen = true },
                    )
                    CrispNavPage.Insights -> InsightsScreen(
                        records = records,
                        palette = palette,
                        onGoToDictation = { activePage = CrispNavPage.Dictation },
                        onCustomizeStyles = { activePage = CrispNavPage.Style },
                    )
                    CrispNavPage.Dictionary -> DictionaryScreen(settings = settings, palette = palette)
                    CrispNavPage.Style -> StyleScreen(settings = settings, palette = palette)
                    CrispNavPage.Diagnostics -> DiagnosticsScreen(engine = engine, palette = palette)
                }
            }
        }
    }

    if (settingsOpen) {
        SettingsDialog(
            settings = settings,
            historyStore = historyStore,
            palette = palette,
            isDark = isDark,
            hasMic = hasMic,
            hasOverlay = hasOverlay,
            accessibilityReady = overlayVis.accessibilityConnected,
            onToggleTheme = onToggleTheme,
            onRequestMic = requestPermissions,
            onDismiss = { settingsOpen = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DictationPageScreen(
    settings: SettingsStore,
    historyStore: HistoryStore,
    engine: DictationEngine,
    records: List<HistoryRecord>,
    palette: CrispPalette,
    hasMic: Boolean,
    hasOverlay: Boolean,
    accessibilityReady: Boolean,
    onRequestMic: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by engine.state.collectAsState()

    var tipsDismissed by remember { mutableStateOf(settings.tipsDismissed) }
    var showTipsModal by remember { mutableStateOf(false) }
    var testInputText by remember { mutableStateOf("") }
    var lastDoneHandledId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var expandedRawId by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }
    var retranscribingId by remember { mutableStateOf<String?>(null) }
    var openMenuId by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    if (uiState is DictationUiState.Done) {
        val done = uiState as DictationUiState.Done
        val key = "${done.result.formattedText.hashCode()}-${done.pcmBytes.size}"
        if (lastDoneHandledId != key && done.result.formattedText.isNotBlank()) {
            lastDoneHandledId = key
            testInputText = if (testInputText.isBlank()) {
                done.result.formattedText
            } else {
                "$testInputText ${done.result.formattedText}"
            }
        }
    }

    fun stopAudio() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        playingId = null
    }

    DisposableEffect(Unit) {
        onDispose { stopAudio() }
    }

    val filtered = remember(records, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) records else records.filter {
            it.text.lowercase().contains(q) ||
                it.rawText.lowercase().contains(q) ||
                it.appTag.lowercase().contains(q)
        }
    }

    val grouped = remember(filtered) { groupByDayLabel(filtered) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Hey, get back into the flow with",
                    color = palette.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.keycapBg)
                        .border(1.5.dp, palette.keycapBorder, RoundedCornerShape(9.dp))
                        .clickable { onOpenSettings() }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text(
                        "CrispType Bubble",
                        color = palette.keycapText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (!hasMic || !hasOverlay || !accessibilityReady) {
            item {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Complete Setup (Mic / Overlay / Accessibility)")
                }
            }
        }

        if (!tipsDismissed) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(CrispBanners.dictation)
                        .padding(18.dp),
                ) {
                    IconButton(
                        onClick = {
                            tipsDismissed = true
                            settings.tipsDismissed = true
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.25f)),
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Column(modifier = Modifier.padding(end = 30.dp)) {
                        Text(
                            "Working around other people?",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontFamily = FontFamily.Serif,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "With the right setup, you can dictate with CrispType directly over any keyboard.",
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 13.sp,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { showTipsModal = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFF4F3EE),
                                contentColor = Color(0xFF1C1C1C),
                            ),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Show me how", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceMuted)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Test input · Auto app-aware style",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (testInputText.isNotEmpty()) {
                            TextButton(onClick = { testInputText = "" }) {
                                Text("Clear", color = palette.textMuted, fontSize = 12.sp)
                            }
                        }
                        val isListening = uiState is DictationUiState.Listening
                        Button(
                            enabled = uiState !is DictationUiState.Transcribing,
                            onClick = {
                                if (!hasMic) {
                                    onRequestMic()
                                } else if (isListening) {
                                    engine.stop()
                                } else {
                                    engine.start(context.packageName)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isListening) Color(0xFFDC2626) else palette.primaryBtn,
                                contentColor = if (isListening) Color.White else palette.primaryBtnText,
                            ),
                            shape = RoundedCornerShape(9.dp),
                        ) {
                            Text(
                                when (uiState) {
                                    is DictationUiState.Listening -> "Stop & paste"
                                    is DictationUiState.Transcribing -> "Polishing…"
                                    else -> "Dictate"
                                },
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = testInputText,
                    onValueChange = { testInputText = it },
                    placeholder = {
                        Text(
                            "Tap Dictate above or use the floating bubble in WhatsApp / Gmail…",
                            color = palette.textMuted,
                            fontSize = 13.sp,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )

                if (uiState is DictationUiState.Error) {
                    Text(
                        text = (uiState as DictationUiState.Error).message,
                        color = palette.error,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (records.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.textMuted)
                    },
                    placeholder = { Text("Search dictations…", color = palette.textMuted) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    "No dictations yet. Tap Dictate above or open any keyboard and tap the CrispType icon.",
                    color = palette.textMuted,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }

        grouped.forEach { (dateLabel, entries) ->
            item {
                Text(
                    text = dateLabel,
                    color = palette.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                )
            }

            items(entries, key = { it.id }) { entry ->
                val timeStr = remember(entry.timestampMs) {
                    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(entry.timestampMs))
                }
                val hasAudio = remember(entry.id, entry.audioFileName) {
                    historyStore.getAudioFile(entry) != null
                }
                val isExpanded = expandedRawId == entry.id
                val isPlaying = playingId == entry.id
                val isRetranscribing = retranscribingId == entry.id

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(timeStr, color = palette.textMuted, fontSize = 12.sp)
                            Text(entry.appTag, color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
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
                                    tint = if (hasAudio) palette.textSecondary else palette.textMuted.copy(alpha = 0.4f),
                                )
                            }

                            IconButton(
                                onClick = {
                                    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clip?.setPrimaryClip(ClipData.newPlainText("CrispType", entry.text))
                                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = palette.textSecondary)
                            }

                            IconButton(onClick = { historyStore.toggleFlag(entry.id) }) {
                                Icon(
                                    Icons.Rounded.Flag,
                                    contentDescription = "Flag",
                                    tint = if (entry.flagged) palette.accent else palette.textSecondary,
                                )
                            }

                            Box {
                                IconButton(onClick = { openMenuId = entry.id }) {
                                    if (isRetranscribing) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = "More", tint = palette.textSecondary)
                                    }
                                }
                                DropdownMenu(
                                    expanded = openMenuId == entry.id,
                                    onDismissRequest = { openMenuId = null },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Re-transcribe") },
                                        enabled = hasAudio && !isRetranscribing,
                                        leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                        onClick = {
                                            openMenuId = null
                                            retranscribingId = entry.id
                                            scope.launch {
                                                val res = historyStore.retranscribe(entry, settings)
                                                retranscribingId = null
                                                res.onSuccess {
                                                    Toast.makeText(context, "Re-transcribed with current Style", Toast.LENGTH_SHORT).show()
                                                }.onFailure { err ->
                                                    Toast.makeText(context, err.message ?: "Re-transcribe failed", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isExpanded) "Hide raw speech" else "View raw speech") },
                                        onClick = {
                                            openMenuId = null
                                            expandedRawId = if (isExpanded) null else entry.id
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete") },
                                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                        onClick = {
                                            openMenuId = null
                                            if (isPlaying) stopAudio()
                                            historyStore.deleteRecord(entry.id)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Text(entry.text, color = palette.text, fontSize = 15.sp, lineHeight = 22.sp)

                    Text(
                        text = if (isExpanded) "Hide raw speech" else "View raw speech",
                        color = palette.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { expandedRawId = if (isExpanded) null else entry.id },
                    )

                    if (isExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surfaceMuted)
                                .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Raw speech transcript", color = palette.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "\"${entry.rawText}\"",
                                color = palette.textSecondary,
                                fontSize = 12.5.sp,
                                fontStyle = FontStyle.Italic,
                            )
                            Text(
                                "Detected app: ${entry.appTag} · Style: ${entry.styleUsed.replace('_', ' ')} · ${String.format(Locale.US, "%.1f", entry.durationMs / 1000.0)}s",
                                color = palette.textMuted,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTipsModal) {
        AlertDialog(
            onDismissRequest = { showTipsModal = false },
            containerColor = palette.panelBg,
            titleContentColor = palette.text,
            textContentColor = palette.textSecondary,
            title = { Text("System-Wide Dictation Tips", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "1. Enable Microphone, Display Over Apps, and Accessibility in Settings.\n" +
                        "2. Open WhatsApp, Gmail, or Chrome and tap a text box so your keyboard opens.\n" +
                        "3. Tap the floating CrispType icon to speak; tap ✓ to insert or ✕ to cancel.\n" +
                        "4. CrispType hides automatically on PayZapp, GPay, PhonePe, Paytm, and passwords."
                )
            },
            confirmButton = {
                Button(
                    onClick = { showTipsModal = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryBtn,
                        contentColor = palette.primaryBtnText,
                    ),
                ) {
                    Text("Got it")
                }
            },
        )
    }
}

private fun groupByDayLabel(entries: List<HistoryRecord>): List<Pair<String, List<HistoryRecord>>> {
    if (entries.isEmpty()) return emptyList()
    val todayCal = Calendar.getInstance()
    val yestCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val fmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

    return entries.groupBy { rec ->
        val c = Calendar.getInstance().apply { timeInMillis = rec.timestampMs }
        when {
            c.get(Calendar.YEAR) == todayCal.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == todayCal.get(Calendar.DAY_OF_YEAR) -> "TODAY"
            c.get(Calendar.YEAR) == yestCal.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == yestCal.get(Calendar.DAY_OF_YEAR) -> "YESTERDAY"
            else -> fmt.format(Date(rec.timestampMs)).uppercase(Locale.getDefault())
        }
    }.toList()
}
