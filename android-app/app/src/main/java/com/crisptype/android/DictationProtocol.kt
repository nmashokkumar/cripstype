package com.crisptype.android

import org.json.JSONArray
import org.json.JSONObject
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
        val root = JSONObject().apply {
            put("type", "start")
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
                TranscriptResult(
                    formattedText = resolved,
                    rawText = raw.ifBlank { resolved },
                    fillerRemovedCount = obj.optInt("filler_removed_count", 0),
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
}
