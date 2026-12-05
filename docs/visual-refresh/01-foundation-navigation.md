# Workstream 01 — Shared foundation and navigation

## Outcome
Establish one reusable FYNX visual language for every screen. Preserve the FYNX brand, existing appearance preferences, accent selection, font scaling, and accessibility. Use Telegram as a quality reference, not a pixel-for-pixel copy.

## Scope
- FynxDesignSystem.kt, FynxGlassTheme.kt, FynxBackground.kt
- FynxGlassHeader.kt, FynxGlassBottomBar.kt
- FynxSharedControls.kt, FynxSoftActionButton.kt
- MainActivity.kt and FynxApp.kt navigation/system-bar integration
- Shared dialogs, sheets, menus, loading/empty/error states, search and notification chrome

## Implementation approach
1. Audit existing tokens and component usage before changing APIs.
2. Define semantic surfaces (page, raised, glass, floating, modal, selected, disabled) for light, dark, charcoal and AMOLED.
3. Provide one reusable glass surface/header/navigation contract with a non-blur fallback. Blur must be opt-in and limited to suitable surfaces.
4. Keep shared controls source-compatible; migrate screens incrementally rather than mass-replacing Material components.
5. Keep system-bar contrast, edge-to-edge insets, touch targets, content descriptions and font scaling correct.

## Protected behaviour
No navigation destination, back-stack rule, deep link, auth/session transition, notification action, permission flow or preference persistence may change as a styling side effect.

## Acceptance
- Compile and run on the canonical Android configuration.
- Verify light, dark, charcoal and AMOLED modes.
- Verify small width, large font scale, gesture navigation and three-button navigation.
- Capture screenshots of Home, navigation, dialogs, menus and representative loading/error states.
- Confirm all controls remain accessible and tappable.

## Implementation progress

Implemented the shared semantic surface component, theme-driven background, semantic spacing tokens, and floating navigation inset adoption in FynxApp.kt. Runtime appearance certification remains pending.
