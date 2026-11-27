# Vachana — Multilingual Healthcare Access Assistant

> **Project type:** Applied AI / Full-stack engineering  
> **Proposed duration:** 6–8 weeks  
> **Initial language scope:** Kannada and English, with code-switching  
> **Deployment scope:** Simulated clinic; no real patient records or clinical decisions

---

## 1. Project Overview

Vachana is a voice-first healthcare access assistant designed to help patients and family members complete routine administrative interactions with a clinic.

The system accepts natural speech, handles Kannada-English code-switching, extracts appointment details, checks simulated clinic availability, and completes a booking only after the caller confirms the details.

The project focuses on the reliability of multilingual voice interactions—not on diagnosing conditions or providing medical advice.

### Core objective

Build and evaluate a system that can turn a naturally spoken, potentially code-mixed conversation into a correctly validated and confirmed appointment transaction.

---

## 2. Problem Statement

Patients who are elderly, have limited digital literacy, or are more comfortable speaking than typing may find conventional healthcare applications and automated phone systems difficult to use.

A caller may:

- Begin speaking in Kannada and switch to English medical or administrative terms.
- Use regional vocabulary or a dialect that differs from standardised speech.
- Change languages during a conversation.
- Call on behalf of a parent, spouse, or another family member.
- Correct or revise appointment details during the interaction.
- Speak in a noisy environment or at a variable pace.

A system that selects one language at call initiation may fail when the caller switches languages later. Similarly, broad claims of language support do not establish that a speech-recognition model performs reliably on local dialects, names, places, or healthcare terminology.

Vachana will address these risks through multilingual speech processing, structured information extraction, explicit confirmation, and a measurable evaluation process.

---

## 3. Goals and Non-Goals

### Goals

1. Accept voice input through a simple interface.
2. Transcribe Kannada-English code-mixed speech.
3. Extract appointment intent and required booking fields.
4. Ask targeted clarification questions when information is missing or uncertain.
5. Support a caller booking on behalf of another person.
6. Check availability in a simulated clinic.
7. Confirm the complete booking details before creating an appointment.
8. Provide spoken confirmation and an optional notification.
9. Evaluate recognition quality and end-to-end task completion.

### Non-goals for the initial release

- Medical diagnosis or symptom assessment.
- Medication recommendations or prescription management.
- Emergency triage.
- Interpretation of medical reports or laboratory results.
- Access to real hospital systems or electronic health records.
- Autonomous clinical decision-making.
- Support for every Indian language or dialect.
- Production deployment in a real hospital.

If a caller describes an emergency or asks for clinical advice, the system should clearly state that it cannot assess the situation and direct the caller to an appropriate human or local emergency service. It must not attempt to diagnose or triage.

---

## 4. Target Users and Primary Use Cases

### Primary users

- Patients who prefer voice interactions.
- Elderly patients who may need assistance navigating digital services.
- Family members or caregivers arranging appointments for another person.

### Initial use cases

| ID | Use case | Expected system behaviour |
|---|---|---|
| UC-01 | Book an appointment | Collect required details, check availability, read back the booking and request confirmation |
| UC-02 | Reschedule an appointment | Identify the existing booking, collect a new preferred time and confirm the change |
| UC-03 | Cancel an appointment | Identify the booking, explain the consequence and request confirmation before cancellation |
| UC-04 | Book for another person | Distinguish caller identity from patient identity and collect the necessary details |
| UC-05 | Correct a misunderstood detail | Update the relevant field and repeat the complete summary before committing |
| UC-06 | Handle missing information | Ask a focused clarification question rather than guessing |
| UC-07 | Handle low-confidence transcription | Ask the caller to repeat or confirm the uncertain information |
| UC-08 | Fail safely | Offer human assistance or a callback after repeated recognition failures |

---

## 5. Example Interaction

**Caller:** "ನನಗೆ ನಾಳೆ doctor appointment ಬೇಕು."

**Assistant:** "Which department do you need?"

**Caller:** "ನನಗೆ cardiology ಬೇಕು."

**Assistant:** "Is the appointment for you?"

**Caller:** "ಇಲ್ಲ, ನನ್ನ ತಂದೆಗೆ."

The assistant should distinguish the caller from the patient, collect only the information required for the simulated booking, and check available slots.

Before creating the appointment, it should read back the details in a language the caller can understand:

- Patient name
- Department
- Date
- Time
- Caller/patient relationship, where relevant

The booking must not be committed until the caller explicitly confirms the summary.

This example is illustrative. The implementation must be tested with varied, naturally spoken utterances rather than relying on a small set of scripted phrases.

---

## 6. Functional Requirements

### FR-01: Voice input

- The frontend must provide a clear microphone control.
- The user must be able to start and stop recording.
- The interface must display recording and processing states.
- The system must handle microphone permission denial and recording failures.
- The initial implementation may use push-to-talk rather than continuous listening.

### FR-02: Speech recognition

- Accept Kannada and English speech.
- Handle Kannada-English code-switching within an utterance where supported by the selected ASR model.
- Preserve the original transcription for debugging and evaluation.
- Expose confidence information if the ASR provider makes it available.
- Do not assume that a language detected at the beginning remains the language for the entire call.

### FR-03: Conversation understanding

Extract structured fields from the conversation:

- Intent: book, reschedule, cancel, or unsupported request.
- Patient name or identifier.
- Whether the caller is the patient.
- Caller relationship, if applicable.
- Department or specialty.
- Preferred date.
- Preferred time or time range.
- Contact number, only when needed for the chosen notification workflow.

The extraction layer must distinguish between information explicitly stated by the caller and information inferred by the model. Inferred values must not be silently treated as confirmed facts.

### FR-04: Clarification and validation

- Identify missing required fields.
- Ask one focused question at a time.
- Validate dates and times against the simulated clinic's rules.
- Confirm ambiguous names, dates, departments, and other consequential details.
- Never invent a value to complete a booking.
- Maintain conversation state so that a correction updates the relevant field without discarding unrelated confirmed information.

### FR-05: Appointment availability

- Retrieve available slots from the backend.
- Do not claim a slot is available unless the backend confirms it.
- Handle unavailable slots by asking for another preference.
- Prevent duplicate or conflicting bookings in the simulated system.

### FR-06: Explicit confirmation

Before committing a booking, present a complete summary.

- The caller must explicitly confirm.
- A correction must invalidate the affected part of the pending summary.
- The backend must not create a booking from an unconfirmed model-generated summary.
- Store the confirmation event with the transaction.

### FR-07: Family-assisted booking

- Store caller and patient as separate entities or clearly separate fields.
- Do not assume that the caller and patient are the same person.
- Collect only the information required for the booking.
- Make it clear whose appointment is being created.

### FR-08: Voice response

- Provide spoken responses in the supported language or languages.
- Use short, clear prompts.
- Avoid unnecessarily complex medical terminology.
- Read back critical details at a measured pace.
- Provide a text transcript alongside audio where practical.

### FR-09: Notification

- Support an optional appointment confirmation through WhatsApp or SMS.
- Obtain and verify the intended recipient's contact details.
- Obtain consent before sending a notification.
- Do not send sensitive health details in notifications.
- Keep notification delivery status separate from appointment booking status.

### FR-10: Human fallback

- Detect repeated transcription or understanding failures.
- Stop repeated clarification loops after a defined limit.
- Offer a human callback or assistance path.
- Record the reason for escalation without retaining unnecessary audio or personal information.

---

## 7. Non-Functional Requirements

| Area | Requirement |
|---|---|
| Reliability | Never create an appointment from unconfirmed or invalid details |
| Privacy | Collect the minimum personal information required |
| Security | Protect API endpoints and restrict access to patient and appointment records |
| Transparency | Make it clear that the assistant is automated |
| Usability | Keep the interface voice-first, simple and accessible |
| Performance | Measure end-to-end response latency and identify slow stages |
| Observability | Record structured errors and workflow events without exposing sensitive data |
| Maintainability | Keep ASR, LLM, TTS and notification integrations replaceable |
| Resilience | Handle provider failures, network loss and malformed model output safely |

---

## 8. Proposed System Architecture

```mermaid
flowchart TD
    A[Patient or Family Member] --> B[React Voice Interface]
    B --> C[FastAPI Backend]
    C --> D[Speech-to-Text Adapter]
    D --> E[Transcription]
    E --> F[Conversation and Intent Layer]
    F --> G[Structured Field Extraction]
    G --> H[Validation and Conversation State]
    H --> I{Required fields complete?}
    I -- No --> J[Clarification Prompt]
    J --> K[Text-to-Speech Adapter]
    K --> B
    I -- Yes --> L[Clinic Availability Service]
    L --> M[Appointment Summary]
    M --> N{Caller confirms?}
    N -- No --> H
    N -- Yes --> O[Appointment Service]
    O --> P[(PostgreSQL)]
    O --> Q[Notification Adapter]
    Q --> R[WhatsApp or SMS]
    O --> K
```

### Architectural principles

1. **Provider abstraction:** ASR and TTS providers should be replaceable without rewriting the conversation workflow.
2. **Deterministic transaction logic:** Booking, rescheduling and cancellation must be handled by backend services with explicit validation.
3. **LLM as an interpreter, not an authority:** The LLM may interpret language and extract candidate fields, but it must not directly commit transactions.
4. **Explicit state management:** The backend should own the conversation and booking state.
5. **Fail closed:** If required information cannot be verified, do not proceed with the transaction.

---

## 9. Suggested Technology Stack

| Layer | Initial choice | Responsibility |
|---|---|---|
| Frontend | React | Voice-first web interface |
| Backend | Python + FastAPI | API and application logic |
| ASR | Sarvam Saaras, subject to benchmarking | Speech-to-text |
| TTS | Sarvam Bulbul, subject to language testing | Text-to-speech |
| Conversation layer | LLM with structured outputs | Intent and field extraction |
| Database | PostgreSQL | Users, patients, doctors, slots and appointments |
| Notifications | WhatsApp Cloud API or SMS provider | Booking notifications |
| Containers | Docker | Reproducible development and deployment |
| Testing | Pytest + frontend tests | Unit, integration and workflow testing |

### Integration rules

- Keep provider-specific code inside dedicated adapters.
- Store API keys in environment variables or a secrets manager.
- Never expose provider credentials to the frontend.
- Add timeouts and controlled retries to external API calls.
- Handle rate limits and provider outages.
- Record the model/provider version used during evaluation.
- Verify current pricing, language support, retention policies and API limitations before selecting a provider.

The initial system may use hosted speech services. A fully offline implementation is not a requirement for this project.

---

## 10. Core Data Model

A suggested initial relational model:

### `callers`

| Field | Description |
|---|---|
| id | Primary key |
| display_name | Caller name, if collected |
| contact_number | Optional verified contact number |

### `patients`

| Field | Description |
|---|---|
| id | Primary key |
| display_name | Patient name |
| contact_number | Optional contact number |
| created_at | Creation timestamp |

### `doctors`

| Field | Description |
|---|---|
| id | Primary key |
| display_name | Doctor name |
| department_id | Department reference |
| active | Availability status |

### `departments`

| Field | Description |
|---|---|
| id | Primary key |
| name | Department or specialty |

### `appointment_slots`

| Field | Description |
|---|---|
| id | Primary key |
| doctor_id | Doctor reference |
| starts_at | Slot start time |
| ends_at | Slot end time |
| status | Available, booked or unavailable |

### `appointments`

| Field | Description |
|---|---|
| id | Primary key |
| patient_id | Patient reference |
| caller_id | Caller reference, where applicable |
| slot_id | Appointment slot |
| status | Pending, confirmed, cancelled or rescheduled |
| confirmed_at | Explicit confirmation timestamp |
| created_at | Creation timestamp |

### `conversation_sessions`

| Field | Description |
|---|---|
| id | Session identifier |
| caller_id | Optional caller reference |
| patient_id | Optional patient reference |
| state | Current workflow state |
| created_at | Session creation timestamp |
| ended_at | Session end timestamp |

### Data model notes

- Use synthetic records during development.
- Avoid storing raw audio by default.
- If audio is required for an evaluation dataset, obtain informed consent and define access, retention and deletion rules.
- Do not store unnecessary medical information.
- Add database constraints and transaction handling to prevent double booking.

---

## 11. Conversation State Machine

The booking workflow should be deterministic and independently testable.

```mermaid
stateDiagram-v2
    [*] --> Listening
    Listening --> Transcribing
    Transcribing --> Understanding
    Understanding --> Clarification: Required field missing
    Understanding --> Validation: Candidate fields extracted
    Understanding --> Fallback: Repeated failure
    Clarification --> Listening
    Validation --> Clarification: Invalid or ambiguous field
    Validation --> AvailabilityCheck: Valid fields
    AvailabilityCheck --> Clarification: No suitable slot
    AvailabilityCheck --> AwaitingConfirmation: Slot available
    AwaitingConfirmation --> Listening: Caller corrects details
    AwaitingConfirmation --> Booking: Caller confirms
    AwaitingConfirmation --> Cancelled: Caller declines
    Booking --> Completed: Booking persisted
    Booking --> Fallback: Persistence failure
    Completed --> [*]
    Cancelled --> [*]
    Fallback --> [*]
```

The state machine should be implemented in backend logic rather than relying on the LLM to remember the workflow.

---

## 12. Speech and Dialect Evaluation

This is a central engineering component, not an optional demonstration feature.

### Dataset scope

Begin with a small, consent-based dataset of Kannada-English speech.

Include:

- Kannada-only utterances.
- English-only utterances.
- Kannada-English code-switching within a sentence.
- Common local words and expressions.
- Names, dates, times and department names.
- Different speaking speeds.
- Quiet and moderately noisy environments.
- Regional variation, where speakers can be recruited.

Do not label a speaker's dialect based on location alone. Record only the linguistic and demographic metadata that participants have explicitly agreed to provide and that is necessary for the study.

### Dataset collection protocol

1. Define the evaluation tasks and consent process.
2. Prepare prompts that cover booking, correction, clarification and cancellation.
3. Collect natural speech from consenting participants.
4. Create human-verified reference transcripts.
5. Remove or replace unnecessary personal identifiers.
6. Split data by speaker, not merely by recording, to reduce speaker leakage.
7. Keep the test set separate from prompt development and tuning.
8. Document recording conditions and dataset limitations.

### Baseline comparison

Compare at least two ASR configurations or providers using the same recordings.

Possible comparisons:

- A language-selected or language-constrained transcription workflow.
- A multilingual or code-mixed transcription workflow.
- A second ASR provider, if available and affordable.

Do not assume one approach will perform better. Measure it.

### Evaluation metrics

| Metric | Purpose |
|---|---|
| Word Error Rate (WER) | Measures word-level transcription errors |
| Character Error Rate (CER) | Measures character-level transcription errors |
| Entity Accuracy | Measures correct recognition of names, dates, times and departments |
| Intent Accuracy | Measures whether the requested action was identified correctly |
| Slot/Field Accuracy | Measures correctness of extracted booking fields |
| Task Completion Rate | Measures successful completion of the booking workflow |
| Correction Rate | Measures how often users must correct the system |
| Escalation Rate | Measures how often the system needs human assistance |
| Response Latency | Measures interaction delay |

Report results separately for each speech condition. An overall average can hide poor performance on code-mixed or regionally varied speech.

### Evaluation cautions

- Normalise transcripts consistently before calculating WER and CER.
- Define how English words embedded in Kannada speech are represented.
- Use human review for consequential entity errors.
- Do not treat ASR confidence scores as proof that a transcription is correct.
- Report sample size and limitations alongside every metric.
- Do not claim dialect robustness from a small convenience sample.

---

## 13. Security, Privacy and Safety

Although the initial deployment uses synthetic clinic data, the application should be designed with privacy and security in mind.

### Security controls

- Authentication for administrative endpoints.
- Role-based access for clinic staff.
- Input validation on all API endpoints.
- Parameterised database access through the ORM.
- Rate limiting for sensitive endpoints.
- Secure session management.
- HTTPS in deployment.
- Secrets stored outside source control.
- Audit events for appointment creation, modification and cancellation.
- Automated tests for access-control failures.

### Privacy controls

- Collect only the data required for the booking.
- Separate caller details from patient details.
- Obtain consent before sending notifications.
- Avoid retaining audio unless explicitly needed for the research evaluation.
- Provide a clear retention policy for recordings and transcripts.
- Restrict access to evaluation data.
- Use synthetic data for demonstrations and screenshots.

### Safety controls

- Do not diagnose or recommend treatment.
- Do not infer or invent patient details.
- Confirm consequential fields before committing an action.
- Make uncertainty visible.
- Provide a human fallback.
- Do not present a notification delivery failure as a booking failure if the booking itself succeeded.
- Do not imply that the system is operated by or officially affiliated with a real hospital.

---

## 14. User Interface Requirements

The interface should prioritise usability over visual complexity.

### Main screen

- Clear microphone button.
- Visible recording state.
- Live or completed transcript.
- Assistant response text.
- Spoken response playback.
- Clear retry and stop controls.
- Language indicator that does not lock the conversation to one language.
- Accessible typography and high-contrast controls.

### Booking summary

Before committing a booking, display:

- Patient name.
- Department.
- Appointment date.
- Appointment time.
- Caller relationship, if relevant.
- A clear confirm and edit action.

### Error states

The UI should distinguish between:

- Microphone permission denied.
- No speech detected.
- Transcription failed.
- Speech was not understood.
- Required information is missing.
- No appointment slot is available.
- Booking failed.
- Booking succeeded but notification failed.

---

## 15. Project Milestones

Proposed schedule: 6–8 weeks. Adjust based on available time, API access and participant recruitment.

| Phase | Work | Deliverable |
|---|---|---|
| Week 1 | Requirements, architecture, provider evaluation and UI wireframe | Approved scope and technical design |
| Week 2 | Microphone interface, ASR integration and transcript display | Working speech-to-text prototype |
| Week 3 | Intent extraction, structured fields and conversation state | Conversation engine |
| Week 4 | Clinic database, availability and booking APIs | Functional simulated booking backend |
| Week 5 | TTS, confirmation workflow and family-assisted booking | End-to-end voice booking |
| Week 6 | Error handling, security checks and optional notifications | Feature-complete prototype |
| Week 7 | Dataset collection and ASR comparison | Evaluation dataset and results |
| Week 8 | Testing, documentation, demo and final report | Final project submission |

If the project must be completed in six weeks, reduce notification and dialect-dataset ambitions before cutting validation, confirmation or testing.

---

## 16. Acceptance Criteria

The initial release is complete when:

- [ ] A user can submit voice input through the frontend.
- [ ] Kannada and English speech can be transcribed using the selected ASR configuration.
- [ ] The system can process tested Kannada-English code-mixed examples.
- [ ] Appointment intent and required fields are extracted into a defined schema.
- [ ] Missing or ambiguous fields trigger clarification.
- [ ] A caller can book for a different patient.
- [ ] Availability is checked against the backend.
- [ ] A booking cannot be committed without explicit confirmation.
- [ ] Corrections update the pending booking summary.
- [ ] Duplicate or conflicting bookings are prevented.
- [ ] Spoken confirmation is available.
- [ ] Repeated failures trigger a controlled fallback.
- [ ] Unit and integration tests cover the critical booking workflow.
- [ ] ASR and task-completion evaluation results are documented.
- [ ] Synthetic data is used in the public demonstration.

---

## 17. Risks and Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Poor code-mixed recognition | Incorrect booking details | Benchmark providers and confirm critical fields |
| Dialect variation | Reduced recognition accuracy | Recruit local speakers and report subgroup results |
| LLM extracts incorrect fields | Wrong appointment | Schema validation and deterministic backend checks |
| API outage | Interrupted interaction | Timeouts, retries and a clear fallback |
| High API costs | Limited testing | Short recordings, usage limits and provider comparison |
| Notification failure | User may not receive confirmation | Separate booking status from notification status |
| Low participant availability | Weak evaluation | Start recruitment early and document sample limitations |
| Scope expansion | Missed deadline | Keep the first release to appointment administration |

---

## 18. Demonstration Plan

A final demonstration should show more than a successful happy path.

Recommended scenarios:

1. Kannada-only appointment request.
2. English-only appointment request.
3. Kannada-English code-switching within one utterance.
4. Caller books an appointment for a parent.
5. Caller corrects the requested date.
6. ASR misunderstands a department name and the assistant asks for confirmation.
7. Requested slot is unavailable.
8. Caller declines the final booking summary.
9. Repeated recognition failure triggers fallback.
10. Appointment succeeds while the notification provider fails.

For each scenario, show the transcript, extracted fields, validation result, state transition and final backend outcome.

---

## 19. Final Deliverables

1. React voice-first frontend.
2. FastAPI backend.
3. ASR and TTS provider adapters.
4. Conversation state machine.
5. Simulated clinic and appointment database.
6. Explicit confirmation and family-assisted booking workflow.
7. Automated tests.
8. Consent-based speech evaluation dataset, subject to participant availability.
9. ASR and end-to-end evaluation report.
10. Architecture diagram and API documentation.
11. Setup instructions and reproducible Docker configuration.
12. Demonstration video and final project report.

---

## 20. Future Scope

Only after the initial system is evaluated successfully:

- Add another regional language based on participant access.
- Evaluate additional dialects and accents.
- Support inbound and outbound telephone calls.
- Add clinic staff dashboards.
- Integrate with a real appointment system through an authorised API.
- Evaluate on-device speech processing.
- Add accessibility features for hearing or speech impairments.

These are future directions, not initial-release commitments.

---

## 21. Project Success Definition

Vachana should not be judged by the number of languages listed on its landing page or by whether it can produce a fluent-sounding response.

Its success should be measured by whether it can reliably complete a clearly scoped administrative task with a real-world style multilingual conversation.

The central research question is:

> **How does code-mixed and regionally varied speech affect the accuracy and completion rate of voice-based healthcare appointment workflows, and which combination of speech recognition, clarification and validation produces the most reliable outcome?**

That question gives the project a measurable engineering objective and a defensible evaluation component.

---

## 22. Initial Implementation Priority

Build in this order:

1. Simulated clinic API and database.
2. Deterministic appointment state machine.
3. Text-based conversation prototype.
4. Structured intent and field extraction.
5. Voice input and ASR integration.
6. Clarification and confirmation.
7. TTS responses.
8. Evaluation harness and test dataset.
9. Optional WhatsApp/SMS notification.

**Do not start by building a sophisticated voice interface.** First prove that the backend can safely complete an appointment workflow from structured input. Then add speech as the input and output layer.
