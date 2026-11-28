package com.crisptype.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private data class DailyBarPoint(
    val dateKey: String,
    val label: String,
    val words: Int,
)

private data class WpmTrendPoint(
    val label: String,
    val wpm: Int,
)

private data class StreakCell(
    val dateKey: String,
    val dayOfMonth: Int,
    val words: Int,
    val level: Int,
)

private data class AppUsageRow(
    val app: String,
    val words: Int,
    val percentage: Int,
)

private data class InsightsSummaryData(
    val totalWords: Int,
    val totalSessions: Int,
    val avgWpm: Int,
    val timeSavedMinutes: Double,
    val totalFillersRemoved: Int,
    val dayStreak: Int,
    val dailyBars: List<DailyBarPoint>,
    val wpmTrend: List<WpmTrendPoint>,
    val streakCalendar: List<StreakCell>,
    val appBreakdown: List<AppUsageRow>,
)

private fun countWordsSimple(text: String): Int =
    text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

private fun dayKeyFor(ms: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = ms }
    return String.format(
        Locale.US,
        "%04d-%02d-%02d",
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH),
    )
}

private fun buildInsightsSummary(records: List<HistoryRecord>, rangeDays: Int): InsightsSummaryData {
    val nowMs = System.currentTimeMillis()
    val dayMs = 86_400_000L
    val rangeKeys = (0 until rangeDays).mapTo(HashSet()) { offset ->
        dayKeyFor(nowMs - offset * dayMs)
    }

    val allWordsByDay = HashMap<String, Int>()
    for (r in records) {
        val w = countWordsSimple(r.text)
        val k = dayKeyFor(r.timestampMs)
        allWordsByDay[k] = (allWordsByDay[k] ?: 0) + w
    }

    val rangeEntries = records.filter { rangeKeys.contains(dayKeyFor(it.timestampMs)) }
    var totalWords = 0
    var totalDurationMs = 0L
    var totalFillers = 0
    val appWords = HashMap<String, Int>()

    for (r in rangeEntries) {
        val w = countWordsSimple(r.text)
        totalWords += w
        totalDurationMs += max(1000L, r.durationMs)
        totalFillers += r.fillerRemovedCount
        val app = r.appTag.ifBlank { "General" }
        appWords[app] = (appWords[app] ?: 0) + w
    }

    val avgWpm = if (totalWords > 0) {
        ((totalWords * 60_000.0) / totalDurationMs).roundToInt().coerceAtLeast(1)
    } else 0
    val typingMinutes = totalWords / 42.0
    val dictationMinutes = totalDurationMs / 60_000.0
    val timeSavedMinutes = max(0.0, ((typingMinutes - dictationMinutes) * 10.0).roundToInt() / 10.0)

    var dayStreak = 0
    val startOffset = if (allWordsByDay.containsKey(dayKeyFor(nowMs))) 0 else 1
    for (i in startOffset until 365) {
        if (allWordsByDay.containsKey(dayKeyFor(nowMs - i * dayMs))) {
            dayStreak += 1
        } else {
            break
        }
    }

    val weekdayFmt = SimpleDateFormat("EEE", Locale.US)
    val monthDayFmt = SimpleDateFormat("MMM d", Locale.US)
    val dailyBars = (rangeDays - 1 downTo 0).map { i ->
        val ts = nowMs - i * dayMs
        val k = dayKeyFor(ts)
        val lbl = if (rangeDays == 7) weekdayFmt.format(Date(ts)) else monthDayFmt.format(Date(ts))
        DailyBarPoint(dateKey = k, label = lbl, words = allWordsByDay[k] ?: 0)
    }

    val timeFmt = SimpleDateFormat("h:mma", Locale.US)
    val wpmTrend = rangeEntries
        .sortedBy { it.timestampMs }
        .takeLast(10)
        .map { r ->
            val w = countWordsSimple(r.text)
            val wpm = ((w * 60_000.0) / max(1000L, r.durationMs)).roundToInt().coerceAtLeast(1)
            WpmTrendPoint(label = timeFmt.format(Date(r.timestampMs)).lowercase(Locale.US), wpm = wpm)
        }

    val streakCalendar = (34 downTo 0).map { i ->
        val ts = nowMs - i * dayMs
        val k = dayKeyFor(ts)
        val words = allWordsByDay[k] ?: 0
        val level = when {
            words <= 0 -> 0
            words < 60 -> 1
            words < 180 -> 2
            words < 350 -> 3
            else -> 4
        }
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        StreakCell(
            dateKey = k,
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
            words = words,
            level = level,
        )
    }

    val appBreakdown = appWords.entries
        .sortedByDescending { it.value }
        .map { (app, words) ->
            val pct = if (totalWords > 0) ((words * 100.0) / totalWords).roundToInt() else 0
            AppUsageRow(app = app, words = words, percentage = pct)
        }

    return InsightsSummaryData(
        totalWords = totalWords,
        totalSessions = rangeEntries.size,
        avgWpm = avgWpm,
        timeSavedMinutes = timeSavedMinutes,
        totalFillersRemoved = totalFillers,
        dayStreak = dayStreak,
        dailyBars = dailyBars,
        wpmTrend = wpmTrend,
        streakCalendar = streakCalendar,
        appBreakdown = appBreakdown,
    )
}

@Composable
fun InsightsScreen(
    settings: SettingsStore,
    records: List<HistoryRecord>,
    palette: CrispPalette,
    onGoToDictation: () -> Unit = {},
    onCustomizeStyles: () -> Unit = {},
) {
    var rangeDays by remember { mutableIntStateOf(7) } // 7, 30, or 0 (All time)
    var deviceFilter by remember { mutableStateOf("all") } // "all", "android", "desktop"
    var serverSummary by remember { mutableStateOf<DictationProtocol.ServerInsightsSummary?>(null) }

    LaunchedEffect(rangeDays, deviceFilter, records.size) {
        val fetched = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            DictationProtocol.fetchServerInsights(
                serverUrl = settings.serverUrl,
                apiKey = settings.apiKey,
                rangeDays = rangeDays,
                deviceFilter = deviceFilter,
                appDevice = "android",
            )
        }
        if (fetched != null) {
            serverSummary = fetched
        }
    }

    val localFallback = remember(records, rangeDays, deviceFilter) {
        val localDays = if (rangeDays <= 0) 365 else rangeDays
        if (deviceFilter == "desktop") {
            InsightsSummaryData(0, 0, 0, 0.0, 0, 0, emptyList(), emptyList(), emptyList(), emptyList())
        } else {
            buildInsightsSummary(records, localDays)
        }
    }

    val summary = remember(serverSummary, localFallback) {
        val srv = serverSummary
        if (srv != null) {
            InsightsSummaryData(
                totalWords = srv.totalWords,
                totalSessions = srv.totalSessions,
                avgWpm = srv.avgWpm,
                timeSavedMinutes = srv.timeSavedMinutes,
                totalFillersRemoved = srv.totalFillersRemoved,
                dayStreak = srv.dayStreak,
                dailyBars = srv.dailyBars.map { DailyBarPoint(it.dateKey, it.label, it.words) },
                wpmTrend = srv.wpmTrend.map { WpmTrendPoint(it.label, it.wpm) },
                streakCalendar = srv.streakCalendar.map { StreakCell(it.dateKey, it.dayOfMonth, it.words, it.level) },
                appBreakdown = srv.appBreakdown.map { AppUsageRow(it.app, it.words, it.percentage) },
            )
        } else {
            localFallback
        }
    }
    val rangeLabel = when (rangeDays) {
        7 -> "Last 7 days"
        30 -> "Last 30 days"
        else -> "All time"
    }
    val maxBarWords = remember(summary.dailyBars) {
        max(10, summary.dailyBars.maxOfOrNull { it.words } ?: 10)
    }
    val peakWords = remember(summary.dailyBars) {
        summary.dailyBars.maxOfOrNull { it.words } ?: 0
    }
    var selectedBarIndex by remember(rangeDays, deviceFilter) { mutableStateOf<Int?>(null) }

    val heatmapColors = remember(palette.isDark) {
        if (palette.isDark) {
            listOf(
                palette.surfaceMuted,
                Color(0xFF31264D),
                Color(0xFF4B3480),
                Color(0xFF6A45BE),
                Color(0xFF8E65EC),
            )
        } else {
            listOf(
                palette.surfaceMuted,
                Color(0xFFE6E0FB),
                Color(0xFFC6B2F7),
                Color(0xFF9B74F2),
                Color(0xFF7C4DDB),
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header + Time Range + Device switches
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Insights", color = palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (serverSummary != null) {
                            "Synced lifelong • ${summary.totalSessions} ${if (summary.totalSessions == 1) "session" else "sessions"}"
                        } else {
                            "Offline fallback • ${summary.totalSessions} saved ${if (summary.totalSessions == 1) "dictation" else "dictations"}"
                        },
                        color = palette.textMuted,
                        fontSize = 12.sp,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceMuted)
                        .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                        .padding(3.dp),
                ) {
                    listOf(7 to "7 days", 30 to "30 days", 0 to "All time").forEach { (d, label) ->
                        val active = rangeDays == d
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) palette.surface else Color.Transparent)
                                .clickable { rangeDays = d }
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                        ) {
                            Text(
                                label,
                                color = if (active) palette.text else palette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // Device Switch: All (default) | Android | Desktop
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surfaceMuted)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .padding(3.dp),
            ) {
                listOf("all" to "All devices", "android" to "Android", "desktop" to "Desktop").forEach { (key, label) ->
                    val active = deviceFilter == key
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (active) palette.surface else Color.Transparent)
                            .clickable { deviceFilter = key }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (active) palette.text else palette.textSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        if (summary.totalSessions == 0 && records.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("No dictation data yet", color = palette.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Record a dictation to see your speaking speed, time saved, streak calendar, and cleaned filler words.",
                    color = palette.textMuted,
                    fontSize = 13.sp,
                )
                Button(
                    onClick = onGoToDictation,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryBtn, contentColor = palette.primaryBtnText),
                    shape = RoundedCornerShape(11.dp),
                ) {
                    Text("Go to Dictation", fontSize = 13.sp)
                }
            }
        } else {
            // 4 KPI Summary Cards (2x2)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    label = "Total words",
                    value = summary.totalWords.toString(),
                    subtitle = rangeLabel,
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "Average speed",
                    value = "${summary.avgWpm}",
                    unit = "wpm",
                    subtitle = if (summary.avgWpm > 42) String.format(Locale.US, "%.1f× faster than typing", summary.avgWpm / 42.0) else "Measured live",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    label = "Time saved",
                    value = String.format(Locale.US, "%.1f", summary.timeSavedMinutes),
                    unit = "min",
                    subtitle = "Compared to 42 wpm typing",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "Fillers removed",
                    value = summary.totalFillersRemoved.toString(),
                    badge = "Auto cleanup",
                    subtitle = "Filler words cleaned",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
            }

            val srv = serverSummary
            if (srv != null && deviceFilter == "all") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Android", color = palette.textMuted, fontSize = 11.5.sp)
                        Text(
                            "${srv.androidStats.words} words • ${String.format(Locale.US, "%.1f", srv.androidStats.timeSavedMinutes)}m saved",
                            color = palette.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Desktop", color = palette.textMuted, fontSize = 11.5.sp)
                        Text(
                            "${srv.desktopStats.words} words • ${String.format(Locale.US, "%.1f", srv.desktopStats.timeSavedMinutes)}m saved",
                            color = palette.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Words Per Day Bar Chart
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Words per day", color = palette.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (rangeDays <= 0) "Auto-binned dictated volume across all time"
                            else "Daily dictated volume over the last $rangeDays days",
                            color = palette.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Text("Peak: $peakWords words", color = palette.textSecondary, fontSize = 12.sp)
                }

                selectedBarIndex?.let { idx ->
                    val b = summary.dailyBars.getOrNull(idx)
                    if (b != null) {
                        Text("${b.label}: ${b.words} words", color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }

                val barCount = summary.dailyBars.size.coerceAtLeast(1)
                val step = when {
                    barCount <= 10 -> 1
                    barCount <= 20 -> 3
                    else -> 5
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(155.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (barCount <= 10) 8.dp else 3.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    summary.dailyBars.forEachIndexed { idx, bar ->
                        val frac = if (bar.words > 0) max(0.08f, bar.words.toFloat() / maxBarWords.toFloat()) else 0.035f
                        val showLabel = idx % step == 0 || idx == summary.dailyBars.lastIndex
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { selectedBarIndex = idx },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (barCount <= 10) 0.65f else 0.9f)
                                        .fillMaxHeight(frac)
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(if (bar.words > 0) palette.accent.copy(alpha = 0.9f) else palette.border.copy(alpha = 0.7f)),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = if (showLabel) bar.label else "",
                                color = palette.textMuted,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }

            // WPM Trend Line Chart
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("WPM trend", color = palette.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("Speaking pace across recent sessions", color = palette.textMuted, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${summary.avgWpm}", color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text("avg", color = palette.textMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }

                if (summary.wpmTrend.isEmpty()) {
                    Text(
                        "Dictate a few sessions to plot your WPM trend.",
                        color = palette.textMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    val pts = summary.wpmTrend
                    val accentColor = palette.accent
                    val surfaceColor = palette.surface
                    val gridColor = palette.borderSubtle
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(135.dp),
                    ) {
                        val padX = 14.dp.toPx()
                        val padY = 14.dp.toPx()
                        val minVal = max(40, (pts.minOf { it.wpm }) - 20).toFloat()
                        val maxVal = max(minVal + 20f, (pts.maxOf { it.wpm } + 15).toFloat())
                        val usableW = (size.width - padX * 2).coerceAtLeast(1f)
                        val usableH = (size.height - padY * 2).coerceAtLeast(1f)

                        listOf(0.25f, 0.5f, 0.75f).forEach { r ->
                            val y = padY + r * usableH
                            drawLine(
                                color = gridColor,
                                start = Offset(padX, y),
                                end = Offset(size.width - padX, y),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f)),
                            )
                        }

                        val coords = pts.mapIndexed { idx, p ->
                            val x = if (pts.size == 1) size.width / 2f else padX + (idx.toFloat() / (pts.size - 1)) * usableW
                            val y = size.height - padY - ((p.wpm - minVal) / (maxVal - minVal)) * usableH
                            Offset(x, y)
                        }

                        if (coords.size >= 2) {
                            val linePath = Path().apply {
                                moveTo(coords.first().x, coords.first().y)
                                for (i in 1 until coords.size) {
                                    val prev = coords[i - 1]
                                    val curr = coords[i]
                                    val cpx = (prev.x + curr.x) / 2f
                                    cubicTo(cpx, prev.y, cpx, curr.y, curr.x, curr.y)
                                }
                            }
                            val areaPath = Path().apply {
                                addPath(linePath)
                                lineTo(coords.last().x, size.height - padY)
                                lineTo(coords.first().x, size.height - padY)
                                close()
                            }
                            drawPath(
                                path = areaPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(accentColor.copy(alpha = 0.25f), accentColor.copy(alpha = 0f)),
                                    startY = padY,
                                    endY = size.height - padY,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = accentColor,
                                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        coords.forEach { c ->
                            drawCircle(color = surfaceColor, radius = 4.dp.toPx(), center = c)
                            drawCircle(color = accentColor, radius = 4.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(pts.first().label, color = palette.textMuted, fontSize = 11.sp)
                        if (pts.size > 2) {
                            Text(pts[pts.size / 2].label, color = palette.textMuted, fontSize = 11.sp)
                        }
                        Text(pts.last().label, color = palette.textMuted, fontSize = 11.sp)
                    }
                }
            }

            // Daily Streak Calendar (35-day heatmap)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Daily streak calendar", color = palette.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("Last 5 weeks of dictation activity", color = palette.textMuted, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${summary.dayStreak}", color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (summary.dayStreak == 1) "day streak" else "days streak",
                            color = palette.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    summary.streakCalendar.chunked(7).forEach { week ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            week.forEach { cell ->
                                val bg = heatmapColors[cell.level.coerceIn(0, 4)]
                                val txtColor = if (cell.level >= 3) Color.White else palette.textMuted
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(bg)
                                        .then(
                                            if (cell.level == 0) Modifier.border(1.dp, palette.borderSubtle, RoundedCornerShape(8.dp))
                                            else Modifier
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${cell.dayOfMonth}",
                                        color = txtColor,
                                        fontSize = 11.sp,
                                        fontWeight = if (cell.level >= 3) FontWeight.Medium else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Less", color = palette.textMuted, fontSize = 11.sp)
                    Spacer(Modifier.width(6.dp))
                    heatmapColors.forEach { c ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .size(11.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(c),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("More", color = palette.textMuted, fontSize = 11.sp)
                }
            }

            // Most-used apps
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Most-used apps", color = palette.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Automatically detected from your active window across dictation sessions",
                            color = palette.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Text(
                        "Customize app styles",
                        color = palette.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onCustomizeStyles() },
                    )
                }

                if (summary.appBreakdown.isEmpty()) {
                    Text("Dictate in any app to see insights.", color = palette.textMuted, fontSize = 13.sp)
                } else {
                    summary.appBreakdown.forEach { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(item.app, color = palette.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "${item.words} words · ${item.percentage}%",
                                    color = palette.textSecondary,
                                    fontSize = 12.5.sp,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.surfaceMuted),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(max(0.04f, item.percentage / 100f))
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(palette.accent),
                                )
                            }
                        }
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
    unit: String? = null,
    badge: String? = null,
    subtitle: String? = null,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = palette.textMuted, fontSize = 12.sp)
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(value, color = palette.text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            if (unit != null) {
                Text(unit, color = palette.textSecondary, fontSize = 12.5.sp, modifier = Modifier.padding(bottom = 3.dp))
            }
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .padding(bottom = 3.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(badge, color = palette.accent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (subtitle != null) {
            Text(subtitle, color = palette.textSecondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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
                        "60 built-in rules run automatically on the server. Add your own custom words or replacements below.",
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
    hasMic: Boolean,
    hasOverlay: Boolean,
    accessibilityReady: Boolean,
    onRequestMic: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var serverUrl by remember { mutableStateOf(settings.serverUrl) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var overlayEnabled by remember { mutableStateOf(settings.overlayEnabled) }
    var pasteMode by remember { mutableStateOf(settings.pasteMode) }
    val batteryUnrestricted = remember { BackgroundPersistenceHelper.isBatteryOptimizationIgnored(context) }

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
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(BackgroundPersistenceHelper.buildIgnoreBatteryOptimizationsIntent(context))
                        }.onFailure {
                            context.startActivity(BackgroundPersistenceHelper.buildBatteryOptimizationListIntent())
                        }
                    },
                    enabled = !batteryUnrestricted,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (batteryUnrestricted) "Battery: Unrestricted" else "4. Allow Unrestricted Battery"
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
