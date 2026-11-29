# LOKA Lite

**A privacy-conscious, multilingual voice interface for operating everyday smartphone functions.**

Submitted for **Scaler × Wispr Flow Hackathon (Round 2: November 27–29, 2026)**  
**Theme:** Everyday Access — *Hands-free applications for older users and people with disabilities*

---

## Overview

Most smartphone interfaces require users to navigate nested menus, small buttons, and rigid application workflows. **LOKA Lite** is an **alternative, 100% voice-first interface to the smartphone**. Users speak naturally in **English**, **Hinglish**, **Kannada-English**, or a mix, and LOKA executes authorized device operations. Tap the greeting to choose a supported assistant language; English is selected by default.

### Key Differentiator: Natural Code-Mixed Mirroring
LOKA Lite detects the spoken language mix (`ENGLISH`, `HINGLISH`, or `KANNADA_ENGLISH`) and can use a saved language preference for assistant replies. The picker only offers languages supported across the configured Sarvam speech, chat, and voice APIs: English, Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil, and Telugu.

---

## Implemented Capabilities (Current Build)

| Capability | Example Voice Instruction | Actual Result |
| :--- | :--- | :--- |
| **Reminders** | *"Naale morning 10 gantege Mom ge call maadbeku, reminder haaku"* | Saves reminder in SQLite (`LokaDatabase`) and schedules a real notification via `AlarmManager` |
| **Notes** | *"Remember, buy milk and bread"* | Saves a persistent local note viewable in-app across restarts |
| **Dynamic App Control** | *"Open Camera"* / *"Open Play Store and search Hi"* | `DeviceCapabilityManager` and `AppInventoryScanner` discover visible installed apps and capabilities on the current phone; `CapabilityResolver` and `ExecutionCoordinator` select APIs, intents (`ACTION_SEARCH`, `geo:`, `MAIN`), or deep links (`market://search`, YouTube, Spotify, browsers, Amazon, Flipkart) and verify execution |
| **Goal-Oriented App Navigation** | *"Open Malwarebytes and click Scan Now"* / *"Find my battery usage"* | Under `PRIVATE_DEV`/`ENTERPRISE` policy with the user-enabled Accessibility Agent, rescans up to 120 sanitized controls for up to 24 steps, follows nested app screens dynamically, and leaves Send/Submit controls for the user (while blocking sensitive banking/UPI/password screens) |
| **WhatsApp Message Draft** | *"Open WhatsApp tell Amma hello"* | Looks up contact locally (`READ_CONTACTS`) and opens a `wa.me` pre-fill (user taps Send) |
| **Nearest Places (Maps)** | *"Nearest medical store"* | Opens Android Maps search (`geo:0,0?q=...`) |
| **Dynamic Q&A** | *"What is today's date and time?"* | Answers everyday questions naturally in the user's language mix (`sarvam-105b-conversations`) |
| **Compound Multi-Tasking** | *"Remember buy milk and remind me at 7 to call Mom"* | Splits and executes multiple local actions sequentially |
| **Live News** | *"What's happening in Bengaluru today?"* | Fetches up to ten stories through an isolated Google News RSS gateway, shows clickable image cards, and offers a popup for the full list |

---

## Hybrid Online / Offline Architecture & Privacy Disclosure

- **Online Voice & NLU (Stateless Loka AI):**
  - **STT:** `saaras:v4` (`mode="codemix"`) receives only an ephemeral 16 kHz WAV clip and uses the selected supported language, then deletes the clip immediately after transcription.
  - **NLU:** `sarvam-105b-conversations` receives only the single transcribed sentence and current date/time—never local notes, reminders, contacts, or conversation history—and returns a strictly allowlisted JSON intent + mirrored reply.
  - **TTS:** `bulbul:v3` speaks responses aloud in the selected supported language and deletes the temporary playback WAV immediately.
- **Offline / Fallback Mode (100% On-Device):**
  - Falls back to Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), the deterministic Kotlin regex engine (`LokaPipeline`), and Android `TextToSpeech`.
  - Saved notes, reminders, and scheduled alarms stay 100% on-device in SQLite.
- **User-Enabled App Navigation & On-Device Discovery:** `AppInventoryScanner` keeps the discovered app inventory strictly on-device (used locally by `IntentParser`, `AppCapabilityRegistry`, and `CapabilityResolver`). The optional LOKA Accessibility Agent reads at most 100 relevant visible control summaries (never password values), excludes likely email/phone/URL text, and sends only the sanitized snapshot to Sarvam during online planning. Credential assignments are redacted, screenshots are never sent, and banking, payment, credential prompt, permission controller, and installer screens are blocked. `BuildConfig.DISTRIBUTION_POLICY` separates private development builds (`PRIVATE_DEV`), Google Play builds (`PLAY_STORE`, which disables cross-app Accessibility automation), and `ENTERPRISE` builds.
- **Restricted News Gateway:** Live-news requests send only the sanitized `GetNews.query` to a fixed HTTPS Google News RSS endpoint. The gateway cannot access contacts, notes, reminders, conversation history, or arbitrary URLs. RSS XML is size-limited and parsed with DTD/external entities disabled; extracted headlines/summaries go directly to the UI/TTS and never return to NLU or action parsing. The optional Gateway Log shows the sanitized query and exact URL requested.

> [!IMPORTANT]
> **Transparency Note:** Online speech transcription, NLU, and TTS use Loka AI's HTTPS APIs (`api.sarvam.ai`). Do not claim speech processing is 100% local while online mode is active; local-only execution applies to storage, device actions, and the offline fallback path.

---

## Build & Run

- **Requirements:** **Android Studio** (or CLI) with **JDK 17**, **Gradle 8.9** (via `.\gradlew.bat`), and Android SDK Platform `35`.
- **API Key:** Create `.env` in the repo root (already in `.gitignore`) with:
  ```env
  SARVAM_API_KEY=your_key_here
  ```
  This key is embedded in the APK through `BuildConfig`; `.env` prevents committing it but does not protect it from APK extraction. Use only a restricted development key, and do not distribute builds containing a personal key.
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

- [ui.md](mdfiles/ui.md) — Visual system and reusable UI guidance for current and future screens.
- [architecture.md](mdfiles/architecture.md) — Current system architecture, Kotlin module map, `LokaIntent` schema, and privacy/security boundaries.
- [features.md](mdfiles/features.md) — Built and upcoming capabilities.
- [implementation.md](mdfiles/implementation.md) — Stage-gated build plan and verification status.
- [stage2_3_dynamic_nlu_fix.md](stage2_3_dynamic_nlu_fix.md) — NLU contract, privacy boundaries, and online/offline routing.
