package com.crisptype.android

import android.content.Context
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

/**
 * Single main-process state coordinator driving both Compose settings UI and [CrispOverlayService].
 * Bridges across process boundaries to [AccessibilityBridgeService] running inside `:accessibility`.
 */
object CrispStateCoordinator {
    private val _visibility = MutableStateFlow(OverlayVisibilityState())
    val visibility: StateFlow<OverlayVisibilityState> = _visibility.asStateFlow()

    @Volatile
    private var localInserterRef: WeakReference<TextInserter>? = null

    private val bridgeClient = AccessibilityBridgeClient(
        onConnectionChanged = { connected -> setAccessibilityConnected(connected) },
        onFocusChanged = { snapshot ->
            updateFocusState(
                inputFocused = snapshot.inputFocused,
                keyboardVisible = snapshot.keyboardVisible,
                activePackage = snapshot.activePackage,
                isPasswordField = snapshot.isPasswordField,
                isRestrictedBankingApp = snapshot.isRestrictedBankingApp,
            )
        },
        onDiagnostic = { kind, message, isError ->
            DiagnosticsLog.record(kind, message, isError)
        },
    )

    fun ensureBridgeBound(context: Context) {
        bridgeClient.ensureBound(context)
    }

    fun registerTextInserter(inserter: TextInserter?) {
        localInserterRef = inserter?.let { WeakReference(it) }
    }

    suspend fun insertIntoActiveField(text: String): Boolean {
        val local = localInserterRef?.get()
        if (local != null) {
            return runCatching { local.insertText(text) }.getOrElse { err ->
                DiagnosticsLog.record("INSERT", "Insert failed: ${err.message ?: "unknown"}", isError = true)
                false
            }
        }
        val inserted = runCatching { bridgeClient.insertText(text) }.getOrElse { err ->
            DiagnosticsLog.record("INSERT", "IPC insert failed: ${err.message ?: "unknown"}", isError = true)
            false
        }
        if (!inserted) {
            DiagnosticsLog.record("INSERT", "Accessibility unavailable or rejected insert; copied to clipboard", isError = false)
        }
        return inserted
    }

    fun setOverlayEnabled(enabled: Boolean) {
        _visibility.update { it.copy(overlayEnabled = enabled) }
        bridgeClient.syncOverlayPreference(enabled)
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
