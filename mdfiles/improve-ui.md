# Additional Requirement: UI Element Grounding and Accurate Button Selection

## Problem

LOKA frequently selects the wrong interactive UI element even when it understands the user's instruction correctly.

Example:

User instruction:
"Open youtube.com and search for quantum mechanics."

Current behaviour:
- Brave opens youtube.com.
- YouTube displays its search field near the top-right.
- Brave's own browser search/address bar appears at the bottom.
- LOKA incorrectly clicks Brave's bottom address/search bar instead of YouTube's search field.

This demonstrates a failure in UI element grounding and target disambiguation.

## 1. Understand UI Context, Not Just Element Labels

Do not select UI elements solely because their text, contentDescription or resourceId matches a keyword.

For every candidate element, consider:

- Current application package.
- UI hierarchy and parent-child relationships.
- Element's ancestor container.
- Whether it belongs to browser chrome or webpage content.
- Text and contentDescription.
- Resource ID.
- Class name and widget type.
- Clickability and enabled state.
- Visibility and screen bounds.
- Current screen and navigation context.
- Relationship to other nearby elements.

An element labelled "Search" inside Brave's browser toolbar must not be treated as equivalent to an element labelled "Search" inside YouTube's webpage.

## 2. Introduce Hierarchical UI Scoping

Before selecting an element, identify its logical UI region.

For browser applications, distinguish:

A. Browser chrome:
- Address bar.
- Browser search field.
- Navigation controls.
- Tabs.
- Browser menus.
- Bottom browser toolbar.

B. Webpage content:
- Website search fields.
- Website buttons.
- Navigation menus.
- Forms.
- Interactive content.

When the user requests an action inside a website, prioritize elements belonging to the webpage's content hierarchy.

Do not interact with browser chrome unless the requested action explicitly concerns browser navigation or browser functionality.

Use the AccessibilityNodeInfo hierarchy and available window information to establish this distinction. Do not assume that every browser exposes its webpage as a clearly labelled WebView.

## 3. Improve Target Disambiguation

When multiple elements match the requested action:

1. Retrieve all plausible candidate elements.
2. Determine their parent containers and semantic context.
3. Eliminate candidates outside the intended UI region.
4. Rank the remaining candidates based on semantic relevance and structural context.
5. Select only when confidence is sufficient.
6. Reinspect the screen after interaction.

For example:

User: "Search YouTube for quantum mechanics."

Candidate 1:
- Element: Brave address/search bar.
- Region: Browser toolbar.
- Purpose: Browser navigation.

Candidate 2:
- Element: YouTube search field.
- Region: Webpage content.
- Purpose: Website search.

Expected selection: Candidate 2.

Do not implement this as a hardcoded YouTube-specific exception. It must work across websites and applications.

## 4. Add UI Element Confidence Scoring

Implement or improve a target-selection mechanism that considers:

- Semantic match.
- UI hierarchy.
- Application and container context.
- Element type.
- Visibility.
- Clickability.
- Bounds and spatial relationships.
- Current task intent.

Avoid blindly selecting the first matching node.

Use configurable confidence thresholds.

If several candidates remain equally plausible, inspect additional UI context or request clarification rather than clicking arbitrarily.

## 5. Prevent Stale and Incorrect Node Selection

Before executing a click:

- Verify the node still belongs to the current accessibility tree.
- Verify that it is visible and enabled.
- Verify its bounds are valid.
- Verify that the screen has not changed since target selection.
- Re-resolve the node if the UI hierarchy has changed.

Do not reuse stale node IDs across screen transitions.

## 6. Execution Verification

After clicking a target:

- Inspect the updated screen.
- Verify that the intended control was activated.
- For a search field, verify that the expected field received focus.
- Confirm that text input was directed to the intended field.
- Verify the resulting search operation.

If the wrong control was activated, stop the current action sequence, recover safely and re-evaluate the UI hierarchy.

## 7. Generalization Tests

Test the grounding mechanism against:

1. Brave address bar versus YouTube search field.
2. Chrome address bar versus Google search field.
3. Browser navigation menu versus website navigation menu.
4. Website search field versus website login field.
5. Multiple buttons with identical labels.
6. Multiple search fields on the same page.
7. Scrollable containers with repeated buttons.
8. Dialog buttons versus background page buttons.
9. Bottom navigation versus webpage controls.
10. Custom UI elements with missing accessibility labels.

Test on different applications and screen sizes.

## Implementation Constraints

- Preserve LOKA's existing AccessibilityService architecture.
- Do not solve this using hardcoded screen coordinates.
- Do not introduce app-specific button-position mappings.
- Do not blindly select the first matching accessibility node.
- Preserve existing privacy and sanitized UI metadata restrictions.
- Use screenshots or vision-based grounding only as an explicitly justified fallback if accessibility metadata is insufficient, respecting existing privacy constraints.

## Deliverables

1. Root-cause analysis of incorrect UI target selection.
2. Improved UI element candidate extraction.
3. Context-aware element ranking.
4. Browser chrome versus webpage content discrimination.
5. Stale-node protection.
6. Post-action verification.
7. Automated UI grounding regression tests.
8. Before-and-after target-selection accuracy measurements.

The objective is to make LOKA understand WHICH interactive element the user intends to interact with, not merely identify elements containing similar words.