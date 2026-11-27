# Stage 2–3 Fix: Dynamic Multilingual NLU & Natural Replies (`sarvam-m`)

## 1. Problem Statement
Currently, **Sarvam AI** is only used for:
- **Ears (STT):** `saaras:v4` (`https://api.sarvam.ai/speech-to-text`)
- **Mouth (TTS):** `bulbul:v3` (`https://api.sarvam.ai/text-to-speech`)

The **brain** (intent understanding and reply generation) is still a hardcoded regex `IntentParser` + fixed `ResponseFormatter` templates. Because of that:
1. Dynamic or unprompted questions (e.g., *"What is today's date/time?"*, *"Nearest medical store"*, or unexpected Kannada-English / Hinglish phrasing) fall back to `Unknown`.
2. Replies sound templated rather than naturally mirroring the user's exact mixed-language phrasing.

---

## 2. Solution Architecture

Add **one stateless reasoning call** (`POST https://api.sarvam.ai/v1/chat/completions`, model `sarvam-m`) between STT and TTS when **online**, while keeping the on-device regex `IntentParser` as the **offline fallback**:

```text
Voice Input (EN / Hinglish / Kannada-EN)
   ↓
[saaras:v4 STT]  ──(transcript + detected language_code)──▶  [sarvam-m NLU (online)]
                                                                │ (offline fallback: regex IntentParser)
                                                                ▼
                                                     Strict JSON Output:
                                                       • intent + slots
                                                       • mirrored reply
                                                                │
                                 ┌──────────────────────────────┴──────────────────────────────┐
                                 ▼                                                             ▼
                  Allowlisted Local Executors                                        [bulbul:v3 TTS]
         (Reminder · Note · OpenApp · WhatsApp · Maps · News)                   (Speaks mirrored reply)
```

---

## 3. Strict JSON Contract (`sarvam-m`)

Send **only** the single transcribed utterance + current local date/time in the system prompt (**never** saved notes, reminders, contacts, or conversation history):

```json
{
  "language_mix": "ENGLISH | HINGLISH | KANNADA_ENGLISH",
  "intent": "CREATE_REMINDER | SAVE_NOTE | OPEN_APP | WHATSAPP_MESSAGE | GET_NEWS | OPEN_MAPS | ANSWER | CLARIFY",
  "slots": {
    "title": "",
    "trigger_iso": "",
    "content": "",
    "app_query": "",
    "contact_query": "",
    "message": "",
    "query": ""
  },
  "reply": "Natural confirmation or answer in the user's exact language mix"
}
```

### Intent Handling Rules
- **Device Actions:** Kotlin validates the JSON and executes **only** the allowlisted intents (`CreateReminder`, `SaveNote`, `OpenApp`, `SendWhatsAppMessage`, `GetNews`).
- **Location / *"Nearest ___"* Queries (`OPEN_MAPS`):** Launch Android's standard map search intent (`Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query)))`) with no hardcoded locations.
- **Dynamic Q&A (`ANSWER`):** For date, time, or general everyday questions, speak `reply` directly via `bulbul:v3` without touching local storage.
- **Mirrored `reply`:** Prompt `sarvam-m` to write `reply` in the **exact same language mix** (English, Hinglish, or Kannada-English) spoken by the user.

---

## 4. Privacy & Security Guardrails
1. **Zero Private Memory Leakage:** `sarvam-m` never receives `LokaDatabase` notes, reminders, or `ContactsContract` entries.
2. **No Arbitrary Execution:** `sarvam-m` cannot run shell commands, URLs, or unlisted intents; Kotlin strictly switches on the allowlisted enum.
3. **Offline Resilience:** When `!isOnline`, skip `sarvam-m` and route directly through the local regex `IntentParser` + Android `SpeechRecognizer` / `TextToSpeech`.

---

## 5. Implementation Checklist (When Ready to Code)
1. Create `SarvamNluClient.kt` (`POST https://api.sarvam.ai/v1/chat/completions`, `model="sarvam-m"`, `BuildConfig.SARVAM_API_KEY`).
2. Add `OpenMaps(query)` and `DirectAnswer(reply)` to `LokaModels.kt` + `geo:0,0?q=` handler in `LocalActionExecutor.kt`.
3. Update `MainActivity.kt` to route online transcripts through `SarvamNluClient` (with automatic fallback to local `LokaPipeline` on offline/error) and speak the returned `reply` via `VoiceResponder`.
4. Add unit tests for JSON parsing + fallback behavior in `LokaEngineTest.kt` and run `.\gradlew.bat testDebugUnitTest assembleDebug`.
