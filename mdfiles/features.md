# LOKA Lite — Features

**Theme:** Everyday Access — *100% voice-first smartphone interface for older adults and users with motor impairments*

---

## 1. Voice-First & Multilingual Interface *(Built)*
- **100% Voice-Only Accessibility UI:** Large high-contrast Push-to-Talk button (`Tap to talk` / `Stop recording`), clear status indicator (`Ready`, `Listening…`, `Processing…`, `Offline mode · Ready`), and large-font transcript/response card.
- **Automatic Language-Mix Mirroring:** Understands and responds in the user's natural spoken language or code-mix (e.g., English, Hinglish, Kannada-English, and other Indian languages) without forcing a language setting.
- **Sarvam AI Speech & Voice:**
  - **STT (`saaras:v4`):** Ephemeral 16 kHz WAV upload with automatic language detection (`unknown`) and `codemix` output.
  - **NLU (`sarvam-105b-conversations`):** Stateless natural-language understanding, dynamic Q&A (`DirectAnswer`), and mirrored conversational replies.
  - **TTS (`bulbul:v3`):** Speaks replies aloud across Sarvam's supported Indian languages + English (matching STT's detected language) and deletes temporary audio immediately.
- **Offline Fallback:** Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`), on-device Kotlin `LokaPipeline`, and Android `TextToSpeech` when internet is off.

---

## 2. Authorized Device Operations *(Built)*
- **Scheduled Reminders:** Parses relative and natural multilingual dates/times, saves to SQLite (`LokaDatabase`), and fires real notifications via `AlarmManager` + `ReminderAlarmReceiver`.
- **Persistent Local Notes:** Saves notes locally to SQLite across app restarts with an in-app **View saved notes** dialog.
- **Dynamic App Launcher & Capabilities:** Queries `PackageManager` across all installed launchable apps with fuzzy/alias matching (e.g., Camera, WhatsApp, Chrome, Gallery). `AppCapabilityRegistry` dispatches supported app-level actions; currently, “open Play Store and search …” opens the official Google Play search result directly in the Play Store app.
- **WhatsApp Message Draft:** Requests `READ_CONTACTS` on demand, resolves the contact locally, and opens a `wa.me` pre-fill (or share sheet) so the user reviews and taps Send.
- **Nearest Places (Maps):** Opens Android Maps search (`geo:0,0?q=...`) for *"nearest ___"* queries.
- **Compound Multi-Tasking:** Splits multi-action voice commands (e.g., *"Remember buy milk and remind me at 7 to call Mom"*) and executes them sequentially.

---

## 3. Upcoming Stage & Newly Implemented Feature
- **Multi-Turn Clarification Memory & TTS Language Pass-Through (Stage 4):** Remembers incomplete commands across follow-up Push-to-Talk turns (plus voice cancel/reset), skips browser hop on WhatsApp `wa.me` intents, and passes `sttLanguageCode` directly to `SarvamTtsClient` so `bulbul:v3` speaks in any detected language.
- **Restricted Live News Gateway (Stage 5, implemented):** `RestrictedNewsGateway.fetch(query: String)` sends only a sanitized query to a fixed Google News RSS URL, extracts up to three plain-text headlines/summaries, and passes the result directly to `VoiceResponder`. The gateway has no database, contacts, history, model, or arbitrary-URL access. An in-app **Gateway Log** toggle shows the exact query and URL sent. Device playback still needs the Stage 5 phone check.

---

## 4. Security & Scope Boundaries *(Enforced)*
- No root access, no arbitrary shell execution, no `AccessibilityService`, no always-on background microphone, and no private memory sent to cloud APIs or the news gateway.
