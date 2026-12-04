# Current Chat & Groups Delivery Snapshot — 2026-12-03

> Read this section first. The historical foundation notes below explain earlier ownership and decisions; they are not the current branch/PR status. Always re-fetch GitHub state before editing.

**Current workstream:** Chat & Groups consolidated delivery  
**Current branch:** `feat/chat-groups-professional-layout-20261203`  
**Current PR:** [#638](https://github.com/greyhoundshop073-coder/FYNX/pull/638) → `integration/fynx-single-apk-20261013`  
**Current branch head:** re-fetch PR #638 before editing; this handoff is updated in the consolidated acceptance batch based on pre-batch head `80ea9593288da646ac63eec787b494ce90df46f1`.  
**PR state:** open, draft, mergeable, not merged. No release/deploy performed.  
**Exact-head CI:** all five required runs passed: Push Android Build `47152214292`; PR Android Build `47152228618`; Backend CI `47152228616`; Chat Final Closure `47152228553`; Chat Group Parity + Layout Safety `47152228567`.

## Owner's working expectation — mandatory

The owner expects professional, consolidated engineering: gather the full scope and relevant information first, identify related gaps together, implement them in one coherent batch, verify the whole batch, and then move forward. Do not repeatedly rediscover or re-list already-known areas, do not drip-feed obvious related fixes as separate commits, and do not reopen verified work without a demonstrated regression or new requirement. When a genuinely new failure is discovered by CI/runtime after the audit, fix its root cause and rerun the affected checks.

## Current evidence and honest limits

- Current pre-batch head: `80ea9593288da646ac63eec787b494ce90df46f1`.
- Exact-head pull-request CI on that head: Backend CI run `47165893379`, Android Build run `47165893406`, Chat Group Parity + Layout Safety run `47165893384`, and Chat Final Closure run `47165893308` — all completed successfully.
- Android Build executed fast build/test/lint and the emulator instrumentation suite: **104 tests, 0 failed, 1 skipped**. The skipped test was `debugAndroidRuntimeCanReachLiveNeonFunction`. The workflow's separate full-build step was skipped.
- The same Android job captured Chat/Groups UI screenshots and UI hierarchies using a disposable local fixture. The log explicitly says backend probing was disabled and the capture does not certify server behavior.
- The Android workflow's full-build condition did not originally include this feature branch. This batch adds explicit PR/push coverage so the final exact-head run must execute the full build/test/lint step in addition to emulator instrumentation.
- Backend CI exercised private-message pagination/isolation, group search/cursor pagination, group content/membership authorization and route registration. Production backend reachability was skipped.
- Source review confirmed group expiry, viewer-specific group blocks, history/search/reply/read-receipt filters, shared-content authorization, permissions, invites, member actions, offline retry and account-scoped local persistence are present. See the acceptance matrix for the evidence-to-scope mapping.
- A real two-account production run for message delivery, read receipts, realtime, FCM and remote media remains **unverified**. Do not call the feature fully live-certified on the strength of local fixtures or green CI.
- Group calls remain deliberately disabled until genuine multi-party transport exists.

## Consolidated audit and implementation batch

The full PR #638 changed-file inventory and diff were inspected alongside the active Chat/Groups UI, clients, backend routes, workflow jobs and existing backend/runtime evidence. The current acceptance matrix is `docs/CHAT_GROUPS_ACCEPTANCE_MATRIX_20261203.md`.

This batch closes a discovered UI/API mismatch in `FynxGroupMembersDialog`:
- The previous member dialog loaded the account-wide block list, showed “Block unavailable” for new blocks, and used the global unblock endpoint for existing blocks.
- It now loads the group-scoped block list and authoritative member user IDs, exposes “Block for me” / “Unblock for me” for other members, and calls only `FynxGroupRemoteClient.blockMember/unblockMember`.
- Member/block reads and block mutations are checked against the initiating account key and access token so a late response cannot update a different signed-in account's dialog.
- The Chat/Groups parity gate now asserts this group-scoped behavior and rejects the old global-block wiring.

The matrix separates implementation/source coverage, backend contract tests, local emulator capture and live-service verification. Do not reopen already implemented capabilities unless the new CI/runtime evidence reveals a regression.

**Remaining acceptance gate:** run the complete relevant CI on the final exact PR head and inspect every job. Confirm the member-block change compiles and passes the parity gate. Live two-account delivery/receipts/realtime/FCM/media remain blocked until a deliberately enabled authenticated backend test is run with valid test accounts and services. No fabricated production evidence.

**Guardrails:** Do not touch Marketplace. Do not merge PR #638, release, deploy, or publish a canonical APK without explicit owner approval.
---

# FYNX Chat & Groups Foundation — Cross-Chat Handoff

**Owner:** Chat 1 — Foundation / reconciliation  
**PR:** [#631 — fix(chat): reconcile durable private/group recovery foundation](https://github.com/greyhoundshop073-coder/FYNX/pull/631)  
**Branch:** `foundation/chat-groups-reconciliation-20261129`  
**Implementation code checkpoint:** `5670dec554d0f9b2466b6dbb9d11f367147119f5`  
**Documentation checkpoint:** `0ffdf54e105dd94fc877ebd59ea5b01474e50699`  
**Canonical base:** `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`  
**Target:** `integration/fynx-single-apk-20261013`  
**Status:** Draft/open; not merged. No feature APK produced. The live PR head is the source of truth for the latest grouped commit SHA.

## What this foundation delivers

- `FynxChatStore.saveDurably(context, chatKey, messages): Boolean` synchronously commits local conversation state.
- `FynxChatStore.replaceMessageDurably(context, chatKey, localId, replacement): Boolean` persists the authoritative server message and its local-ID replacement alias. `FynxOfflineSync` keeps the outbox item pending when this commit fails.
- `FynxGroupsStore.revision(context, accountKey): Long` and `saveIfRevisionMatches(context, groups, accountKey, expectedRevision): Boolean` provide account-scoped compare-before-save protection against stale remote group snapshots. Local mutations increment the revision.
- `FynxBackendClient.isOfflineQueueableFailure(error)` uses typed network failures and explicit retryable HTTP statuses (408, 425, 429, 500, 502, 503, 504). Unauthorized and permanent/validation failures are not queued.
- `FynxProductionMessaging.sendText` and structured sends preserve the original client request ID for idempotent retry and use the typed offline-queue policy. DNS/connection failures are recognized by transport exception types; generic validation failures are not queued.
- The durable outbox records `deliveryState` (`pending`, `failed`, or `sent`). Terminal non-retryable send failures update the cached outgoing `ChatMessage.messagePayload.deliveryState = failed`; transient transport failures remain pending. Failed entries are not retried on every connectivity tick, and the foundation exposes an explicit `markPending` reset for a deliberate retry.
- Locally generated `offline-*` message IDs are always converted to outgoing bubbles, even when a cold-offline `/api/me` lookup cannot resolve the numeric sender ID; JVM regression tests cover outgoing and incoming direction.
- `sendText` accepts an optional `marketplaceListingId` and persists it with an offline item so reconnect sync can attach listing context only after server acceptance.
- `FynxGroupRemoteClient.RemoteMessagePage.supportsReadReceipts` exposes explicit server capability; the in-memory capability cache is scoped to the signed-in account and group. `markMessagesRead` is gated on that capability.
- `applyGroupReadReceiptUpdates` applies server-provided reader lists only to matching messages.

## Ownership boundaries

**Chat 1 foundation files in PR #631:** `FynxBackendClient.kt`, `FynxChatStore.kt`, `FynxGroupsStore.kt`, `FynxOfflineSync.kt`, `FynxProductionMessaging.kt`, `FynxGroupRemoteClient.kt`, `backend/groupRoutes.js`, `backend/test-group-content-routes.mjs`, `scripts/verify_offline_chat_send.py`, and the added unit/instrumentation tests.

**Chat 1 protected foundation files:** `FynxBackendClient.kt`, `FynxChatStore.kt`, `FynxGroupsStore.kt`, `FynxOfflineOutbox.kt`, `FynxOfflineSync.kt`, `FynxProductionMessaging.kt`, `FynxGroupRemoteClient.kt`, and their contracts/tests. Other chats must not edit these without direct coordination.

**Exact UI ownership / safe hunk split:**
- **Chat 4 — `ChatsPanel.kt`:** Chat directory/list, draft preview/indicator, unread/read controls, and pending/failed row indicators. May integrate `FynxChatDraftStore` from PR #632. Must not edit `FynxGroupsPanel.kt` or group refresh logic.
- **Chat 2 — `FynxGroupSettingsPanel.kt`, `FynxGroupSocialBatch.kt`, and group-directory/member/tools regions of `FynxGroupsPanel.kt`:** owns group settings, member directory, invitations, polls/events/announcements and group-level tools. Chat 2 owns the `FynxGroupsStore.revision` / `saveIfRevisionMatches` integration in the group refresh region, coordinating with Chat 1. It must stop adding conversation bubble/message-list changes.
- **Chat 3 — `ConversationPanel.kt` and the conversation-message/bubble/composer/scroll region of `FynxGroupsPanel.kt`:** owns actual message presentation, composer, grouping and scroll integration. Chat 3 may edit the Group conversation region of `FynxGroupsPanel.kt` only after Chat 2 releases that hunk or both agree on a non-overlapping patch. Chat 3 must consume `RemoteMessagePage.supportsReadReceipts` and `applyGroupReadReceiptUpdates` using only server-returned reader data.
- **Shared file rule:** `FynxGroupsPanel.kt` has separate Chat 2 and Chat 3 regions; no simultaneous edits. `ConversationPanel.kt` belongs to Chat 3, not Chat 2. `ChatsPanel.kt` belongs to Chat 4. Chat 1 owns the foundation files above.

PR #628 contains historical `ConversationPanel.kt` changes; those hunks must be selectively reconciled with Chat 3 and not copied wholesale. PR #631 deliberately leaves all four shared Compose files untouched.

## Required cross-chat integration

1. **Chat List / Groups owner:** capture `requestedRevision = FynxGroupsStore.revision(context, accountKey)` before requesting remote groups; after confirming the initiating account/session is still current, call `saveIfRevisionMatches(context, remoteGroups, accountKey, requestedRevision)`. If false, preserve/reload the latest local list. This UI caller is not changed in PR #631.
2. **Group conversation owner:** consume `RemoteMessagePage.supportsReadReceipts`; apply successful server read responses with `applyGroupReadReceiptUpdates`. Do not infer receipt support from pagination cursors or synthesize readers locally.
3. **Private conversation owner (Chat 3):** pass the composer’s optional Marketplace listing ID into `sendText(..., marketplaceListingId = ...)` when sending a listing-context message. Do not call the listing-attachment endpoint against a local `offline-*` ID; `FynxOfflineSync` already persists the accepted server message ID, attaches the listing, and retains the outbox item until that attachment succeeds. Keep the pending bubble visible before clearing the composer and commit its snapshot with `saveDurably`. Chat 1 now guarantees `offline-*` IDs convert to outgoing messages even when `/api/me` is unavailable; Chat 3 still owns UI rendering and composer integration.
4. Keep membership, ownership, group permissions and moderation server-authoritative. A local revision guard is not an authorization check.

## Grouped offline identity and runtime-gate correction

- Added a deterministic rule and JVM coverage so `offline-*` messages remain outgoing when the numeric sender ID cannot be retrieved while offline.
- Added an optional Marketplace listing context parameter to `sendText` and persisted it to the retry item; reconnect drain already handles server acceptance, listing attachment and durable cleanup.
- Added this foundation branch to the Android workflow's full-build/KVM/emulator/screenshot gates. Its next PR validation should run Android instrumentation and capture real app screens instead of skipping those jobs.
- Separated `push` and `pull_request` concurrency groups so the two event types for the same branch cannot cancel each other. Same-event reruns still replace older in-progress checks.

## Previous-head validation evidence (before the grouped correction)

| Workflow | Run | Result | What actually ran |
|---|---:|---|---|
| Chat Final Closure | 46376014328 | Success | Closure checks, Android unit tests, lint and debug APK step |
| Chat/Group Parity + Layout Safety | 46376014235 | Success | Parity/layout contracts, private offline send/structured recovery verifier, Android regression build |
| FYNX Android Build | 46376014385 | Success | Fast build/test/lint passed; full build and Android emulator/runtime capture were skipped |
| FYNX Backend CI | 46376014359 | Success | Backend tests including private-message history pagination/isolation, group search/cursor scope, route registration and group authorization |

**Not executed on the previous head:** Android instrumentation, full emulator flow, screenshots and production backend reachability. The workflow change above requests these on the new grouped head; results must be read from the new exact-head run before describing them as passed. No live realtime, live push, or live server read-receipt proof is claimed from the previous checks.

## Latest grouped delivery-state and offline retry correction

- The connected instrumentation fake now throws `UnknownHostException` for DNS failure and `ConnectException` for connection failure. The earlier generic `IOException` fixtures did not model the typed transport exceptions handled by production networking.
- Added durable outbox delivery-state persistence and terminal failure propagation to the cached outgoing message payload consumed by Chat 4. A transient network error stays `pending`; permanent failures become `failed`; failed items are not auto-retried until explicitly reset to pending.
- Added regression coverage for failed-state persistence through stale Compose snapshots and an Android instrumentation flow covering pending → failed → explicit retry → accepted.

## Remaining work / blockers

- UI consumers listed above must be integrated and tested by their owning chats.
- Run Android instrumentation on an available emulator/device, including account switching, group reconnect and stale snapshot race.
- Verify live authenticated backend/realtime/media only when the configured services are available; do not fake success or activate paid infrastructure without approval.
- Reconcile PR #631 against any newer canonical commits before review/merge. PR #588 is stale and must not be merged wholesale. PR #628 remains a separate draft UI change.
- No canonical merge or official APK certification has occurred.


## Attachment reliability closure batch — 2026-12-04

- Private document metadata now travels from provider lookup through the durable outbox and private message API payload to the receiver's document card.
- Group attachments are staged in account/group-specific app storage before send. Retry after reopening can reuse a durably saved uploaded media ID if the server accepted the upload but the message POST was interrupted.
- Group message storage now persists attachment filename, MIME type and byte size, returns them from history/read/action responses, and includes them in idempotency checks.
- Signed object-storage uploads now stream in 32 KiB chunks and report byte progress to private and group chat UI. The legacy upload fallback has no determinate byte progress and is not falsely reported as such.
- Group-local message preferences use a hashed account namespace; attachment staging and pending upload IDs are account/group scoped.
- Added JVM and PostgreSQL route tests for metadata serialization, interrupted group retry recovery, history round-trip and metadata-aware idempotency.
- The local Android runtime fixture seeds a sample PDF message so the screenshot can show the real document filename/type/size card. This is presentation evidence only; no live backend authorization is claimed.

**Latest pushed head:** `6c5604d9079e53679fd828e359d9c782c99f7ae6` — PR #638 remains open/draft/unmerged. Exact-head Android Build, Backend CI, Chat Final Closure and Chat/Group Parity checks are running/queued. Update this handoff with their final outcomes and artifact IDs after they complete.

**Remaining live-only acceptance:** two-account private/group send and receive, realtime reconnect, physical-device process-kill recovery, upload/download under account switching, push notifications, and authenticated remote media access. These need approved live test accounts and configured services; do not claim them green from local fixtures. No Marketplace work, merge, release, deployment or APK publication is included.


## Final verification update — 2026-12-04

**Verified source head:** `8f19a41811045fb4e1b5d86250e8d5added48f70` on `feat/chat-groups-professional-layout-20261203`, PR #638.

All five checks completed successfully on this source head:
- Android Build (push) — passed, including Android instrumentation and runtime screenshot capture
- Android Build (pull request) — passed, including Android instrumentation and runtime screenshot capture
- Chat Final Closure — passed (Android unit tests, lint and debug APK)
- Chat/Group Parity + Layout Safety — passed
- Backend CI — passed, including the group attachment metadata route round-trip/idempotency tests

Additional private-message response regression coverage verifies both API field spellings (`messagePayload` and `message_payload`). The Android runtime capture includes the document preview card showing filename, MIME-derived PDF label, size and Open action; group attachment menu and failed-message retry surfaces were also captured.

**Retry storage policy:** staged group attachments are not silently expired. They are bounded to 20 files / 100 MB per account and group; successful send or explicit local deletion removes the staged copy. A pending upload ID is durably written before message POST so interrupted retries can reuse it.

**Account migration note:** the previous group-local preferences key was derived from a lossy sanitized account string. That legacy namespace is not automatically migrated because ownership cannot be proven safely when different account keys collide. Confirmed group history is reloaded from the server; old local-only failed drafts in that legacy cache may need to be recovered from the original app/account state.

**Live acceptance boundary:** CI and emulator screenshots use disposable local fixtures. They do not certify two-account live delivery, realtime reconnect, FCM/push delivery, authenticated production media access, or physical-device process-kill recovery. Those remain live-service acceptance items, not code/CI failures. No merge, release, deployment or APK publication was performed.
