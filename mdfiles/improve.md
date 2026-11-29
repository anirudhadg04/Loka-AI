# LOKA — Improve Natural Language Understanding, Multi-Instruction Planning & Dynamic App Resolution

## Objective

Improve LOKA's ability to understand and execute arbitrary, naturally spoken, multi-step instructions.

The current implementation struggles with:
- Multiple instructions within one utterance.
- Nested instructions and sequential dependencies.
- Colloquial language and alternative expressions.
- Distinguishing website navigation from search operations.
- Resolving generic application references such as "open browser".
- Maintaining context between consecutive actions.
- Recovering when an application or UI element cannot be found.

**Important:** You already have access to the complete LOKA codebase. Inspect the existing implementation before proposing or modifying anything. Reuse existing components wherever possible. Do not introduce duplicate parsers, planners, executors or services.

## 1. Diagnose the Existing Architecture

Inspect the relevant components, including:

- `SarvamNluClient.kt`
- `IntentParser.kt`
- `LokaAccessibilityService.kt`
- `chooseNextUiStep`
- `UiNodeSummary`
- `ScreenSnapshot`
- Existing action models and execution pipeline.
- Application discovery and package resolution.
- Conversation and task context management.

Trace the complete lifecycle:

Voice input → Sarvam transcription → NLU → intent parsing → task planning → action execution → UI verification.

Identify precisely where multiple instructions are:
1. Lost during transcription.
2. Incorrectly interpreted.
3. Collapsed into a single intent.
4. Converted into an incorrect action.
5. Executed without respecting dependencies.

Do not assume the problem is exclusively in Sarvam. Establish the actual root causes.

## 2. Implement Robust Multi-Instruction Understanding

LOKA must understand entire natural-language instructions as unified workflows.

Example:

"Open a web browser on this device, search up youtube.com and inside YouTube search for a quantum mechanics lecture and play any one of the videos you find there."

Expected decomposition:

1. Resolve and launch an available browser.
2. Navigate to https://youtube.com.
3. Identify the YouTube search interface.
4. Search for "quantum mechanics lecture".
5. Identify available video results.
6. Select a result.
7. Verify playback.

Support:
- Sequential instructions.
- Multiple independent instructions.
- Nested instructions.
- Conditional instructions.
- Follow-up instructions.
- Corrections during execution.
- References to previously identified UI elements.
- Natural conversational language.

Do not rely on simple keyword splitting or predefined command templates.

Use the existing Sarvam integration as appropriate. Improve the structured NLU output and planning logic rather than unnecessarily replacing the language model.

## 3. Introduce or Improve Structured Task Planning

Ensure the existing planner can represent workflows with multiple dependent actions.

Each action should contain:

- Unique action ID.
- Action type.
- Target application or UI element.
- Required parameters.
- Dependencies.
- Execution status.
- Success condition.
- Failure handling strategy.

Example internal representation:

{
  "intent": "multi_step_workflow",
  "steps": [
    {
      "id": 1,
      "action": "launch_default_browser",
      "depends_on": []
    },
    {
      "id": 2,
      "action": "navigate_url",
      "url": "https://youtube.com",
      "depends_on": [1]
    },
    {
      "id": 3,
      "action": "search_in_current_app",
      "query": "quantum mechanics lecture",
      "depends_on": [2]
    },
    {
      "id": 4,
      "action": "select_result",
      "index": 1,
      "depends_on": [3]
    },
    {
      "id": 5,
      "action": "verify_playback",
      "depends_on": [4]
    }
  ]
}

Adapt this to LOKA's actual existing data models. This example is illustrative, not a requirement to introduce an incompatible schema.

Validate model-generated output before execution.

## 4. Improve Application and Capability Resolution

Current failure:

User: "Open a web browser."

LOKA: "I couldn't find the Web Browser app on this device."

This is incorrect behaviour.

A generic application description should resolve to an available application capable of fulfilling the requested operation.

Implement capability-based resolution using Android PackageManager and appropriate intent resolution.

Examples:

| User instruction | Expected resolution |
|---|---|
| Open browser | Available default browser |
| Open internet | Available browser |
| Visit youtube.com | Browser navigation |
| Open Chrome | Chrome specifically |
| Search YouTube for music | YouTube search |
| Open settings | Android Settings |

Distinguish between:
- Explicit application requests.
- Generic application categories.
- Website destinations.
- Search queries.
- Android system capabilities.

If a generic application is requested, discover available candidates rather than searching for an application literally named "Web Browser".

Respect explicit user preferences when selecting applications.

## 5. Improve URL and Search Intent Classification

Distinguish these operations correctly:

"Search Google for YouTube"
→ Search engine query.

"Search up youtube.com"
→ Navigate to the URL.

"Go to YouTube"
→ Open YouTube or navigate to its website, depending on available application resolution and context.

"Search YouTube for quantum mechanics"
→ Search within YouTube.

"Search the web for quantum mechanics"
→ Web search.

Account for colloquial expressions such as:
- Look up.
- Search up.
- Find.
- Go to.
- Visit.
- Open.
- Browse.
- Check out.

Do not rely solely on literal keyword matching. Consider the semantic relationship between the requested operation and its target.

## 6. Implement Execution Context Management

Maintain the state required to understand follow-up instructions.

Example:

User: Open YouTube.

LOKA: Opens YouTube.

User: Search for Minecraft.

LOKA: Searches within YouTube.

User: Open the second result.

LOKA: Selects the second result.

User: Go back and search Roblox instead.

LOKA: Returns to the appropriate search context and performs the correction.

Context should include relevant information such as:

- Current application.
- Current package.
- Current screen.
- Current URL or page context, when available.
- Current task.
- Completed actions.
- Pending actions.
- Previously identified UI elements.
- Recent search queries.
- Relevant conversation references.

Ensure stale UI node IDs are not reused after the screen changes.

## 7. Improve Dynamic UI Discovery

LOKA should not require developers to hardcode every application's buttons and navigation paths.

Use the existing AccessibilityService and sanitized UiNodeSummary infrastructure.

The agent should dynamically:
1. Inspect the current accessibility hierarchy.
2. Understand the available interactive elements.
3. Match the user's intended action to relevant UI elements.
4. Identify the correct target.
5. Execute the action.
6. Inspect the resulting screen.
7. Verify whether the intended state was reached.

Handle:
- Unlabelled controls.
- Dynamic layouts.
- Scrollable containers.
- Multiple similar buttons.
- Dialogs and permission prompts.
- Navigation changes.
- Apps with incomplete accessibility metadata.

Maintain existing privacy restrictions. Do not introduce screenshot transmission or additional sensitive-data collection without an explicit architectural justification.

## 8. Execution Verification and Recovery

Never assume an action succeeded merely because an accessibility click or navigation request was issued.

After each important action:
- Inspect the updated UI state.
- Verify the expected outcome.
- Mark the action as completed only when its success condition is satisfied.
- Retry only when safe.
- Re-plan when the UI differs from expectations.
- Stop or request clarification when recovery is not possible.

A failed action must not silently cause all dependent actions to execute against the wrong screen.

Avoid infinite retries and duplicate actions.

## 9. Create a LOKA-Specific NLU Evaluation Dataset

Create a version-controlled dataset in the project, following the existing repository conventions.

Include examples for:

1. Single instructions.
2. Two-step workflows.
3. Five-to-ten-step workflows.
4. Cross-application workflows.
5. Nested instructions.
6. Conditional instructions.
7. Contextual references.
8. Mid-execution corrections.
9. Ambiguous instructions.
10. English, Hinglish and Kannada-English code-mixed instructions.

Example:

Input:
"Open YouTube, search for Minecraft, play the first video, then reduce the volume."

Expected output:
A validated ordered workflow with the correct action dependencies.

Create a separate evaluation set that is not used as training or few-shot input.

Evaluate:
- Intent classification accuracy.
- Action decomposition accuracy.
- Entity extraction accuracy.
- Action ordering accuracy.
- Dependency correctness.
- Context resolution accuracy.
- End-to-end execution success rate.

Do not claim improvement based solely on valid JSON generation.

## 10. Regression Tests

Use the following instructions as mandatory regression cases:

A. "Open browser."

B. "Visit youtube.com."

C. "Open YouTube and search for Minecraft."

D. "Open browser, visit GitHub, search for LOKA."

E. "Open YouTube, search for quantum mechanics lectures and play the first video."

F. "Open YouTube, search for Minecraft, then search for Roblox instead."

G. "Open Settings, enable WiFi and return to the home screen."

H. "Open Chrome, visit GitHub, find the repository named LOKA and open it."

I. "Find a browser on this device and open YouTube."

J. "Open YouTube and Gmail."

Test NLU output independently from Android execution. Also test complete end-to-end workflows on a real device or emulator where possible.

## Implementation Constraints

- Preserve the existing Kotlin architecture.
- Preserve Sarvam integration unless an evidenced technical limitation requires modification.
- Reuse existing action models and execution infrastructure.
- Do not hardcode application-specific workflows.
- Do not introduce unnecessary dependencies.
- Do not compromise Android permissions or privacy restrictions.
- Do not replace AccessibilityService with coordinate-based automation.
- Maintain backward compatibility with existing LOKA functionality.
- Keep the system modular so alternative NLP backends can be integrated later.
- Ensure all model-generated actions are validated against supported capabilities and safety policies.

## Required Deliverables

1. Architecture audit identifying actual root causes.
2. Proposed changes and affected files.
3. Updated NLU and task-planning implementation.
4. Improved application and URL resolution.
5. Context-aware sequential execution.
6. Execution verification and recovery.
7. Custom NLU evaluation dataset.
8. Automated regression tests.
9. Before-and-after evaluation results.
10. Updated architecture documentation.

## Execution Instructions

First inspect the entire relevant execution pipeline and document the root causes.

Then provide a concise implementation plan identifying the files that need modification.

Proceed with implementation using the existing architecture.

Do not stop after producing a design document. Implement, test and verify the changes.

If a requirement cannot be implemented because an existing component lacks a necessary capability, document the limitation rather than fabricating a successful implementation.

The end goal is for LOKA to understand and execute arbitrary natural-language workflows, rather than merely recognize a fixed set of predefined voice commands.


