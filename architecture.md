# Vachana System Architecture

**Status:** Proposed initial-release architecture  
**Source:** `Vachana_Project_Plan.md`  
**Scope:** Kannada and English voice-first appointment administration for a simulated clinic

## 1. Purpose and scope

This document describes the system boundaries, components, data flow, state ownership, and safeguards for Vachana. The first release supports appointment booking, rescheduling, and cancellation against a simulated clinic. A caller may act for themself or another patient. The system gathers details through a voice or text conversation, validates them against clinic data, and requires explicit confirmation before changing an appointment.

Vachana is an administrative assistant. It does not diagnose, triage, recommend treatment, manage prescriptions, or access real hospital systems. Development and demonstrations use synthetic clinic and patient data.

## 2. Architectural principles

1. **Backend owns workflow state.** The frontend renders state and gathers input; it does not decide whether an action is ready to commit.
2. **Models propose, application code validates.** ASR and LLM output is untrusted candidate data. Typed schemas, domain rules, and database constraints validate it.
3. **No commit without explicit confirmation.** The pending operation is bound to a version of the validated summary. Any consequential edit invalidates that confirmation.
4. **Clinic services are authoritative.** Availability and appointment outcomes come from the backend and database, never from generated text.
5. **Keep provider integrations replaceable.** ASR, LLM, TTS, and notification integrations sit behind adapters.
6. **Minimize retained data.** Do not retain raw audio by default; use synthetic operational data and consent-based evaluation data.
7. **Fail safely.** Uncertainty, invalid data, provider failures, or stale state leave the operation uncommitted and produce a clear recovery path.

## 3. System context

```mermaid
flowchart LR
    Caller[Patient or caregiver]
    Web[React voice and text interface]
    API[FastAPI application]
    Speech[ASR and TTS providers]
    Model[LLM provider]
    DB[(PostgreSQL simulated clinic data)]
    Notify[Optional SMS or WhatsApp provider]
    Staff[Optional authorized clinic staff]

    Caller <--> Web
    Web <--> API
    API <--> Speech
    API <--> Model
    API <--> DB
    API --> Notify
    Staff --> API
```

External providers are accessed only by the backend. Provider credentials never reach the browser. The initial application can omit notifications and staff administration without changing the booking core.

## 4. Runtime components and responsibilities

| Component | Responsibility | Must not do |
|---|---|---|
| React client | Push-to-talk / microphone controls, recording/processing states, non-locking language indicator, transcript and assistant display, confirmation/edit controls, audio playback | Hold provider secrets, decide availability, or commit appointments directly |
| FastAPI transport layer | Authenticate/authorize applicable routes, validate requests, map domain outcomes to API responses | Contain provider-specific logic or trust client-supplied confirmation state |
| Conversation orchestrator | Load and advance a conversation, coordinate extraction, validation, clarification, availability, confirmation, and response generation | Let an LLM choose arbitrary state transitions or write directly to persistence |
| ASR adapter | Convert uploaded audio to transcript and optional provider confidence/metadata | Treat confidence as proof of correctness |
| Understanding adapter | Produce schema-constrained candidate intent and fields from the transcript and relevant conversation context | Commit data or silently convert inferred values into confirmed facts |
| Domain services | Validate fields, identify missing/ambiguous values, check slot rules, prepare and execute appointment operations | Depend on a particular LLM or speech provider |
| Appointment repository | Persist and retrieve clinic entities, enforce uniqueness and transactional updates | Expose database implementation details to the client |
| TTS adapter | Produce short, clear audio from approved assistant text and selected language/voice, reading back critical details at a measured pace | Change the meaning of validated details or introduce complex clinical jargon |
| Notification adapter | Send a consented, minimal-content notification and record delivery outcome | Determine appointment success or include sensitive health details |
| Evaluation/telemetry | Capture non-sensitive workflow events and evaluation measures | Log raw audio, secrets, or unnecessary personal data |

Suggested backend modules: `api`, `conversation`, `appointments`, `clinic_catalog`, `speech`, `understanding`, `notifications`, `persistence`, and `observability`. These are logical boundaries; they may initially live in one deployable FastAPI application.

## 5. Primary request flows

### 5.1 Voice turn and clarification

1. The client creates or resumes a conversation and uploads a bounded audio recording.
2. The API validates the session and recording metadata, then calls the ASR adapter.
3. The transcript is associated with the turn. Confidence and detected-language metadata are retained only if provided by the adapter. Language detection is evaluated per turn and must not lock the conversation to a single language detected at the start.
4. The orchestrator supplies the transcript and relevant conversation state to the understanding adapter. The adapter returns a typed candidate intent and fields, with evidence/source markers where supported.
5. Domain logic merges valid explicit corrections into the pending state, checks required fields, and identifies uncertainty or ambiguity.
6. If clarification is needed, the orchestrator asks one focused question. It returns text and, when enabled, a TTS audio response.
7. The client displays the transcript and response and waits for the next user turn.

Text input should use the same orchestrator and domain path, making it possible to validate the workflow before enabling speech integrations.

### 5.2 Booking

1. Collect patient, caller relationship where applicable, department, preferred date/time, and only the contact data required by the selected workflow.
2. Validate values and query the clinic availability service. The service returns actual candidate slots.
3. If there is no suitable slot, ask for another preference. Do not invent or imply availability.
4. Construct a complete pending summary from validated server-side values and show/read it to the caller.
5. Record an explicit confirmation event tied to the pending operation and summary version. A decline abandons the pending operation; a correction updates fields and requires a new summary and confirmation.
6. On confirmation, execute the booking in a database transaction. Recheck slot availability and use a uniqueness/locking strategy to prevent two callers taking the same slot.
7. Return the persisted booking result. Send an optional notification only after the appointment transaction succeeds and consent and recipient details are present.
8. Report booking and notification outcomes independently.

### 5.3 Reschedule and cancel

The orchestrator identifies the existing appointment using the minimum required synthetic identifier or verified lookup data. It prepares a pending change, explains the effect, and requests explicit confirmation. On confirmation, the appointment service revalidates the current status and applies the update transactionally. Repeated requests against an already changed or cancelled appointment return a safe, understandable conflict outcome.

### 5.4 Human fallback and unsupported requests

After a configured, bounded number of failed recognition or understanding turns, stop the clarification loop, offer the defined human assistance/callback path, and record the escalation reason without retaining unnecessary audio or personal information. Emergency or clinical-advice requests receive a brief statement that Vachana cannot assess the situation and direction to an appropriate human or local emergency service. The system does not attempt triage.

## 6. Conversation and transaction state

Conversation state is persisted by the backend. The LLM may suggest fields but cannot set authoritative workflow status. Per-turn processing stages from the project plan (`Listening`, `Transcribing`, `Understanding`) execute within a single turn before transitioning the persisted session state below, allowing voice and text inputs to share the same state machine.

```mermaid
stateDiagram-v2
    [*] --> Collecting
    Collecting --> ClarificationNeeded: missing or ambiguous fields
    ClarificationNeeded --> Collecting: new caller turn
    Collecting --> Validating: candidate fields complete
    Validating --> ClarificationNeeded: invalid or unverified field
    Validating --> CheckingAvailability: valid booking request
    CheckingAvailability --> ClarificationNeeded: no suitable slot
    CheckingAvailability --> AwaitingConfirmation: slot/change is available
    AwaitingConfirmation --> Collecting: caller corrects details
    AwaitingConfirmation --> ReadyToCommit: caller explicitly confirms current summary
    AwaitingConfirmation --> Abandoned: caller declines or times out
    ReadyToCommit --> Completed: transactional write succeeds
    ReadyToCommit --> AwaitingConfirmation: conflict requires a new choice
    ReadyToCommit --> FailedSafely: persistence failure
    Collecting --> HumanFallback: bounded failure limit reached
    ClarificationNeeded --> HumanFallback: bounded failure limit reached
    Completed --> [*]
    Abandoned --> [*]
    FailedSafely --> [*]
    HumanFallback --> [*]
```

Implementation requirements:

- Persist a state enum, current intent, validated candidate fields, pending operation, turn/failure counters, and timestamps.
- Store a field's value separately from its status/source, for example `explicit`, `inferred`, `confirmed`, or `needs_clarification`.
- Do not mark inferred values as caller-confirmed. Consequential booking fields must be included in the final read-back.
- Version the pending summary. Confirmation must reference the current version; changing any consequential field invalidates the prior confirmation.
- Treat duplicate client submissions idempotently so retries cannot create duplicate appointments.
- Apply expiry to abandoned sessions and pending operations.

## 7. Data architecture

PostgreSQL is the system of record for simulated clinic data and appointment transactions. Use migrations, foreign keys, check constraints, and transactional repository operations.

### Core entities

| Entity | Key fields and purpose |
|---|---|
| `callers` | `id`, optional display name and verified contact; person interacting with the system |
| `patients` | `id`, display name and minimum optional contact data; person receiving care |
| `departments` | `id`, name and active status |
| `doctors` | `id`, display name, department reference and active status |
| `appointment_slots` | `id`, doctor reference, start/end timestamps, status; clinic availability |
| `appointments` | `id`, patient and optional caller references, optional `caller_relationship`, slot reference, status, confirmation time, created/updated times |
| `conversation_sessions` | `id`, optional caller/patient references, state, expiry and timestamps |
| `conversation_turns` | `id`, session reference, sequence, transcript/response text as allowed by retention policy, language/provider metadata and timestamp |
| `confirmation_events` | `id`, session and pending-operation reference, summary version, explicit action and timestamp |
| `notification_attempts` | `id`, appointment reference, channel, delivery status and timestamps; no sensitive message body |
| `audit_events` | actor, action, entity reference, outcome and timestamp for appointment changes |

### Integrity and retention

- Represent caller and patient independently, with nullable caller reference when identity was not collected.
- Enforce one active appointment per slot with a database constraint or equivalent transactional lock, and recheck availability inside the booking transaction.
- Use explicit appointment status transitions; preserve audit history for changes rather than silently overwriting outcomes.
- Do not store audio by default. Apply a documented, configurable transcript retention period; evaluation recordings are separate, consent-based research data with restricted access and deletion rules.
- Keep notification status separate from appointment status. Avoid sensitive details in message content.
- Use synthetic data for demos, screenshots, and public evaluation artifacts.

## 8. API boundary (proposed)

All routes are versioned under `/api/v1`. Exact payload names may be refined during implementation; the invariants below are architectural requirements.

| Endpoint | Purpose |
|---|---|
| `POST /conversations` | Create a session and return its identifier/state |
| `GET /conversations/{id}` | Resume a session and retrieve its current safe-to-display state |
| `POST /conversations/{id}/turns` | Submit text or audio input; return transcript, response, state, and optional audio reference |
| `GET /clinic/departments` | List supported simulated departments |
| `GET /availability` | Query candidate slots by validated department/date preferences |
| `POST /appointments` | Commit a prepared operation using a server-issued pending-operation ID and current confirmation token/version |
| `PATCH /appointments/{id}` | Prepare or execute an authorized change according to workflow and confirmation rules |
| `POST /appointments/{id}/cancel` | Prepare or execute cancellation with explicit confirmation |

The conversation endpoint is the normal user-facing path; UI confirmation or edit controls may either submit a turn via `POST /conversations/{id}/turns` or commit a prepared operation via `POST /appointments`. Direct appointment mutation endpoints, if exposed for staff or internal use, must use the same domain services, authorization checks, transaction rules, audit events, and confirmation policy. Never accept a client-supplied `confirmed: true` flag as sufficient proof.

Return structured error and outcome codes (e.g., `no_speech_detected`, `transcription_failed`, `not_understood`, validation errors / missing fields, unavailable slots, stale confirmation, duplicate/idempotent requests, provider failures, booking failures, notification failures, and authorization failures) so the UI can distinguish each error state clearly. Do not return stack traces or provider secrets.

## 9. Provider integrations

Define narrow interfaces such as `SpeechToText.transcribe(audio, options)`, `TextToSpeech.synthesize(text, language)`, `Understanding.extract(transcript, context, schema)`, and `Notification.send(recipient, minimal_message)`. Provider choice remains subject to benchmarking and current language support, pricing, retention terms, rate limits, and API behavior.

- Put provider-specific request/response mapping in adapter implementations.
- Use environment configuration or a secrets manager; never commit keys or send them to the browser.
- Apply request timeouts, bounded retries for transient failures, and per-provider rate/size limits.
- Do not retry non-idempotent appointment writes blindly. Use idempotency keys and database transactions.
- Validate model output against strict schemas and domain rules. On malformed output, ask for clarification or enter fallback.
- Record provider/model version and latency for evaluation without including unnecessary personal data.
- Treat provider transcripts, generated text, and confidence values as potentially incorrect.

## 10. Security, privacy, and safety boundaries

- Keep the initial deployment isolated to synthetic clinic data; do not connect to real EHR or hospital systems.
- Protect administrative functions with authentication and role-based authorization. Apply least privilege to service/database credentials.
- Validate and size-limit all input, secure session handling, rate-limit sensitive routes, and use HTTPS in deployment.
- Use parameterized ORM/database operations and protect against cross-session record access.
- Keep secrets outside source control and redact them from logs.
- Log structured workflow events and appointment mutations; avoid raw audio, unnecessary transcript content, and sensitive notification bodies in logs.
- Obtain consent before notifications or research audio collection. Collect only fields needed for a booking.
- Make automation clear to the caller. Expose uncertainty and provide a human fallback.
- Never diagnose, recommend treatment, or claim clinical affiliation. Route emergency/clinical requests to a human or local emergency service without assessment.

## 11. Failure handling and observability

| Failure | System behavior |
|---|---|
| Microphone denied or recording fails | Keep the session; show a clear retry or text-input option |
| No speech or ASR error | Do not alter confirmed fields; ask for a repeat and count bounded failures |
| LLM timeout or invalid schema | Keep the pending operation unchanged; retry only within limits or ask a focused clarification |
| Low-confidence/ambiguous consequential value | Confirm with caller before availability lookup or commit |
| No slot available | Explain and collect another preference |
| Slot taken after read-back | Do not commit; refresh availability and request a new choice and confirmation |
| Database write failure | Roll back transaction, report booking was not completed, preserve recoverable session state |
| Notification failure | Keep appointment successful; show notification as failed/pending independently |
| Repeated misunderstanding | Stop loop and offer human assistance/callback |
| Network/provider outage | Use bounded timeout/retry behavior and an honest unavailable response |

Capture request/session correlation ID, stage, outcome code, latency, provider/model version where applicable, and state transition. Metrics should include ASR WER/CER, intent accuracy, entity and field accuracy, task completion, correction/escalation rates, booking conflicts, notification delivery, and end-to-end latency. Break evaluation results out by speech condition and report sample size and limitations. Keep operational telemetry distinct from consented research datasets.

## 12. Deployment topology

The initial release is a small web application, deployable as a React static frontend and a containerized FastAPI service backed by PostgreSQL. Docker provides reproducible local development; production hosting is a later deployment choice.

```mermaid
flowchart TB
    Browser[Browser]
    Frontend[React static client]
    Backend[FastAPI container]
    Database[(PostgreSQL)]
    Providers[ASR / LLM / TTS / optional messaging]
    Browser --> Frontend
    Frontend -->|HTTPS API and bounded audio upload| Backend
    Backend --> Database
    Backend -->|server-side calls with timeouts| Providers
```

Configuration separates development, evaluation, and demo environments. Use synthetic fixtures in development and demo. Keep secrets, database migrations, backups, and retention settings environment-specific. The system does not require multi-service microservice deployment for the initial scope; the adapters and domain boundaries allow later extraction if scale or independent operations require it.

## 13. Verification strategy

Verification should follow the risk boundaries in the architecture:

1. **Unit:** field validation, state transitions, confirmation invalidation, slot rules, failure limits, and model-output parsing (`pytest` and frontend unit tests).
2. **Integration:** repositories and database constraints, availability queries, transactional booking/reschedule/cancel, and idempotency.
3. **API/workflow:** text-only end-to-end flows first, then audio upload, provider adapters, TTS, and notification outcomes.
4. **Safety/security:** unconfirmed commit rejection, cross-session access, authorization, malformed input, duplicate requests, and provider failure handling.
5. **Evaluation:** speaker-separated Kannada, English, and code-mixed speech data comparing at least two ASR configurations/providers with consistent transcript normalization; WER/CER, intent accuracy, entity/field accuracy, task completion, correction and escalation rates, and latency.

No evaluation result should imply broad dialect robustness without adequate speaker coverage and reported limitations.

## 14. Decisions and open implementation questions

The project plan establishes React, FastAPI, PostgreSQL, and replaceable provider adapters (initially considering Sarvam Saaras for ASR, Sarvam Bulbul for TTS, an LLM with structured outputs, and WhatsApp Cloud API or SMS for optional notifications) as the initial direction. These choices are proposals to validate, not production commitments. Before provider selection, benchmark supported Kannada/code-mixed speech and review current pricing, data retention, and API limits. Before deployment, define authentication for any staff routes, transcript retention, session expiry, and hosting/security configuration. Notifications remain optional and must not block or reverse a successful appointment transaction.

## 15. Delivery sequence

Implement in the plan's backend-first order:

1. Define schemas, synthetic clinic fixtures, and PostgreSQL constraints.
2. Implement deterministic appointment domain services and state machine.
3. Exercise the same conversation workflow with text input.
4. Add structured understanding behind a replaceable adapter.
5. Add microphone capture and ASR, preserving clarification and confirmation controls.
6. Add TTS and bounded provider failure handling.
7. Build the consent-based evaluation harness and report measured results.
8. Add optional notifications only after booking and consent behavior is established.

The key release invariant is that an appointment mutation is based on validated server-side clinic data and an explicit confirmation of the current summary.
