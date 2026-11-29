# Loka AI

**A privacy-conscious, multilingual voice interface for operating everyday smartphone functions.**

Submitted for **Scaler × Wispr Flow Hackathon (Round 2: November 27–29, 2026)**  
**Theme:** Everyday Access — *Hands-free applications for older users and people with disabilities*

---

## Overview

Most smartphone interfaces require users to navigate nested menus, small buttons, and rigid application workflows. **Loka AI** (`org.loka.lite`) is an **alternative, voice-first Android interface** supporting **11 languages** (English, Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil, and Telugu). Tap the greeting on the home screen to switch languages; English is selected by default.

### Key Differentiator: Natural Code-Mixed Mirroring
The selected assistant language controls replies and speech output. The offline command grammar recognizes common note, reminder, app-launch, delete, news, Maps, and date/time requests in all 11 supported languages. Online Sarvam NLU handles broader natural-language requests; open-ended chat and live news/maps data require a network connection, and offline speech recognition depends on the corresponding language pack in Android's speech service.

---

## Quick Start (Docker)

```sh
docker compose up --build
```

Open **http://localhost:3000**. No `.env` file or API key is needed.

The container runs the **Loka AI web preview**: a small Kotlin/JVM server ([`server/`](server)) that compiles the Android app's own engine directly from `app/src/main/kotlin` (intent parser, language normalizer, medical safety gate, reply strings for all 11 languages, restricted news gateway, Sarvam client) and serves the phone's main screen in the browser. Nothing is re-implemented: a command typed on the page goes through the same `DynamicNluRouter` → `LokaPipeline` → `ResponseFormatter` path as on the phone.

| On the page | How it works in Docker |
| :--- | :--- |
| Notes, reminders, delete with yes/no confirmation | Stored in the `loka-data` Docker volume (the phone uses SQLite) |
| Date/time, clarifying questions, compound commands, 11 languages | The app's on-device engine |
| Health safety gate | The app's `MedicalSafetyAnalyzer`, with a Google Maps hospital link |
| Live news | The app's `RestrictedNewsGateway` (Google News RSS) |
| Maps, WhatsApp draft, in-app search | Opened as web links |
| Launching installed apps, Accessibility agent | Shown as what the phone would do; these need an Android device |
| Voice input and spoken replies | Browser speech recognition/synthesis (Chrome or Edge), like the app's offline Android fallback |
| Snake game | Built in |
| **Download APK** button | Serves `releases/loka-ai-v1.0.apk` |

**Optional key:** copy `.env.example` to `.env` and set `SARVAM_API_KEY` to turn on online NLU, the Chat tab, and news translation. Without it, those features show *"API key not configured. Please add your key to enable this feature."* and everything else keeps working. Keys are passed to the container at runtime only and are never baked into the image.

**Config:** the server listens on `0.0.0.0:3000` inside the container; set `PORT` in `.env` to change the host port. `GET /healthz` is used for the container health check.

---

## Download & Install (Android APK)

> [!NOTE]
> The prebuilt release APK is compiled **without** any embedded `SARVAM_API_KEY`, so it runs immediately in **on-device / offline mode** with zero API keys. To use online Sarvam speech/NLU/TTS, build from source with your own `.env` key (see [Build & Run](#build--run)).

### 1. Download the APK
- **Direct APK:** [releases/loka-ai-v1.0.apk](releases/loka-ai-v1.0.apk) (`Android 8.0+` / `minSdk 26`, `targetSdk 35`)

### 2. Install on Your Android Phone
1. Download `loka-ai-v1.0.apk` onto your Android device (or transfer it via USB/ADB).
2. Tap the `.apk` file in your **Files** or **Downloads** app.
3. If prompted, tap **Settings** → enable **Allow from this source** for your browser or file manager, then tap **Install**.
4. Open **Loka AI** from your app drawer.

*(Alternative via USB with ADB:)*
```powershell
adb install -r releases/loka-ai-v1.0.apk
```

---

## Required & Optional Android Setup

### 1. Standard Permissions (Prompted In-App)
| Permission | Purpose | Required? |
| :--- | :--- | :--- |
| **Microphone** (`RECORD_AUDIO`) | Voice commands and speech recognition | Yes (for voice; text input works without it) |
| **Notifications** (`POST_NOTIFICATIONS`) | Firing scheduled reminder alerts on Android 13+ | Recommended for reminders |
| **Contacts** (`READ_CONTACTS`) | Local contact lookup for WhatsApp drafts (*"Open WhatsApp tell Amma hello"*) | Optional |

### 2. Enable Accessibility Agent (For Cross-App Navigation)
Loka AI includes an optional **Loka AI Accessibility Agent** (`LokaAccessibilityService`) for goal-oriented app navigation (e.g., *"Open Malwarebytes and click Scan Now"* or *"Find my battery usage"*).

1. Open **Settings** → **Accessibility** → **Downloaded apps** (or **Installed services**).
2. Tap **Loka AI Accessibility Agent**.
3. Turn **Use Loka AI Accessibility Agent** **ON** and accept the disclosure prompt.

> [!TIP]
> **Android 13 / 14 / 15 Sideloaded APK Note:** If Android shows *"Restricted setting — For your security, this setting is currently unavailable"* when toggling Accessibility:
> 1. Open **Settings** → **Apps** → **See all apps** → **Loka AI**.
> 2. Tap the **⋮** (three-dot menu) in the top-right corner → **Allow restricted settings**.
> 3. Return to **Settings** → **Accessibility** → **Loka AI Accessibility Agent** and turn it **ON**.

**Built-in Accessibility Guardrails:**
- Password fields are never read, and screenshots are never sent.
- Banking, UPI/payment, credential prompt, permission controller, and app installer screens are blocked.
- Final **Send / Submit** controls are left for the user to confirm manually.

---

## Implemented Capabilities

| Capability | Example Voice Instruction | Actual Result |
| :--- | :--- | :--- |
| **Reminders** | *"Naale morning 10 gantege Mom ge call maadbeku, reminder haaku"* | Saves reminder in SQLite (`LokaDatabase`) and schedules a real notification via `AlarmManager` |
| **Notes** | *"Remember, buy milk and bread"* | Saves a persistent local note viewable in-app across restarts |
| **Dynamic App Control** | *"Open Camera"* / *"Open Play Store and search Hi"* | `DeviceCapabilityManager` and `AppInventoryScanner` discover visible installed apps and capabilities; `CapabilityResolver` and `ExecutionCoordinator` select APIs, intents (`ACTION_SEARCH`, `geo:`, `MAIN`), or deep links (`market://search`, YouTube, Spotify, browsers, Amazon, Flipkart) and verify execution |
| **Goal-Oriented App Navigation** | *"Open Malwarebytes and click Scan Now"* / *"Find my battery usage"* | Under `PRIVATE_DEV`/`ENTERPRISE` policy with the user-enabled Accessibility Agent, rescans up to 120 sanitized controls for up to 24 steps, follows nested app screens dynamically, and leaves Send/Submit controls for the user |
| **WhatsApp Message Draft** | *"Open WhatsApp tell Amma hello"* | Looks up contact locally (`READ_CONTACTS`) and opens a `wa.me` pre-fill (user taps Send) |
| **Nearby & Family Places (Maps)** | *"Nearest pediatrician for my baby"* / *"Find fun places to visit"* | Preserves the requested category and context in a user-initiated Google Maps search; no location or result is invented |
| **Snake Game** | *"I want to play"* | Opens the built-in Snake game with swipe and directional controls, score, and a locally saved personal best |
| **Dynamic Q&A** | *"What is today's date and time?"* | Answers everyday questions naturally in the user's language mix (`sarvam-105b-conversations`) |
| **Health Safety** | *"I can't breathe"* / *"Should I take this medicine?"* | Deterministic local safety gate bypasses AI for recognized emergency or medical-advice signals and offers a tap-to-open nearby hospital search in Google Maps |
| **Compound Multi-Tasking** | *"Remember buy milk and remind me at 7 to call Mom"* | Splits and executes multiple local actions sequentially |
| **Live News** | *"What's happening in Bengaluru today?"* | Fetches up to ten stories through an isolated Google News RSS gateway, translates public headlines and summaries to the selected language, and shows clickable cards |

---

## Hybrid Online / Offline Architecture & Privacy Disclosure

- **Online Voice & NLU (Stateless Loka AI):**
  - **STT:** `saaras:v4` (`mode="codemix"`) receives only an ephemeral 16 kHz WAV clip and deletes it immediately after transcription.
  - **NLU:** `sarvam-105b-conversations` receives only the single transcribed sentence and current date/time—never local notes, reminders, contacts, or conversation history—and returns an allowlisted JSON intent + mirrored reply.
  - **TTS:** `bulbul:v3` speaks responses aloud in the selected supported language and deletes the temporary playback WAV immediately.
- **Offline / Fallback Mode (100% On-Device):**
  - Used automatically when no Sarvam key is configured, the phone is offline, or a Sarvam request fails.
  - Falls back to Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), the deterministic Kotlin engine (`LokaPipeline`), and Android `TextToSpeech`.
  - Saved notes, reminders, and scheduled alarms stay 100% on-device in SQLite.
- **Restricted News Gateway:** Sends only the sanitized `GetNews.query` to Google News RSS (`news.google.com/rss/search`), with size-limited XML parsing and DTD/external entities disabled.
- **Health Safety Gate:** Runs deterministically on-device before NLU and typed Chat; cannot be overridden by prompt text.

> [!IMPORTANT]
> **Transparency Note:** Online speech transcription, NLU, and TTS use `api.sarvam.ai`. Local-only execution applies to storage, device actions, and the offline fallback path.

---

## Build & Run

### Option A: Build from Source (Android Studio / Gradle)
- **Requirements:** **Android Studio** (or CLI) with **JDK 17**, **Gradle 8.9** (`.\gradlew.bat`), and Android SDK Platform `35`.
- **Optional API Key:** Copy `.env.example` to `.env` in the repo root (already in `.gitignore`) and set `SARVAM_API_KEY=your_key_here`. Without `.env`, the app builds and runs in offline mode.
- **Run Unit Tests & Build Debug APK (PowerShell):**
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
  $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```
- **Install on Connected Android Device:**
  ```powershell
  .\gradlew.bat installDebug
  ```

### Option B: Web Preview (Docker)
See [Quick Start](#quick-start-docker): `docker compose up --build`, then open `http://localhost:3000`. It works on Windows, macOS, and Linux and needs no Android SDK, emulator, or KVM.

To run the web preview without Docker (JDK 17):
```powershell
.\gradlew.bat -p server test installDist
.\server\build\install\loka-web\bin\loka-web.bat   # http://localhost:3000
```

---

## Documentation

- [ui.md](mdfiles/ui.md) — Visual system and reusable UI guidance.
- [architecture.md](mdfiles/architecture.md) — System architecture, Kotlin module map, `LokaIntent` schema, and privacy/security boundaries.
- [features.md](mdfiles/features.md) — Built and upcoming capabilities.
- [implementation.md](mdfiles/implementation.md) — Stage-gated build plan and verification status.
- [stage2_3_dynamic_nlu_fix.md](stage2_3_dynamic_nlu_fix.md) — NLU contract, privacy boundaries, and online/offline routing.
