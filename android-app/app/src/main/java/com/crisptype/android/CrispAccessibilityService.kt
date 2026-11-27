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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Lightweight Android 14+ accessibility monitor marked as isAccessibilityTool=true.
 * Verifies every insertion attempt and falls back automatically from InputConnection.commitText()
 * to cursor-preserving ACTION_SET_TEXT and ACTION_PASTE so auto-paste works across all apps.
 */
class CrispAccessibilityService : AccessibilityService(), CrispStateCoordinator.TextInserter {

    private var activeInputMethod: CrispInputMethod? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrispStateCoordinator.setAccessibilityConnected(true)
        CrispStateCoordinator.registerTextInserter(this)
        evaluateWindows()
    }

    override suspend fun insertText(text: String): Boolean = commitDictatedText(text)

    override fun onCreateInputMethod(): InputMethod {
        val method = CrispInputMethod(this)
        activeInputMethod = method
        return method
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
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
                val pkg = runCatching { w.root?.packageName?.toString() }.getOrNull()
                if (!pkg.isNullOrBlank() && pkg != packageName && !pkg.contains("inputmethod")) {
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

    private fun isEditableLike(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return false
        if (node.isEditable) return true
        val cls = node.className?.toString().orEmpty()
        return cls.contains("EditText", ignoreCase = true) ||
            cls.contains("AutoCompleteTextView", ignoreCase = true)
    }

    private fun findEditableFocusedNode(): AccessibilityNodeInfo? {
        val focusInput = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focusInput != null && isEditableLike(focusInput)) {
            return focusInput
        }
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activeFocus = runCatching { activeRoot?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (activeFocus != null && isEditableLike(activeFocus)) {
            return activeFocus
        }
        val winList = runCatching { windows }.getOrNull().orEmpty()
        val appWindows = winList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.isActive || it.isFocused }
        for (w in appWindows) {
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == packageName || pkg.contains("inputmethod")) continue
            val focusedHit = findEditableNodeDfs(root, requireFocus = true)
            if (focusedHit != null) return focusedHit
        }
        if (activeRoot != null) {
            val hit = findEditableNodeDfs(activeRoot, requireFocus = false)
            if (hit != null) return hit
        }
        for (w in appWindows) {
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == packageName || pkg.contains("inputmethod")) continue
            val hit = findEditableNodeDfs(root, requireFocus = false)
            if (hit != null) return hit
        }
        return null
    }

    private fun findEditableNodeDfs(node: AccessibilityNodeInfo, requireFocus: Boolean): AccessibilityNodeInfo? {
        if (isEditableLike(node) && (!requireFocus || node.isFocused || node.isAccessibilityFocused)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val hit = findEditableNodeDfs(child, requireFocus)
            if (hit != null) return hit
        }
        return null
    }

    private fun computeSpacedInsertion(existing: String, insertion: String, isHint: Boolean): String {
        if (isHint || existing.isEmpty()) return insertion
        val last = existing.last()
        return if (last.isWhitespace()) insertion else " $insertion"
    }

    suspend fun commitDictatedText(text: String): Boolean = withContext(Dispatchers.Main) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withContext false

        // Safety check right at insertion time
        evaluateWindows()
        val state = CrispStateCoordinator.visibility.value
        if (state.isRestrictedBankingApp || state.isPasswordField) {
            DiagnosticsLog.record("INSERT", "Skipped: banking/password protection", isError = false)
            return@withContext false
        }

        val focused = findEditableFocusedNode()
        val isHint = focused?.isShowingHintText == true
        val beforeText = if (focused != null && !isHint) focused.text?.toString().orEmpty() else ""
        val spaced = computeSpacedInsertion(beforeText, cleanText, isHint)

        // 1. Primary path: Android 13+/14+ InputMethod commitText() with node verification
        val ic = activeInputMethod?.currentInputConnection
        if (ic != null) {
            val sent = runCatching { ic.commitText(spaced, 1, null) }.isSuccess
            if (sent) {
                if (focused != null) {
                    delay(70L)
                    focused.refresh()
                    val afterText = if (focused.isShowingHintText) "" else focused.text?.toString().orEmpty()
                    if (afterText.length > beforeText.length || afterText.contains(cleanText.take(12))) {
                        DiagnosticsLog.record("INSERT", "Inserted via InputConnection.commitText")
                        return@withContext true
                    }
                    DiagnosticsLog.record("INSERT", "commitText silent no-op; trying ACTION_SET_TEXT")
                } else {
                    DiagnosticsLog.record("INSERT", "Sent via InputConnection.commitText")
                    return@withContext true
                }
            } else {
                DiagnosticsLog.record("INSERT", "InputConnection.commitText returned false; trying node actions")
            }
        }

        // 2. Fallback path: Direct cursor-aware ACTION_SET_TEXT (no clipboard clobber)
        if (focused != null && isEditableLike(focused)) {
            val startIdx = focused.textSelectionStart.takeIf { it in 0..beforeText.length } ?: beforeText.length
            val endIdx = focused.textSelectionEnd.takeIf { it in startIdx..beforeText.length } ?: startIdx
            val insertAtCursor = computeSpacedInsertion(beforeText.substring(0, startIdx), cleanText, isHint)
            val newText = buildString {
                append(beforeText, 0, startIdx)
                append(insertAtCursor)
                append(beforeText, endIdx, beforeText.length)
            }
            val setArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
                val cursorEnd = startIdx + insertAtCursor.length
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursorEnd)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorEnd)
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                DiagnosticsLog.record("INSERT", "Inserted directly via ACTION_SET_TEXT")
                return@withContext true
            }

            // 3. Final fallback: Clipboard + ACTION_PASTE
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clip?.setPrimaryClip(ClipData.newPlainText("CrispType", spaced))
            delay(35L)
            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                DiagnosticsLog.record("INSERT", "Inserted via ACTION_PASTE")
                return@withContext true
            }
        }

        DiagnosticsLog.record("INSERT", "No editable node accepted direct insert (focused=${focused != null})", isError = true)
        false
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
