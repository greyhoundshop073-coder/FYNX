# Workstream 05 — Camera and media creation

## Outcome
Make capture and editing controls polished, clear and predictable while preserving the existing media pipeline.

## Scope
Camera preview, photo/video capture, mode switching, camera controls, gallery, photo/video editor, Looks/filters, Face FX, backgrounds, AI Studio, text/captions/timed text, trimming, audio, preview, drafts and publishing composer.

## Implementation approach
- Prioritise full-screen media and unobstructed preview; use floating glass controls only where they improve visibility.
- Group secondary tools into predictable panels and keep primary capture/continue actions prominent.
- Keep photo and video toolsets context-aware and avoid showing irrelevant controls.
- Maintain readable controls over bright and dark footage using scrims/contrast-aware surfaces.
- Preserve editor state and drafts when panels open/close or users navigate back.

## Protected behaviour
Do not replace CameraX, Media3, export, audio preservation, rotation/retake/Next, gallery selection, processing, draft persistence, permissions or publishing logic as part of visual work.

## Acceptance
- Capture photo and video; verify mode, flash, grid, timer and camera flip.
- Edit, preview, trim, apply effects/text and export.
- Verify audio preservation and timed text in exported media.
- Verify draft restore, retake, rotation and publishing.
- Test permission denied/retry, device rotation, lifecycle resume and low-memory fallback.

## Implementation progress

Migrated the camera editor rail action surface to the shared clickable glass primitive, preserving labels, enablement, selected colour, touch semantics and click callback. Camera/export runtime certification remains pending.
