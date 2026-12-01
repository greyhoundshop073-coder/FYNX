# FYNX Chat and Groups implementation audit — 2026-12-01

## Audit baseline

- Repository: `greyhoundshop073-coder/FYNX`
- Combined candidate: PR #634, branch `integration/fynx-messaging-takeover-20261201`
- Audited head: `ba0d0df81f202b88071ae7d7f47afffaac5c1856`
- Canonical target remains `integration/fynx-single-apk-20261013`.
- Source-level audit only: code presence is not proof of real two-account/device runtime behavior.

## Already implemented — do not rebuild

### Private Chat
- Chat directory search, All/Chats/Groups filters, archive/restore, pin, mute, unread counts and manual unread reminders.
- Per-conversation draft restore/save, durable offline outbox, explicit retry for failed sends and account/session isolation.
- Private message history paging and server-backed search.
- Replies, reactions, edits, deletes, forwarding, pinning, attachments, gallery saving, voice messages and retry handling.
- Typing/online state, delivered/read receipts, unread separator and jump-to-latest behavior.
- One compact call-options menu connected to the existing private voice/video call flow.
- Contact avatar and name share the profile destination.
- Private notification preferences, mute handling, sound/vibration and FCM delivery foundation.

### Groups
- Group creation, local persistence/reconnect, group directory search and dedicated Groups manager.
- Group conversation drafts, offline queue/retry, message search and cursor-paginated history.
- Member roster, roles, add/promote/demote/remove, leave and ownership transfer.
- Invite links, join requests/approval, server permission controls and new-member history visibility.
- Group posts, polls, events, reactions, replies/edits/deletes/pinning, mentions and read receipts.
- Group notifications/mute, group sound, media gallery saving, report flow and group settings.
- Group calls are deliberately disabled; a real multi-party call transport is not implemented.

### Existing foundations confirmed in canonical and current candidate
- Remote media caching and opt-in gallery saving are already present and wired into private and group message media.
- Notification channels, FCM token registration, per-chat/per-group notification suppression and notification deduplication already exist.
- Group membership routes already include role checks, member limits, invites, approvals, reports and ownership-transfer handling.
- Group content routes already include server permission checks and trust/safety enforcement.
- Do not copy stale PR #523 versions of these files when the current canonical files already contain the same or newer implementation.

## Present but incomplete — genuine product work remains

1. **Group Info shared content:** current screen previews photos/videos from messages already loaded in the conversation. It explicitly says the complete shared-links/files browser is unavailable. A complete implementation needs server-backed, paginated shared media, documents and links, respecting membership and new-member history visibility.
2. **Disappearing group messages:** the permissions model carries `disappearingSeconds`, but the UI explicitly says automatic expiry is unavailable. The server does not enforce message expiry end-to-end. Do not expose a duration selector until history reads, search, realtime, local cache and media authorization all enforce expiry.
3. **Blocking from a group:** member management explicitly says “Block unavailable”. Existing account-level block state is not enough unless group history, realtime delivery and media access consistently enforce the viewer's block relationship. Do not wire a misleading no-op or treat “remove from group” as “block”.
4. **Group calls:** remain disabled until a real multi-party media/signalling transport exists. Do not reuse one-to-one WebRTC and label it group calling.

## Verified CI issues on the audited head

- `ChatsPanel.kt` uses `Icons.Default.Close` twice but is missing `androidx.compose.material.icons.filled.Close`.
- The latest full-screen media update uses `CircleShape` and `Icons.Default.Close` in `FynxRemoteMedia.kt` without importing `androidx.compose.foundation.shape.CircleShape` and `androidx.compose.material.icons.filled.Close`.
- Runtime capture scripts still expect the old `New group` / `＋ New group` label. The current ChatsPanel header exposes `Create group`; runtime selectors and the static harness must match that real accessibility label.
- On the preceding exact candidate head, Backend CI passed while Android Build, Chat Final Closure and Group Parity failed at Kotlin compilation; the Android workflow also reported the stale runtime-capture contract. The latest head has a fresh run in progress; results must be checked again after this correction.
- Genuine emulator screenshots for private Chat, group Chat, Group Info/member list and Chats directory are not yet certified.

## Coordination rules

- PR #634 remains the combined candidate; this correction is a follow-up branch based on its latest head.
- Reconcile only genuine gaps; do not merge PRs #523, #628, #630, #631 or #632 wholesale.
- Preserve existing offline foundations and all current login/sign-in behavior.
- No new backend, secrets, paid infrastructure, merge or APK release without explicit approval.
