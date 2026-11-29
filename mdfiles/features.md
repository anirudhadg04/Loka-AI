# Loka AI — Features

**Theme:** Everyday Access — *100% voice-first smartphone interface for older adults and users with motor impairments*

---

## 1. Voice-First & Multilingual Interface *(Built)*
- **100% Voice-Only Accessibility UI:** Large high-contrast Push-to-Talk button (`Tap to talk` / `Stop recording`), clear status indicator (`Ready`, `Listening…`, `Processing…`, `Offline mode · Ready`), and large-font transcript/response card.
- **Assistant Language Selection:** Tap the greeting to choose one of the 11 languages shared by the configured Sarvam STT, NLU, and TTS models. English is the default. The preference is saved and used for transcription, local command grammar, AI reply language, and speech output.
- **Loka AI Speech & Voice:**
  - **STT (`saaras:v4`):** Ephemeral 16 kHz WAV upload with automatic detection by default or the selected language, using `codemix` output.
  - **NLU (`sarvam-105b-conversations`):** Stateless natural-language understanding, dynamic Q&A (`DirectAnswer`), and replies in the selected language.
  - **TTS (`bulbul:v3`):** Speaks replies in the selected language and deletes temporary audio immediately.
- **Offline Fallback:** Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), on-device Kotlin `LokaPipeline` with common command grammar in all 11 languages, and Android `TextToSpeech` when internet is off. Speech-language availability depends on installed Android recognition packs; open-ended chat and live news/maps data remain online features.

---

## 2. Authorized Device Operations *(Built)*
- **Scheduled Reminders:** Parses relative and natural multilingual dates/times, saves to SQLite (`LokaDatabase`), and fires real notifications via `AlarmManager` + `ReminderAlarmReceiver`.
- **Persistent Local Notes:** Saves notes locally to SQLite across app restarts with an in-app **View saved notes** dialog.
- **Device-Aware App Discovery & Capabilities (`device/`, `actions/`, `execution/`):** `DeviceCapabilityManager` + `AppInventoryScanner` scan launchable apps visible on the user's phone under `<queries>` rules and discover `ACTION_SEARCH`, `https://`, and `geo:` support at runtime. `IntentParser` matches installed app names dynamically on-device, `CapabilityResolver` distinguishes installed vs. available vs. authorized capabilities (returning explicit clarification for unsupported cross-app data access like *"Open the location Rahul sent me"*), and `ExecutionCoordinator` selects `INTEGRATION_API > ANDROID_INTENT > DEEP_LINK > BOUNDED_ACCESSIBILITY` with postcondition verification (`ExecutionVerifier`).
- **Goal-Oriented App Navigation:** Under non-Play-Store policy (`PRIVATE_DEV` / `ENTERPRISE`), the user-enabled `LokaAccessibilityService` rescans the active app after each action, exposing up to 120 sanitized controls with parent labels, regions, and bounds to the planner. It explores up to 24 steps, dispatches live `dispatchGesture` taps/scrolls (with `ACTION_CLICK` fallback), waits for app-window updates while the keyboard is open, and validates completion against visible evidence. It leaves Send/Submit/Post/Share controls for the user and never presses Enter on message/form fields. Sensitive apps and password/OTP prompts remain blocked; delete/remove/uninstall actions still require confirmation.
- **WhatsApp Message Draft:** Requests `READ_CONTACTS` on demand, resolves the contact locally, and opens a `wa.me` pre-fill (or share sheet) so the user reviews and taps Send.
- **Nearby & Family Places (Maps):** Opens Android Maps search (`geo:0,0?q=...`) with the user's requested category and context, including nearby care providers and family activities; no location or result is invented.
- **Snake Game:** The exact phrase *"I want to play"* opens an in-app Snake game with apple collection, swipe and directional controls, score, and a locally persisted personal best.
- **Compound Multi-Tasking:** Splits multi-action voice commands (e.g., *"Remember buy milk and remind me at 7 to call Mom"*) and executes them sequentially.

---

## 3. Implemented & Upcoming Stages
- **Multi-Turn Clarification, Device-Aware Discovery & Execution Verification (Stage 4 + Device Capability Extension, implemented):** Remembers incomplete commands across follow-up Push-to-Talk turns, skips browser hops on WhatsApp `wa.me` intents, passes `sttLanguageCode` to `SarvamTtsClient`, and routes app actions through `DeviceCapabilityManager`, `CapabilityResolver`, `ExecutionCoordinator`, and `ExecutionVerifier` (`34` unit tests passing; Malwarebytes scan and Play Store search verified on `SM-E156B`).
- **Restricted Live News Gateway (Stage 5, implemented):** `RestrictedNewsGateway.fetch(query: String)` sends only a sanitized query to a fixed Google News RSS URL and extracts up to ten bounded headlines, summaries, publishers, article URLs, and optional image URLs. When RSS lacks a story thumbnail, cards use a publisher favicon from a fixed Google endpoint. The action screen shows three clickable story cards and opens up to ten in a localized **View all** popup; each card opens its article. On language changes, Sarvam translates only public headlines and summaries for the same stories; publisher names and article URLs remain unchanged, and private app data is never included. Translation failure is shown explicitly with the original story text retained. Voice playback keeps a concise text summary, with a red stop control beside Loka's replies and in the popup. `NewsImageLoader` accepts only HTTPS images from public hosts, follows at most three validated HTTPS redirects, and caps downloads at 2 MiB. The RSS parser rejects DTD/external entities, bounds feed size, and strips encoded HTML/script markup. The gateway has no database, contacts, history, or arbitrary-URL access. An in-app **Gateway Log** toggle shows the request query and URL.
- **Local Medical Safety Gate (Stage 6, implemented):** A deterministic phrase screen runs before voice NLU and typed Chat. Medical questions receive a fixed, localized refusal with no diagnosis, treatment, medication, or first-aid advice. Disease definitions and symptom questions do not count as emergencies by wording alone; only recognized active emergency signals show emergency guidance and a user-tapped nearby-hospital Maps search. Explicit provider location/contact searches open Maps listings without recommending or calling providers. The gate is not comprehensive or diagnostic; online voice audio still goes through configured STT before transcript screening.

---

## 4. Security & Scope Boundaries *(Enforced)*
- No root access, no arbitrary shell execution, no always-on background microphone, and no private memory sent to cloud APIs or the news gateway. App navigation uses an optional AccessibilityService only after the user enables it in Android Settings; screen summaries are minimized and password fields are excluded.
