# LOKA Lite

**A privacy-conscious, multilingual voice interface for operating everyday smartphone functions.**

Submitted for **Scaler × Wispr Flow Hackathon (Round 2: November 27–29, 2026)**  
**Theme:** Everyday Access — *Hands-free applications for older users and people with disabilities*

---

## Overview

Most smartphone interfaces require users to navigate nested menus, small buttons, and rigid application workflows. **LOKA Lite** is an **alternative, 100% voice-first interface to the smartphone**. Users speak naturally in **English**, **Hinglish**, **Kannada-English**, or a mix, and LOKA executes authorized device operations and replies aloud in the user's mirrored language combination.

### Key Differentiator: Natural Code-Mixed Mirroring
Instead of forcing the user to pick a single language in settings, LOKA Lite automatically detects the spoken language mix (`ENGLISH`, `HINGLISH`, or `KANNADA_ENGLISH`) and mirrors it in both spoken replies and confirmations.

---

## Implemented Capabilities (Current Build)

| Capability | Example Voice Instruction | Actual Result |
| :--- | :--- | :--- |
| **Reminders** | *"Naale morning 10 gantege Mom ge call maadbeku, reminder haaku"* | Saves reminder in SQLite (`LokaDatabase`) and schedules a real notification via `AlarmManager` |
| **Notes** | *"Remember, buy milk and bread"* | Saves a persistent local note viewable in-app across restarts |
| **Dynamic App Control** | *"Open Camera"* / *"Open Play Store and search Hi"* | Dynamically launches installed apps; registered capabilities can also pass an action and query into the app |
| **WhatsApp Message Draft** | *"Open WhatsApp tell Amma hello"* | Looks up contact locally (`READ_CONTACTS`) and opens a `wa.me` pre-fill (user taps Send) |
| **Nearest Places (Maps)** | *"Nearest medical store"* | Opens Android Maps search (`geo:0,0?q=...`) |
| **Dynamic Q&A** | *"What is today's date and time?"* | Answers everyday questions naturally in the user's language mix (`sarvam-105b-conversations`) |
| **Compound Multi-Tasking** | *"Remember buy milk and remind me at 7 to call Mom"* | Splits and executes multiple local actions sequentially |
| **Live News** | *"What's happening in Bengaluru today?"* | Fetches a query-specific Google News RSS feed through an isolated gateway, reads up to three plain-text headlines, and logs the exact query/URL |

---

## Hybrid Online / Offline Architecture & Privacy Disclosure

- **Online Voice & NLU (Stateless Sarvam AI):**
  - **STT:** `saaras:v4` (`language_code="unknown"`, `mode="codemix"`) receives only an ephemeral 16 kHz WAV clip, which is deleted immediately after transcription.
  - **NLU:** `sarvam-105b-conversations` receives only the single transcribed sentence and current date/time—never local notes, reminders, contacts, or conversation history—and returns a strictly allowlisted JSON intent + mirrored reply.
  - **TTS:** `bulbul:v3` speaks responses aloud across Sarvam's supported Indian languages + English (matching STT's detected language) and deletes the temporary playback WAV immediately.
- **Offline / Fallback Mode (100% On-Device):**
  - Falls back to Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), the deterministic Kotlin regex engine (`LokaPipeline`), and Android `TextToSpeech`.
  - Saved notes, reminders, and scheduled alarms stay 100% on-device in SQLite.
- **Restricted News Gateway:** Live-news requests send only the sanitized `GetNews.query` to a fixed HTTPS Google News RSS endpoint. The gateway cannot access contacts, notes, reminders, conversation history, or arbitrary URLs. RSS XML is size-limited and parsed with DTD/external entities disabled; extracted headlines/summaries go directly to the UI/TTS and never return to NLU or action parsing. The optional Gateway Log shows the sanitized query and exact URL requested.

> [!IMPORTANT]
> **Transparency Note:** Online speech transcription, NLU, and TTS use Sarvam AI's HTTPS APIs (`api.sarvam.ai`). Do not claim speech processing is 100% local while online mode is active; local-only execution applies to storage, device actions, and the offline fallback path.

---

## Build & Run

- **Requirements:** **Android Studio** (or CLI) with **JDK 17**, **Gradle 8.9** (via `.\gradlew.bat`), and Android SDK Platform `35`.
- **API Key:** Create `.env` in the repo root (already in `.gitignore`) with:
  ```env
  SARVAM_API_KEY=your_key_here
  ```
- **Verify Unit Tests & Debug APK (PowerShell):**
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
  $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```
- **Install on Connected Android Device:**
  ```powershell
  .\gradlew.bat installDebug
  ```

---

## Documentation

- [ui.md](ui.md) — Visual system and reusable UI guidance for current and future screens.
- [architecture.md](mdfiles/architecture.md) — Current system architecture, Kotlin module map, `LokaIntent` schema, and privacy/security boundaries.
- [features.md](mdfiles/features.md) — Built and upcoming capabilities.
- [implementation.md](mdfiles/implementation.md) — Stage-gated build plan and verification status.
- [stage2_3_dynamic_nlu_fix.md](stage2_3_dynamic_nlu_fix.md) — NLU contract, privacy boundaries, and online/offline routing.
