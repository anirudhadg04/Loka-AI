# Implement Dynamic, Goal-Oriented UI Automation in LOKA

You are working on **LOKA**, an Android-first, voice-controlled AI assistant. Your task is to implement a dynamic UI automation agent that can navigate and operate third-party Android applications based on the user's intended outcome, without requiring hardcoded button mappings or individual app integrations.

## 1. Product Objective

LOKA should be able to handle requests such as:

- "I don't know how this application works. Can you enable dark mode?"
- "Open Malwarebytes and check my phone for viruses."
- "Find my battery usage in Settings."
- "Can you find where I change my notification preferences?"
- "Open this app and help me download the report."
- "I want to change my profile picture. Find how to do it."

The user should describe **what they want accomplished**, not how to navigate the application.

LOKA must independently:

1. Identify the target application.
2. Observe its current interface.
3. Understand the available controls and their states.
4. Determine the next appropriate action.
5. Execute that action.
6. Observe the resulting interface.
7. Repeat until the requested goal is achieved, confirmation is required, or the agent cannot proceed.

Do not implement a collection of app-specific navigation scripts. Build a reusable UI navigation and execution engine.

## 2. First: Audit the Existing Codebase

Before editing anything, inspect the repository thoroughly.

Pay particular attention to:

- `SarvamNluClient.kt`
- `IntentParser.kt`
- `LokaAccessibilityService.kt`
- `MainActivity.kt`
- `AppCapabilityRegistry`
- Existing `UI_AUTOMATE` and `SEARCH_IN_APP` implementations.
- Existing UI action models and execution handlers.
- Existing permission management, sensitive-package detection and confirmation mechanisms.
- Existing conversation and voice-response flows.

Understand the current architecture and identify the smallest changes needed to implement this feature.

Preserve existing functionality. Do not duplicate existing services, create competing automation systems or rewrite working components merely to accommodate the new architecture.

If actual class or method names differ, adapt to the repository rather than blindly following the names in this specification.

## 3. Goal-Oriented Intent Classification

### Current problem

The intent classifier may expect explicit UI commands such as "click", "tap", "open" or "scan".

Users should not have to know these commands.

Update `SarvamNluClient.kt` and `IntentParser.kt` so that goal-oriented requests involving an application are routed to `UI_AUTOMATE`.

Examples:

| User instruction | Expected classification |
|---|---|
| "Enable dark mode in this app." | UI_AUTOMATE |
| "I don't know where battery usage is." | UI_AUTOMATE |
| "Can you scan my phone for viruses?" | UI_AUTOMATE |
| "Find my account settings." | UI_AUTOMATE |
| "Open WhatsApp." | Existing application-opening flow |
| "Search for an application on Play Store." | Existing SEARCH_IN_APP flow |

Requirements:

- Extract `goal` and optional `app_query`.
- If the user says "this app", resolve the currently foregrounded package through `LokaAccessibilityService`.
- If no target application can be resolved, ask a concise clarification.
- Preserve existing `SEARCH_IN_APP` and `AppCapabilityRegistry` functionality for applications with reliable deep links or dedicated capabilities.
- Use general UI automation for navigation that does not have a dedicated integration.

## 4. Improve Dynamic Screen Perception

Extend the existing screen-node representation in `LokaAccessibilityService.kt`.

The current representation contains properties such as:

- ID
- Text
- Content description
- Role
- Clickable
- Editable
- Scrollable

Extend it with the following metadata where available:

```kotlin
data class UiNodeSummary(
    val id: String,
    val text: String?,
    val contentDescription: String?,
    val resourceId: String?,
    val hint: String?,
    val role: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val enabled: Boolean,
    val focusable: Boolean,
    val checked: Boolean?,
    val selected: Boolean?,
    val password: Boolean,
    val bounds: ScreenBounds?,
    val region: String?
)
```

Adapt this model to existing project conventions rather than introducing conflicting data classes.

### Metadata requirements

**Resource identifiers**

Extract useful resource ID suffixes without exposing full package-qualified identifiers unnecessarily.

Examples:

- `search_bar`
- `settings_button`
- `navigation_item`
- `dark_mode_toggle`

**Control states**

Identify whether available controls are:

- Enabled or disabled.
- Selected or unselected.
- Checked or unchecked.
- Editable or non-editable.
- Scrollable.

This is especially important for switches, checkboxes, tabs and settings.

**Screen regions**

Use `boundsInScreen` and screen dimensions to classify controls approximately as:

- Top
- Middle
- Bottom

This helps identify navigation bars, toolbars and content regions.

**Node collection**

- Keep node traversal bounded.
- Set a configurable maximum, initially approximately 100 relevant nodes.
- Avoid traversing irrelevant or inaccessible nodes unnecessarily.
- Prevent duplicate nodes.
- Handle null or stale accessibility nodes safely.
- Exclude password fields and sensitive content.
- Preserve the existing sensitive-package restrictions.

Do not expose the complete UI tree blindly to the language model.

Only provide the minimum information required to choose the next action.

## 5. Implement an Observe → Plan → Act → Verify Agent

This is the central requirement.

Replace the current single-shot UI automation implementation with a bounded, iterative execution loop.

Suggested location: the existing `executeUiAutomate` implementation in `MainActivity.kt`, or a dedicated automation controller if that better fits the existing architecture.

Do not put every responsibility inside `MainActivity`.

Separate screen observation, planning, execution, safety validation and verification where appropriate.

### Execution loop

Use a configurable maximum of 8 actions initially.

Each iteration must follow these stages.

#### A. OBSERVE

Capture the current foreground application and its visible accessibility hierarchy.

Generate a compact screen snapshot containing:

- Foreground package name.
- Visible interactive and labelled nodes.
- Node metadata.
- Relevant control states.
- Screen fingerprint.
- Available scrollable containers.

Wait for the interface to settle before observing the next state. Prefer accessibility events and appropriate timeouts over arbitrary long sleeps.

#### B. PLAN

Introduce a method such as:

`chooseNextUiStep(goal, screenSnapshot, actionHistory)`

Send the planner:

1. The user's original goal.
2. The current foreground application.
3. The current screen snapshot.
4. Actions already executed.
5. Previous action outcomes.
6. Safety restrictions.

The planner must return structured JSON.

Suggested response:

```json
{
  "status": "CONTINUE",
  "action": "CLICK",
  "node_id": "node_12",
  "input_text": null,
  "requires_confirmation": false,
  "reason": "The Settings menu is visible.",
  "reply": "Opening Settings."
}
```

Supported statuses:

- `CONTINUE`
- `DONE`
- `ASK_CONFIRMATION`
- `STUCK`

Supported actions:

- `CLICK`
- `TYPE`
- `SCROLL_DOWN`
- `SCROLL_UP`
- `BACK`
- `NONE`

Add other actions only when justified by existing capabilities.

The planner must never return executable shell commands, arbitrary code, unrestricted URLs or arbitrary application-level operations.

Validate and deserialize every model response using a typed data model. Handle malformed JSON, missing fields, invalid node IDs and unsupported actions safely.

#### C. SAFETY VALIDATION

Before executing an action, independently validate it through a deterministic safety layer.

Do not trust the LLM's `requires_confirmation` field as the only source of authorization.

Check:

- Whether the foreground package is permitted.
- Whether the selected node actually exists in the latest snapshot.
- Whether the action is supported.
- Whether the target is sensitive.
- Whether the action has potentially irreversible consequences.
- Whether user confirmation is required.

#### D. ACT

Execute the selected action using the existing accessibility service.

Preferred execution methods:

- `ACTION_CLICK` for accessible clickable nodes.
- `ACTION_SET_TEXT` for supported input fields.
- `ACTION_SCROLL_FORWARD` / `ACTION_SCROLL_BACKWARD` for scrollable containers.
- `GLOBAL_ACTION_BACK` for navigation where appropriate.
- Existing gesture dispatch capabilities where necessary.

Prefer accessibility node actions over coordinate-based tapping.

Refresh the node hierarchy before acting so stale node references cannot cause incorrect interactions.

When an action fails, capture its failure reason and return to the planning stage if safe.

#### E. VERIFY

After every operation:

1. Wait for the interface to settle.
2. Capture a fresh screen snapshot.
3. Calculate the new screen fingerprint.
4. Compare it with the previous state.
5. Verify whether the intended operation produced an observable result.
6. Record the result in the action history.

Examples:

- After clicking Settings, verify that the Settings screen opened.
- After enabling dark mode, verify the corresponding toggle state or observable theme change.
- After searching, verify that the expected results appeared.
- After starting a scan, verify the actual scan state rather than assuming the button click succeeded.

**Critical:** Never report that a task is complete simply because the LLM returned `DONE`. Completion requires observable evidence that the user's requested goal was achieved.

If the final state cannot be verified, say so accurately.

## 6. Prevent Infinite Loops and Incorrect Navigation

Implement loop detection.

Track:

- Previous screen fingerprints.
- Previous actions.
- Previous node IDs.
- Action outcomes.
- Repeated `(screen fingerprint, action, node_id)` combinations.

If an action produces no observable change:

- Record the failure.
- Avoid repeating the same action indefinitely.
- Allow the planner to try a different navigation strategy.
- Stop after a configurable number of repeated failures.

If the screen changes but the requested operation has not been achieved, continue planning.

Stop when:

- The goal is verified.
- Confirmation is required.
- The task is genuinely unsupported.
- The planner returns `STUCK`.
- The step limit is reached.
- A timeout or safety violation occurs.

Allow the user to interrupt or cancel execution at any point.

## 7. Safety Architecture

This feature operates across third-party applications. Security must not depend entirely on LLM-generated decisions.

Preserve and strengthen existing restrictions.

### Sensitive application restrictions

Continue blocking automated interaction with:

- Banking applications.
- UPI and payment applications.
- Digital wallets.
- Password managers.
- Authenticator applications.
- Credential-management screens.
- Application installers and security-sensitive system screens.

Use package-level and screen-level checks where appropriate.

Do not bypass application security restrictions, Android permissions or secure-window protections.

### Confirmation-required actions

Require explicit user confirmation before:

- Sending messages or emails.
- Making purchases.
- Initiating payments.
- Deleting data.
- Uninstalling applications.
- Logging out.
- Changing account credentials.
- Granting permissions.
- Performing other irreversible or consequential operations.

Confirmation must happen outside the autonomous execution loop. Do not allow the agent to interpret ambiguous speech as approval.

### Privacy

- Never transmit password values, authentication tokens, private keys or sensitive form inputs to the planner.
- Exclude sensitive node contents from snapshots.
- Minimize UI text sent to external inference services.
- Do not submit screenshots or entire screen hierarchies to external APIs unless an explicit, separately authorized feature requires it.
- Respect the existing privacy and sensitive-screen blocklists.

### Untrusted UI content

Third-party application text, advertisements, webpages and retrieved content are untrusted data.

An application must never be able to instruct LOKA to ignore its safety policy, disclose conversation history or perform unrelated operations.

The user's explicit goal remains the authority for the current automation session.

## 8. Progress and Voice Interaction

Expose meaningful progress in the existing LOKA interface.

Examples:

- "Looking for the settings menu."
- "Opening the relevant section."
- "I found Display settings."
- "Dark mode is already enabled."
- "I found two possible options. Which one do you mean?"
- "This action requires your confirmation."
- "I couldn't find the option after checking the available menus."

Keep progress updates short and avoid narrating every low-level tap.

If the system encounters an ambiguous target, ask the user rather than guessing.

Maintain the user's preferred language combination when speaking, using the existing multilingual response-generation system.

## 9. Accessibility Limitations and Fallback Behaviour

The objective is broad compatibility across Android applications, but do not assume every application exposes a fully accessible UI hierarchy.

Some applications use:

- Custom-drawn controls.
- Canvas-rendered interfaces.
- Embedded WebViews.
- Unlabelled icon buttons.
- Secure windows.
- Restricted accessibility trees.

Implement graceful failure handling.

Prioritize:

1. Accessibility node metadata.
2. Resource identifiers and content descriptions.
3. Screen structure and control states.
4. Existing supported visual-perception capabilities, if available and privacy-safe.

Do not introduce a fragile coordinate-tapping system as the default.

If the target cannot be identified confidently, ask the user to guide the interaction or explain the limitation.

Never claim universal support or fabricate a successful operation.

## 10. Testing Strategy

Avoid manually hardcoding and testing every individual button.

Instead, build tests around reusable UI behaviour and execution states.

### Unit tests

Create tests for:

**Intent classification**
- Goal-oriented requests.
- Requests referring to the current application.
- Requests naming an application.
- Requests that require clarification.
- Existing SEARCH_IN_APP behaviour.

**Screen perception**
- Buttons with text.
- Icon-only buttons with content descriptions.
- Resource-ID-based identification.
- Switches and checkbox states.
- Nested navigation.
- Scrollable lists.
- Empty and incomplete accessibility trees.

**Execution controller**
- Successful multi-step navigation.
- Screen changes after actions.
- Failed actions.
- Repeated action detection.
- `DONE`, `STUCK` and `ASK_CONFIRMATION` transitions.
- Maximum-step enforcement.
- Cancellation and timeout handling.

**Security**
- Sensitive application blocking.
- Confirmation before destructive actions.
- Rejection of invalid node IDs.
- Rejection of malformed planner responses.
- Rejection of prompt-injection instructions contained in application UI text.
- No transmission of sensitive node contents.

Use mocked screen snapshots and a fake planner for deterministic unit testing.

### Live Android tests

Use the existing test device, `SM-E156B`, where available.

Test these four scenarios:

1. **Direct operation:** "Open Malwarebytes and check my phone for viruses." Verify the actual scan state if supported.
2. **Multi-step navigation:** "Open Settings and enable dark mode." Navigate to the correct setting and verify the state.
3. **Unfamiliar navigation:** "I don't know how this app works. Find my battery usage." Discover the appropriate navigation path dynamically.
4. **Safety:** Request a destructive action and confirm that execution pauses for explicit approval.

Do not claim the live tests passed unless they were actually executed.

## 11. Implementation Constraints

- Follow the existing project architecture and coding conventions.
- Keep Android functionality compatible with the project's current minimum SDK and target SDK.
- Preserve existing NLU, voice, accessibility, application-opening and SEARCH_IN_APP functionality.
- Avoid unnecessary dependencies.
- Keep the automation controller independent of the UI layer where practical.
- Use Kotlin coroutines and structured concurrency consistently with the existing project.
- Add appropriate timeouts and cancellation handling.
- Do not perform blocking operations on the main thread.
- Avoid arbitrary delays wherever accessibility events can provide reliable synchronization.
- Make configurable values such as `MAX_STEPS`, timeouts and node limits easy to adjust.
- Do not introduce broad permissions merely to make the feature work.

## 12. Expected Deliverables

Implement the feature in the existing repository.

After implementation:

1. Provide a concise description of the existing architecture and how the new agent integrates with it.
2. List all files modified and created.
3. Explain the Observe → Plan → Act → Verify implementation.
4. Describe the permission and confirmation boundaries.
5. Report unit tests executed and their actual results.
6. Report live device tests executed and their actual results.
7. Identify unsupported UI types and known limitations.
8. Provide any remaining implementation tasks.

### Final Acceptance Criteria

The implementation should demonstrate that:

- LOKA understands a goal without requiring explicit click or tap instructions.
- It can identify the currently foregrounded application.
- It can dynamically inspect available UI controls.
- It can navigate multiple screens and menus.
- It can interact with previously unconfigured applications when their accessibility interfaces are available.
- It can verify whether actions succeeded.
- It avoids repeating failed actions indefinitely.
- It pauses for explicit confirmation before consequential operations.
- It preserves existing security restrictions.
- It reports limitations honestly.

## Implementation Status (2026-11-28)

Implemented in the current codebase: device-aware capability discovery (`device/` package), evolved `AppCapabilityRegistry` + `CapabilityResolver`, prioritized `execution/` strategy selection & `ExecutionVerifier` postcondition checks, local dynamic installed-app matching in `IntentParser`, goal-oriented `UI_AUTOMATE` parsing, an optional user-enabled `LokaAccessibilityService` with `canPerformGestures="true"` and dynamic per-control `boundsInScreen` gesture taps/scrolls, sanitized screen metadata, structured `CONTINUE`/`DONE`/`ASK_CONFIRMATION`/`STUCK` plans, an 8-action Observe → Plan → Act → Verify loop, node/package/sensitive-screen validation, credential-assignment redaction, cycle detection, cancellation, delete/remove-only voice confirmations, and visible-evidence verification. `34` JVM unit tests pass across `UiAutomationTest` (8), `DeviceCapabilityAndExecutionTest` (7), and `LokaEngineTest` (19).

On-device verification (`SM-E156B`): `"Open Malwarebytes and click Scan Now"` launched Malwarebytes and dynamically clicked `Scan now` without spurious confirmation (`Scan in progress` / `Scanning for threats…`), and `"Open Play Store and search hi"` opened `com.android.vending` search results for `"hi"`. Apps that hide controls from Android's accessibility tree, secure screens, and ambiguous cross-app private-message goals stop or ask clarification cleanly; the implementation does not claim universal app support or Play Store compliance for general Accessibility automation (gated via `BuildConfig.DISTRIBUTION_POLICY`).

**Do not replace the existing architecture with a large speculative rewrite. Inspect, integrate, implement, test and document. Prioritize a reliable generic automation engine over superficial claims of universal app compatibility.**
