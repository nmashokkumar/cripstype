# Wispr Flow Android (`v2.8.8`) — Reverse-Engineered Architecture Reference

> **Purpose:** Permanent technical reference so future sessions **never** need to re-extract or re-decompile `com.wispr.flowapp` APKs and burn extra tokens.
> **Rule (`AGENTS.md`):** Never copy anyone's source code. Use these architectural concepts only to design and write our own original, clean OOP Kotlin code for CrispType.

---

## 1. Permissions & Manifest Architecture

### Core Permissions Observed (`Wispr Flow v2.8.8`, `minSdk=33`, `targetSdk=37`)
| Permission | Purpose | CrispType Status |
| :--- | :--- | :--- |
| `SYSTEM_ALERT_WINDOW` | Draw floating dictation bubble & recording bar over apps | Present |
| `RECORD_AUDIO` | 16kHz PCM microphone capture (`AudioRecord`) | Present |
| `POST_NOTIFICATIONS` | Persistent FGS status notification & recovery alerts | Present |
| `FOREGROUND_SERVICE` | Base foreground service permission | Present |
| `FOREGROUND_SERVICE_MICROPHONE` | Active mic recording FGS type | Present |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Persistent idle overlay FGS host | Present |
| `INTERNET` / `ACCESS_NETWORK_STATE` | Streaming audio & network health monitoring | Present |
| **`RECEIVE_BOOT_COMPLETED`** | Auto-start overlay service after device reboot / package update | **Missing (Add in Step 3)** |
| **`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`** | Prompt user to mark app "Unrestricted" vs OEM task killer | **Missing (Add in Step 3)** |
| **`WAKE_LOCK`** | Background recovery jobs (`WorkManager` / `JobService`) | **Missing (Add in Step 3)** |

*Play Store provenance permissions observed:* `com.android.vending.BILLING`, `com.android.vending.CHECK_LICENSE`, `BIND_GET_INSTALL_REFERRER_SERVICE` — explains why `PackageManager.getInstallSourceInfo()` shows `com.android.vending` rather than sideloaded ADB (`com.android.shell`).

---

## 2. Process Isolation & 24/7 Background Persistence (`BUG-003`)

Wispr Flow survives **swipe-away from Recents** and **phone reboots** through a 4-layer lifecycle design:

1. **Separate `:accessibility` Process:**
   - `FlowAccessibilityService` and `AccessibilityBridgeService` declare `android:process=":accessibility"`.
   - Because Android's `system_server` directly binds and supervises `AccessibilityService`, swiping the UI `MainActivity` out of Recents kills only the main process — `:accessibility` stays alive.
   - Communication across processes uses AIDL (`IFlowAccessibilityService`, `IAccessibilityCallback`, `AccessibilityServiceBridge` with reconnect policy + ping health checks).
   - *(CrispType note: Running `CrispAccessibilityService` in `:accessibility` or reviving `CrispOverlayService` from `CrispAccessibilityService` / `onTaskRemoved()` prevents Recents swipe from killing the floating bubble.)*
2. **`BootCompletedReceiver` (`enabled="true"`, `exported="true"`):**
   - Listens for `android.intent.action.BOOT_COMPLETED` and `android.intent.action.MY_PACKAGE_REPLACED`.
   - Checks `isAccessibilityServiceEnabled(context)` -> if ready, starts `FlowService` with `ACTION_SHOW`; if accessibility was revoked, posts a helpful re-enable notification.
3. **Watchdog & Recovery Job (`FlowRecoveryJobService` + `MainServiceWatchdog`):**
   - Schedules a periodic `JobInfo` / `WorkManager` recovery check (`onStartJob`) and monitors clean-vs-unclean shutdown flags (`PREF_CLEAN_SHUTDOWN`) to respawn `FlowService` if Android kills it under memory pressure.
4. **Battery Optimization Monitor (`BatteryOptimizationMonitorService`):**
   - Guides the user to Android's **Unrestricted** battery setting for the app via `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` / manufacturer battery details screen.

---

## 3. Accessibility Config & Focus/Visibility Policy

### `res/xml/accessibility_service_config.xml` (Decoded via `aapt2`)
```xml
<accessibility-service
    android:accessibilityEventTypes="typeWindowsChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagReportViewIds|flagRetrieveInteractiveWindows|flagInputMethodEditor"
    android:canRetrieveWindowContent="true"
    android:isAccessibilityTool="true"
    android:notificationTimeout="10" />
```
*(Exact decoded bitmasks from Wispr APK: `accessibilityEventTypes=0x00400000`, `accessibilityFeedbackType=0x00000010`, `accessibilityFlags=0x00008050`, `canPerformGestures` not enabled, `canRequestFilterKeyEvents` not enabled.)*

### Bubble Visibility Policy (`BubbleVisibilityPolicy` & `SoftKeyboardStateTracker`)
- Uses `WindowManager` / `AccessibilityWindowInfo` (`TYPE_INPUT_METHOD`) to detect whether the soft keyboard is actually visible on screen.
- Hides bubble when:
  - Soft keyboard (`hasImeWindow`) is closed (e.g., WhatsApp chat list, Launcher, Files drawer).
  - Active node is a password field (`NodePasswordState.Known(isPassword=true)` or password `inputType`).
  - Active app is a restricted banking/UPI app (`BankingAppDetector`) or excluded `SYSTEM_UI_PACKAGES` / URL bars (`isUrlBarContext`).
  - Allows special override (`OverrideReason.NotificationReply`) for inline notification quick-reply inputs.

---

## 4. Direct Auto-Paste & Text Insertion Architecture

Wispr Flow's `InputAccessibilityService`, `WisprInputMethod`, `FocusedNodeFinder`, and `NodeWriteComposer` use a multi-stage verified pipeline:

1. **Primary (`InputMethod` + `InputConnection.commitText`):**
   - `onCreateInputMethod()` attaches `WisprInputMethod`, tracking `FocusedEditorContext` (`packageName`, `inputType`, `imeOptions`) via `onStartInput()` / `onFinishInput()`.
   - Also pairs with `ImeConnectionKeepAlive` to nudge stale focus if an editor session paused while the user tapped the overlay.
   - Calls `InputConnection.commitText(text, 1, null)` and waits briefly (`INLINE_VERIFY_SETTLE_MS`), then checks `AccessibilityNodeInfo.refresh()` to confirm text actually landed in the field.
2. **Focus Resolution (`FocusedNodeFinder`):**
   - First checks `findFocus(AccessibilityNodeInfo.FOCUS_INPUT)` and `rootInActiveWindow?.findFocus(...)`.
   - Falls back to bounded-depth (`MAX_TRAVERSAL_DEPTH = 30`), time-bounded DFS over `AccessibilityWindowInfo.TYPE_APPLICATION` windows.
   - Treats both `node.isEditable` AND `EditText`-like `className` widgets as editable targets (`isEditableNode`).
   - Uses `NodeIdentityHash` to re-locate the exact same field node if the tree refreshed during dictation.
3. **Secondary (`ACTION_SET_TEXT`) & Tertiary (`Clipboard + ACTION_PASTE`) Fallbacks:**
   - If `commitText` silently no-ops (common in custom editors / WebViews), `NodeWriteComposer` composes cursor-aware spliced text (`textSelectionStart..textSelectionEnd`) via `ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE` + `ACTION_SET_SELECTION`.
   - If `ACTION_SET_TEXT` is rejected, writes to clipboard and fires `ACTION_PASTE` on the node.
   - Final fallback: copies to clipboard + shows `"Copied"` indicator.

---

## 5. Audio Capture Pipeline (`VoiceRecorder`)

- Uses **`android.media.AudioRecord`** at 16kHz mono PCM (`16-bit`), NOT `MediaRecorder`.
- Uses `AudioSource.MIC` (avoids aggressive OEM `VOICE_RECOGNITION` pre-processing/AGC gate that clips the first 3–4 words!).
- Registers an `AudioDeviceCallback` to handle Bluetooth / wired headset route switches cleanly.
- Buffers / streams PCM chunks immediately over coroutine `Channel` + drains remaining tail frames on stop (`drainRemainingAudio`) + runs `HeadSilenceTracker` before disconnecting.

---

## 6. Banking & UPI Detection Behavior (`BUG-002`)

Observed empirically on Motorola Edge 50 Fusion (Android 16, Developer Options & USB Debugging **OFF**):

| App Category | Behavior | Root Cause |
| :--- | :--- | :--- |
| **GPay, PhonePe, HDFC MobileBanking, IOB, Post Office, Zerodha Kite/Coin, INDmoney** | **Clean** (0 warnings, works up to UPI PIN) | Do not block accessibility tools unconditionally |
| **Paytm** | **Soft Warning** during transaction (*"Suspicious App Detected"*) | Tap **`Ok, I Understand`** to proceed normally |
| **HDFC Digital Rupee** | **Soft Warning** on launch (*"Accessibility Permission detected!!!"*) | Tap **`Skip`** to proceed normally |
| **PayZapp** & **BHIM UPI** | **Hard Block** on launch (`Close App` / `Uninstall CrispType`) | Checks `AccessibilityManager.getEnabledAccessibilityServiceList()` + `PackageManager.getInstallSourceInfo()` — allows `com.android.vending` (Google Play, e.g. Wispr Flow) and blocks ADB-sideloaded `com.android.shell` installs |

---

## 7. CrispType Android OOP & Clean-Code Audit (`android-app/`)

Before implementing the pending backlog (`BUG-001`, `IMP-001`, `BUG-003`), audit shows CrispType's Android source lives in 12 Kotlin files (`app/src/main/java/com/crisptype/android/`):
- `BankingAppDetector.kt`, `CrispAccessibilityService.kt`, `CrispOverlayService.kt`, `CrispScreens.kt`, `CrispStateCoordinator.kt`, `CrispTheme.kt`, `DiagnosticsLog.kt`, `DictationEngine.kt`, `DictationProtocol.kt`, `HistoryStore.kt`, `MainActivity.kt`, `SettingsStore.kt`.
- **No orphan `.kt` files found**, and the upcoming changes give us a clean opportunity to strengthen OOP encapsulation, abstraction, and R8 hardening:
  1. **Abstraction / Encapsulation:** Define clean `interface` contracts (e.g. `TextInsertionBridge`, `AudioCaptureSource`, `OverlayLifecycleHost`) with `internal` / `private` visibility on implementation details so compiled/decompiled APK internals expose modular contracts rather than flat helpers.
  2. **R8 Shrinking & Obfuscation (`proguard-rules.pro` + `isMinifyEnabled = true`):** Verify `-repackageclasses` and `-allowaccessmodification` work cleanly without breaking Compose/OkHttp/`org.json`, hardening the release APK before sharing with friends & family.
  3. **Dead Code Removal:** Audit for any unused helper functions or duplicate UI handlers while implementing `IMP-001` (removing duplicate drawer `Settings` and duplicate Settings-dialog dark theme toggle) and `BUG-003` (`BootCompletedReceiver` + battery optimization prompt + service recovery).
