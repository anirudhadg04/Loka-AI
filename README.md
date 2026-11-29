# Loka AI

**A privacy-conscious, multilingual voice interface for operating everyday smartphone functions.**

Submitted for **Scaler × Wispr Flow Hackathon (Round 2: November 27–29, 2026)**  
**Theme:** Everyday Access — *Hands-free applications for older users and people with disabilities*

---

## Overview

Most smartphone interfaces require users to navigate nested menus, small buttons, and rigid application workflows. **Loka AI** is an **alternative, 100% voice-first interface to the smartphone**. Users can speak in any of the 11 supported assistant languages, and LOKA executes authorized device operations. Tap the greeting to choose a supported assistant language; English is selected by default.

### Key Differentiator: Natural Code-Mixed Mirroring
The selected assistant language controls replies and speech output. The offline command grammar recognizes common note, reminder, app-launch, delete, news, Maps, and date/time requests in all 11 supported languages: English, Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil, and Telugu. Online Sarvam NLU handles broader natural-language requests; open-ended chat and live news/maps data still require a network connection. Offline speech recognition also depends on the corresponding language pack being available from Android's speech service.

---

## Implemented Capabilities (Current Build)

| Capability | Example Voice Instruction | Actual Result |
| :--- | :--- | :--- |
| **Reminders** | *"Naale morning 10 gantege Mom ge call maadbeku, reminder haaku"* | Saves reminder in SQLite (`LokaDatabase`) and schedules a real notification via `AlarmManager` |
| **Notes** | *"Remember, buy milk and bread"* | Saves a persistent local note viewable in-app across restarts |
| **Dynamic App Control** | *"Open Camera"* / *"Open Play Store and search Hi"* | `DeviceCapabilityManager` and `AppInventoryScanner` discover visible installed apps and capabilities on the current phone; `CapabilityResolver` and `ExecutionCoordinator` select APIs, intents (`ACTION_SEARCH`, `geo:`, `MAIN`), or deep links (`market://search`, YouTube, Spotify, browsers, Amazon, Flipkart) and verify execution |
| **Goal-Oriented App Navigation** | *"Open Malwarebytes and click Scan Now"* / *"Find my battery usage"* | Under `PRIVATE_DEV`/`ENTERPRISE` policy with the user-enabled Accessibility Agent, rescans up to 120 sanitized controls for up to 24 steps, follows nested app screens dynamically, and leaves Send/Submit controls for the user (while blocking sensitive banking/UPI/password screens) |
| **WhatsApp Message Draft** | *"Open WhatsApp tell Amma hello"* | Looks up contact locally (`READ_CONTACTS`) and opens a `wa.me` pre-fill (user taps Send) |
| **Nearby & Family Places (Maps)** | *"Nearest pediatrician for my baby"* / *"Find fun places to visit"* | Preserves the requested category and context in a user-initiated Google Maps search; no location or result is invented |
| **Snake Game** | *"I want to play"* | Opens the built-in Snake game with swipe and directional controls, score, and a locally saved personal best |
| **Dynamic Q&A** | *"What is today's date and time?"* | Answers everyday questions naturally in the user's language mix (`sarvam-105b-conversations`) |
| **Health Safety** | *"I can't breathe"* / *"Should I take this medicine?"* | A local safety gate bypasses AI for recognized emergency or health signals, gives no diagnosis or treatment advice, and offers a tap-to-open nearby hospital search in Google Maps for emergencies |
| **Compound Multi-Tasking** | *"Remember buy milk and remind me at 7 to call Mom"* | Splits and executes multiple local actions sequentially |
| **Live News** | *"What's happening in Bengaluru today?"* | Fetches up to ten stories through an isolated Google News RSS gateway, translates public headlines and summaries to the selected language, and shows clickable cards with publisher-icon fallbacks when RSS has no story thumbnail |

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
- **Restricted News Gateway:** Live-news requests send only the sanitized `GetNews.query` to a fixed HTTPS Google News RSS endpoint. The gateway cannot access contacts, notes, reminders, conversation history, or arbitrary URLs. RSS XML is size-limited and parsed with DTD/external entities disabled. When online, only public headlines and summaries are sent to Sarvam to translate into the selected language; publisher names, article URLs, and private app data are excluded. Translated story text is presentation-only and never returns to NLU or action parsing. If RSS omits a story thumbnail, the UI loads a publisher favicon through a fixed Google favicon endpoint. The optional Gateway Log shows the sanitized query and RSS URL requested.
- **Health Safety Gate:** A deterministic on-device phrase screen runs before voice NLU and typed Chat. Medical questions receive a fixed no-advice response; explicit provider searches open Maps listings without recommending or calling a provider. Educational questions about diseases or symptoms are not treated as emergencies by their wording alone. Recognized active emergency signals receive fixed emergency guidance and a user-tapped nearby-hospital Maps search. The gate bypasses Sarvam chat/NLU and cannot be changed by prompt text. It is not diagnostic or comprehensive. Online voice audio still follows the existing Sarvam speech-to-text path before local screening.

> [!IMPORTANT]
> **Transparency Note:** Online speech transcription, NLU, and TTS use Loka AI's HTTPS APIs (`api.sarvam.ai`). Do not claim speech processing is 100% local while online mode is active; local-only execution applies to storage, device actions, and the offline fallback path.

---

## Build & Run

### Docker Web App

The Docker web app presents the same Loka actions in a desktop layout and remains usable without a secret key. Start it from the repository root:

```sh
docker compose up --build
```

Open `http://localhost:3000`. Notes, reminders, and the main screen work without `.env`. Copy `.env.example` to `.env` and add a Sarvam key only to enable AI intent planning, browser-workflow planning, and voice transcription. Without a key, the app shows a key-needed message for those features and keeps the local notebook and basic actions available.

Browser voice capture records in the user's browser and sends the short audio clip to the Docker server for Saaras transcription. The browser permission is required; use `localhost` or HTTPS. The Sarvam REST speech endpoint accepts clips up to 30 seconds, and Loka stops recording at 28 seconds. Docker can open public web destinations in a new tab, but browser security prevents this web app from controlling arbitrary native desktop applications or clicking inside other websites.

The Docker browser workflow planner returns ordered steps and a user-clickable final destination. It does not execute purchases, posts, messages, or other final actions automatically.

### Android App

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
