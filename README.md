# LOKA Lite

**A privacy-conscious, multilingual voice interface for operating everyday smartphone functions.**

Submitted for **Scaler × Wispr Flow Hackathon (Round 2: November 27–29, 2026)**  
**Theme:** Everyday Access — *Hands-free applications for older users and people with disabilities*

---

## Overview

Most smartphone interfaces require users to navigate nested menus, small buttons, and rigid application workflows. **LOKA Lite** is not pitched as "just another AI assistant"—it is an **alternative voice-first interface to the smartphone**. Users express what they want in their natural language mix, and LOKA translates that intent into authorized device operations.

### Key Differentiator: Natural Code-Mixed Mirroring
Instead of forcing the user to pick a single language in settings, LOKA Lite accepts natural **English**, **Hinglish**, **Kannada-English**, or mixed speech, and **responds in the same language combination**.

---

## Target Users

- Older adults who find conventional touchscreen navigation, small UI targets, and multi-step app flows difficult.
- Users with motor impairments who benefit from a simple **Push-to-Talk** voice interface with spoken confirmation.

---

## MVP Scope (3-Day Build)

LOKA Lite focuses on **five core capabilities**, all supporting voice-based clarification and confirmation:

| Feature | Example Voice Instruction | Actual Result |
| :--- | :--- | :--- |
| **Reminders** | *"Tomorrow morning 7 ge remind maadu"* | Creates a scheduled local reminder |
| **Notes** | *"Remember, buy milk and bread"* | Saves a local note |
| **Application Control** | *"Open WhatsApp"* | Launches the installed application |
| **WhatsApp Message Draft** | *"Open WhatsApp and tell Amma I said Hi"* | Opens a pre-filled chat for review; LOKA never sends the message |
| **Live Information** | *"What's happening in Bengaluru today?"* | Retrieves news via a restricted gateway and reads a summary |

---

## Scope Decisions (3-Day Hackathon Constraints)

To ensure a reliable, demonstrable Android prototype in 3 days, the full OS-level vision is scoped down:

| Original Idea | 3-Day Decision | Rationale |
| :--- | :--- | :--- |
| Always-on microphone | **Replace with Push-to-Talk** | Avoids Android background mic restrictions and battery/permission complexity |
| Android + iOS | **Android only (Kotlin)** | Single native platform for reliable device intents and alarms |
| Complete root access | **Remove** | Unnecessary risk; standard Android intents and APIs suffice |
| Arbitrary shell execution | **Remove** | Enforces strict security and least-privilege boundaries |
| Multiple device operations | **Limit to 4 local ops + 1 news op** | Reminders, notes, app launch, WhatsApp message drafts, and restricted live news |
| Fully local LLM | **Defer** | Use a lightweight, tightly constrained intent parser first |
| Advanced autonomous agents | **Defer** | Direct intent-to-action execution with voice confirmation |
| Local conversation storage | **Keep** | Private notes, reminders, and history stay on-device |
| Secure internet gateway | **Keep (simplified)** | Allowlisted news/public info only; isolated from private memory |

> [!IMPORTANT]
> **Transparency Constraint:** Do not claim speech processing is entirely local unless the chosen transcription and inference components are verified to run 100% on-device.

---

## 3-Day Development Schedule

- **Day 1 (Nov 27) — Voice & Understanding:** Android app shell, Push-to-Talk input, speech transcription, Kannada-English/Hinglish/English intent extraction, response language adaptation.
- **Day 2 (Nov 28) — Actual Execution:** Reminder creation, local notes, app launching, voice confirmation/clarification, and live news via the restricted network gateway.
- **Day 3 (Nov 29) — Security & Demonstration:** Tool permission restrictions, privacy boundary verification (news gateway cannot access private memory), malicious webpage/prompt-injection testing, offline demo, and submission recording.

---

## Demonstration & Acceptance Criteria

A convincing end-to-end demo validates three things:

1. **Multilingual Equivalence (Same Reminder, 3 Languages):**
   - **English:** *"Remind me to call Mom tomorrow at 10."*
   - **Hinglish:** *"Kal subah 10 baje Mom ko call karne ke liye remind karna."*
   - **Kannada-English:** *"Naale morning 10 gantege Mom ge call maadbeku, reminder haaku."*
   - *Result:* All three create the exact same scheduled reminder and confirm in the user's language mix.
2. **Offline Resilience:**
   - Disconnect the internet. Previously saved notes remain viewable and already scheduled reminders still use local alarms.
   - Sarvam AI is used online. Offline, Android `SpeechRecognizer` is asked to prefer on-device recognition; availability depends on the device's speech service and installed language data.
3. **Demonstrable Privacy Boundary:**
   - Reconnect the internet and ask for live news.
   - Show that the **Network Gateway** receives *only* the sanitized news query—never the private conversation, notes, or reminders preceding it.

---

## Documentation

- [architecture.md](architecture.md) — System architecture, component responsibilities, data models, and privacy/security boundaries.
- [implementation.md](implementation.md) — Stage-by-stage implementation plan designed for incremental AI-assisted execution (`"Hey, do Stage X"`).

## Android App (Stage 3)

Open this repository's root folder in Android Studio, let Gradle sync, then run the `app` configuration on an Android 8.0+ device or emulator:

- **Speech Transcription (STT):** Online speech uses **Sarvam AI (`saaras:v4`)** (`language_code="unknown"`, `mode="codemix"`) via a stateless HTTPS call that uploads only the ephemeral 16 kHz `.wav` clip (deleted after transcription, with zero user IDs or conversation history). Offline speech uses Android `SpeechRecognizer` with on-device recognition preferred; that fallback depends on device support and installed language data.
- **Local setup:** Put `SARVAM_API_KEY=<your key>` in the repository-root `.env` file (gitignored), or provide it as an environment variable, then rebuild. The current Android demo embeds the key in its APK; use a backend proxy before distributing a public build.
- **Language-Mix Detection & Intent Engine:** `LanguageMixDetector`, `RelativeTimeParser`, `IntentParser`, and `ResponseFormatter` run locally on-device, support English, Hinglish, and Kannada-English, and execute compound commands in order.
- **Local actions:** Notes and reminders are stored in the app's private SQLite database. Reminders use local alarms and notifications; Android may delay inexact alarms under battery restrictions. App opening searches installed launcher apps dynamically, with common aliases and typo tolerance. A **View saved notes** button displays notes kept on the device.
- **WhatsApp drafts:** `SendWhatsAppMessage` requests `READ_CONTACTS` only when triggered, then opens a pre-filled `wa.me` link if it finds a number and WhatsApp; otherwise it opens Android's share sheet. The user reviews and sends the message in the external app. LOKA never sends it automatically.
- **Permissions:** Microphone for PTT, notifications when creating reminders, and contacts only for WhatsApp drafts.
- **Testing:** Run `./gradlew test` for JVM unit tests, or use Push-to-Talk in the app to view live transcripts, parsed intents, and mirrored responses.
