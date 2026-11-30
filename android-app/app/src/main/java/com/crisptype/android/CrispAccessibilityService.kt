package com.crisptype.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Isolated `:accessibility` process service marked as `isAccessibilityTool=true`.
 * Monitors keyboard/app focus changes, enforces banking/password privacy hides (including
 * `FLAG_SECURE` windows), revives [CrispOverlayService] if killed, and verifies text insertion.
 */
class CrispAccessibilityService : AccessibilityService(), TextInserter {

    private var activeInputMethod: CrispInputMethod? = null
    @Volatile
    private var lastEventPackage: String? = null
    @Volatile
    private var lastReviveAttemptMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityProcessRuntime.activeInserter = this
        AccessibilityProcessRuntime.setConnectionState(true)
        reviveOverlayIfNeeded()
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
        val evtPkg = event.packageName?.toString()?.takeIf {
            it.isNotBlank() && it != packageName && !it.contains("inputmethod")
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
        ) {
            if (evtPkg != null) {
                lastEventPackage = evtPkg
            }
            evaluateWindows()
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            evaluateWindows()
        }
    }

    override fun onInterrupt() {
        AccessibilityProcessRuntime.publishFocus(
            FocusSnapshot(inputFocused = false, keyboardVisible = false)
        )
    }

    override fun onDestroy() {
        if (AccessibilityProcessRuntime.activeInserter === this) {
            AccessibilityProcessRuntime.activeInserter = null
        }
        AccessibilityProcessRuntime.setConnectionState(false)
        activeInputMethod = null
        super.onDestroy()
    }

    private fun reviveOverlayIfNeeded() {
        if (AccessibilityProcessRuntime.hasActiveClient()) return
        if (!Settings.canDrawOverlays(this)) return
        if (!AccessibilityProcessRuntime.isOverlayEnabledInA11yProcess(this)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastReviveAttemptMs < 1500L) return
        lastReviveAttemptMs = now
        CrispOverlayService.start(applicationContext, allowMicForeground = false)
    }

    private fun evaluateWindows() {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        val hasIme = winList.any { w -> w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        var topAppPackage: String? = null
        var sawSecureOrNullRootApp = false

        for (w in winList) {
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && (w.isActive || w.isFocused)) {
                val root = runCatching { w.root }.getOrNull()
                if (root == null) {
                    sawSecureOrNullRootApp = true
                    continue
                }
                val pkg = runCatching { root.packageName?.toString() }.getOrNull()
                if (!pkg.isNullOrBlank() && pkg != packageName && !pkg.contains("inputmethod")) {
                    topAppPackage = pkg
                    break
                }
            }
        }

        // Banking screens with FLAG_SECURE often return w.root == null; fall back to last window event pkg.
        if (topAppPackage == null && sawSecureOrNullRootApp) {
            topAppPackage = lastEventPackage
        }

        // Any FLAG_SECURE (null-root) application window is treated as sensitive regardless of package name.
        val restricted = sawSecureOrNullRootApp || BankingAppDetector.isRestrictedPackage(topAppPackage)
        AccessibilityProcessRuntime.publishFocus(
            FocusSnapshot(
                keyboardVisible = hasIme,
                activePackage = topAppPackage,
                isRestrictedBankingApp = restricted,
                inputFocused = if (restricted) false else null,
            )
        )

        // Instant self-healing if Recents swipe or OEM reclaimed the main process before recovery job ran
        if (hasIme && !restricted) {
            reviveOverlayIfNeeded()
        }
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
            val focusedHit = findEditableNodeDfs(root, requireFocus = true, depth = 0)
            if (focusedHit != null) return focusedHit
        }
        if (activeRoot != null) {
            val hit = findEditableNodeDfs(activeRoot, requireFocus = false, depth = 0)
            if (hit != null) return hit
        }
        for (w in appWindows) {
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == packageName || pkg.contains("inputmethod")) continue
            val hit = findEditableNodeDfs(root, requireFocus = false, depth = 0)
            if (hit != null) return hit
        }
        return null
    }

    private fun findEditableNodeDfs(
        node: AccessibilityNodeInfo,
        requireFocus: Boolean,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > MAX_DFS_DEPTH) return null
        if (isEditableLike(node) && (!requireFocus || node.isFocused || node.isAccessibilityFocused)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val hit = findEditableNodeDfs(child, requireFocus, depth + 1)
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

        // Live privacy check right at insertion time
        evaluateWindows()
        val snap = AccessibilityProcessRuntime.latestFocus
        val restrictedPkg = BankingAppDetector.isRestrictedPackage(snap.activePackage)
        if (snap.isRestrictedBankingApp == true || snap.isPasswordField == true || restrictedPkg) {
            AccessibilityProcessRuntime.emitDiagnostic("INSERT", "Skipped: banking/password protection")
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
                    if (afterText != beforeText && (afterText.length >= beforeText.length || afterText.contains(cleanText.take(12)))) {
                        AccessibilityProcessRuntime.emitDiagnostic("INSERT", "Inserted via InputConnection.commitText")
                        return@withContext true
                    }
                    AccessibilityProcessRuntime.emitDiagnostic("INSERT", "commitText silent no-op; trying ACTION_SET_TEXT")
                } else {
                    AccessibilityProcessRuntime.emitDiagnostic("INSERT", "Sent via InputConnection.commitText")
                    return@withContext true
                }
            } else {
                AccessibilityProcessRuntime.emitDiagnostic("INSERT", "InputConnection.commitText failed; trying node actions")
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
                AccessibilityProcessRuntime.emitDiagnostic("INSERT", "Inserted directly via ACTION_SET_TEXT")
                return@withContext true
            }

            // 3. Final fallback: Clipboard + ACTION_PASTE
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clip?.setPrimaryClip(ClipData.newPlainText("CrispType", spaced))
            delay(35L)
            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                AccessibilityProcessRuntime.emitDiagnostic("INSERT", "Inserted via ACTION_PASTE")
                return@withContext true
            }
        }

        AccessibilityProcessRuntime.emitDiagnostic(
            "INSERT",
            "No editable node accepted direct insert (focused=${focused != null})",
            isError = true,
        )
        false
    }

    private inner class CrispInputMethod(service: AccessibilityService) : InputMethod(service) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            val pkg = attribute.packageName
            if (!pkg.isNullOrBlank() && pkg != packageName && !pkg.contains("inputmethod")) {
                lastEventPackage = pkg
            }
            val restricted = BankingAppDetector.isRestrictedPackage(pkg)
            val isPass = BankingAppDetector.isPasswordInput(attribute.inputType)
            AccessibilityProcessRuntime.publishFocus(
                FocusSnapshot(
                    inputFocused = !restricted && !isPass,
                    activePackage = pkg,
                    isPasswordField = isPass,
                    isRestrictedBankingApp = restricted,
                )
            )
        }

        override fun onFinishInput() {
            super.onFinishInput()
            AccessibilityProcessRuntime.publishFocus(
                FocusSnapshot(
                    inputFocused = false,
                    isPasswordField = false,
                )
            )
        }
    }

    companion object {
        private const val MAX_DFS_DEPTH = 32
    }
}
