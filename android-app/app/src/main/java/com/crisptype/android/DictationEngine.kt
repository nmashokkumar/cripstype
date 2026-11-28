package com.crisptype.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface DictationUiState {
    data object Idle : DictationUiState
    data object Listening : DictationUiState
    data object Transcribing : DictationUiState
    data class Done(
        val result: TranscriptResult,
        val pcmBytes: ByteArray = ByteArray(0),
        val appName: String = "General",
        val category: String = "other",
        val styleUsed: String = "standard",
    ) : DictationUiState
    data class Error(val message: String) : DictationUiState
}

enum class SessionTimerEvent {
    WARNING_4_MIN,
    CUTOFF_5_MIN,
}

class DictationEngine(
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val isNetworkAvailable: () -> Boolean = { true },
    private val onSessionEvent: ((SessionTimerEvent) -> Unit)? = null,
    private val onDictationCompleted: ((DictationUiState.Done) -> Unit)? = null,
) : SpeechCaptureController {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<DictationUiState>(DictationUiState.Idle)
    override val state: StateFlow<DictationUiState> = _state.asStateFlow()

    private val _waveformBars = MutableStateFlow(List(11) { 0.18f })
    override val waveformBars: StateFlow<List<Float>> = _waveformBars.asStateFlow()

    private val _warningMessage = MutableStateFlow<String?>(null)
    override val warningMessage: StateFlow<String?> = _warningMessage.asStateFlow()

    private val recording = AtomicBoolean(false)
    private var captureJob: Job? = null
    private var sessionLimitJob: Job? = null
    @Volatile private var activeRecorder: AudioRecord? = null
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var wsHandshakeSent = false
    private val preOpenQueue = ConcurrentLinkedQueue<ByteString>()
    private val wsLock = Any()

    private var packetsSent = 0
    private var bytesSent = 0
    private var finalDeferred: CompletableDeferred<TranscriptResult>? = null
    private val pcmStream = ByteArrayOutputStream(32_768)
    private var lastAppInfo = AppContextInfo("General", "other", "standard")
    private var lastStyleUsed = "standard"

    @SuppressLint("MissingPermission")
    override fun start(appPackage: String) {
        if (!isNetworkAvailable()) {
            val msg = "No internet connection"
            DiagnosticsLog.record("ERROR", msg, isError = true)
            _state.value = DictationUiState.Error(msg)
            return
        }
        if (!recording.compareAndSet(false, true)) return
        _state.value = DictationUiState.Listening
        _waveformBars.value = List(11) { 0.18f }
        _warningMessage.value = null
        sessionLimitJob?.cancel()
        sessionLimitJob = scope.launch {
            delay(WARNING_AT_MS)
            if (recording.get()) {
                _warningMessage.value = "1 minute left before you reach the 5-minute limit."
                onSessionEvent?.invoke(SessionTimerEvent.WARNING_4_MIN)
                delay(WARNING_DISPLAY_MS)
                _warningMessage.value = null
                delay((MAX_SESSION_MS - WARNING_AT_MS - WARNING_DISPLAY_MS).coerceAtLeast(0L))
                if (recording.get()) {
                    DiagnosticsLog.record("WS STOP", "5-minute limit reached; auto-stopping")
                    onSessionEvent?.invoke(SessionTimerEvent.CUTOFF_5_MIN)
                    stop()
                }
            }
        }
        packetsSent = 0
        bytesSent = 0
        wsHandshakeSent = false
        preOpenQueue.clear()
        synchronized(pcmStream) { pcmStream.reset() }

        val appInfo = DictationProtocol.classifyPackage(appPackage)
        lastAppInfo = appInfo
        lastStyleUsed = settings.getStyleForCategory(appInfo.category)

        val wsUrl = runCatching { DictationProtocol.deriveWsUrl(settings.serverUrl) }
            .getOrElse {
                recording.set(false)
                val msg = it.message ?: "Invalid server URL"
                DiagnosticsLog.record("ERROR", msg, isError = true)
                _state.value = DictationUiState.Error(msg)
                return
            }

        DiagnosticsLog.record("CONNECT", "Connecting to $wsUrl (${appInfo.appName} / $lastStyleUsed)")
        val deferred = CompletableDeferred<TranscriptResult>()
        finalDeferred = deferred

        val request = Request.Builder().url(wsUrl).build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val handshake = DictationProtocol.buildStartHandshake(
                    apiKey = settings.apiKey,
                    appName = appInfo.appName,
                    appCategory = appInfo.category,
                    preset = lastStyleUsed,
                    dictionary = settings.getDictionary(),
                )
                DiagnosticsLog.record("WS START", "app=${appInfo.appName}, style=$lastStyleUsed")
                synchronized(wsLock) {
                    webSocket.send(handshake)
                    wsHandshakeSent = true
                    while (true) {
                        val queued = preOpenQueue.poll() ?: break
                        if (webSocket.send(queued)) {
                            packetsSent++
                            bytesSent += queued.size
                        }
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                DictationProtocol.parseServerMessage(text)
                    .onSuccess { res ->
                        if (res == null) {
                            if (text.contains("\"ready\"")) {
                                DiagnosticsLog.record("WS READY", "Server session ready")
                            }
                        } else {
                            DiagnosticsLog.record(
                                "WS FINAL",
                                "${res.formattedText.take(60)} (${res.durationMs}ms)",
                            )
                            deferred.complete(res)
                            webSocket.close(1000, "done")
                        }
                    }
                    .onFailure { err ->
                        val msg = err.message ?: "Server error"
                        DiagnosticsLog.record("ERROR", msg, isError = true)
                        deferred.completeExceptionally(err)
                        webSocket.close(1011, "error")
                    }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = t.message ?: "WebSocket connection failed"
                DiagnosticsLog.record("ERROR", "WS failure: $msg", isError = true)
                deferred.completeExceptionally(t)
                if (recording.get()) {
                    recording.set(false)
                    runCatching { activeRecorder?.stop() }
                    _waveformBars.value = List(11) { 0.18f }
                    _state.value = DictationUiState.Error(msg)
                }
            }
        })
        activeSocket = socket

        captureJob = scope.launch(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(
                DictationProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(DictationProtocol.PACKET_BYTES * 4)

            // Use AudioSource.MIC (1) instead of VOICE_RECOGNITION (6) so Snapdragon/Motorola DSP
            // doesn't mute/attenuate the first 400-800ms of speech when starting cleanly.
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                DictationProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf,
            )

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recording.set(false)
                val msg = "Microphone initialization failed"
                DiagnosticsLog.record("ERROR", msg, isError = true)
                _state.value = DictationUiState.Error(msg)
                recorder.release()
                return@launch
            }

            activeRecorder = recorder
            val buffer = ByteArray(DictationProtocol.PACKET_BYTES)
            var lastBarsAt = 0L
            var rmsTick = 0
            recorder.startRecording()
            try {
                while (recording.get()) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        synchronized(pcmStream) {
                            if (pcmStream.size() < 16_000 * 2 * 300) {
                                pcmStream.write(buffer, 0, read)
                            }
                        }
                        val payload = buffer.toByteString(0, read)
                        val sentOrQueued = synchronized(wsLock) {
                            if (wsHandshakeSent) {
                                val ok = socket.send(payload)
                                if (ok) {
                                    packetsSent++
                                    bytesSent += read
                                }
                                ok
                            } else {
                                if (preOpenQueue.size < 250) {
                                    preOpenQueue.add(payload)
                                }
                                true
                            }
                        }
                        if (!sentOrQueued) {
                            DiagnosticsLog.record("ERROR", "PCM packet send failed", isError = true)
                            break
                        }
                        if (packetsSent == 1 || packetsSent % 32 == 0) {
                            DiagnosticsLog.record("PCM 32ms", "Sent $packetsSent packets ($bytesSent B)")
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastBarsAt >= 48L) {
                            lastBarsAt = now
                            rmsTick++
                            val target = DictationProtocol.computeRmsBars(buffer, read, barCount = 11, tick = rmsTick)
                            val prev = _waveformBars.value
                            _waveformBars.value = List(11) { idx ->
                                (prev.getOrElse(idx) { 0.18f } * 0.32f + target[idx] * 0.68f).coerceIn(0.18f, 1.0f)
                            }
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                _waveformBars.value = List(11) { 0.18f }
                activeRecorder = null
                runCatching { recorder.stop() }
                recorder.release()
            }
        }
    }

    override fun cancel() {
        val wasRecording = recording.getAndSet(false)
        sessionLimitJob?.cancel()
        sessionLimitJob = null
        _warningMessage.value = null
        if (!wasRecording && _state.value == DictationUiState.Idle) return
        DiagnosticsLog.record("WS STOP", "Session cancelled by user")
        preOpenQueue.clear()
        runCatching { activeRecorder?.stop() }
        runCatching { activeSocket?.close(1000, "cancelled") }
        activeSocket = null
        finalDeferred?.cancel()
        finalDeferred = null
        _waveformBars.value = List(11) { 0.18f }
        _state.value = DictationUiState.Idle
    }

    override fun stop() {
        if (!recording.compareAndSet(true, false)) return
        sessionLimitJob?.cancel()
        sessionLimitJob = null
        _warningMessage.value = null
        _state.value = DictationUiState.Transcribing
        runCatching { activeRecorder?.stop() }
        val sessionSocket = activeSocket
        val sessionDeferred = finalDeferred

        scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(1200L) { captureJob?.join() }
            synchronized(wsLock) {
                while (true) {
                    val queued = preOpenQueue.poll() ?: break
                    if (sessionSocket?.send(queued) == true) {
                        packetsSent++
                        bytesSent += queued.size
                    }
                }
            }
            DiagnosticsLog.record("WS STOP", "packets=$packetsSent, bytes=$bytesSent")
            sessionSocket?.send(DictationProtocol.buildStopFrame(packetsSent, bytesSent))

            val result = withTimeoutOrNull(30_000L) {
                runCatching { sessionDeferred?.await() }.getOrElse { err ->
                    _state.value = DictationUiState.Error(err.message ?: "Transcription failed")
                    null
                }
            }

            if (result != null) {
                if (result.formattedText.isBlank()) {
                    _state.value = DictationUiState.Error("No speech detected")
                } else {
                    val captured = synchronized(pcmStream) { pcmStream.toByteArray() }
                    val done = DictationUiState.Done(
                        result = result,
                        pcmBytes = captured,
                        appName = lastAppInfo.appName,
                        category = lastAppInfo.category,
                        styleUsed = lastStyleUsed,
                    )
                    _state.value = done
                    onDictationCompleted?.invoke(done)
                }
            } else if (_state.value is DictationUiState.Transcribing) {
                DiagnosticsLog.record("ERROR", "Transcription timed out (30s)", isError = true)
                _state.value = DictationUiState.Error("Transcription timed out")
            }
            if (activeSocket === sessionSocket) {
                activeSocket = null
            }
        }
    }

    override fun resetToIdle() {
        if (!recording.get()) {
            _state.value = DictationUiState.Idle
        }
    }

    override suspend fun checkServerHealth(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = settings.serverUrl.trim().trimEnd('/')
            val healthUrl = when {
                base.endsWith("/health") -> base
                base.endsWith("/api/v1/meetings/transcribe") ->
                    base.removeSuffix("/api/v1/meetings/transcribe") + "/health"
                else -> "$base/health"
            }
            val req = Request.Builder().url(healthUrl).get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${body.take(100)}")
                val obj = JSONObject(body)
                val asr = obj.optString("layer1_asr", "parakeet")
                val llm = obj.optString("layer2_llm", "qwen2.5-3b")
                val summary = "Connected · $asr + $llm"
                DiagnosticsLog.record("HEALTH", summary)
                summary
            }
        }.onFailure { err ->
            DiagnosticsLog.record("ERROR", "Health failed: ${err.message}", isError = true)
        }
    }

    companion object {
        const val WARNING_AT_MS = 240_000L
        const val WARNING_DISPLAY_MS = 5_000L
        const val MAX_SESSION_MS = 300_000L
    }
}
