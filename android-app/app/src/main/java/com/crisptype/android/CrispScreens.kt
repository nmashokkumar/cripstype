package com.crisptype.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun InsightsScreen(
    records: List<HistoryRecord>,
    palette: CrispPalette,
) {
    var rangeDays by remember { mutableIntStateOf(7) }
    val cutoff = remember(rangeDays) {
        System.currentTimeMillis() - rangeDays.toLong() * 24L * 60L * 60L * 1000L
    }
    val filtered = remember(records, cutoff) { records.filter { it.timestampMs >= cutoff } }
    val totalWords = remember(filtered) {
        filtered.sumOf { it.text.trim().split(Regex("\\s+")).count { w -> w.isNotEmpty() } }
    }
    val totalMinutes = remember(filtered) {
        filtered.sumOf { it.durationMs } / 60000.0
    }
    val avgWpm = remember(totalWords, totalMinutes) {
        if (totalMinutes > 0.02) (totalWords / totalMinutes).toInt() else 0
    }
    val fillersRemoved = remember(filtered) { filtered.sumOf { it.fillerRemovedCount } }
    val appCounts = remember(filtered) {
        filtered.groupingBy { it.appTag }.eachCount().entries.sortedByDescending { it.value }.take(6)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Insights", color = palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Computed locally from ${filtered.size} saved dictations",
                    color = palette.textMuted,
                    fontSize = 13.sp,
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surfaceMuted)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .padding(3.dp),
            ) {
                listOf(7 to "7d", 30 to "30d").forEach { (d, label) ->
                    val active = rangeDays == d
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (active) palette.surface else Color.Transparent)
                            .clickable { rangeDays = d }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (active) palette.text else palette.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("Total Words", totalWords.toString(), palette, Modifier.weight(1f))
            MetricCard("Average WPM", if (avgWpm > 0) "$avgWpm wpm" else "—", palette, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("Fillers Removed", fillersRemoved.toString(), palette, Modifier.weight(1f))
            MetricCard("Dictations", filtered.size.toString(), palette, Modifier.weight(1f))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Top Detected Apps", color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (appCounts.isEmpty()) {
                Text("Dictate in any app to see insights.", color = palette.textMuted, fontSize = 13.sp)
            } else {
                val maxCount = appCounts.maxOf { it.value }.coerceAtLeast(1)
                appCounts.forEach { (app, count) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            app,
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.width(105.dp),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.surfaceMuted),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(count.toFloat() / maxCount)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.accent),
                            )
                        }
                        Text("$count", color = palette.textMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    palette: CrispPalette,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(value, color = palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = palette.textMuted, fontSize = 12.5.sp)
    }
}

@Composable
fun DictionaryScreen(
    settings: SettingsStore,
    palette: CrispPalette,
) {
    var items by remember { mutableStateOf(settings.getDictionary()) }
    var triggerInput by remember { mutableStateOf("") }
    var replacementInput by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    val filtered = remember(items, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) items else items.filter {
            it.trigger.lowercase().contains(q) || it.replacement.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CrispBanners.dictionary)
                    .padding(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Custom Dictionary", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Teach CrispType exact spellings, names, and shortcuts sent automatically to Layer 2.",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                    )
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = triggerInput,
                    onValueChange = { triggerInput = it },
                    label = { Text("Word or trigger (e.g. Antigravity)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = replacementInput,
                    onValueChange = { replacementInput = it },
                    label = { Text("Replacement (optional)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = triggerInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryBtn,
                        contentColor = palette.primaryBtnText,
                    ),
                    onClick = {
                        val trig = triggerInput.trim()
                        val rep = replacementInput.trim()
                        val entry = DictionaryItem(
                            id = "dict-${System.currentTimeMillis()}",
                            type = if (rep.isNotEmpty()) "replacement" else "word",
                            trigger = trig,
                            replacement = rep,
                        )
                        val next = listOf(entry) + items
                        items = next
                        settings.saveDictionary(next)
                        triggerInput = ""
                        replacementInput = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Entry")
                }
            }
        }

        if (items.size > 3) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search dictionary…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        items(filtered, key = { it.id }) { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.trigger, color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    if (entry.replacement.isNotBlank()) {
                        Text("→ ${entry.replacement}", color = palette.accent, fontSize = 12.5.sp)
                    }
                }
                IconButton(onClick = {
                    val next = items.filterNot { it.id == entry.id }
                    items = next
                    settings.saveDictionary(next)
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = palette.textMuted)
                }
            }
        }
    }
}

@Composable
fun StyleScreen(
    settings: SettingsStore,
    palette: CrispPalette,
) {
    val contexts = listOf(
        Triple("email", "Email", "Gmail, Outlook, Proton Mail"),
        Triple("work", "Work", "Slack, Teams, Google Docs, Notion"),
        Triple("personal", "Personal", "WhatsApp, Telegram, Discord, Signal"),
        Triple("other", "Browser & Other", "Chrome, Brave, Notes & general apps"),
    )
    val presets = listOf("standard", "formal", "casual", "very_casual", "excited")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CrispBanners.style)
                .padding(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Style by App Context", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "CrispType detects your active app silently and adapts capitalization, contractions, and punctuation.",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                )
            }
        }

        contexts.forEach { (cat, title, subtitle) ->
            var selected by remember { mutableStateOf(settings.getStyleForCategory(cat)) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = palette.textMuted, fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.take(3).forEach { preset ->
                        StyleChip(
                            label = preset.replace('_', ' '),
                            active = selected == preset,
                            palette = palette,
                            onClick = {
                                selected = preset
                                settings.setStyleForCategory(cat, preset)
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.drop(3).forEach { preset ->
                        StyleChip(
                            label = preset.replace('_', ' '),
                            active = selected == preset,
                            palette = palette,
                            onClick = {
                                selected = preset
                                settings.setStyleForCategory(cat, preset)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleChip(
    label: String,
    active: Boolean,
    palette: CrispPalette,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) palette.accentSoft else palette.surfaceMuted)
            .border(
                1.dp,
                if (active) palette.accent else palette.border,
                RoundedCornerShape(9.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label.replaceFirstChar { it.uppercase() },
            color = if (active) palette.accent else palette.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
fun DiagnosticsScreen(
    engine: DictationEngine,
    palette: CrispPalette,
) {
    val events by DiagnosticsLog.events.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var checkMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Diagnostics", color = palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("Live WebSocket & Server Trace", color = palette.textMuted, fontSize = 13.sp)
            }
            TextButton(onClick = { DiagnosticsLog.clear() }) {
                Text("Clear", color = palette.textSecondary)
            }
        }

        Button(
            enabled = !checking,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.primaryBtn,
                contentColor = palette.primaryBtnText,
            ),
            onClick = {
                checking = true
                scope.launch {
                    val res = engine.checkServerHealth()
                    checkMsg = res.fold(
                        onSuccess = { true to it },
                        onFailure = { false to (it.message ?: "Unreachable") },
                    )
                    checking = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (checking) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Checking /health…")
            } else {
                Icon(Icons.Rounded.RadioButtonChecked, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Test Server Connection (/health)")
            }
        }

        checkMsg?.let { (ok, msg) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (ok) palette.accentSoft else Color(0x33EF4444))
                    .border(
                        1.dp,
                        if (ok) palette.accent else palette.error,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (ok) palette.accent else palette.error,
                    modifier = Modifier.size(18.dp),
                )
                Text(msg, color = palette.text, fontSize = 12.5.sp)
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (events.isEmpty()) {
                item {
                    Text(
                        "No events yet. Run Test Server Connection or Dictate to see live logs.",
                        color = palette.textMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(6.dp),
                    )
                }
            }
            items(events, key = { it.id }) { ev ->
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            ev.kind,
                            color = if (ev.isError) palette.error else palette.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            ev.timeLabel,
                            color = palette.textMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        ev.message,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    HorizontalDivider(color = palette.borderSubtle, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    settings: SettingsStore,
    historyStore: HistoryStore,
    palette: CrispPalette,
    isDark: Boolean,
    hasMic: Boolean,
    hasOverlay: Boolean,
    accessibilityReady: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onRequestMic: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var serverUrl by remember { mutableStateOf(settings.serverUrl) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var overlayEnabled by remember { mutableStateOf(settings.overlayEnabled) }
    var pasteMode by remember { mutableStateOf(settings.pasteMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.panelBg,
        titleContentColor = palette.text,
        textContentColor = palette.textSecondary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("CrispType Settings", fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = palette.textMuted)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Dark Theme", color = palette.text)
                    Switch(checked = isDark, onCheckedChange = onToggleTheme)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Floating Bubble (when keyboard open)", color = palette.text)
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

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Paste Method", color = palette.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SettingsStore.PASTE_MODE_DIRECT to "Direct Auto-Paste",
                            SettingsStore.PASTE_MODE_CLIPBOARD to "Clipboard Only",
                        ).forEach { (mode, label) ->
                            StyleChip(
                                label = label,
                                active = pasteMode == mode,
                                palette = palette,
                                onClick = {
                                    pasteMode = mode
                                    settings.pasteMode = mode
                                },
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onRequestMic,
                    enabled = !hasMic,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hasMic) "Microphone: Granted" else "1. Grant Microphone")
                }
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hasOverlay) "Overlay Permission: Granted" else "2. Allow Display Over Apps")
                }
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (accessibilityReady) "Accessibility: Connected" else "3. Enable CrispType Accessibility"
                    )
                }
                TextButton(
                    onClick = { historyStore.clearAll() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Clear Saved History & Audio", color = palette.error)
                }
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primaryBtn,
                    contentColor = palette.primaryBtnText,
                ),
                onClick = onDismiss,
            ) {
                Text("Done")
            }
        },
    )
}
