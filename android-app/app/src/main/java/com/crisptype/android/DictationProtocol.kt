package com.crisptype.android

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class TranscriptResult(
    val formattedText: String,
    val rawText: String,
    val fillerRemovedCount: Int,
    val durationMs: Long = 0L,
)

data class AppContextInfo(
    val appName: String,
    val category: String,
    val defaultStyle: String,
)

object DictationProtocol {
    const val PACKET_BYTES = 1024
    const val SAMPLE_RATE = 16000

    fun deriveWsUrl(baseUrl: String): String {
        val trimmed = normalizeBaseUrl(baseUrl)
        return when {
            trimmed.startsWith("ws://") || trimmed.startsWith("wss://") ->
                "$trimmed/api/v1/meetings/transcribe"
            trimmed.startsWith("https://") ->
                "wss://${trimmed.removePrefix("https://")}/api/v1/meetings/transcribe"
            trimmed.startsWith("http://") ->
                "ws://${trimmed.removePrefix("http://")}/api/v1/meetings/transcribe"
            else ->
                "wss://$trimmed/api/v1/meetings/transcribe"
        }
    }

    fun deriveBatchTranscribeUrl(baseUrl: String): String {
        val trimmed = normalizeBaseUrl(baseUrl)
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") ->
                "$trimmed/api/v1/transcribe"
            trimmed.startsWith("wss://") ->
                "https://${trimmed.removePrefix("wss://")}/api/v1/transcribe"
            trimmed.startsWith("ws://") ->
                "http://${trimmed.removePrefix("ws://")}/api/v1/transcribe"
            else ->
                "https://$trimmed/api/v1/transcribe"
        }
    }

    private fun normalizeBaseUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim()
            .trimEnd('/')
            .removeSuffix("/api/v1/meetings/transcribe")
            .removeSuffix("/api/v1/transcribe")
            .removeSuffix("/transcribe")
            .removeSuffix("/health")
            .trimEnd('/')
        require(trimmed.isNotEmpty()) { "Server URL cannot be empty" }
        val lower = trimmed.lowercase()
        if (lower.contains("://")) {
            require(
                lower.startsWith("https://") ||
                    lower.startsWith("http://") ||
                    lower.startsWith("wss://") ||
                    lower.startsWith("ws://")
            ) { "Unsupported URL scheme" }
        }
        return trimmed
    }

    fun classifyPackage(packageName: String): AppContextInfo {
        val pkg = packageName.lowercase()
        return when {
            pkg.contains("whatsapp") -> AppContextInfo("WhatsApp", "personal", "very_casual")
            pkg.contains("telegram") -> AppContextInfo("Telegram", "personal", "very_casual")
            pkg.contains("signal") || pkg.contains("securesms") ->
                AppContextInfo("Signal", "personal", "very_casual")
            pkg.contains("discord") -> AppContextInfo("Discord", "personal", "very_casual")
            pkg.contains("instagram") -> AppContextInfo("Instagram", "personal", "very_casual")
            pkg.contains("facebook.orca") || pkg.contains("messenger") ->
                AppContextInfo("Messenger", "personal", "very_casual")
            pkg.contains("android.gm") || pkg.contains("gmail") ->
                AppContextInfo("Gmail", "email", "formal")
            pkg.contains("outlook") -> AppContextInfo("Outlook", "email", "formal")
            pkg.contains("protonmail") -> AppContextInfo("Proton Mail", "email", "formal")
            pkg.contains("slack") -> AppContextInfo("Slack", "work", "casual")
            pkg.contains("teams") -> AppContextInfo("Microsoft Teams", "work", "casual")
            pkg.contains("dynamite") -> AppContextInfo("Google Chat", "work", "casual")
            pkg.contains("notion") -> AppContextInfo("Notion", "work", "casual")
            pkg.contains("jira") || pkg.contains("atlassian") ->
                AppContextInfo("Jira", "work", "casual")
            pkg.contains("docs") -> AppContextInfo("Google Docs", "work", "casual")
            pkg.contains("chrome") -> AppContextInfo("Chrome", "other", "standard")
            pkg.contains("brave") -> AppContextInfo("Brave Browser", "other", "standard")
            pkg.contains("firefox") || pkg.contains("mozilla") ->
                AppContextInfo("Firefox", "other", "standard")
            pkg.isBlank() -> AppContextInfo("General", "other", "standard")
            else -> AppContextInfo(packageName.substringAfterLast('.'), "other", "standard")
        }
    }

    fun buildStartHandshake(
        apiKey: String?,
        appName: String,
        appCategory: String,
        preset: String,
        dictionary: List<DictionaryItem> = emptyList(),
    ): String {
        val cleanup = JSONObject().apply {
            put("removeFillerWords", true)
            put("applySelfCorrections", true)
            put("autoPunctuation", true)
            put("autoCapitalization", true)
        }
        val dictArr = JSONArray().apply {
            dictionary.forEach { item ->
                put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("type", item.type)
                        put("trigger", item.trigger)
                        if (item.replacement.isNotBlank()) {
                            put("replacement", item.replacement)
                        }
                    }
                )
            }
        }
        val tzOffsetMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val root = JSONObject().apply {
            put("type", "start")
            put("device", "android")
            put("tz_offset_min", tzOffsetMin)
            put("preset", preset)
            put("app_context", appName)
            put("app_category", appCategory)
            put("cleanup", cleanup)
            put("dictionary", dictArr)
            if (!apiKey.isNullOrBlank()) {
                put("api_key", apiKey.trim())
            }
        }
        return root.toString()
    }

    fun buildStopFrame(packetsSent: Int, bytesSent: Int): String {
        return JSONObject().apply {
            put("type", "stop")
            put("packets_sent", packetsSent)
            put("bytes_sent", bytesSent)
        }.toString()
    }

    fun parseServerMessage(jsonText: String): Result<TranscriptResult?> {
        return runCatching {
            val obj = JSONObject(jsonText)
            val status = obj.optString("status", "")
            if (status == "error" || obj.has("error")) {
                val msg = obj.optString("error").ifBlank {
                    obj.optString("message", "Transcription server error")
                }
                error(msg)
            }
            if (status == "ready" || status == "clause") {
                return@runCatching null
            }
            val isFinal = obj.optBoolean("is_final", false)
            val formatted = obj.optString("formatted_text", "").trim()
            val text = obj.optString("text", "").trim()
            val raw = obj.optString("raw_text", "").trim()
            val resolved = formatted.ifBlank { text }
            if (isFinal || resolved.isNotEmpty()) {
                val resolvedRaw = raw.ifBlank { resolved }
                val serverFillers = obj.optInt("filler_removed_count", 0)
                val fillers = if (serverFillers > 0) serverFillers else estimateFillersRemoved(resolvedRaw, resolved)
                TranscriptResult(
                    formattedText = resolved,
                    rawText = resolvedRaw,
                    fillerRemovedCount = fillers,
                    durationMs = obj.optLong("duration_ms", 0L),
                )
            } else {
                null
            }
        }
    }

    fun computeRmsBars(
        pcm: ByteArray,
        length: Int = pcm.size,
        barCount: Int = 8,
        tick: Int = 0,
    ): List<Float> {
        val sampleCount = (length / 2).coerceAtLeast(1)
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            sumSq += sample * sample
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount)
        val gated = ((rms - 0.004) / 0.065).coerceIn(0.0, 1.0)
        val gain = Math.pow(gated, 0.58).toFloat()
        val center = (barCount - 1).coerceAtLeast(1) / 2.0f
        return List(barCount) { idx ->
            val dist = kotlin.math.abs(idx - center) / center
            val bell = (1.0f - dist * dist * 0.72f).coerceIn(0.28f, 1.0f)
            val ripple = if (gain > 0.05f) {
                0.85f + 0.15f * kotlin.math.sin((tick * 0.7 + idx * 0.85)).toFloat()
            } else {
                1.0f
            }
            (0.18f + gain * 0.82f * bell * ripple).coerceIn(0.18f, 1.0f)
        }
    }

    fun encodeWavFromPcm(
        pcm: ByteArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ): ByteArray {
        val dataLen = pcm.size
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val out = ByteArray(44 + dataLen)

        fun writeAscii(offset: Int, s: String) {
            for (k in s.indices) out[offset + k] = s[k].code.toByte()
        }
        fun writeIntLe(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            out[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            out[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        fun writeShortLe(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        writeAscii(0, "RIFF")
        writeIntLe(4, 36 + dataLen)
        writeAscii(8, "WAVE")
        writeAscii(12, "fmt ")
        writeIntLe(16, 16)
        writeShortLe(20, 1) // PCM
        writeShortLe(22, channels)
        writeIntLe(24, sampleRate)
        writeIntLe(28, byteRate)
        writeShortLe(32, blockAlign)
        writeShortLe(34, bitsPerSample)
        writeAscii(36, "data")
        writeIntLe(40, dataLen)
        System.arraycopy(pcm, 0, out, 44, dataLen)
        return out
    }

    private val FILLER_REGEX = Regex("\\b(?:uh+|um+|erm+|hmm+|ah+|er+)\\b", RegexOption.IGNORE_CASE)

    fun estimateFillersRemoved(rawText: String, formattedText: String): Int {
        if (rawText.isBlank() || rawText == formattedText) return 0
        val rawCount = FILLER_REGEX.findAll(rawText).count()
        val fmtCount = FILLER_REGEX.findAll(formattedText).count()
        return (rawCount - fmtCount).coerceAtLeast(0)
    }

    data class ServerDailyBar(val dateKey: String, val label: String, val words: Int)
    data class ServerWpmPoint(val label: String, val wpm: Int)
    data class ServerStreakCell(val dateKey: String, val dayOfMonth: Int, val words: Int, val level: Int)
    data class ServerAppUsage(val app: String, val words: Int, val percentage: Int)
    data class ServerDeviceStats(val words: Int, val sessions: Int, val timeSavedMinutes: Double)
    data class ServerInsightsSummary(
        val totalWords: Int,
        val totalSessions: Int,
        val avgWpm: Int,
        val timeSavedMinutes: Double,
        val totalFillersRemoved: Int,
        val dayStreak: Int,
        val dailyBars: List<ServerDailyBar>,
        val wpmTrend: List<ServerWpmPoint>,
        val streakCalendar: List<ServerStreakCell>,
        val appBreakdown: List<ServerAppUsage>,
        val androidStats: ServerDeviceStats,
        val desktopStats: ServerDeviceStats,
    )

    private val insightsHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun fetchServerInsights(
        serverUrl: String,
        apiKey: String? = null,
        rangeDays: Int,
        deviceFilter: String = "all",
        appDevice: String = "android",
    ): ServerInsightsSummary? {
        val base = runCatching { normalizeBaseUrl(serverUrl) }.getOrNull() ?: return null
        val tzOffsetMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val rangeParam = if (rangeDays <= 0) "all" else rangeDays.toString()
        val url = "$base/api/v1/insights?range_days=$rangeParam&device=$deviceFilter&app_device=$appDevice&tz_offset_min=$tzOffsetMin"
        val reqBuilder = Request.Builder().url(url).get()
        if (!apiKey.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        return runCatching {
            insightsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val json = JSONObject(body)
                if (!json.optBoolean("ok", true)) return@use null

                val barsArr = json.optJSONArray("daily_bars") ?: JSONArray()
                val dailyBars = buildList {
                    for (i in 0 until barsArr.length()) {
                        val o = barsArr.optJSONObject(i) ?: continue
                        add(ServerDailyBar(o.optString("date_key"), o.optString("label"), o.optInt("words", 0)))
                    }
                }
                val wpmArr = json.optJSONArray("wpm_trend") ?: JSONArray()
                val wpmTrend = buildList {
                    for (i in 0 until wpmArr.length()) {
                        val o = wpmArr.optJSONObject(i) ?: continue
                        add(ServerWpmPoint(o.optString("label"), o.optInt("wpm", 0)))
                    }
                }
                val streakArr = json.optJSONArray("streak_calendar") ?: JSONArray()
                val streakCalendar = buildList {
                    for (i in 0 until streakArr.length()) {
                        val o = streakArr.optJSONObject(i) ?: continue
                        add(
                            ServerStreakCell(
                                dateKey = o.optString("date_key"),
                                dayOfMonth = o.optInt("day_of_month", 1),
                                words = o.optInt("words", 0),
                                level = o.optInt("level", 0),
                            )
                        )
                    }
                }
                val appsArr = json.optJSONArray("app_breakdown") ?: JSONArray()
                val appBreakdown = buildList {
                    for (i in 0 until appsArr.length()) {
                        val o = appsArr.optJSONObject(i) ?: continue
                        add(ServerAppUsage(o.optString("app"), o.optInt("words", 0), o.optInt("percentage", 0)))
                    }
                }
                val byDev = json.optJSONObject("by_device") ?: JSONObject()
                val andObj = byDev.optJSONObject("android") ?: JSONObject()
                val deskObj = byDev.optJSONObject("desktop") ?: JSONObject()

                ServerInsightsSummary(
                    totalWords = json.optInt("total_words", 0),
                    totalSessions = json.optInt("total_sessions", 0),
                    avgWpm = json.optInt("avg_wpm", 0),
                    timeSavedMinutes = json.optDouble("time_saved_minutes", 0.0),
                    totalFillersRemoved = json.optInt("total_fillers_removed", 0),
                    dayStreak = json.optInt("day_streak", 0),
                    dailyBars = dailyBars,
                    wpmTrend = wpmTrend,
                    streakCalendar = streakCalendar,
                    appBreakdown = appBreakdown,
                    androidStats = ServerDeviceStats(
                        words = andObj.optInt("words", 0),
                        sessions = andObj.optInt("sessions", 0),
                        timeSavedMinutes = andObj.optDouble("time_saved_minutes", 0.0),
                    ),
                    desktopStats = ServerDeviceStats(
                        words = deskObj.optInt("words", 0),
                        sessions = deskObj.optInt("sessions", 0),
                        timeSavedMinutes = deskObj.optDouble("time_saved_minutes", 0.0),
                    ),
                )
            }
        }.getOrNull()
    }
}
