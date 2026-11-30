# FYNX Chat & Groups Foundation — Cross-Chat Handoff

**Owner:** Chat 1 — Foundation / reconciliation  
**PR:** [#631 — fix(chat): reconcile durable private/group recovery foundation](https://github.com/greyhoundshop073-coder/FYNX/pull/631)  
**Branch:** `foundation/chat-groups-reconciliation-20261129`  
**Implementation code checkpoint:** `5670dec554d0f9b2466b6dbb9d11f367147119f5`  
**Documentation checkpoint:** `0ffdf54e105dd94fc877ebd59ea5b01474e50699`  
**Canonical base:** `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`  
**Target:** `integration/fynx-single-apk-20261013`  
**Status:** Draft/open; not merged. No feature APK produced.

## What this foundation delivers

- `FynxChatStore.saveDurably(context, chatKey, messages): Boolean` synchronously commits local conversation state.
- `FynxChatStore.replaceMessageDurably(context, chatKey, localId, replacement): Boolean` persists the authoritative server message and its local-ID replacement alias. `FynxOfflineSync` keeps the outbox item pending when this commit fails.
- `FynxGroupsStore.revision(context, accountKey): Long` and `saveIfRevisionMatches(context, groups, accountKey, expectedRevision): Boolean` provide account-scoped compare-before-save protection against stale remote group snapshots. Local mutations increment the revision.
- `FynxBackendClient.isOfflineQueueableFailure(error)` uses typed network failures and explicit retryable HTTP statuses (408, 425, 429, 500, 502, 503, 504). Unauthorized and permanent/validation failures are not queued.
- `FynxProductionMessaging.sendText` and structured sends preserve the original client request ID for idempotent retry and use the typed offline-queue policy.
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
3. **Private conversation owner (Chat 3):** the offline send result currently obtains its sender ID via `FynxBackendClient.currentUserId(context)`. On a cold offline start that lookup may fail. Ensure the current user's local identity is available to the pending-message renderer, the pending bubble is shown before the composer clears, and its snapshot is committed with `saveDurably`. This UI behavior remains an integration check; PR #631 does not change the protected conversation UI.
4. Keep membership, ownership, group permissions and moderation server-authoritative. A local revision guard is not an authorization check.

## Exact-head validation evidence

| Workflow | Run | Result | What actually ran |
|---|---:|---|---|
| Chat Final Closure | 46376014328 | Success | Closure checks, Android unit tests, lint and debug APK step |
| Chat/Group Parity + Layout Safety | 46376014235 | Success | Parity/layout contracts, private offline send/structured recovery verifier, Android regression build |
| FYNX Android Build | 46376014385 | Success | Fast build/test/lint passed; full build and Android emulator/runtime capture were skipped |
| FYNX Backend CI | 46376014359 | Success | Backend tests including private-message history pagination/isolation, group search/cursor scope, route registration and group authorization |

**Not executed / not certified:** the added Android instrumentation tests have not been run by these workflows; emulator setup and instrumentation steps were skipped. Production backend reachability was skipped. No installed-device screenshots, live realtime, live push, or live server read-receipt proof are claimed.

## Remaining work / blockers

- UI consumers listed above must be integrated and tested by their owning chats.
- Run Android instrumentation on an available emulator/device, including account switching, group reconnect and stale snapshot race.
- Verify live authenticated backend/realtime/media only when the configured services are available; do not fake success or activate paid infrastructure without approval.
- Reconcile PR #631 against any newer canonical commits before review/merge. PR #588 is stale and must not be merged wholesale. PR #628 remains a separate draft UI change.
- No canonical merge or official APK certification has occurred.
