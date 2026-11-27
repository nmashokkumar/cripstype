package com.crisptype.android

import org.json.JSONArray
import org.json.JSONObject

data class TranscriptResult(
    val formattedText: String,
    val rawText: String,
    val fillerRemovedCount: Int,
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
        val trimmed = baseUrl.trim()
            .trimEnd('/')
            .removeSuffix("/api/v1/meetings/transcribe")
            .removeSuffix("/transcribe")
            .removeSuffix("/health")
            .trimEnd('/')

        require(trimmed.isNotEmpty()) { "Server URL cannot be empty" }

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

    fun classifyPackage(packageName: String): AppContextInfo {
        val pkg = packageName.lowercase()
        return when {
            pkg.contains("whatsapp") -> AppContextInfo("WhatsApp", "personal", "very_casual")
            pkg.contains("telegram") -> AppContextInfo("Telegram", "personal", "very_casual")
            pkg.contains("discord") -> AppContextInfo("Discord", "personal", "very_casual")
            pkg.contains("instagram") -> AppContextInfo("Instagram", "personal", "very_casual")
            pkg.contains("gm") || pkg.contains("gmail") -> AppContextInfo("Gmail", "email", "formal")
            pkg.contains("outlook") -> AppContextInfo("Outlook", "email", "formal")
            pkg.contains("slack") -> AppContextInfo("Slack", "work", "casual")
            pkg.contains("teams") -> AppContextInfo("Microsoft Teams", "work", "casual")
            pkg.contains("notion") -> AppContextInfo("Notion", "work", "casual")
            pkg.contains("chrome") -> AppContextInfo("Chrome", "other", "standard")
            pkg.contains("brave") -> AppContextInfo("Brave Browser", "other", "standard")
            pkg.isBlank() -> AppContextInfo("General", "other", "standard")
            else -> AppContextInfo(packageName.substringAfterLast('.'), "other", "standard")
        }
    }

    fun buildStartHandshake(
        apiKey: String?,
        appName: String,
        appCategory: String,
        preset: String,
    ): String {
        val cleanup = JSONObject().apply {
            put("removeFillerWords", true)
            put("applySelfCorrections", true)
            put("autoPunctuation", true)
            put("autoCapitalization", true)
        }
        val root = JSONObject().apply {
            put("type", "start")
            put("preset", preset)
            put("app_context", appName)
            put("app_category", appCategory)
            put("cleanup", cleanup)
            put("dictionary", JSONArray())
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
                )
            } else {
                null
            }
        }
    }
}
