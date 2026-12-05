# Workstream 03 — Chat and communication

## Outcome
Deliver a cohesive, polished messaging experience for private chats, groups, contacts and calls.

## Scope
Chat directory, private conversations, group conversations, message bubbles, composer, reply/forward, selection, reactions, emoji/stickers, attachments, contact cards/sharing, voice/audio/video messages, shared media, chat info, pinned/search/archive/muted states, group info/member/admin/permission flows, invitations and calls.

## Implementation approach
- Use shared FYNX surface, typography, spacing, header, sheet and button primitives.
- Establish consistent incoming/outgoing bubble geometry, timestamps, delivery/read indicators and attachment previews.
- Keep composer actions discoverable without crowding the input area.
- Make contact cards, mentions and group member actions visually clear and accessible.
- Apply glass selectively to top/bottom chrome and transient overlays, not every message bubble.

## Protected behaviour
Do not alter message protocol, server APIs, local persistence, outbox/retry, sync, read state, delivery status, group roles/permissions, contact privacy, upload/download, call signalling or notification behaviour.

## Acceptance
- Two-account private-message send/receive and offline retry.
- Group send/receive, membership and permission checks.
- Reply, forward, reaction, mention, contact sharing and attachment journeys.
- Voice/video message record, playback and permission denial/retry.
- Call start/incoming/decline/end and return navigation.
- Verify long messages, large font, keyboard/insets and empty/loading/error states.

## Implementation progress

Migrated the empty Chats state and group-directory rows to shared semantic glass surfaces while preserving existing click callbacks and list data. Two-account messaging and runtime certification remain pending.
