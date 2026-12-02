# FYNX Chat Upgrade Backlog

This file is intentionally separate from Chat V1 completion.

Items in this file do **not** mean Chat is incomplete. They are candidates for later, explicitly approved upgrades after Chat V1 is certified.

Potential examples from comparison research:

- scheduled messages/reminders
- disappearing messages
- view-once media
- Chat Lock/private chat vault
- advanced cross-chat search/filtering
- richer saved-message workflows
- advanced group topics/community tools
- additional linked-device/multi-device capabilities
- AI-assisted message tools

Research reference: mature messengers continue to add capabilities such as scheduled messages, searchable/filterable history, multi-device synchronization, and disappearing/view-once messaging. Those are useful product references, but they are not automatically part of FYNX Chat V1. The V1 contract decides completion.

Rule: never move an item from this backlog into V1 implicitly. An upgrade requires explicit product approval, a defined acceptance contract, implementation, regression verification, APK verification, and its own controlled push batch.

## Approved candidate batches — 2026-12-02 investigation

These upgrades are grouped by the existing FYNX modules. They are not V1 completion requirements and must not be exposed as working until their full server, Android, privacy and regression contracts pass.

### Batch U1 — Group organisation and communication
1. **Group topics** — distinct topic streams within one group, topic-level unread state and notification preferences, topic permissions, and server-authoritative history/search. Integrate with the existing Group Info, group message history and Groups navigation; do not create a second group system.
2. **Whole-group announcement mention (`@all`)** — role/permission-gated, rate-limited, member notification preferences, notification deduplication and explicit preview before sending. Integrate with existing mentions, announcement posts and FCM/realtime delivery.
3. **Advanced polls** — anonymous mode, optional close-at timestamp, server-enforced closing, clear final results and safe vote-change rules. Extend the existing poll routes and UI; do not add a parallel poll implementation.

### Batch U2 — Privacy and message control
4. **View-once media** — one-time server-authorised access for supported media, opened state, expiry, cache invalidation and no-store handling. Never promise screenshot prevention.
5. **Private chat lock** — device-authentication/app-lock gate, hidden notification previews, safe recovery and account/session isolation. Do not change sign-in or add a new login flow.
6. **Saved messages/bookmarks** — private per-account saved items referencing existing messages/media, with folders/tags and deletion/expiry propagation.

### Batch U3 — Productivity and community safety
7. **Scheduled messages** — server-side schedule queue, cancellation/edit window, timezone-safe delivery, permission checks and idempotent delivery. No client-only timer masquerading as reliable scheduling.
8. **Moderation activity log and slow mode** — auditable actor/action/time records, role restrictions, server-enforced posting cooldowns, appeals/report context and retention limits.
9. **Optional message translation** — user-triggered translation preview, source/target language selection and privacy disclosure; never silently transmit private conversations to an external AI service.

### Delivery and placement rules
- U1 belongs in existing Group Info / group content / group message / notification modules and their existing backend routes.
- U2 belongs in existing Chat settings, message/media access, local cache and account-isolation modules.
- U3 belongs in existing messaging delivery, group moderation and optional language tools.
- Reuse existing database, authentication, notifications, storage and navigation foundations. No new backend, login flow, parallel architecture or paid infrastructure.
- Implement as a grouped PR with server + Android + tests + migration-safe schema changes; add regression tests and update the completion matrix only after evidence.
- Do not cherry-pick or merge a feature merely because its UI exists. Backend enforcement, authorization, cache behavior and real user journeys must be verified.
- Current implementation PR #637 remains focused on viewer-specific group blocking and disappearing-message enforcement. The upgrade batches are staged for follow-up after the current PR's exact-head checks and runtime certification; do not silently broaden its release scope.
