# LOKA Lite — Architecture

This document reflects the **current implemented architecture** of **LOKA Lite** (Android Kotlin, `minSdk 26`, `targetSdk 35`).

---

## 1. System Architecture

```mermaid
flowchart TD
    User(["User (Voice: EN / Hinglish / KN-EN)"]) -->|Push-to-Talk| App["MainActivity.kt<br/>100% Voice-Only Accessibility UI"]

    App -->|Online| STT["SpeechToTextManager + WavAudioRecorder<br/>SarvamSpeechClient (saaras:v4, codemix)"]
    App -->|Offline Fallback| OfflineSTT["Android SpeechRecognizer<br/>(EXTRA_PREFER_OFFLINE)"]

    STT -->|Transcript + Lang Code| NLU["SarvamNluClient (sarvam-105b-conversations)<br/>Stateless JSON Intent + Mirrored Reply"]
    OfflineSTT -->|Transcript| LocalEngine["LokaPipeline (100% On-Device)<br/>LanguageMixDetector · RelativeTimeParser · IntentParser"]
    NLU -->|Fallback / Compound| LocalEngine

    NLU -->|Allowlisted local intent| Exec["LocalActionExecutor.kt<br/>Reminders · Notes · PackageManager · WhatsApp · Maps"]
    LocalEngine -->|Allowlisted local intent| Exec

    NLU -->|GetNews(query) only| News["RestrictedNewsGateway.kt<br/>Fixed HTTPS RSS endpoint · Sanitized query"]
    LocalEngine -->|GetNews(query) only| News
    News -->|Plain-text headlines and summaries only| VoiceOut

    Exec --> DB[("LokaDatabase.kt (SQLite)<br/>Notes & Reminders")]
    Exec --> Alarms["ReminderAlarmReceiver.kt<br/>AlarmManager Notifications"]

    NLU -->|Reply Text| VoiceOut["VoiceResponder.kt<br/>SarvamTtsClient (bulbul:v3) · Android TTS Fallback"]
    LocalEngine -->|Reply Text| VoiceOut
    VoiceOut --> User
```

*The Stage 5 `RestrictedNewsGateway` handles only `GetNews(query)` and passes extracted plain text to `VoiceResponder`.*

---

## 2. Module Map (`app/src/main/kotlin/org/loka/lite/`)

- **`MainActivity.kt`**: Accessibility-first Push-to-Talk UI, runtime permission flows (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `READ_CONTACTS`), connectivity tracking, sequential compound action execution, and saved-notes dialog.
- **`speech/`**:
  - `WavAudioRecorder.kt` — Captures 16 kHz mono 16-bit PCM WAV audio.
  - `SarvamSpeechClient.kt` — Stateless `POST https://api.sarvam.ai/speech-to-text` (`saaras:v4`, `language_code="unknown"`, `mode="codemix"`); deletes temp WAV immediately.
  - `SpeechToTextManager.kt` — Routes online voice to Sarvam STT and offline voice to Android `SpeechRecognizer`.
  - `SarvamTtsClient.kt` — Stateless `POST https://api.sarvam.ai/text-to-speech` (`bulbul:v3`, supporting Sarvam's Indian languages + English).
  - `VoiceResponder.kt` — Plays ephemeral Sarvam WAV responses via `MediaPlayer` with Android `TextToSpeech` fallback.
- **`nlu/` & `engine/`**:
  - `NluUnderstandingClient.kt` & `SarvamNluClient.kt` — Stateless `POST https://api.sarvam.ai/v1/chat/completions` (`sarvam-105b-conversations`) returning strictly validated JSON intents and mirrored replies.
  - `LokaModels.kt` — `LanguageMix` and `LokaIntent` sealed hierarchy.
  - `LanguageMixDetector.kt`, `RelativeTimeParser.kt`, `IntentParser.kt`, `ResponseFormatter.kt`, `LokaPipeline.kt` — 100% on-device deterministic NLU fallback and compound-command splitter.
- **`actions/`, `storage/`, `reminders/`**:
  - `LocalActionExecutor.kt` — Executes reminders, notes, dynamic `PackageManager` app launch (fuzzy + alias matching), `READ_CONTACTS` + `wa.me` WhatsApp pre-fill, and `geo:0,0?q=` Maps search.
  - `AppCapabilityRegistry.kt` — Maps supported app operations to documented app links/intents. Unknown apps do not get arbitrary screen automation.
  - `LokaDatabase.kt` — Local SQLite storage (`NoteEntity`, `ReminderEntity`).
  - `ReminderAlarmReceiver.kt` — `BroadcastReceiver` firing local reminder notifications.
- **`news/`**:
  - `RestrictedNewsGateway.kt` — Accepts only a query string, sanitizes it, and constructs a request to the fixed `https://news.google.com/rss/search` endpoint. It has no reference to private app storage or other device data, does not follow redirects, caps feed size, and disables DTD/external-entity processing. It extracts plain-text headline/summary pairs and returns the exact query and URL for the Gateway Log.
- **News response boundary:** `MainActivity` sends `GetNews.query` to the gateway on a background executor. It sends only extracted plain text to the response/TTS path. RSS content is never fed to `SarvamNluClient`, `IntentParser`, or `LocalActionExecutor`.

---

## 3. Constrained Intent Schema (`LokaModels.kt`)

```kotlin
enum class LanguageMix(val displayName: String) {
    ENGLISH("English"),
    HINGLISH("Hinglish"),
    KANNADA_ENGLISH("Kannada-English")
}

sealed class LokaIntent {
    data class CreateReminder(val title: String, val triggerAtMillis: Long) : LokaIntent()
    data class SaveNote(val content: String) : LokaIntent()
    data class OpenApp(val appQuery: String) : LokaIntent()
    data class SearchInApp(val appQuery: String, val query: String) : LokaIntent()
    data class SendWhatsAppMessage(val contactQuery: String, val message: String) : LokaIntent()
    data class GetNews(val query: String) : LokaIntent()
    data class OpenMaps(val query: String) : LokaIntent()
    data class DirectAnswer(val reply: String) : LokaIntent()
    data class Clarify(val promptInUserMix: String) : LokaIntent()
    data class Unknown(val fallbackMessage: String) : LokaIntent()
}
```

---

## 4. Privacy & Security Guardrails

| Risk / Threat | Current Mitigation |
| :--- | :--- |
| **Private memory leaked to cloud** | `SarvamSpeechClient` and `SarvamNluClient` are stateless; `LokaDatabase` notes, reminders, and `ContactsContract` numbers never leave the device. |
| **Ephemeral audio files** | Temporary `.wav` clips for both STT and TTS are deleted immediately after upload/playback. |
| **Unauthorized device actions** | No root, no shell execution, no `AccessibilityService`; Kotlin strictly executes only allowlisted `LokaIntent` variants. |
| **Auto-sending messages** | WhatsApp opens `wa.me` pre-fill only; user always reviews and taps Send. |
| **API key exposure** | `SARVAM_API_KEY` is read from gitignored `.env` into `BuildConfig` at build time. |
| **News request privacy / SSRF** | `RestrictedNewsGateway` takes only a sanitized query and builds a URL on one fixed HTTPS host/path. Redirects are disabled; no user-supplied URL or private local data can be sent. Gateway Log exposes the exact query and URL. |
