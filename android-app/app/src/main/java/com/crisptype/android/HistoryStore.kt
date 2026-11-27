package com.crisptype.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class HistoryRecord(
    val id: String,
    val text: String,
    val rawText: String,
    val appTag: String,
    val contextUsed: String,
    val styleUsed: String,
    val timestampMs: Long,
    val durationMs: Long,
    val fillerRemovedCount: Int,
    val audioFileName: String?,
    val flagged: Boolean = false,
)

object HistoryFifoOps {
    const val MAX_HISTORY_ENTRIES = 15

    fun appendWithFifoLimit(
        existing: List<HistoryRecord>,
        newEntry: HistoryRecord,
        maxEntries: Int = MAX_HISTORY_ENTRIES,
    ): Pair<List<HistoryRecord>, List<HistoryRecord>> {
        val merged = listOf(newEntry) + existing.filterNot { it.id == newEntry.id }
        val kept = merged.take(maxEntries)
        val evicted = if (merged.size > maxEntries) merged.drop(maxEntries) else emptyList()
        return kept to evicted
    }

    fun updateRecord(
        existing: List<HistoryRecord>,
        updated: HistoryRecord,
    ): List<HistoryRecord> = existing.map { if (it.id == updated.id) updated else it }
}

class HistoryStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val historyFile = File(appContext.filesDir, "history_v1.json")
    private val audioDir = File(appContext.filesDir, "history_audio").apply { mkdirs() }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val lock = Any()
    private val _records = MutableStateFlow(loadFromDisk())
    val records: StateFlow<List<HistoryRecord>> = _records.asStateFlow()

    fun getAudioFile(record: HistoryRecord): File? {
        val name = record.audioFileName ?: return null
        val file = File(audioDir, name)
        return if (file.exists() && file.length() > 44L) file else null
    }

    fun recordDictation(done: DictationUiState.Done) {
        val now = System.currentTimeMillis()
        val id = "hist-$now-${(100..999).random()}"
        var audioFileName: String? = null
        if (done.pcmBytes.isNotEmpty()) {
            val wavBytes = DictationProtocol.encodeWavFromPcm(done.pcmBytes)
            val fileName = "$id.wav"
            runCatching {
                File(audioDir, fileName).writeBytes(wavBytes)
                audioFileName = fileName
            }
        }
        val estimatedDurationMs = if (done.result.durationMs > 0L) {
            done.result.durationMs
        } else {
            ((done.pcmBytes.size / 32L).coerceAtLeast(400L))
        }
        val entry = HistoryRecord(
            id = id,
            text = done.result.formattedText,
            rawText = done.result.rawText,
            appTag = done.appName,
            contextUsed = done.category,
            styleUsed = done.styleUsed,
            timestampMs = now,
            durationMs = estimatedDurationMs,
            fillerRemovedCount = done.result.fillerRemovedCount,
            audioFileName = audioFileName,
        )

        synchronized(lock) {
            val (kept, evicted) = HistoryFifoOps.appendWithFifoLimit(_records.value, entry)
            evicted.forEach { old ->
                old.audioFileName?.let { File(audioDir, it).delete() }
            }
            saveToDisk(kept)
            _records.value = kept
        }
    }

    fun deleteRecord(id: String) {
        synchronized(lock) {
            val target = _records.value.firstOrNull { it.id == id }
            target?.audioFileName?.let { File(audioDir, it).delete() }
            val next = _records.value.filterNot { it.id == id }
            saveToDisk(next)
            _records.value = next
        }
    }

    fun toggleFlag(id: String) {
        synchronized(lock) {
            val next = _records.value.map { if (it.id == id) it.copy(flagged = !it.flagged) else it }
            saveToDisk(next)
            _records.value = next
        }
    }

    fun clearAll() {
        synchronized(lock) {
            audioDir.listFiles()?.forEach { it.delete() }
            saveToDisk(emptyList())
            _records.value = emptyList()
        }
    }

    suspend fun retranscribe(record: HistoryRecord, settings: SettingsStore): Result<HistoryRecord> =
        withContext(Dispatchers.IO) {
            val wavFile = getAudioFile(record)
                ?: return@withContext Result.failure(IllegalStateException("No audio stored for this entry"))

            val url = runCatching { DictationProtocol.deriveBatchTranscribeUrl(settings.serverUrl) }
                .getOrElse { return@withContext Result.failure(it) }

            val targetStyle = settings.getStyleForCategory(record.contextUsed)
            val dictJson = JSONArray().apply {
                settings.getDictionary().forEach { d ->
                    put(
                        JSONObject().apply {
                            put("id", d.id)
                            put("type", d.type)
                            put("trigger", d.trigger)
                            if (d.replacement.isNotBlank()) put("replacement", d.replacement)
                        }
                    )
                }
            }.toString()

            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "audio",
                    wavFile.name,
                    wavFile.asRequestBody("audio/wav".toMediaType()),
                )
                .addFormDataPart("style", targetStyle)
                .addFormDataPart("dictionary", dictJson)
                .addFormDataPart("language", "en")
                .build()

            val reqBuilder = Request.Builder().url(url).post(body)
            if (settings.apiKey.isNotBlank()) {
                reqBuilder.addHeader("X-API-Key", settings.apiKey)
            }

            runCatching {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val rawBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        error("Server HTTP ${resp.code}: ${rawBody.take(120)}")
                    }
                    val parsed = DictationProtocol.parseServerMessage(rawBody).getOrThrow()
                        ?: error("Empty transcript from server")
                    val updated = record.copy(
                        text = parsed.formattedText,
                        rawText = parsed.rawText.ifBlank { record.rawText },
                        styleUsed = targetStyle,
                        fillerRemovedCount = parsed.fillerRemovedCount,
                    )
                    synchronized(lock) {
                        val next = HistoryFifoOps.updateRecord(_records.value, updated)
                        saveToDisk(next)
                        _records.value = next
                    }
                    updated
                }
            }
        }

    private fun loadFromDisk(): List<HistoryRecord> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    val text = o.optString("text", "").trim()
                    if (id.isNotEmpty() && text.isNotEmpty()) {
                        add(
                            HistoryRecord(
                                id = id,
                                text = text,
                                rawText = o.optString("rawText", text),
                                appTag = o.optString("appTag", "General"),
                                contextUsed = o.optString("contextUsed", "other"),
                                styleUsed = o.optString("styleUsed", "standard"),
                                timestampMs = o.optLong("timestampMs", 0L),
                                durationMs = o.optLong("durationMs", 400L),
                                fillerRemovedCount = o.optInt("fillerRemovedCount", 0),
                                audioFileName = o.optString("audioFileName", "").takeIf { it.isNotEmpty() },
                                flagged = o.optBoolean("flagged", false),
                            )
                        )
                    }
                }
            }.sortedByDescending { it.timestampMs }
            list.take(HistoryFifoOps.MAX_HISTORY_ENTRIES)
        }.getOrDefault(emptyList())
    }

    private fun saveToDisk(list: List<HistoryRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("text", r.text)
                    put("rawText", r.rawText)
                    put("appTag", r.appTag)
                    put("contextUsed", r.contextUsed)
                    put("styleUsed", r.styleUsed)
                    put("timestampMs", r.timestampMs)
                    put("durationMs", r.durationMs)
                    put("fillerRemovedCount", r.fillerRemovedCount)
                    put("flagged", r.flagged)
                    if (!r.audioFileName.isNullOrBlank()) {
                        put("audioFileName", r.audioFileName)
                    }
                }
            )
        }
        runCatching { historyFile.writeText(arr.toString()) }
    }

    companion object {
        @Volatile
        private var instance: HistoryStore? = null

        fun get(context: Context): HistoryStore =
            instance ?: synchronized(this) {
                instance ?: HistoryStore(context).also { instance = it }
            }
    }
}
