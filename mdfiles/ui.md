# LOKA UI Guide

This guide is the visual source of truth for current and future LOKA screens. New UI should feel like the supplied LOKA voice-assistant reference: calm, voice-first, dark, rounded, and legible, with violet-to-cyan light used to draw attention to the main action.

## Product feel

- Make speaking the clearest and easiest action to find.
- Keep the interface warm and reassuring. Use short, plain labels and a clear status for ready, listening, and processing states.
- Treat privacy and local control as product qualities. Explain data behavior accurately; do not imply that online speech services are on-device.
- Keep screens uncluttered. Show secondary actions as compact cards or pills beneath the primary task.
- Use the same visual language for dialogs, empty states, errors, and future screens as for the main screen.

## Color tokens

| Token | Value | Use |
| --- | --- | --- |
| `loka_background` | `#080B1B` | Main screen and system bars |
| `loka_surface` | `#171A32` | Status chips and quiet surfaces |
| `loka_surface_alt` | `#222540` | Elevated cards and note rows |
| `loka_navy` | `#F6F5FF` | Primary text on dark surfaces |
| `loka_muted` | `#B8B9D2` | Supporting text and metadata |
| `loka_teal` | `#856BFA` | Primary accent and interactive focus |
| `loka_teal_dark` | `#A995FF` | Accent text and decorative highlights |
| `loka_cyan` | `#58C7F7` | Secondary accent; pair with violet for gradients |
| `loka_recording` | `#FB7185` | Listening and recording state |

Use the dark navy background as the default canvas. Cards may use a slightly lighter navy surface and a subtle low-contrast border. Reserve bright violet/cyan gradients for the primary action or a small emphasis; avoid using them for large blocks of body text. Keep text/background contrast high.

## Shape, spacing, and type

- Use rounded cards (about 20–24 dp corners), pill controls (fully rounded), and a circular shape for the central voice action.
- Use a 4 dp spacing rhythm. Typical screen padding is 24 dp; card padding is 16–20 dp; separate major sections by 16–24 dp.
- Use a simple sans-serif typeface. Screen titles are typically 26–30 sp and bold; body text is 16–18 sp; metadata and status labels are at least 14 sp.
- Prefer sentence case and concise labels. Avoid all-caps section headings except for small, low-emphasis labels.
- Use native dimensions in dp and text in sp. Allow content to wrap and layouts to scroll on small screens and with large font settings.

## Components and interaction

- **Primary voice action:** Large, centered, circular control with a violet-to-cyan treatment. Its accessible label must describe the action and current state. Show an explicit visual change while listening. During in-app navigation, keep it enabled as a Stop control and announce that state; disable it during other processing.
- **Assistant language:** Make the greeting a clear, accessible entry point to a scrollable language picker. List only languages supported across the configured speech and voice APIs and persist the choice. English is the default.

The current shared language list is English, Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil, and Telugu. Keep this list centralized in `AssistantLanguage.kt`; do not offer languages supported by only one of the configured services.
- **Status:** Place a compact status chip near the primary action. Distinguish ready, offline-ready, listening, and processing with text as well as color.
- **Conversation card:** Group recognized words, intent/understanding details, and LOKA's response into a padded rounded card. Keep labels visually secondary to the content.
- **Secondary actions:** Use dark rounded cards or pills with comfortable touch targets. Keep these below the primary action and use action-oriented text.
- **Lists:** Use separate rounded rows with a clear title and muted timestamp or supporting detail. Preserve generous touch spacing.
- **Dialogs and sheets:** Use the dark theme, the same text and accent tokens, rounded surfaces, and a clear close/confirm action. Empty and error states should remain readable and offer a simple next step.
- **Motion and feedback:** Keep transitions subtle. Pair color and animation with a textual state so status is still clear without animation or color perception.

## Accessibility and localization

- Give every icon-only control a useful content description. Ensure touch targets are at least 48 dp.
- Never rely on color alone to communicate status or success.
- Support long translated strings, mixed-language text, screen readers, and enlarged system fonts without clipping.
- Keep the interface voice-first: visual text supports the spoken interaction and should not require precise tapping for the main task.

## Current implementation map

- `MainActivity` builds the voice-first home screen, conversation card, saved-notes dialog, and optional news connection log.
- During app navigation, the status and response area show progress; the primary voice control becomes an accessible Stop action. Consequential actions pause and ask for a separate exact voice confirmation.
- `app/src/main/res/values/colors.xml` contains the color tokens.
- `app/src/main/res/drawable/` contains the screen background and shared card/button surfaces.

The reference image includes news, settings, and privacy screens. Add those as real product capabilities only when the app supports them; until then, do not expose mock screens or imply unavailable controls. When new screens are added, reuse these tokens and components and update this guide if the system itself changes.
