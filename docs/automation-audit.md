# LOKA automation audit and implementation notes

## Current execution path

Voice capture and Sarvam transcription feed the dynamic NLU router and constrained `IntentParser`. `ParsedUtterance.intents` becomes an ordered `ActionSequence`. App launch and direct capabilities are resolved by `CapabilityResolver`; UI automation opens the requested app and repeatedly calls the UI planner with a sanitized `ScreenSnapshot` and this run's action history. The accessibility service re-captures the tree and checks the screen fingerprint before each action. The loop verifies visible evidence before reporting completion and stops before final send/submit actions.

## Findings

- The workflow loop already supports sequential actions and a bounded action history. It is a sequence of re-planned UI actions, not a persisted dependency graph: a planner response is one next action and the next observation determines what is safe to do next.
- Generic app categories and URL/search handling already exist across `AppInventoryScanner`, `CapabilityResolver`, `IntentParser`, and the UI planner. Installed apps are discovered through Android package and intent APIs.
- An explicit domain visit could reach UI automation with no target app, though. Standalone `visit`/`go to`/`navigate to` domain requests now use the generic browser capability, while `Search Google for youtube.com` remains a search intent.
- Target selection was the main grounding gap: the planner could choose among nodes with coarse `top`/`middle`/`bottom` and `inWebView` hints, while the local fallback chose the first token-matching node. Captured metadata retained only one ancestor label, so browser toolbar and page controls could look equivalent.
- Action execution already guarded stale screens with fingerprints, but text entry previously trusted `ACTION_SET_TEXT` without confirming focus and the entered value.
- Conversation context is retained for clarification and within one UI run. There is no general durable cross-turn UI task context, URL extraction, or reliable tree-only representation for every custom/unlabelled control. Such screens can still require clarification or manual handling.
- The Android execution surface cannot be validated in JVM tests; browser accessibility trees differ by browser, site, version, and device.

## Changes

- Added sanitized `hierarchyPath` metadata and included it in screen fingerprints and planner payloads.
- Added `UiTargetGrounding`, a context-aware collision guard that redirects a browser-chrome search choice to a uniquely ranked page search control when page context is explicit. Equal candidates stop safely.
- Search icon buttons receive actionable-target weight even when Android omits WebView metadata, covering identical “Search” labels in a website header and browser toolbar when their ancestor paths distinguish the regions.
- Added post-`ACTION_SET_TEXT` focus and text verification before optional IME submission. Existing fingerprint revalidation remains in place.
- Routed standalone domain navigation through the generic browser capability and made two bare app destinations (for example, YouTube and Gmail) separate ordered actions.
- Added offline train and held-out evaluation examples under `app/src/test/resources/nlu/`. Evaluation examples are not included in planner prompts or training input.
- Added pure regression tests for browser address/page search disambiguation, ambiguous page fields, and ordinary URL navigation.

## Evaluation status

The unit regression cases provide scenario coverage, not a real-device target accuracy benchmark. Before this change, the deterministic fallback selected the first matching node (the address bar in the regression fixture); the new guard selects the unique page search field and refuses the tied-field fixture. This is 0/1 correct target for the one unique-target fixture before and 1/1 after, with the ambiguous fixture changing from arbitrary selection to safe refusal. These constructed-fixture counts must not be interpreted as broad application accuracy. The remaining evaluation set defines 15 held-out cases; real device/emulator success rates and NLU metrics require execution against those cases on Android.

## Regression scope

Existing `LokaEngineTest`, `UiAutomationTest`, and `AndroidControlEvalTest` cover intent parsing, planner contracts, settings, scrolling, safety, and AndroidControl-style trajectories. The new tests cover page-versus-browser search grounding. Emulator coverage is still required for the 10 mandatory workflows in `mdfiles/improve.md`, multiple browser/site combinations, screen sizes, and accessibility trees that omit labels or WebView hierarchy.
