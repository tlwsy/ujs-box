# recreate-mobile-ui

`recreate-mobile-ui` is an AI agent skill for rebuilding mobile app screens from screenshots or mockups with high visual fidelity.

It is designed for screenshot-to-code work across:

- SwiftUI
- Jetpack Compose
- Flutter
- React Native

The skill keeps v1 intentionally narrow:

- one self-contained screen at a time
- screenshot or mockup as the primary source of truth
- optional local `DESIGN.md` used only to resolve ambiguity
- no automatic `DESIGN.md` generation
- no remote design-pack fetching

## Example usage

Typical usage is to provide the skill, the target framework if known, and a screenshot or mockup.

Example requests:

- `Invoke the recreate-mobile-ui skill and recreate this iOS finance screen in SwiftUI from the attached screenshot. Match spacing, radii, colors, and pressed states closely.`
- `Invoke the recreate-mobile-ui skill and rebuild this Android settings screen in Jetpack Compose from the screenshot. Do not add any extra rows or actions.`
- `Invoke the recreate-mobile-ui skill and recreate this checkout screen in Flutter. A local DESIGN.md exists in the project, but only use it if the screenshot leaves details unclear.`
- `Invoke the recreate-mobile-ui skill and rebuild this social profile screen in React Native from the screenshot. Keep it as one self-contained screen.`

If your agent runtime uses explicit skill syntax, replace `recreate-mobile-ui` with the host-specific form. For example, some runtimes use `$recreate-mobile-ui` while others use `/recreate-mobile-ui`.

## Natural-language prompt

This is a ready-to-paste prompt a user can give to an agent:

```text
Invoke the recreate-mobile-ui skill and recreate this mobile app screen from the provided screenshot.

Requirements:
- Build one self-contained screen only
- Do not add or remove visible elements
- Match visible layout, spacing, typography, colors, radii, shadows, icon sizing, and image framing as closely as possible
- Add pressed states to tappable controls
- Add scrolling only if the screenshot implies overflow
- If a local DESIGN.md exists, use it only to resolve ambiguity
- Do not introduce new UI or icon dependencies unless they already exist in the repo or I explicitly ask for them

Target framework: [SwiftUI / Jetpack Compose / Flutter / React Native]
```

If your runtime requires explicit invocation syntax, replace `recreate-mobile-ui` with the appropriate host-specific form.

## What the skill does

The skill guides an agent to:

1. inspect a screenshot for platform cues, hierarchy, layout regions, and visible interactions
2. choose the correct framework path
3. extract approximate visual tokens such as color, spacing, radius, shadow, type scale, and icon sizing
4. rebuild the screen structure before polishing
5. add pressed states and scrolling only when the screenshot supports them
6. run a final fidelity review before returning the result

## Repository layout

- `SKILL.md`: root skill definition and workflow
- `agents/openai.yaml`: UI metadata for the skill
- `references/`: framework notes, `DESIGN.md` handling, style-family fallbacks, and fidelity checklist
- `evals/evals.json`: v1 eval pack

## Installation

Place this repository in the local skills directory used by your agent runtime, using `recreate-mobile-ui` as the folder name.

The exact install path depends on the host environment. The repository itself is already structured as the skill root.

## Design principles

- Treat the screenshot as the source of truth
- Do not invent extra UI
- Prefer native primitives over unnecessary abstractions
- Keep `DESIGN.md` read-only in v1
- Avoid introducing new UI or icon dependencies unless they already exist in the target repo or are explicitly requested

## Current status

This repository contains the v1 authored skill package plus a validation-friendly eval scaffold.

## License

This project is licensed under the MIT License. See [LICENSE](./LICENSE).
