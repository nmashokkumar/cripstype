package com.crisptype.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo

/**
 * Lightweight Android 14+ accessibility monitor marked as isAccessibilityTool=true.
 * Only subscribes to TYPE_WINDOWS_CHANGED + AccessibilityService.InputMethod callbacks,
 * immediately hiding CrispType whenever a banking/UPI app or password field is active.
 */
class CrispAccessibilityService : AccessibilityService() {

    private var activeInputMethod: CrispInputMethod? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrispStateCoordinator.setAccessibilityConnected(true)
        CrispStateCoordinator.registerTextInserter { text -> commitDictatedText(text) }
        evaluateWindows()
    }

    override fun onCreateInputMethod(): InputMethod {
        val method = CrispInputMethod(this)
        activeInputMethod = method
        return method
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            evaluateWindows()
        }
    }

    override fun onInterrupt() {
        CrispStateCoordinator.updateFocusState(
            inputFocused = false,
            keyboardVisible = false,
        )
    }

    override fun onDestroy() {
        CrispStateCoordinator.registerTextInserter(null)
        CrispStateCoordinator.setAccessibilityConnected(false)
        activeInputMethod = null
        super.onDestroy()
    }

    private fun evaluateWindows() {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        val hasIme = winList.any { w -> w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        var topAppPackage: String? = null
        for (w in winList) {
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && (w.isActive || w.isFocused)) {
                val root = runCatching { w.root }.getOrNull()
                val pkg = root?.packageName?.toString()
                if (!pkg.isNullOrBlank() && pkg != packageName) {
                    topAppPackage = pkg
                    break
                }
            }
        }
        val restricted = BankingAppDetector.isRestrictedPackage(topAppPackage)
        CrispStateCoordinator.updateFocusState(
            keyboardVisible = hasIme,
            activePackage = topAppPackage,
            isRestrictedBankingApp = restricted,
            inputFocused = if (restricted) false else null,
        )
    }

    fun commitDictatedText(text: String): Boolean {
        if (text.isBlank()) return false

        // Safety double-check: never write into banking/password contexts
        val state = CrispStateCoordinator.visibility.value
        if (state.isRestrictedBankingApp || state.isPasswordField) return false

        // 1. Primary path: Android 13+/14+ AccessibilityService InputMethod commitText()
        val ic = activeInputMethod?.currentInputConnection
        if (ic != null) {
            val ok = runCatching { ic.commitText(text, 1, null) }.isSuccess
            if (ok) return true
        }

        // 2. Fallback path: AccessibilityNodeInfo ACTION_PASTE / ACTION_SET_TEXT
        val focused = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused != null && !focused.isPassword && focused.isEditable) {
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clip?.setPrimaryClip(ClipData.newPlainText("CrispType", text))
            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return true
            }
            val existing = focused.text?.toString().orEmpty()
            val merged = if (existing.isBlank()) text else "$existing $text"
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return true
            }
        }
        return false
    }

    private inner class CrispInputMethod(service: AccessibilityService) : InputMethod(service) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            val pkg = attribute.packageName
            val restricted = BankingAppDetector.isRestrictedPackage(pkg)
            val isPass = BankingAppDetector.isPasswordInput(attribute.inputType)
            CrispStateCoordinator.updateFocusState(
                inputFocused = !restricted && !isPass,
                activePackage = pkg,
                isPasswordField = isPass,
                isRestrictedBankingApp = restricted,
            )
        }

        override fun onFinishInput() {
            super.onFinishInput()
            CrispStateCoordinator.updateFocusState(
                inputFocused = false,
                isPasswordField = false,
            )
        }
    }
}
