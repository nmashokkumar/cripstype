package com.crisptype.android

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagEvent(
    val id: Long,
    val timeLabel: String,
    val kind: String,
    val message: String,
    val isError: Boolean = false,
)

object DiagnosticsLog {
    private val _events = MutableStateFlow<List<DiagEvent>>(emptyList())
    val events: StateFlow<List<DiagEvent>> = _events.asStateFlow()
    private var seq = 0L

    fun record(kind: String, message: String, isError: Boolean = false) {
        val timeLabel = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val entry = DiagEvent(
            id = ++seq,
            timeLabel = timeLabel,
            kind = kind,
            message = message,
            isError = isError,
        )
        _events.update { cur -> (listOf(entry) + cur).take(120) }
    }

    fun clear() {
        _events.value = emptyList()
    }
}
