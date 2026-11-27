package com.crisptype.android

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

data class OverlayVisibilityState(
    val overlayEnabled: Boolean = true,
    val accessibilityConnected: Boolean = false,
    val inputFocused: Boolean = false,
    val keyboardVisible: Boolean = false,
    val activePackage: String = "",
    val isPasswordField: Boolean = false,
    val isRestrictedBankingApp: Boolean = false,
    val isIgnoredPackage: Boolean = false,
) {
    /** Only show the floating dictation trigger when the soft keyboard is actually open. */
    val shouldShowBubble: Boolean
        get() = overlayEnabled &&
            keyboardVisible &&
            !isRestrictedBankingApp &&
            !isIgnoredPackage &&
            !isPasswordField
}

object CrispStateCoordinator {
    private val _visibility = MutableStateFlow(OverlayVisibilityState())
    val visibility: StateFlow<OverlayVisibilityState> = _visibility.asStateFlow()

    interface TextInserter {
        suspend fun insertText(text: String): Boolean
    }

    @Volatile
    private var textInserterRef: WeakReference<TextInserter>? = null

    fun registerTextInserter(inserter: TextInserter?) {
        textInserterRef = inserter?.let { WeakReference(it) }
    }

    suspend fun insertIntoActiveField(text: String): Boolean {
        val inserter = textInserterRef?.get()
        if (inserter == null) {
            DiagnosticsLog.record("INSERT", "Accessibility service not connected; copied to clipboard", isError = true)
            return false
        }
        return runCatching { inserter.insertText(text) }.getOrElse { err ->
            DiagnosticsLog.record("INSERT", "Insert failed: ${err.message ?: "unknown"}", isError = true)
            false
        }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        _visibility.update { it.copy(overlayEnabled = enabled) }
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _visibility.update {
            if (!connected) {
                it.copy(
                    accessibilityConnected = false,
                    inputFocused = false,
                    keyboardVisible = false,
                    isRestrictedBankingApp = false,
                    isIgnoredPackage = false,
                    isPasswordField = false,
                )
            } else {
                it.copy(accessibilityConnected = true)
            }
        }
    }

    fun updateFocusState(
        inputFocused: Boolean? = null,
        keyboardVisible: Boolean? = null,
        activePackage: String? = null,
        isPasswordField: Boolean? = null,
        isRestrictedBankingApp: Boolean? = null,
    ) {
        _visibility.update { cur ->
            val pkg = activePackage ?: cur.activePackage
            val ignored = BankingAppDetector.isIgnoredOverlayPackage(pkg)
            val restricted = isRestrictedBankingApp ?: BankingAppDetector.isRestrictedPackage(pkg)
            cur.copy(
                inputFocused = inputFocused ?: cur.inputFocused,
                keyboardVisible = keyboardVisible ?: cur.keyboardVisible,
                activePackage = pkg,
                isPasswordField = isPasswordField ?: cur.isPasswordField,
                isRestrictedBankingApp = restricted,
                isIgnoredPackage = ignored,
            )
        }
    }
}
