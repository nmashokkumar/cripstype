<div align="center">

<img src="https://github.com/nmashokkumar/cripstype/blob/391e60a183d3b8713b80f0aa685edf2f906916e3/public/assets/crisptype-logo-full.png" alt="CrispType Logo" width="220" />

# CrispType

**Lightweight, privacy-first, context-aware voice dictation across Linux Desktop and Android.**

![Status: Personal Project](https://img.shields.io/badge/Status-Personal%20Project-orange)
![Desktop: Tauri v2 + React 19](https://img.shields.io/badge/Desktop-Tauri%20v2%20%7C%20React%2019-blue)
![Android: Kotlin + Jetpack Compose](https://img.shields.io/badge/Android-Kotlin%20%7C%20Compose-3DDC84)
![Backend: FastAPI + ONNX](https://img.shields.io/badge/Backend-FastAPI%20%7C%20ONNX-009688)

</div>

> [!NOTE]
> CrispType is currently a **personal project under active development** and is not yet open-sourced or distributed publicly. This README documents the architecture, engineering design, and current progress.

---

## Overview

Most voice dictation tools load multi-gigabyte speech and language models directly onto your laptop or phone, draining battery and memory. **CrispType splits the workload**:

- **Thin clients** stay fast and lightweight in the background on Linux and Android.
- **A private self-hosted inference backend** handles voice activity detection, streaming speech-to-text, and LLM cleanup.

Press a hotkey on desktop or tap the floating pill on Android to dictate directly into any app with context-aware formatting, personal dictionary matching, and local dictation history.

---

## Architecture

```text
┌─────────────────────────────────────────────────────────────────────────┐
│  Clients (Linux Desktop & Android)                                      │
│  16 kHz Int16 PCM streaming · Local WAV history · Dictionary & Styles   │
│                                                                         │
│  • Linux:   Tauri v2 (Rust + pure GTK3 overlay/daemon) + React 19 / TS  │
│  • Android: Kotlin + Jetpack Compose + isolated :accessibility IPC      │
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │ Encrypted WebSocket / HTTPS
                                    │ (Auth via header/handshake only)
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│  Private Self-Hosted Backend (FastAPI + Uvicorn)                        │
│                                                                         │
│  [Auth] ─► [Silero VAD] ─► [Streaming ASR (Parakeet / Whisper)]         │
│                                      │                                  │
│                                      ▼                                  │
│            [Layer 2 LLM Cleanup (<transcript> prompt isolation)]        │
│                                      │                                  │
│            In-memory processing ─► Cleaned text returned to client      │
└─────────────────────────────────────────────────────────────────────────┘
```

### Core Components

| Component | Stack | Role |
| :--- | :--- | :--- |
| **Linux Desktop App** | React 19, TypeScript, Zustand, IndexedDB (`idb`), Tauri v2 (Rust + GTK3) | Global shortcut daemon, floating recording overlay, Wayland (AT-SPI2) / X11 active-app context detection, audio feedback cues, and local FIFO history. |
| **Android App** | Kotlin, Jetpack Compose (`minSdk 34`, `targetSdk 36`), `OkHttp`, R8 | Keyboard-aware floating dictation pill, live waveform, direct auto-paste via Accessibility IPC with clipboard fallback, snooze gestures, and full Insights/Dictionary/Style UI. |
| **Inference Backend** | Python FastAPI, Uvicorn, Silero VAD (C++17 / ONNX), `sherpa-onnx` / Faster-Whisper, local LLM (`Qwen2.5` / `Llama`) | Real-time WebSocket PCM transcription, batch re-transcription, and Layer 2 cleanup with zero persistent audio retention. |

---

## Key Features

### Cross-Platform Dictation
- **Two-stage AI pipeline:** Silero VAD removes silence and background noise; streaming ASR transcribes speech; Layer 2 LLM removes filler words (`um`, `uh`, `you know`), resolves self-corrections, applies custom dictionary terms, and adapts tone to the active app.
- **Short-utterance fast path:** Deterministic handling and phonetic dictionary correction for 1–2 word dictations without unnecessary LLM latency or refusals.
- **Spoken formatting & word-retention guard:** Cleans up spoken emails and CLI flags while protecting against accidental sentence or word drops.
- **Resilient streaming sessions:** Pre-open audio buffering prevents clipped opening words; TCP keepalives and periodic WebSocket pings prevent idle disconnects; 4-minute warning and 5-minute auto-cutoff with audio/haptic feedback.
- **Productivity Insights:** Tracks words dictated, average speed vs. a typing baseline, estimated time saved, filler words removed, daily streaks, and most-used apps.

### Linux Desktop (`src/`, `src-tauri/`)
- Pure GTK3 system tray daemon and always-on-top overlay with GNOME shortcut conflict guard.
- Pure Rust sine-wave audio feedback tones (no external audio assets required).
- Wayland AT-SPI2 active window detection with graceful clipboard fallback when synthetic paste is restricted.
- Local 15-entry FIFO WAV audio history (`pending_audio/` + IndexedDB) so failed network calls never lose a dictation.

### Android (`android-app/`)
- Floating pill appears **only when the soft keyboard is visible** and stays hidden on launchers, chat lists, and sensitive screens.
- Live RMS waveform, haptic feedback, **10-minute drag-to-snooze**, **shake-to-unsnooze**, and 1-tap notification restore.
- Isolated `:accessibility` service process communicating via `Messenger` / `Bundle` IPC with automatic recovery after task removal or device reboot.
- Toggleable **Direct Auto-Paste** (with `ACTION_SET_TEXT` / `ACTION_PASTE` fallback) and **Clipboard Only** modes.
- Full dark/light themed UI matching the desktop client: Dictation, Insights (7/30-day charts & streak heatmap), Dictionary, Style, and Diagnostics.

---

## Privacy & Security Design

> [!IMPORTANT]
> Dictation involves sensitive personal text and audio. CrispType is designed around strict minimization and isolation:

- **Zero audio retention:** Audio frames are processed in memory and cleared immediately after transcription. Uploaded containers are cleaned up in `finally` blocks.
- **No transcript logging:** Production server paths do not log raw or cleaned dictation text.
- **Prompt-injection isolation:** Raw transcripts are wrapped inside `<transcript>...</transcript>` delimiters so dictated phrases cannot override cleanup instructions.
- **No credentials in URLs:** Clients authenticate via request headers or WebSocket handshake frames — never query strings.
- **Sensitive app blocking (Android):** Automatically hides the overlay and blocks dictation on banking/UPI apps, password inputs, and any `FLAG_SECURE` window. Android backups are disabled (`android:allowBackup="false"`), and cleartext traffic is blocked outside loopback.
- **Local-first storage:** History audio, custom dictionary entries, and preferences stay on the user's device.

---

## Repository Layout

```text
.
├── src/                  # React 19 + TypeScript desktop UI, state, & services
├── src-tauri/            # Tauri v2 Rust backend, GTK3 daemon/overlay, audio & WS client
├── android-app/          # Native Kotlin + Jetpack Compose Android app
├── backend/              # FastAPI inference server, C++17 Silero VAD bridge, LLM refiner
├── server/               # Local Node/Express development server & tests
└── public/               # Static assets & app branding
```

---

## Local Development

> [!TIP]
> Configure your own private environment variables locally (for example via `.env` files). Never commit API keys, server endpoints, SSH details, or signing keystores.

### Desktop Web UI & Checks
```bash
npm install
npm run dev       # Start local development server
npm run lint      # TypeScript type check
npm test          # Run unit test suites
npm run build     # Build production frontend bundle
```

### Linux Desktop Package (Tauri v2)
```bash
npx @tauri-apps/cli@^2 build --bundles deb,appimage
```

### Android Release Build
```bash
cd android-app
./gradlew testDebugUnitTest assembleRelease
```

### Backend Server
```bash
cd backend
cp .env.example .env
# Edit .env locally with your own private settings
```

---

## Status & Verification

Recent test results recorded during personal development:

- **Desktop unit tests (`npm test`):** 43 / 43 passing
- **Rust core tests (`cargo test`):** 10 / 10 passing
- **Android unit tests (`DictationProtocolTest`):** 8 / 8 passing

### Upcoming Work
- [ ] Sync custom dictionary entries into the background Linux GTK shortcut daemon
- [ ] Continued real-device tuning for Android battery persistence and sensitive-app edge cases
- [ ] Polish self-hosting setup and documentation before considering any future public release
