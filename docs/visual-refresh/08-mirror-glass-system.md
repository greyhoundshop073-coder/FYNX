# FYNX Mirror-Glass Visual System

## Design intent

Create a calm, reflective interface rather than a coloured-card redesign. The base page remains readable and content-led. Glass is reserved for floating navigation, compact header actions, grouped panels, search/filter controls, sheets and contextual toolbars.

## Visual rules

- Neutral translucent silver/white surfaces; retain FYNX blue only for primary actions and selected states.
- Use source-backed backdrop blur rather than merely lowering a card's alpha.
- Keep a fine reflective rim, restrained top highlight and soft shadow.
- Keep photographs, video, product imagery and long-form content on normal content surfaces.
- Never reduce text contrast to make a surface look transparent.
- Use a translucent fallback when blur is unavailable.
- Avoid applying blur to every row in a dense list; reserve it for surfaces that visually float above content.

## Grouped foundation

- FynxCustomizationBackground owns one remembered Haze source for each themed screen.
- FynxMirrorGlass exposes the screen-local source and a reusable neutral panel primitive.
- FynxGlassIconButton and FynxGlassBottomBar consume the shared source and use lighter, more transparent fills.
- Haze 1.6.10 is selected to avoid forcing the app's Kotlin/Compose toolchain to jump to Haze 2.x requirements.

## Coverage still required before approval

The foundation is not the complete app-wide rollout. Migrate suitable shared surfaces in Home/feed, Friends, Stories, Chats/groups, Marketplace/product details/seller centre, Camera/media, Wallet/productivity, Profile, Notifications, Settings/privacy/security, AI, admin, dialogs, sheets and forms.

## Acceptance and release gates

- Android compile and existing regression suites pass.
- Emulator screenshots show actual background blur behind floating header and bottom navigation in light and dark appearances.
- Verify a small phone, large font scale and landscape layout for clipping, overflow and readability.
- Verify Android API 26 fallback and API 31+ blur behavior.
- Check scrolling smoothness and memory/GPU impact; do not apply glass to every list row.
- Owner reviews screenshots and approves the visual direction.
- No APK build/release before that approval.
