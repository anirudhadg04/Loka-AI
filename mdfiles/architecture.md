# Loka AI — Architecture

This document reflects the **current implemented architecture** of **Loka AI** (Android Kotlin, `minSdk 26`, `targetSdk 35`).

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

    NLU -->|Allowlisted local intent| Coord["ExecutionCoordinator.kt<br/>CapabilityResolver · ExecutionStrategySelector · ExecutionVerifier"]
    LocalEngine -->|Allowlisted local intent| Coord
    Dev["DeviceCapabilityManager.kt<br/>AppInventoryScanner · PermissionStateManager · DeviceProfile"] --> Coord
    Dev -->|Installed app hints (local only)| LocalEngine

    Coord -->|INTEGRATION_API| Integ["IntegrationExecutionAdapter"]
    Coord -->|ANDROID_INTENT| IntAd["IntentExecutionAdapter"]
    Coord -->|DEEP_LINK| DeepAd["DeepLinkExecutionAdapter"]
    Coord -->|BOUNDED_ACCESSIBILITY| A11yAd["AccessibilityExecutionAdapter + LokaAccessibilityService"]
    Integ --> Exec["LocalActionExecutor.kt<br/>Reminders · Notes · PackageManager · WhatsApp · Maps"]
    IntAd --> Exec
    DeepAd --> Exec

    NLU -->|GetNews(query) only| News["RestrictedNewsGateway.kt<br/>Fixed HTTPS RSS endpoint · Sanitized query"]
    LocalEngine -->|GetNews(query) only| News
    News -->|Headline, summary, publisher text| VoiceOut
    News -->|Optional HTTPS thumbnails| UI

    Exec --> DB[("LokaDatabase.kt (SQLite)<br/>Notes & Reminders")]
    Exec --> Alarms["ReminderAlarmReceiver.kt<br/>AlarmManager Notifications"]

    NLU -->|Reply Text| VoiceOut["VoiceResponder.kt<br/>SarvamTtsClient (bulbul:v3) · Android TTS Fallback"]
    LocalEngine -->|Reply Text| VoiceOut
    VoiceOut --> User
```

*The Stage 5 `RestrictedNewsGateway` handles only `GetNews(query)`, passes story text to `VoiceResponder`, and supplies optional HTTPS thumbnails for the in-app news rows.*

---

## 2. Module Map (`app/src/main/kotlin/org/loka/lite/`)

- **`MainActivity.kt`**: Voice-first Push-to-Talk UI, runtime permission flows (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `READ_CONTACTS`), connectivity tracking, sequential action execution, user confirmation, local game-command routing, and orchestration of bounded UI automation.
- **`SnakeGameActivity.kt`**: Internal Canvas-based Snake game with swipe/directional controls, live score, and a personal-best value persisted in local preferences.
- **`speech/`**:
  - `WavAudioRecorder.kt` — Captures 16 kHz mono 16-bit PCM WAV audio.
  - `AssistantLanguage.kt` — Shared supported language-code list for Sarvam speech, chat, and voice models; English is the default.
  - `SarvamSpeechClient.kt` — Stateless `POST https://api.sarvam.ai/speech-to-text` (`saaras:v4`, selected language or `language_code="unknown"`, `mode="codemix"`); deletes temp WAV immediately.
  - `SpeechToTextManager.kt` — Routes online voice to Sarvam STT and offline voice to Android `SpeechRecognizer`.
  - `SarvamTtsClient.kt` — Stateless `POST https://api.sarvam.ai/text-to-speech` (`bulbul:v3`, supporting Sarvam's Indian languages + English).
  - `VoiceResponder.kt` — Plays ephemeral Sarvam WAV responses via `MediaPlayer` with Android `TextToSpeech` fallback.
- **`nlu/` & `engine/`**:
  - `NluUnderstandingClient.kt` & `SarvamNluClient.kt` — Stateless `POST https://api.sarvam.ai/v1/chat/completions` (`sarvam-105b-conversations`) returning strictly validated JSON intents and replies in the saved assistant language preference.
  - `MedicalSafetyAnalyzer.kt` — Deterministic local phrase screening before remote NLU; recognized health and emergency messages are converted to fixed safe replies without sending their transcripts to chat/NLU.
  - `LokaModels.kt` — `LanguageMix` and `LokaIntent` sealed hierarchy.
  - `LanguageMixDetector.kt`, `RelativeTimeParser.kt`, `IntentParser.kt`, `ResponseFormatter.kt`, `LokaPipeline.kt` — 100% on-device deterministic NLU fallback and compound-command splitter.
- **`device/`**:
  - `DeviceProfile.kt` — Models OS version, distribution policy (`PRIVATE_DEV`, `PLAY_STORE`, `ENTERPRISE`), permissions, available execution methods, and discovered launchable apps.
  - `AppInventoryScanner.kt` — Discovers visible launchable apps and public intent/URI support via `<queries>` and `PackageManager`.
  - `PermissionStateManager.kt` — Tracks runtime and OS authorization states without requesting excessive permissions.
  - `DeviceCapabilityManager.kt` — Builds and maintains the current device capability profile.
- **`actions/`, `execution/`, `storage/`, `reminders/`**:
  - `AppCapabilityRegistry.kt` — Registers curated capabilities and dynamically infers capabilities (`app.launch`, `dynamic.search`, `browser.web_search`, `maps.search_location`, `ui.operate_controls`) from the device's installed apps.
  - `CapabilityResolver.kt` — Distinguishes installed, known, available, authorized, and executable capabilities and detects missing prerequisite integrations.
  - `ExecutionCoordinator.kt`, `ExecutionStrategySelector.kt`, `ExecutionVerifier.kt`, `ExecutionEvidence.kt`, and execution adapters (`IntegrationExecutionAdapter.kt`, `IntentExecutionAdapter.kt`, `DeepLinkExecutionAdapter.kt`, `AccessibilityExecutionAdapter.kt`) — Select `INTEGRATION_API > ANDROID_INTENT > DEEP_LINK > BOUNDED_ACCESSIBILITY` and verify postconditions before reporting success.
  - `LocalActionExecutor.kt` — Executes reminders, notes, dynamic `PackageManager` app launch, `READ_CONTACTS` + `wa.me` WhatsApp pre-fill, and `geo:0,0?q=` Maps search.
- **Dynamic Maps routing:** Local nearby-place requests preserve the user's category and qualifiers; online NLU is also instructed not to invent location details. Maps performs the search and provides listing details/photos.
- `LokaAccessibilityService.kt` + `UiAutomationModels.kt` — Optional user-enabled, bounded UI observation/action layer. It rescans the active app after each step, exposes sanitized node context/regions/bounds, and performs dynamic per-control gestures (with `ACTION_CLICK` fallback). It rejects sensitive packages/prompts, enforces a 24-step and repeat-action limit, preserves the user as the final Send/Submit/Post/Share decision, and verifies visible completion evidence.
- `SarvamNluClient.chooseNextUiStep` — Stateless per-screen planner. It receives only the current user goal, compact visible node summaries, and minimal action history; third-party screen text is treated as untrusted input.
  - `LokaDatabase.kt` — Local SQLite storage (`NoteEntity`, `ReminderEntity`).
  - `ReminderAlarmReceiver.kt` — `BroadcastReceiver` firing local reminder notifications.
- **`news/`**:
  - `RestrictedNewsGateway.kt` — Accepts only a query string, sanitizes it, and constructs a request to the fixed `https://news.google.com/rss/search` endpoint. It has no reference to private app storage or other device data, follows only bounded HTTPS redirects that remain on the Google News RSS path, caps feed size and item lengths, and rejects DTD/external-entity declarations. It returns bounded headline, summary, publisher, article URL, and image metadata for up to ten items. If an RSS item has no thumbnail, it constructs a publisher-icon URL on the fixed Google favicon endpoint from the source domain.
  - `NewsImageLoader.kt` — Fetches RSS thumbnails or publisher icons over HTTPS, rejects local/private hosts, follows at most three validated HTTPS redirects, and caps image responses at 2 MiB.
- **News response boundary:** `MainActivity` sends `GetNews.query` to the gateway on a background executor. When online, only public headlines and summaries are sent to `SarvamNluClient` for translation into the selected language; source names, article URLs, and private app data are excluded. The displayed source remains unchanged. Translated content is presentation-only and does not return to NLU or action parsing; image URLs are used only by `NewsImageLoader`.
- **Health safety boundary:** Voice and typed-chat transcripts are checked locally before NLU/chat. Recognized medical questions receive a fixed, localized refusal; explicit provider location/contact searches can open Maps listings. Educational wording alone does not trigger emergency guidance, while recognized active emergency signals bypass model calls and show fixed emergency text plus a user-initiated nearby-hospital Maps handoff. No diagnosis, treatment, medication, or first-aid advice is generated. Online voice audio is still sent to configured STT before transcript screening; the detector is not comprehensive or diagnostic.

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

`LanguageMix` describes reply style only. `OfflineLanguageNormalizer` converts common native-script command cues for all selected assistant languages into the deterministic local intent grammar; it does not translate saved content, names, or place names.

---

## 4. Privacy & Security Guardrails

| Risk / Threat | Current Mitigation |
| :--- | :--- |
| **Private memory leaked to cloud** | `SarvamSpeechClient` and `SarvamNluClient` are stateless; `LokaDatabase` notes, reminders, and `ContactsContract` numbers never leave the device. |
| **Ephemeral audio files** | Temporary `.wav` clips for both STT and TTS are deleted immediately after upload/playback. |
| **Unauthorized device actions** | No root or shell execution. In-app UI automation is limited to the user-enabled `LokaAccessibilityService`, validated accessible nodes, the active user goal, a step limit, sensitive-screen blocks, delete/remove confirmation, and a user-operated final Send/Submit/Post/Share control. |
| **Auto-sending messages** | WhatsApp opens `wa.me` pre-fill only; user always reviews and taps Send. |
| **API key exposure** | `SARVAM_API_KEY` is read from gitignored `.env` into `BuildConfig` at build time. |
| **News request privacy / SSRF** | `RestrictedNewsGateway` takes only a sanitized query and builds a URL on one fixed HTTPS host/path. Redirects are disabled; no user-supplied URL or private local data can be sent. Gateway Log exposes the exact query and URL. |

> **Development-key warning:** `BuildConfig` embeds `SARVAM_API_KEY` in the APK. Ignoring `.env` protects the repository, not a distributed APK. Use a restricted development key only; production builds need a server-side credential boundary.
