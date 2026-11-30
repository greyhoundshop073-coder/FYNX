# FYNX Private Chat & Group Chat — Shared Engineering Handoff

**Status reviewed:** 2026-11-29  
**Repository:** `greyhoundshop073-coder/FYNX`  
**Only delivery destination:** `integration/fynx-single-apk-20261013`  
**Purpose:** one durable source of truth for every ChatGPT chat, coding agent and human contributor working on Private Chat or Group Chat.

> This document records the current product contract, architecture boundaries, decisions, known implementation state, active PR ownership, verification evidence and remaining acceptance work. It is not permission to create a replacement messaging system or to merge any PR automatically. Re-check GitHub before every change; branches, checks and ownership can move after this snapshot.

## 1. Mandatory instructions before touching Chat or Groups

Every contributor MUST:

1. Read `AGENTS.md` and all mandatory policies it links, especially:
   - `docs/SINGLE_APK_INTEGRATION_POLICY.md`
   - `docs/DEVELOPMENT_POLICY_COMPLIANCE.md`
   - `docs/BACKEND_READY_DEVELOPMENT_POLICY.md`
   - `docs/MULTI_CHAT_ENGINEERING_PROTOCOL.md`
   - `docs/MULTI_CHAT_WORKSTREAM_REGISTER.md`
   - `docs/FYNX_MODULE_COMPLETION_REGISTER.md`
2. Read this handoff completely, then inspect the latest canonical commit, every open Chat/Groups-related PR, current branch heads, changed files and exact-head CI. Never trust this snapshot without rechecking.
3. Identify the active owner of each file and shared contract in the workstream register. Claim/update the register before editing. Coordinate before touching files owned by another active PR.
4. Start a dedicated feature branch from the latest canonical SHA. Every PR targets `integration/fynx-single-apk-20261013`.
5. Preserve the existing FYNX app, navigation, messaging stores, realtime transport, backend contracts and user data. Do not build a parallel Chat, Group, conversation, notification or media architecture.
6. Never alter the working login/sign-in flow, introduce OTP as a shortcut, add a second backend, expose credentials, activate paid services or modify production data without explicit authorization.
7. Implement offline-safe app behavior now. For genuinely live-only functions, finish typed contracts, honest unavailable/retry states and tests; state exactly what backend/provider capability is missing. Never fabricate remote delivery, read receipts, group membership, notifications or successful calls.
8. Run relevant source gates, unit tests, Android build/lint, instrumentation and regression checks. Inspect the actual test logs/artifacts. A green source verifier or compile is not proof of installed-app behavior.
9. Update this document, the module completion register and multi-chat workstream register at each meaningful checkpoint and before handing off.
10. Do not mark Chat or Groups complete until the Definition of Done and evidence gates in `docs/FYNX_MODULE_COMPLETION_REGISTER.md` are satisfied on the canonical integrated commit.

If any instruction conflicts with this document, root `AGENTS.md` and the canonical integration policies take precedence. Record the conflict and ask the owner before proceeding; do not silently reinterpret product decisions.

## 2. Product boundaries and shared architecture

### Private Chat

Private Chat is the existing one-to-one messaging experience in FYNX. Continue the active conversation implementation and its existing client/store/outbox/realtime contracts. Do not create a second conversation screen or replace the message model merely to achieve a new visual treatment.

The current implementation already includes, subject to exact-head verification:

- Account-scoped conversation state and message history.
- Text messages and structured message types including location, contact, poll, sticker and GIF where supported by the existing contract.
- Attachment staging in app-owned storage, upload/retry state and durable offline outbox behavior.
- Pending local message bubbles, stable client/request IDs and server-acknowledgement reconciliation.
- Reconnect/outbox draining with idempotent request identity.
- Message replies, forwarding, pinning, search, reactions, selection/copy and action menus where exposed by the active screen.
- Voice/video call entry points are a separate Calls workstream; do not treat them as proof of messaging completion or modify their implementation without coordination.
- Notification preferences, in-app alert/sound/vibration behavior and deep-link paths where supported by the current implementation.

Required behavior:

1. A successful local enqueue is labelled pending/sending, never delivered or read.
2. Retryable transport failure (DNS, socket, connect, timeout or retryable HTTP) may enqueue durably. Authentication, authorization, validation and permanent server errors must not be misclassified as offline.
3. The same stable client request ID is reused when retrying an ambiguous send. On server acknowledgement, reconcile the pending bubble to one accepted message; never create duplicates.
4. Persist local accepted history and outbox changes reliably. Do not silently report that an item is queued if local persistence failed.
5. Account changes/sign-out isolate and clear transient UI state safely. One account must not read, overwrite, retry or delete another account's private messages or staged attachments.
6. Offline history remains visible with a truthful stale/offline explanation; a failed refresh must not falsely report cached history as missing.
7. Server-owned delivery/read state must come from server evidence. Do not infer delivery/read from a local send, local queue, socket write attempt or UI transition.
8. Message search/history pagination must obey authenticated participant scope, server capabilities and stable cursor rules. Do not claim ranked full-text search if implementation is literal substring search.
9. Report/block and moderation controls must be real, actionable and enforced where the platform policy requires them; no decorative buttons or local-only fake enforcement.

### Group Chat

Group Chat is the existing group conversation and Groups manager experience. Preserve its current navigation and data model. The active path verified by the Groups runtime-verifier correction is:

**Chat screen → Groups tab → “＋ New group” → Groups manager → “Create group” → open the created group conversation.**

Do not assume the Create group action is directly on the Chat screen. Runtime selectors must match the real app accessibility labels and navigation.

Required behavior:

- Create a group with validated name/description and actual selected members; show honest local-pending vs server-confirmed state.
- Open and resume the same group conversation after navigation, process death and app restart; persist account-scoped local group mutations.
- Reconcile remote group snapshots without overwriting newer local mutations. Use revision/version checks or the existing equivalent.
- Group messages, attachments and retries use the established account-scoped outbox and stable request IDs. Acknowledgement replaces pending state exactly once.
- Member add/remove, moderator promotion/demotion, leave, ownership transfer and role-sensitive actions are server-confirmed. Never grant a role locally or treat an optimistic UI update as authority.
- Enforce group membership and permissions for history, search, pin/delete, reports and new-member history visibility. Respect member join timestamps where server contract supports it.
- Group mute/notification channel and per-group preferences must be separate from private-chat preferences where already implemented.
- Show correct group delivery states. Do not invent per-member read receipts when the server does not return them.
- Group search, paginated history, invite preview/join, join requests/approval, story sharing and other backend-dependent features must be capability-gated. If the current server does not advertise the required contract, hide/disable the action or explain its unavailability. Do not simulate success or use a text placeholder as proof of sharing actual media.
- Reports/blocking must be real and actionable. Protect private content and enforce server authorization.

### Shared design and interaction quality

- Retain FYNX's existing app navigation, back stack, account/session boundaries and current Chat entry points.
- Keep message content readable, composer reachable above the keyboard, and controls accessible with correct touch targets and accessibility labels.
- Preserve the approved FYNX Azure Blue identity (`#007FFF`) for primary message/action emphasis; keep received/sender surfaces and dark/black appearance consistent with the existing product decisions.
- For the active Group redesign, use the owner-provided Telegram-glass direction in PR #628 as the visual reference: pure-black canvas, restrained frosted-dark-glass cards, compact floating header islands, clear group identity, grouped overflow actions, pinned-message strip and an expanding composer with Azure primary action. Do not copy proprietary assets or invent another visual direction.
- Avoid duplicate headers/back arrows, hidden controls, dead buttons, placeholder success, abrupt layout jumps and destructive actions mixed with everyday actions.
- Design all empty, loading, offline, error, permission-denied, retry, no-member and no-history states. Verify keyboard/IME and system-bar safe areas.
- Compare with mature messaging apps only to identify observable usability expectations; do not expand scope with unrelated features.

## 3. Backend-ready and offline requirements

The backend may be unavailable during app-side work. This does not stop completion of safe client-side functionality, but it does limit what can be certified live.

- Keep typed request/response contracts and the existing backend adapters. Do not hardcode a new host, introduce a new server or add a second source of truth.
- Local outbox/history must be account-scoped, durable, bounded, and recoverable after process death.
- Use idempotency keys/stable message IDs for retry. Define what happens when the server accepted a message but the acknowledgement was lost.
- Keep authentication and authorization errors distinct from network errors. Never enqueue a request with an expired/wrong account token as if it were a temporary offline send.
- Do not report server delivery, push notification, read receipt, group role, invitation, join approval or remote deletion as successful until the authenticated server confirms it.
- If a backend feature is absent, record its required endpoint/capability, expected authorization and response, client fallback, tests and reconnection steps.
- Live Neon/realtime/push/two-account acceptance remains blocked until a healthy authenticated backend and separate test identities are available. Record that limitation; do not fabricate test success.

## 4. Data protection, security and policy gates

Chat and Groups contain user-generated content and private communications. Every contributor must:

- Use authenticated, participant/member-scoped access and server-side authorization for every protected read/write.
- Prevent cross-account leakage in local caches, outbox, staged media, notifications, search and Compose state.
- Avoid logging message bodies, attachment contents, access tokens, private identifiers or other sensitive content.
- Keep media files in app-private storage until the existing upload/finalize flow succeeds; clean up orphaned files on removal/acknowledgement according to current retention rules.
- Validate attachment type, size and safe handling. Do not trust file extensions or remote metadata alone.
- Handle microphone/camera/media/notification permissions contextually and only for a user-initiated feature. Permission denial must not break text messaging.
- Provide report/block/moderation and community-safety controls as required for UGC/live interaction. Buttons must submit actionable requests and server-side blocking must actually prevent the relevant interaction.
- Update the privacy/data-flow and compliance records when data collection, permissions, SDKs, notification providers, retention or sharing changes.
- Never commit secrets, private credentials, TURN/SFU keys, test tokens or production data.

## 5. Shared files and change coordination

The following areas are high-overlap. Check actual file ownership on GitHub before edits; this is a warning list, not an exhaustive path manifest:

- Private chat UI: `ChatsPanel.kt`, `ConversationPanel.kt`, private conversation/message components.
- Groups navigation/manager: `FynxGroupsPanel.kt`, group manager/settings and group conversation components.
- Group conversation UI: `FynxGroupConversationPanel.kt` and related active components.
- Stores and sync: conversation/group stores, offline outbox, attachment staging, acknowledgement reconciliation and account/session state.
- Realtime/network: messaging clients, group clients, socket events, typed API contracts and backend capability declarations.
- Notifications: private/group notification channels, preferences, mute state and deep links.
- Shared app shell/navigation: `FynxApp.kt` and common controls. Do not edit broad app-shell hunks when a focused extraction or coordination is possible.
- Verification: Chat closure, Groups permission, parity/layout, Android instrumentation/runtime navigation and screenshot scripts.
- Shared CI workflows: coordinate before changes; do not silently change triggers, timeouts, filters or excluded test classes.

Before changing a shared file:
1. Inspect current canonical file and open PR diffs.
2. Identify the exact hunk and behavior you need.
3. Coordinate with the active owner; do not copy an old branch file over a newer canonical file.
4. Port only missing compatible changes and preserve unrelated hunks.
5. Add a regression test for the reproduced failure and a source/runtime gate only when it checks a real contract.
6. Review the complete diff and all callers before pushing.

## 6. GitHub ownership and evidence snapshots

The following was checked against GitHub on 2026-11-29. Re-fetch before relying on it.

### Canonical base

- Latest canonical SHA at review: `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`.
- That canonical SHA currently showed Android `build` **failure**, while `validate` and `parity-layout` were successful. This is a baseline red check that must be diagnosed independently; do not attribute it to Chat/Groups without the logs.
- Canonical delivery remains the single APK branch. Do not merge feature branches directly or publish a feature-branch APK.

### Active Private Chat / reliability handoff

**PR #588 — [Complete FYNX Chat and Groups offline recovery](https://github.com/greyhoundshop073-coder/FYNX/pull/588)**

- Branch: `fix/chat-groups-offline-recovery-20261123`.
- Head at review: `ac7b4725ee4a2407d9e0cd7663e61d77aeae6591`.
- Base recorded by PR: `2e349d6c579c16b7001f880d1d3e8bfac2d84b09`, behind the latest canonical SHA at this review.
- Scope includes durable private text outbox fallback, retryable transport classification, stable request ID replay and pending-to-accepted reconciliation; account-scoped group persistence/revision protection; group ownership/member/read-receipt behavior; unit and Android instrumentation coverage.
- The commit check exposed at review showed `build` success for run [46164516308](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46164516308). This is not proof that every runtime journey or current rebased head passes.
- Next action: compare/rebase selectively onto current canonical, preserve current changes, run exact-head Android build/lint, Chat closure, Group parity/layout and focused installed-app instrumentation. Inspect all artifacts and test reports.

### Active Group Chat visual handoff

**PR #628 — [Phase 1 Telegram-glass Group Chat redesign](https://github.com/greyhoundshop073-coder/FYNX/pull/628)**

- Branch: `feat/group-chat-telegram-glass-phase1-20261129`.
- Head at review: `355be98bf30081e5d693b91448a344a20ef81c77`.
- Base recorded by PR: `63f5e87c4d9eefba439fd4fb376bf2b50af617ed`, behind the latest canonical SHA at this review.
- Implemented in the draft: black/glass group settings, consolidated group identity hero, safe-area/IME handling, three floating header islands, grouped overflow/destructive actions, pinned strip and expanding composer.
- Still explicitly incomplete: attachment sheet, member directory, group tools/polls/events, message gesture semantics and remaining delivery-state audit. No installed-device screenshot/runtime visual verification was recorded in the PR body.
- Exact-head checks observed: Android build, Chat closure and parity/layout all successful in runs [46294605051](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46294605051), [46294605082](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46294605082), and [46294605041](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46294605041), respectively.
- This is Phase 1 draft evidence, not full Group Chat certification. Next action: coordinate with PR #588, selectively rebase to current canonical and complete the remaining agreed Group journeys without losing offline/realtime behavior; then capture actual emulator/device screenshots and test reports.

### Prior merged foundations and historical work

- PR #537 merged app-side messaging/group reliability, account-scoped offline outbox/session safety, group permission gating and policy-aware fallback. It documented missing backend capabilities and deliberately excluded group voice/video calling.
- PR #593 merged follow-up fixes for private offline text recovery, stable retry request IDs, synchronous outbox persistence and atomic group create/pending-sync persistence.
- PR #598 merged the Groups runtime-verifier correction. The real navigation is Chat → Groups tab → New group → Groups manager → Create group. Its prior failure was stale verifier selectors, not evidence that the route was absent.
- PR #537/#593/#598 do not certify every Chat/Groups journey; use their code as the current foundation and verify current canonical callers.
- PR #523 remains an older open Chat/Groups candidate with overlapping behavior and a stale base. Do not merge it wholesale or overwrite newer #537/#588/#628 work. Compare its unique changes against current canonical and port only an approved, still-missing requirement.
- PR #535 and mixed candidate #580 are not to be merged wholesale. Inspect for unique requirements only; preserve the selective canonical integration strategy.
- Calls/Marketplace Live Proof is a separate Calls workstream. Do not mix call feature changes into Chat/Groups reliability or UI PRs without explicit coordination.

### 2026-11-30 — current cross-chat ownership and exact PR snapshot

Rechecked against live GitHub on 2026-11-30. Canonical remains `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571` on `integration/fynx-single-apk-20261013`. All feature PRs below target canonical; none is merged by this handoff.

**PR #631 — Chat 1 foundation reconciliation**
- Branch: `foundation/chat-groups-reconciliation-20261129`; base canonical `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`.
- Code checkpoint: `5670dec554d0f9b2466b6dbb9d11f367147119f5`; latest handoff-document checkpoint: `d94e88be7c8495aa26eced1ddec4b2bf65f56d44`.
- Selectively ports durable private-history and server-ack replacement, outbox cleanup-after-commit, account-scoped group revisions and stale-snapshot rejection, typed offline retry classification, per-account/per-group read-receipt capability, backend search/receipt flags and focused regression tests. It does not edit Compose UI files.
- Exact code checkpoint passed Backend CI [46376014359](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46376014359), Chat Final Closure [46376014328](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46376014328), Chat/Group Parity [46376014235](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46376014235), and Android Build [46376014385](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46376014385). Android Build's fast build/test/lint passed; full build, emulator instrumentation, screenshot capture and production backend reachability were skipped. Latest docs-only checkpoint requires its own exact-head checks.
- The added instrumentation tests are present but have not been executed by these workflows. No live backend certification or APK is claimed.

**PR #588 — historical recovery source, not the current merge candidate**
- Its head `ac7b4725ee4a2407d9e0cd7663e61d77aeae6591` is 51 commits behind current canonical. Use only as a source for unique missing behavior; do not merge it wholesale. The safe foundation port is PR #631.

**PR #628 — Chat 2 Telegram-glass Group UI**
- Current head: `4103b4aa6daccfe8694eb7bdcf3a2d922282a3c7`; base is one commit behind current canonical. Android Build [46374128343](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374128343), Chat/Group Parity [46374128417](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374128417) and Chat Final Closure [46374128324](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374128324) passed. Full emulator instrumentation/screenshots were skipped. Keep the draft and reconcile shared files selectively.

**PR #630 — Chat 3 conversation presentation primitives**
- Current head: `89c0ffa67df72ab6056af7fdc186586b4f42f689`; Android Build [46373446160](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46373446160), Chat/Group Parity [46373446254](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46373446254) and Chat Final Closure [46373446257](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46373446257) passed. The primitives are not yet integrated into active message screens. The PR body/comment test count differs (20 vs 19); reconcile it.

**PR #632 — Chat 4 account-scoped draft persistence**
- Current head: `d0bb24c534f093c067370ca9ef2136baa1751250`; Android Build [46374284063](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374284063), Chat/Group Parity [46374284005](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374284005) and Chat Final Closure [46374284067](https://github.com/greyhoundshop073-coder/FYNX/actions/runs/46374284067) passed. Draft store exists, but `ChatsPanel.kt` integration, draft preview/indicators, unread controls and cold-restart proof remain open.

### Exact cross-chat file and hunk ownership

- **Chat 1 — foundation:** `FynxBackendClient.kt`, `FynxChatStore.kt`, `FynxGroupsStore.kt`, `FynxGroupRemoteClient.kt`, `FynxOfflineOutbox.kt`, `FynxOfflineSync.kt`, `FynxProductionMessaging.kt`, related backend capability route/tests and foundation tests. Other chats must not edit these without explicit coordination.
- **Chat 2 — Group manager/tools:** `FynxGroupSettingsPanel.kt`, `FynxGroupSocialBatch.kt`, and group-directory/member/tools regions of `FynxGroupsPanel.kt`. Chat 2 owns wiring `FynxGroupsStore.revision` and `saveIfRevisionMatches` into the group refresh flow. It must not add conversation bubble/message-list changes.
- **Chat 3 — conversation experience:** `ConversationPanel.kt` and the conversation-message/bubble/composer/scroll region of `FynxGroupsPanel.kt`, but only after Chat 2 releases that hunk or both owners agree on a non-overlapping patch. Chat 3 owns wiring `RemoteMessagePage.supportsReadReceipts` and `applyGroupReadReceiptUpdates`, using only server-returned reader data.
- **Chat 4 — Chat directory/list:** `ChatsPanel.kt`; may integrate `FynxChatDraftStore` from PR #632, draft preview/indicator, unread/read actions and pending/failed row states. Chat 4 must not edit `FynxGroupsPanel.kt` or group refresh logic.
- **Shared-file rule:** `FynxGroupsPanel.kt` has separate Chat 2 and Chat 3 regions; no simultaneous edits. PR #628 contains historical `ConversationPanel.kt` hunks that must be selectively reconciled with Chat 3, not copied wholesale.

### Foundation integration actions still required

1. Chat 2: capture the group revision before a remote refresh, verify the initiating session remains current, then call `saveIfRevisionMatches`; preserve/reload local groups when the revision changed.
2. Chat 3: ensure offline-first pending bubbles retain the local sender identity even when `currentUserId` cannot be fetched, keep the pending bubble visible before clearing the composer, and durably persist its local snapshot. Consume group receipt capability only when advertised and apply server-returned reader lists only.
3. Chat 4: wire account-scoped drafts into list/conversation entry/exit, draft preview, unread controls and pending/failed indicators; add process-death/cold-restart coverage.
4. Keep all group membership, ownership, permissions and moderation server-authoritative. Local revisions protect against stale snapshots; they do not grant authorization.

## 7. Finite acceptance checklist — Private Chat

Do not close Private Chat until all applicable items below are verified on the canonical integrated build:

### Core conversation
- [ ] Conversation list, unread state, search/open conversation and correct participant identity.
- [ ] Send/receive text with authenticated two-account test; correct ordering and no duplicate bubbles.
- [ ] Reply, forward, reactions, pin, edit/delete and multi-select/copy actions match actual server permissions and persistence.
- [ ] Message history loads newest messages and paginates older history without gaps/duplicates.
- [ ] Search respects participant scope and stable pagination; UI accurately describes search behavior.
- [ ] Delivery/read indicators are only shown when server evidence supports them.

### Offline, retry and durability
- [ ] Airplane/offline text send produces a durable pending bubble with stable request ID.
- [ ] Process death/restart restores the pending item and original conversation.
- [ ] Reconnect drains queue; accepted message replaces pending bubble exactly once.
- [ ] Simulate ambiguous timeout after server acceptance; retry does not duplicate the message.
- [ ] Permanent auth/validation errors are not queued as offline.
- [ ] Local storage failure is surfaced; no false “queued” status.
- [ ] Attachments and every supported structured payload persist, retry and reconcile correctly.
- [ ] Account A cannot inspect, retry, overwrite or remove Account B's history/outbox/media.

### Interaction and lifecycle
- [ ] Composer remains usable with keyboard/IME, large text and rotation/configuration changes.
- [ ] Back navigation, app background/foreground, screen disposal and account switch do not leak stale call/message state.
- [ ] Mute, notification permission denial, in-app sound/vibration preferences and deep links behave as designed.
- [ ] Report/block is actionable and enforced across relevant user interactions.
- [ ] Empty/loading/offline/error/retry states are clear and accessible.

## 8. Finite acceptance checklist — Group Chat

### Group lifecycle and navigation
- [ ] Chat → Groups tab → New group → Groups manager → Create group path works on installed app.
- [ ] Validate group name/description and selected members; no fabricated members or false success.
- [ ] Newly created group remains visible after navigation, force-stop and restart.
- [ ] Local group mutations survive offline use; stale remote snapshot cannot overwrite newer local revision.
- [ ] Pending group creation/sync retries after reconnect without duplicate groups.

### Membership and authority
- [ ] Add/remove member, promote/demote moderator, leave group and transfer ownership are server-confirmed.
- [ ] Only authorized owner/admin/moderator can perform each protected action; unauthorized attempts fail closed.
- [ ] Member removal/leave/ownership changes update all relevant views and persisted state.
- [ ] Group report/member report submit actionable server requests.
- [ ] Blocked users cannot continue prohibited interactions.

### Group messaging and media
- [ ] Send/receive group text across authenticated accounts; ordering and pending/accepted state are correct.
- [ ] Attachments and supported structured messages survive offline retry and process death.
- [ ] Group message action permissions (pin/delete/edit/reply/reaction) are enforced.
- [ ] History and search obey membership and new-member join-time restrictions where supported.
- [ ] No invented per-member read receipts; show only server-backed states.
- [ ] Group mute/notification channel, mention targeting and deep links are verified.
- [ ] Invite create/share/revoke/preview/join and join-request approval only appear when complete backend capabilities exist; otherwise explain/gate them.
- [ ] Actual Status-to-Group sharing transfers the real media/content if offered; never use a text-only placeholder.
- [ ] Group wallpaper/appearance and optional media gallery saving obey user choice and Android scoped-storage rules.

### Group visual and usability
- [ ] Verify Telegram-glass visual direction against owner reference screenshots on actual installed app.
- [ ] Verify floating header islands, group identity, search/overflow, pinned message, composer and attachment sheet.
- [ ] Verify member directory, group tools/polls/events only if within agreed current scope and with functional destinations.
- [ ] Verify message gesture semantics, touch targets, accessibility labels and destructive-action separation.
- [ ] Verify keyboard/IME/system bars, safe areas, scrolling, long names, large text, empty and error states.
- [ ] Capture real screenshots/UI hierarchy artifacts for normal, empty, offline, populated, settings and member-management states.

## 9. Required verification matrix

For each grouped PR and again on the canonical candidate:

| Gate | Required proof |
|---|---|
| Source contracts | Every assertion executes; no vacuous green or skipped required assertions |
| Unit tests | Message/outbox, retry classification, account isolation, group revision, permission and state tests |
| Android build | Exact-head Gradle build, tests and lint success |
| Chat closure | Active Private Chat UI/store/contracts, not legacy files |
| Group parity/layout | Active Groups manager, group conversation, settings and permissions |
| Instrumentation | Actual installed-app navigation and offline persistence/restart/reconnect journeys |
| Two-account runtime | Authenticated delivery, membership, permissions, read/delivery state and notifications when backend is available |
| Backend CI | Disposable DB/API contracts, idempotency, authorization and capability declarations |
| Evidence | Exact SHA, workflow URLs, JUnit reports, logcat, screenshots/UI hierarchy and artifact provenance |

A check that does not apply must be explicitly marked skipped with reason and owner approval; it must not be silently filtered out. Never remove a failing test, widen exclusions, reduce assertions or increase timeout as a substitute for finding the cause. If a timeout is genuinely a harness limitation, prove it with logs and retain a meaningful bounded test.

## 10. Work batching and handoff format

Group related changes into meaningful reviewable batches. Before pushing:
- Inspect all active PRs and changed-file overlap.
- Review full diff for accidental deletion/rollback and constructor/API compatibility.
- Run local/static checks available, then push a feature branch.
- Run exact-head workflows and inspect failed step logs/artifacts.
- Fix all currently reproducible issues in a coherent batch; rerun exact-head CI.
- Update the shared register and this handoff with commit, PR, checks, screenshots, remaining work and blockers.

Every chat handoff must use these exact headings:

### COMPLETED — verified only
List code/behavior actually implemented and the exact passing evidence.

### CURRENT TASK
Name the single bounded objective, branch/PR/head SHA, files/contracts owned and the next verification gate.

### REMAINING TO CERTIFY
List untested, failed, blocked or approval-dependent criteria. Identify what is needed to unblock each.

Final module status must use the vocabulary in `docs/FYNX_MODULE_COMPLETION_REGISTER.md`. A green PR check does not equal module certification.

## 11. Do-not-do list

- Do not restart or redesign Chat or Groups from scratch.
- Do not introduce a second message model, conversation screen, group manager, store, backend, socket or notification pipeline.
- Do not wholesale merge stale/diverged PRs (#523, #535, #580 or any replacement branch).
- Do not replace current canonical files with old branch snapshots.
- Do not modify login/sign-in, OTP, Marketplace, Wallet, Admin, Home, Status, Camera or Calls unless the active workstream explicitly coordinates the exact overlap.
- Do not simulate server delivery, membership, permissions, read receipts, push, invites, media sharing or live calls.
- Do not weaken tests or hide failures to achieve a green badge.
- Do not claim visual/runtime completion from a mockup, source verifier or compile-only run.
- Do not merge into the canonical branch without the required PR review/approval and exact-head evidence.

**The goal is one reliable, complete FYNX messaging experience—not more parallel implementations, more untracked fixes, or endless repeated CI cycles.**
