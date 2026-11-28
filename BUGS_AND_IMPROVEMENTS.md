# CrispType Backlog: Bugs & Improvements

This file tracks observed bugs, edge cases, and improvements collected during testing. Items listed here will be batched and resolved in a single consolidated pass.

---

## 1. Observed Bugs

### BUG-001: LLM Meta-Chat / Refusal on Single-Word or Short Transcripts
- **Observed Behavior:** Saying a single brand or short word (e.g., *"Zepto"* or *"Zapto"*) causes the Layer 2 LLM (`Qwen2.5-3B-Instruct`) to output a conversational meta-complaint instead of returning the spoken text:
  > *"The provided text appears to be incomplete or improperly formatted as a transcript. There are no sentences, details, or content words present that could be cleaned and formatted according to the given rules. The text 'Zapto' does not appear to be part of an email or conversation either. Please provide a proper transcript for cleaning."*
- **Root Cause:**
  1. The LLM system prompt / instruction lacks an explicit strict rule: *"Never refuse, never complain, and never output meta-commentary. If the input is only 1-2 words or a brand name, output the cleaned words directly."*
  2. The server's Layer 2 refiner doesn't have a heuristic bypass (e.g. if raw text is $\le 2$ words, return verbatim or apply dictionary substitution directly without invoking the LLM).
- **Target Fix Location:** Remote server `/data/workspace/server/refiner.py` (system prompt + short-utterance fast-path / fallback filter).
- **Status:** ✅ **Resolved (Server-side deployed & verified)** — Added anti-refusal rules + 1-word example in `DEFAULT_CLEANUP_PROMPT`, 1–2 word fast path with `apply_short_dictionary_terms()`, lower `max_tokens`, and `is_llm_refusal()` fallback guard.

### BUG-002: Banking & UPI Apps Security Interceptions (PayZapp, Paytm, HDFC Digital Rupee, etc.)
- **Observed Behavior Across Apps:**
  1. **Clean Apps (Zero Restrictions / No Warning / Pass up to UPI PIN):**
     - **Google Pay & PhonePe** (UPI payments work seamlessly)
     - **Official HDFC Bank MobileBanking App** (Main net banking app works with no warning)
     - **IOB (Indian Overseas Bank) App** (Works with no warning)
     - **India Post Office Banking App** (Works with no warning)
     - **Zerodha Kite & Coin** (Trading/investing works with no warning)
     - **INDmoney** (Works with no warning)
  2. **PayZapp (Hard Block on Launch):** Completely blocks app entry with a full-screen popup:
     > *"Third party accessibility services enabled. Third party accessibility services can be insecure, please uninstall app CrispType to continue."*
     The user cannot proceed without disabling or uninstalling CrispType.
  3. **BHIM UPI (Hard Block on Launch):** Shares the exact same security detection engine as HDFC Digital Rupee (NPCI-standard SDK), but **without a Skip button**:
     > *"Security Alert !"*
     > *"Accessibility Permission detected!"*
     > *"BHIM app identified accessibility permission is enabled in your device. For security reasons, we recommend to disable it. For more details, contact customer care."*
     > Shows item: `[CrispType >]`
     > Only action button: `[Close App]`
     The user cannot proceed or enter BHIM without disabling CrispType's accessibility permission.
  4. **Paytm (Soft Warning During Transaction):** Does not block app startup. Only triggers when initiating a payment with a modal alert:
     > *"Important Security Alert: Suspicious App Detected"*
     > *"The below app has enhanced access that can be used by fraudsters to steal your money. Remove the app or disable its Accessibility permission to continue: CrispType"*
     > Buttons: `[Know More]` and `[Ok, I Understand]`
     - Clicking `[Know More]` opens Paytm's help page explaining why accessibility services are scrutinized.
     - Clicking `[Ok, I Understand]` allows the transaction to complete normally without uninstalling.
  5. **HDFC Bank Digital Rupee (CBDC App - Soft Warning on Launch):** Distinct from the main HDFC netbanking app. Shows a modal alert on open (identical template to BHIM, but includes Skip):
     > *"HDFC Bank Digital Rupee"*
     > *"Security Alert: Accessibility Permission detected!!!"*
     > *"HDFC Bank Digital Rupee App identified accessibility permission is enabled in your device. For security reasons, we recommend to disable it. For more details, contact customer care."*
     > Shows item: `[CrispType >]`
     > Buttons: `[Skip]` and `[Close App]`
     - Clicking `[Skip]` allows the user to proceed into the app normally without disabling anything.
- **Root Cause Analysis (Why Wispr Flow is NOT flagged by PayZapp/BHIM/Paytm/Digital Rupee):**
  1. **Package Installer Provenance (`installerPackageName`):**
     - Financial security SDKs (e.g. Promon SHIELD, AppSealing, ThreatMetrix, In-house Paytm fraud detection) query `PackageManager.getInstallSourceInfo(packageName)`.
     - When an app is installed from the Google Play Store, its installer package is `"com.android.vending"`. Most banking SDKs explicitly trust Google Play vetted apps or skip flagging them as "malicious sideloads".
     - When installed via ADB or direct APK package installer, `getInstallingPackageName()` is `null` or `"com.android.shell"`. Sideloaded apps requesting `BIND_ACCESSIBILITY_SERVICE` or overlay privileges are categorized as high-risk by Indian banking SDKs.
  2. **Accessibility Tool Classification (`isAccessibilityTool="true"`):**
     - Google Play allows designated accessibility tools with valid declared declarations in their Play Console Data Safety form.
     - While CrispType has `isAccessibilityTool="true"` in XML and Manifest, third-party sideloaded signatures cannot verify Play integrity.
  3. **Service Process Isolation (`android:process=":accessibility"`):**
     - Wispr Flow keeps its accessibility service isolated in a dedicated `:accessibility` process with distinct IPC interfaces (`IFlowAccessibilityService`).
- **Resolution Plan:**
  - Test install origin flag: `adb install -i com.android.vending -r app-release.apk` to verify if Paytm and PayZapp bypass the check when the installer tag is Google Play.
  - Separate `CrispAccessibilityService` into `android:process=":accessibility"`.
  - Ensure all non-essential accessibility capabilities (`canPerformGestures="false"`, `canRequestFilterKeyEvents="false"`, `canRequestTouchExploration="false"`) are strictly locked down.
  - Ensure `BankingAppDetector` immediately pauses/unregisters window inspection when any banking package (`com.hdfcbank.payzapp`, `net.one97.paytm`, etc.) is in the foreground.

### BUG-003: Overlay / Background Service Dies When Swiping App from Recents & After Reboot
- **Observed Behavior:** When CrispType is removed from Android Recents (task cleared), the floating bubble service stops and fails to appear over WhatsApp/Notebook. It also does not start automatically on phone reboot.
- **Why Wispr Flow Stays Alive (Reverse-Engineered Findings):**
  1. **Boot Completed Receiver:** Wispr Flow declares `RECEIVE_BOOT_COMPLETED` permission and `<receiver android:name="...BootCompletedReceiver">` listening for `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`.
  2. **Ignore Battery Optimizations:** Declares `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and prompts user to whitelist from battery optimization / OEM aggressive task killer.
  3. **WorkManager / JobService Keep-Alive:** Wispr Flow registers `FlowRecoveryJobService` (`JobService`) and `RescheduleReceiver` to revive any killed background services.
  4. **Isolated Accessibility Lifecycle:** In Android, `AccessibilityService` is bound and managed directly by the Android system framework (`system_server`). If the accessibility service runs in its own process (`process=":accessibility"`), clearing `MainActivity` from Recents only kills the UI process, leaving the accessibility service and overlay completely unaffected.
- **Target Actions:**
  - Add `RECEIVE_BOOT_COMPLETED` + `BootCompletedReceiver` to restart overlay on power-on / package update.
  - Split `CrispAccessibilityService` into `android:process=":accessibility"`.
  - Add `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` prompt in Settings.
- **Status:** ✅ **Core Logic & Persistence Implemented** (`BootCompletedReceiver`, `OverlayRecoveryJobService`, `:accessibility` process isolation + `AccessibilityBridgeService` IPC, `stopWithTask="false"` + `onTaskRemoved` respawn, permissions added in `AndroidManifest.xml`, `BackgroundPersistenceHelper` ready). Only the 1-tap Settings UI button for Battery Optimization remains for the UI pass.

---

## 2. Improvements & UI Refinements

### IMP-001: Deduplicate Settings & Theme Toggles across Drawer and Header
- **Context:** Currently, the Settings button and Dark/Light mode toggle appear redundantly in multiple places.
- **Requested Changes:**
  1. **Sidebar / Drawer:** Remove the `Settings` option from the bottom of the navigation drawer.
  2. **Settings Dialog:** Remove the dark theme toggle row inside `SettingsDialog` since the top-right header already has the primary sun/moon theme switch.
  3. **Header:** Keep the existing top-right corner icons (theme toggle + settings gear) intact.
- **Target Files:**
  - Android: `CrispScreens.kt` (`SettingsDialog`), `MainActivity.kt` (navigation drawer bottom item).
  - Desktop (if mirroring): `App.tsx` / `Sidebar.tsx`.
- **Status:** ✅ **Implemented on Android** — Removed duplicate drawer `Settings` and `SettingsDialog` dark theme toggle; added **"4. Allow Unrestricted Battery"** button in `SettingsDialog`.

### BUG-004: Long Dictation Structuring & Formatting Gaps vs Wispr Flow (Webinar Benchmark)
- **Observed Behavior:**
  - **No Paragraph Breaks:** Transcripts exceeding 150+ words output as one giant block of text, whereas Wispr Flow segments into clean, readable paragraphs separated by `\n\n`.
  - **False Start & Stutter Leakage:** Sentences with repeated speech (e.g., *"I'm gonna put both the I'm going to put both of them..."* and duplicate clause repetitions *"Okay, this was a prompt, right? I give exactly the same prompt. Okay, this was a prompt, right? I give exactly the same prompt."*) are retained verbatim by CrispType, while Wispr Flow cleans them completely.
  - **Tech / Name Acoustic Misrecognition:** Common AI tech terms and Indian names get misrecognized (e.g., *"Claude"* -> *"cloud"* / *"Claw"*, *"Vaibhav"* -> *"right WebHub"*, *"AI"* -> *"AR"*, *"Superintelligence"* -> *"Super intelligence"*).
  - **Quotation Capitalization:** Speech inside quotes begins lowercase (`"please remember this"` vs `"Please remember this."`).
- **Benchmark Reference Document:** `BENCHMARK_WISPR_VS_CRISPTYPE.md`
- **Target Actions:**
  1. Update `refiner.py` system prompt and post-processing to enforce paragraph breaks (`\n\n`) on topic shifts or every ~40-60 words in long utterances.
  2. Add n-gram repeated clause and false start removal in `clean_post_llm_text()`.
  3. Expand seeded tech terms (`Claude`, `Anthropic`, `Cursor`, `Superintelligence`) in default dictionary.
  4. Fix quotation capitalization logic.
  5. Strip conversational filler tics (*"And what?"*, *"But what?"*) and repair fragmented periods / double commas (`,,`).

### IMP-002: Overlay Waveform Responsiveness, Haptic Feedback & 5-Minute Session Auto-Cutoff
- **Observed Behavior:**
  1. **Unnatural RMS Waveform (`screen-20261128-104525.mp4`):** CrispType's 11-bar waveform uses `weights[idx % 8]` (causing asymmetric wrapping on bars 8–10) and low gain sensitivity, making bars look static compared to Wispr Flow's fluid syllable-reactive waveform.
  2. **Missing Haptic Vibration:** Wispr Flow triggers a subtle tactile vibration on start, cancel (`✕`), stop & send (`✓`), 4-minute warning, and 5-minute auto-cutoff.
  3. **Missing 4-Min Warning & 5-Min Auto-Cutoff:** At 4:00, warn user with 1 minute left + vibration; at 5:00, automatically stop, transcribe & auto-paste, vibrate, and show `"Session ended, 5-minute limit reached"` notification/pill cue.
- **Target Files (when ready to implement):** `DictationProtocol.kt`, `DictationEngine.kt`, `CrispOverlayService.kt`.

---

## 3. Pending Items / Backlog

*(New items will be added here as you continue testing)*
