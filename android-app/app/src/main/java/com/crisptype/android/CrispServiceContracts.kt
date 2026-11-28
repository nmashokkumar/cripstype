package com.crisptype.android

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.flow.StateFlow

/** Result of a verified direct text-insertion attempt inside an external editor. */
data class TextInsertionOutcome(
    val inserted: Boolean,
    val method: String = "",
    val detail: String = "",
)

/** Snapshot of foreground editor & security context evaluated by the accessibility process. */
data class FocusSnapshot(
    val inputFocused: Boolean? = null,
    val keyboardVisible: Boolean? = null,
    val activePackage: String? = null,
    val isPasswordField: Boolean? = null,
    val isRestrictedBankingApp: Boolean? = null,
) {
    fun toBundle(): Bundle = Bundle().apply {
        inputFocused?.let { putBoolean(KEY_INPUT_FOCUSED, it) }
        keyboardVisible?.let { putBoolean(KEY_KEYBOARD_VISIBLE, it) }
        activePackage?.let { putString(KEY_ACTIVE_PACKAGE, it) }
        isPasswordField?.let { putBoolean(KEY_IS_PASSWORD, it) }
        isRestrictedBankingApp?.let { putBoolean(KEY_IS_RESTRICTED, it) }
    }

    companion object {
        private const val KEY_INPUT_FOCUSED = "input_focused"
        private const val KEY_KEYBOARD_VISIBLE = "keyboard_visible"
        private const val KEY_ACTIVE_PACKAGE = "active_package"
        private const val KEY_IS_PASSWORD = "is_password"
        private const val KEY_IS_RESTRICTED = "is_restricted"

        fun fromBundle(bundle: Bundle): FocusSnapshot = FocusSnapshot(
            inputFocused = if (bundle.containsKey(KEY_INPUT_FOCUSED)) bundle.getBoolean(KEY_INPUT_FOCUSED) else null,
            keyboardVisible = if (bundle.containsKey(KEY_KEYBOARD_VISIBLE)) bundle.getBoolean(KEY_KEYBOARD_VISIBLE) else null,
            activePackage = if (bundle.containsKey(KEY_ACTIVE_PACKAGE)) bundle.getString(KEY_ACTIVE_PACKAGE) else null,
            isPasswordField = if (bundle.containsKey(KEY_IS_PASSWORD)) bundle.getBoolean(KEY_IS_PASSWORD) else null,
            isRestrictedBankingApp = if (bundle.containsKey(KEY_IS_RESTRICTED)) bundle.getBoolean(KEY_IS_RESTRICTED) else null,
        )
    }
}

/** Contract implemented by any accessibility/IME text-insertion provider. */
interface TextInserter {
    suspend fun insertText(text: String): Boolean
}

/** Public behavioral contract for live voice capture and transcription engines. */
interface SpeechCaptureController {
    val state: StateFlow<DictationUiState>
    val waveformBars: StateFlow<List<Float>>
    val warningMessage: StateFlow<String?>

    fun start(appPackage: String = "")
    fun stop()
    fun cancel()
    fun resetToIdle()
    suspend fun checkServerHealth(): Result<String>
}

/** Encapsulates OS background/accessibility/battery readiness and safe connectivity checks. */
object BackgroundPersistenceHelper {

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        val enabledServices = runCatching {
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        }.getOrNull().orEmpty()
        val ourPackage = context.packageName
        val ourClass = CrispAccessibilityService::class.java.name
        return enabledServices.any { info ->
            val si = info.resolveInfo?.serviceInfo ?: return@any false
            si.packageName == ourPackage && si.name == ourClass
        }
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun buildIgnoreBatteryOptimizationsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildBatteryOptimizationListIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
