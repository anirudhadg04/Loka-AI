# LOKA Lite — Features

**Theme:** Everyday Access — *100% voice-first smartphone interface for older adults and users with motor impairments*

---

## 1. Voice-First & Multilingual Interface *(Built)*
- **100% Voice-Only Accessibility UI:** Large high-contrast Push-to-Talk button (`Tap to talk` / `Stop recording`), clear status indicator (`Ready`, `Listening…`, `Processing…`, `Offline mode · Ready`), and large-font transcript/response card.
- **Assistant Language Selection:** Tap the greeting to choose one of the 11 languages shared by the configured Sarvam STT, NLU, and TTS models. English is the default. The preference is saved and used for online transcription, AI reply language, and speech output.
- **Sarvam AI Speech & Voice:**
  - **STT (`saaras:v4`):** Ephemeral 16 kHz WAV upload with automatic detection by default or the selected language, using `codemix` output.
  - **NLU (`sarvam-105b-conversations`):** Stateless natural-language understanding, dynamic Q&A (`DirectAnswer`), and replies in the selected language.
  - **TTS (`bulbul:v3`):** Speaks replies in the selected language and deletes temporary audio immediately.
- **Offline Fallback:** Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), on-device Kotlin `LokaPipeline`, and Android `TextToSpeech` when internet is off.

---

## 2. Authorized Device Operations *(Built)*
- **Scheduled Reminders:** Parses relative and natural multilingual dates/times, saves to SQLite (`LokaDatabase`), and fires real notifications via `AlarmManager` + `ReminderAlarmReceiver`.
- **Persistent Local Notes:** Saves notes locally to SQLite across app restarts with an in-app **View saved notes** dialog.
- **Device-Aware App Discovery & Capabilities (`device/`, `actions/`, `execution/`):** `DeviceCapabilityManager` + `AppInventoryScanner` scan launchable apps visible on the user's phone under `<queries>` rules and discover `ACTION_SEARCH`, `https://`, and `geo:` support at runtime. `IntentParser` matches installed app names dynamically on-device, `CapabilityResolver` distinguishes installed vs. available vs. authorized capabilities (returning explicit clarification for unsupported cross-app data access like *"Open the location Rahul sent me"*), and `ExecutionCoordinator` selects `INTEGRATION_API > ANDROID_INTENT > DEEP_LINK > BOUNDED_ACCESSIBILITY` with postcondition verification (`ExecutionVerifier`).
- **Goal-Oriented App Navigation:** Under non-Play-Store policy (`PRIVATE_DEV` / `ENTERPRISE`), the user-enabled `LokaAccessibilityService` captures up to 100 sanitized accessible controls, iterates up to 8 steps, dispatches dynamic per-control `dispatchGesture` taps/scrolls from live `boundsInScreen` rectangles (with `ACTION_CLICK` fallback), and verifies visible completion evidence. Sensitive apps and password/OTP prompts remain blocked, and UI confirmation pauses only for delete/remove/uninstall actions.
- **WhatsApp Message Draft:** Requests `READ_CONTACTS` on demand, resolves the contact locally, and opens a `wa.me` pre-fill (or share sheet) so the user reviews and taps Send.
- **Nearest Places (Maps):** Opens Android Maps search (`geo:0,0?q=...`) for *"nearest ___"* queries.
- **Compound Multi-Tasking:** Splits multi-action voice commands (e.g., *"Remember buy milk and remind me at 7 to call Mom"*) and executes them sequentially.

---

## 3. Implemented & Upcoming Stages
- **Multi-Turn Clarification, Device-Aware Discovery & Execution Verification (Stage 4 + Device Capability Extension, implemented):** Remembers incomplete commands across follow-up Push-to-Talk turns, skips browser hops on WhatsApp `wa.me` intents, passes `sttLanguageCode` to `SarvamTtsClient`, and routes app actions through `DeviceCapabilityManager`, `CapabilityResolver`, `ExecutionCoordinator`, and `ExecutionVerifier` (`34` unit tests passing; Malwarebytes scan and Play Store search verified on `SM-E156B`).
- **Restricted Live News Gateway (Stage 5, implemented):** `RestrictedNewsGateway.fetch(query: String)` sends only a sanitized query to a fixed Google News RSS URL, extracts up to three plain-text headlines/summaries, and passes the result directly to `VoiceResponder`. The gateway has no database, contacts, history, model, or arbitrary-URL access. An in-app **Gateway Log** toggle shows the exact query and URL sent. Device playback still needs the Stage 5 phone check.

---

## 4. Security & Scope Boundaries *(Enforced)*
- No root access, no arbitrary shell execution, no always-on background microphone, and no private memory sent to cloud APIs or the news gateway. App navigation uses an optional AccessibilityService only after the user enables it in Android Settings; screen summaries are minimized and password fields are excluded.
