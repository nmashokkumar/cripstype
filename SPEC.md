# CrispType — Project Specification & Progress Ledger

> Keep this file updated after every major feature so any new session immediately knows the exact system architecture, saved versions, verified checks, and pending work.

---

## 1. Architecture Overview

| Component | Stack | Location | Purpose |
| :--- | :--- | :--- | :--- |
| **Remote Inference Server** | Python FastAPI + Uvicorn + `sherpa-onnx` (`Parakeet-Unified-0.6B-int8` + `Silero VAD`) + native C++ `llama-server` (`Qwen2.5-3B-Instruct-Q4_K_M`) | Remote host (`ssh -p 2222 ibssh_gp3qradp26ttfzooc5bx7j53jm@ssh.instabox.sh`) `/data/workspace/server/` (`main.py`, `refiner.py`) | Real-time WebSocket 16kHz PCM streaming ASR (`ws/wss://.../api/v1/meetings/transcribe`), batch retranscribe (`POST /api/v1/transcribe`), and Layer 2 LLM cleanup. |
| **Linux Desktop App** | React 19 + TypeScript + Zustand + IndexedDB (`idb`) + Tauri v2 (Rust + pure GTK3 overlay/daemon) | `src/`, `src-tauri/` | System-wide shortcut daemon (`CrispType_1.0.0_amd64.deb`), Wayland AT-SPI active app detection, local 15-entry FIFO WAV history, 200-sample `dataset_samples.jsonl` logger. |
| **Android App** | Pure Kotlin + Jetpack Compose (`minSdk = 34`, `compileSdk/targetSdk = 36`, Android 14/15/16/17+) + `OkHttp` | `android-app/` | System-wide floating dictation pill (`app-release.apk`, 2.2 MB R8-shrunk & signed), Accessibility + InputMethod direct `commitText`, banking/UPI & password guard, 15-entry FIFO WAV history + retranscribe. |

**Active Public Server Endpoint:** `https://8000-agq75oq6i7eazd5pahfhehvvj4.instabox.tech`

---

## 2. Completed Work & Saved Git Versions (`main`)

| Commit | Scope | Summary of Implemented Changes |
| :--- | :--- | :--- |
| `5413e39` | Desktop | Pure-GTK3 daemon/overlay, GNOME shortcut conflict guard, improved Layer 2 prompt |
| `86669c0` | Desktop (pushed to `origin/main`) | Native history WAV audio + `rawText` persistence (`pending_history.jsonl`, `pending_audio/` -> IndexedDB `audioBase64`), window-focus refresh (`App.tsx`), 15-entry FIFO pruning (`db.ts`), removed overlay overlap during `retranscribeHistory`, Wayland AT-SPI2 app+title detection (`lib.rs`, `native_dictation.rs`, `appClassifier.ts`), synced `stylesByContext`, and local 200-sample `dataset_samples.jsonl` logging. |
| `8bc68a9` | Android Feature 1 | Created `android-app/` Gradle 9.1.0 + Kotlin/Compose skeleton tuned for 8 GB RAM (`-Xmx1536m`, `workers.max=2`), `DictationProtocol`, `AudioRecord` 16kHz PCM `OkHttp` WebSocket engine, and Setup screen. |
| `d823b4e` | Android Feature 2 | Targeted Android 14+ (`minSdk = 34`, `targetSdk = 36`), R8 shrinking, signed release keystore (`app/crisptype-release.jks`, gitignored), `BankingAppDetector` + password check, extended `SettingsStore` & `DictationProtocol` (WAV encoder, RMS waveform bars, Dictionary/Style support). |
| `6150e47` | Android Feature 3 | System-wide `CrispAccessibilityService` (`isAccessibilityTool="true"`, `TYPE_WINDOWS_CHANGED` only, `FLAG_INPUT_METHOD_EDITOR`, `canPerformGestures="false"`, no `QUERY_ALL_PACKAGES`), `InputMethod.onStartInput` + `commitText(text, 1, null)` with `ACTION_PASTE`/`ACTION_SET_TEXT` fallback, pre-attached `CrispOverlayService` `ComposeView` toggled via `StateFlow` (`CrispStateCoordinator`), draggable pill with live 8-bar waveform, auto-hiding in PayZapp/GPay/PhonePe/Paytm/banking & password fields. |
| `74a2d87` | Android Feature 4 | `HistoryStore` (15-entry FIFO + local `.wav` files in `filesDir/history_audio/`), `MediaPlayer` WAV playback, `View raw` speech toggle, `POST /api/v1/transcribe` Re-transcribe using active Style & Dictionary, plus **History**, **Dictionary**, **Style**, and **Setup** tabs in `MainActivity.kt`. |
| `bd70af6` | Android Feature 5 | Matched exact React/TypeScript CrispType UI (Obsidian dark + Warm Cream light theme, Drawer with full brand logo & mipmap launcher icon, 5 pages: **Dictation** w/ keycap + `.banner-dictation` + Test Input pad + grouped History, **Insights**, **Dictionary**, **Style**, **Diagnostics** + live `/health` check & WS trace, Settings dialog). Fixed floating overlay to show **only when soft keyboard is visible** (hidden on WhatsApp chat list/Launcher/Files/Banking/Passwords), replaced app-name pill with compact CrispType icon + `[✕ | waveform | ✓]` recording bar, and promoted FGS to `MICROPHONE` whenever mic permission is granted. |
| `e1899d6` | Android + Server Polish | Fixed edge-to-edge Android 15/16 status & nav bar overlap (`enableEdgeToEdge()`, `WindowInsets.safeDrawing`, `statusBarsPadding()`, dynamic status bar contrast). Fixed first 3–4 words cutoff by switching `AudioRecord` from `VOICE_RECOGNITION` to `AudioSource.MIC` (verified in `Wispr Flow.apk`) + buffering initial PCM frames in `preOpenQueue` until WebSocket `start` handshake sends. Fixed overlay shadow clipping with outer `10.dp` margin + crisp 42dp vector icon & 11-dot waveform pill + seeded default dictionary (`CrispType`, `Wispr Flow`, `Motorola Edge 50 Fusion`, `Antigravity`, `Google AI Studio`). On server (`main.py`, `refiner.py`): raised Silero VAD `min_silence_duration` to `0.85s`, added `repeat_penalty: 1.12`, removed `previous_context` duplication leakage, and deduplicated repeated consecutive clauses. |
| Feature 7 | Android Auto-Paste + Security Audit | Fixed silent `AccessibilityInputConnection.commitText()` no-op by verifying focused node text after 70ms and falling back automatically to DFS-located editable node cursor-splice `ACTION_SET_TEXT` and `ACTION_PASTE`. Added **Paste Method** toggle (`Direct Auto-Paste` vs `Clipboard Only`) in Settings. Fixed security findings: disabled ADB/cloud backup (`android:allowBackup="false"`), enforced HTTPS/WSS everywhere except localhost/loopback (`network_security_config.xml`), added strict URL scheme validation in `DictationProtocol`, and enforced live banking/password re-check right before insertion. |
| Feature 8 (`6c535ab`) | Android Auto-Paste GC Fix + Full Insights Parity | Fixed root cause of auto-paste failing across WhatsApp/Notebook: `CrispStateCoordinator` previously stored a `WeakReference` to an unreferenced lambda in `onServiceConnected()`, which ART garbage-collected almost immediately. Replaced with `CrispStateCoordinator.TextInserter` implemented directly by `CrispAccessibilityService`, moved `commitDictatedText` onto `Dispatchers.Main`, added `typeWindowStateChanged|typeViewFocused` events, and broadened `findEditableFocusedNode` (`rootInActiveWindow`, active/focused `TYPE_APPLICATION` windows, `EditText` class fallback). Upgraded `InsightsScreen` to full laptop parity: `Last 7 days`/`Last 30 days` toggle, 4 KPI cards (`Total words`, `Average speed` + typing multiplier, `Time saved`, `Fillers removed` + `Auto cleanup`), `Words per day` bar chart, `WPM trend` line+gradient chart, 35-day `Daily streak calendar` heatmap, and `Most-used apps` with `Customize app styles` link. |
| Feature 9 (`f05a4a2`) | Server Short-Utterance Fix + Android Background Persistence & OOP/IPC Architecture | **Server (`refiner.py` — BUG-001):** Added anti-refusal rules + 1-word example in `DEFAULT_CLEANUP_PROMPT`, deterministic 1–2 word fast path with `apply_short_dictionary_terms()` phonetic dictionary correction (e.g., `zapto` -> `Zepto`), tighter `max_tokens`, and post-LLM `is_llm_refusal()` detector. **Android (`BUG-003` + OOP/R8):** Added `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, and `VIBRATE`; isolated `CrispAccessibilityService` + new `AccessibilityBridgeService` into `android:process=":accessibility"` with `Messenger`/`Bundle` IPC (`AccessibilityIpcBridge.kt`); added `BootCompletedReceiver` (`BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`), `OverlayRecoveryJobService` (`JobScheduler` immediate `onTaskRemoved` respawn + 15-min persisted watchdog), `CrispServiceContracts.kt` (`TextInserter`, `SpeechCaptureController`, `FocusSnapshot`, `BackgroundPersistenceHelper`), offline pre-flight guard + WebSocket `pingInterval` + session race fix in `DictationEngine`, `FLAG_SECURE` package fallback + 32-depth DFS cap in `CrispAccessibilityService`, clamped/persisted overlay drag position (`SettingsStore.overlayX/Y`), and R8 class repackaging hardening (`proguard-rules.pro`). |
| Feature 10 | UI Deduplication (`IMP-001`) + Battery Optimization Prompt | Removed duplicate `Settings` entry from navigation drawer (`MainActivity.kt`) and duplicate `Dark Theme` toggle inside `SettingsDialog` (`CrispScreens.kt`), keeping the top-right header theme & settings icons. Wired **"4. Allow Unrestricted Battery"** button in `SettingsDialog` via `BackgroundPersistenceHelper.buildIgnoreBatteryOptimizationsIntent()`. |
| `0ff717d` | Desktop WebSocket Fix + 5-min Cutoff + Audio Sounds | **Root cause fixed:** Removed non-blocking TLS socket mode that caused I/O errors at ~30-40s (`tungstenite` with `native-tls` does not support non-blocking I/O — `WouldBlock` on `send()` crashed sessions). Added TCP keepalive (`SO_KEEPALIVE` + 10s/5s/3-retries via `socket2`) + WebSocket Ping every 15s to survive SSH-tunnel idle-TCP timeouts. Fixed error path: recorded PCM always saved to `pending_audio/` + `pending_history.jsonl` even on WebSocket failure (no dictation lost). 4-min warning (double-ding + overlay msg). 5-min auto-cutoff (triple-ding + overlay). `sound_toggle_on`, `sound_toggle_off`, `sound_warning`, `sound_auto_stop`, `sound_done` — pure Rust sine-wave PCM synthesis piped to `paplay`/`aplay`/`pw-play`, no external files. Server (`backend/app/main.py`): `asyncio.wait_for(receive, 360s)` so crashed clients are cleaned up. Added `socket2 = "0.5"` to `Cargo.toml`. Tracking: `WEBSOCKET_FIX.md`. |

### Remote Server Changes (Not in Local Git Repo)
- `/data/workspace/server/refiner.py`:
  - Tightened `DEFAULT_CLEANUP_PROMPT` (concise rules, zero sentence omission, explicit anti-refusal + 1-word example), enabled `cache_prompt: True`, `25.0s` `httpx.AsyncClient` timeout, `FILLER_REGEX` + stutter deduplication (`clean_post_llm_text`).
  - Added **Word-Retention Guard (`word_retention_guard`)**, **Fuzzy/Phonetic Dictionary Matching (`find_relevant_dictionary_terms`)** in user prompt (keeping static cached system prompt), **Spoken Formatting (`apply_spoken_formatting`)** for emails and CLI flags, **Short-Utterance Fast Path** (1–2 words + `apply_short_dictionary_terms`), and **Post-LLM Refusal Guard (`is_llm_refusal`)**.
- `/data/workspace/server/main.py`:
  - Added `import asyncio`, per-clause streaming background cleanup (`asyncio.to_thread` + `asyncio.create_task`), and cross-clause `previous_context` (`_recent_context`).

---

## 3. Latest Verified Build & Test Outputs

- **Desktop (`cripstype/`):**
  - `npm test`: **43/43 passed** (7 suites)
  - `cargo test`: **10/10 passed** (`crisptype_lib`) — verified after WebSocket fix commit `0ff717d`
  - Built package: `src-tauri/target/release/bundle/deb/CrispType_1.0.0_amd64.deb` (**6.7 MB**)
- **Android (`android-app/`):**
  - `./gradlew testDebugUnitTest assembleRelease --no-daemon`: **BUILD SUCCESSFUL**
  - `DictationProtocolTest`: **8/8 passed** (0 failures, 0 skipped)
  - `apksigner verify`: **verified** (`CN=CrispType` release cert)
  - Signed Release APK: `android-app/app/build/outputs/apk/release/app-release.apk` (**3.4 MB**)

---

## 4. Next / Pending Items

1. **Android UI Pass (`IMP-001` + Battery Optimization UI Button):**
   - Remove duplicate `Settings` entry from drawer in `MainActivity.kt` and duplicate dark-theme switch inside `SettingsDialog` in `CrispScreens.kt` (keep top-right header theme & settings icons).
   - Wire a button in `SettingsDialog` to `BackgroundPersistenceHelper.buildIgnoreBatteryOptimizationsIntent(context)` so users can grant "Unrestricted" battery in 1 tap.
2. **Physical Phone Testing (Android):**
   - Install `app-release.apk` via `adb install -r ...` (or `adb install -i com.android.vending -r ...` to test PayZapp/BHIM installer checks), test Recents swipe-away persistence, reboot auto-start, short 1-word dictation (`"Zepto"`), and banking app behavior.
2. **Optional Phase 2 (Desktop Sync):**
   - Sync custom `dictionary` into `~/.config/com.crisptype.app/settings.json` so background GTK shortcut dictations send `dictionary` in `native_dictation.rs` `build_start_handshake()` as well.
3. **Optional GitHub Push:**
   - Push `android-app/` + `SPEC.md` commits (`8bc68a9`..`HEAD`) to `origin/main` when requested.
