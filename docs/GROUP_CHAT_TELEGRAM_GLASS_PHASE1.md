# FYNX Group Chat — Telegram-Glass Phase 1 Acceptance Specification

**Workstream:** ChatGPT — Group Chat Telegram Glass  
**Canonical base:** `integration/fynx-single-apk-20261013`  
**Feature branch:** `feat/group-chat-telegram-glass-phase1-20261129`  
**Reference screenshots:** 20783.jpg (Chats list), 20786.jpg (Group conversation/menu), 20782.jpg (Group settings)  
**Status:** Implemented — source, unit tests, Android build and Chat/Group parity pass on code commit `1ecd29d08fa9dcec5028d7619498e6abcd53f249`; installed-app/runtime visual certification and canonical integration remain outstanding.

## 1. Visual system

- Canvas: Pure Black `#000000`.
- Floating surfaces: Frosted Dark Glass `#CC12161F`, with subtle translucent light border and restrained elevation.
- Primary accent: Azure Blue `#007FFF`.
- Keep status and navigation system bars visually coherent with the black canvas; do not introduce white bands.
- Respect Android status/navigation/IME insets on every destination, dialog, sheet and scroll container. No title, setting, menu item, message or composer may collide with the system clock, battery, keyboard or navigation controls.

## 2. Group conversation

- Edge-to-edge message canvas and scrolling content behind floating controls.
- Floating header islands: back control; group avatar/name/member-online summary; search and overflow actions.
- Compact frosted overflow card with everyday actions grouped separately from destructive ownership/leave actions.
- Pinned/context banners remain compact and do not distort header alignment.
- Floating composer stays above navigation and keyboard, expands to 5–6 lines, and uses a separate 48dp Azure circular microphone/send action.
- Preserve responsive bubble widths, sender identity, grouped avatars, timestamps, reactions, replies, media opening, delivery state and scroll position.
- Tap opens media or its intended content; long-press opens message actions; horizontal swipe replies; scroll-to-latest appears only when needed.

## 3. Group settings and management

- One group identity hero card combines avatar/photo, name, description and Edit group info.
- Separate readable sections for Notifications, Permissions, Appearance, Members/Management, Invitations, Media/Storage, History/Disappearing messages, Privacy/Safety and destructive actions.
- Permission controls must be fail-closed and accurately communicate loading, unsupported, offline/reconnect and server-save failure states. Never imply a server permission changed before confirmation.
- Destructive actions are visually isolated and require confirmation.
- All settings content must remain reachable by scrolling within safe bounds.

## 4. Group home/list and tools

- Group entry in Chats list follows the screenshot's compact row hierarchy; preserve latest message, timestamp, unread count and avatar.
- Group tools, polls and events should use a readable full-height destination or responsive sheet rather than cramped nested dialogs.
- Attachment actions use responsive icon tiles with readable labels and clear unavailable/error states.
- Event date/time uses native date/time selection, not manual ISO-format typing; preserve local-time semantics.

## 5. Reliability and regression constraints

- Preserve existing account-scoped group storage, outbox/retry, reconnect draining, realtime sync, server-authoritative membership/permissions, search/pagination, replies/reactions/pins, media upload and moderation.
- Delivery indicators must reflect only confirmed state transitions: pending → sending → sent → delivered → read, or failed. Never initialize a newly queued message as delivered/read.
- Do not change login, backend provider, database data, payment flows or other product areas.
- No inert controls; show loading, empty, error, offline and retry states.
- Preserve existing voice notes and call entry points. Explicitly label live-service-only behavior where unavailable.

## 6. Execution and acceptance gates

1. Reconcile open PR #588 before touching its overlapping source files. Selectively preserve its offline recovery and storage/realtime work; do not merge a divergent branch wholesale.
2. Implement Group Chat only; do not start Private Chat redesign in this phase.
3. Run focused unit/source checks, Chat/Group parity and layout gates, Android build, lint and instrumentation available on the exact feature head.
4. Install and inspect the actual built app; provide genuine screenshots of Group conversation, overflow menu, settings, members/tools and keyboard/safe-area behavior.
5. Open a PR targeting `integration/fynx-single-apk-20261013`. Do not merge or publish a shared APK without the required green checks and owner authorization.

## 7. Current evidence

- Visual references reviewed: all three uploaded screenshots.
- Canonical branch head at start: `63f5e87c4d9eefba439fd4fb376bf2b50af617ed`.
- Existing open PR #588 overlaps `FynxGroupsPanel.kt` and `FynxGroupSettingsPanel.kt`; it remains open and unmerged at the time of this claim.
- Implementation is present on PR #628; see the exact-head evidence and remaining gates in Section 9. No installed-app visual certification is claimed.


## 8. Cross-chat usability audit — added after Telegram reference review

The acceptance target now covers both Group Chat and Private Chat. They must share the same message-row, timestamp, reply-preview, bubble-width, composer and scroll behaviour; group-only identity and moderation affordances may extend the shared components but must not change their geometry.

### Message density and metadata
- Put timestamp and delivery/read marks inline at the end of the final message line where possible. They must not occupy a dedicated full-width metadata row that makes every bubble taller.
- Keep reply previews above the reply text. The quoted preview is the intentional extra height; ordinary messages must not pay that height cost.
- Use content-wrapping bubbles with a consistent maximum width, compact horizontal/vertical padding, and tight spacing between adjacent messages. Long text wraps naturally; short text does not stretch to maximum width.
- Keep edited/reaction/attachment metadata compact and avoid duplicating labels already visible in the bubble.
- Group consecutive messages from the same sender with consistent avatar/name grouping and subtle corner treatment, without reducing tap targets for actions.

### Live conversation behaviour
- If the reader is at or near the latest message, incoming and outgoing messages keep the viewport pinned to the newest item, including while the keyboard/composer resizes.
- If the reader has deliberately scrolled up, preserve their reading position. Show a new-message count/jump control instead of forcing them to the bottom.
- Sending a message should reveal the newly queued item immediately and then reconcile its pending/sending/sent/delivered/read/failed state without jumping or duplicating it.
- Search results and loading older history must not be mistaken for new live messages or trigger a jump to the bottom.
- Test burst arrivals, slow network, offline outbox retry, app resume, rotation/recomposition and keyboard open/close.

### Small interaction details to verify before sign-off
- Message tap, long-press and swipe gestures have distinct, predictable actions; horizontal reply swipe must not conflict with vertical scrolling.
- Composer: attachment menu, camera/gallery, emoji, voice recording, locked recording, cancel/retry, send and multiline expansion all have explicit loading/disabled/error states.
- Read receipts and group "seen by" indicators must match actual server evidence; pending local media/messages must never appear delivered.
- Chat list: unread count, mute, pin/archive, latest-message preview, draft state and last activity remain legible and update after navigation.
- Group menu actions, member role controls, moderation and destructive actions must show confirmation and server-save/retry feedback.
- Accessibility: meaningful labels for icon-only controls, scalable text, adequate touch targets, contrast on glass surfaces, and predictable TalkBack focus order.
- Safe-area checks include status bar, gesture navigation, three-button navigation, keyboard, landscape and smaller Android screens.

### Telegram research references (feature patterns, not a request to clone)
- Telegram's current official FAQ documents instant search, sender filtering, replies/mentions/hashtags, smart notifications, pinned messages, detailed admin rights, moderation and group permissions: https://telegram.org/faq
- Telegram's official feature history documents its Android redesign, communities, ephemeral group replies, richer polls and newer group/member features: https://telegram.org/evolution
- FYNX should adopt the usability principles that fit its existing architecture and launch scope, not blindly copy every Telegram feature.

### Verification note
The latest source inspection found that both current conversation implementations render the timestamp/status in a separate row after the message body. This is a confirmed density defect against the reference screenshot. The latest source head also had a missing `KeyboardArrowDown` import; a corrective import was pushed and its new CI runs must finish before the branch is considered green. Inline metadata and unified live-scroll behaviour remain implementation tasks, not completed claims.


## 9. Chat 2 implementation and verification snapshot — 2026-11-30

**PR:** [#628](https://github.com/greyhoundshop073-coder/FYNX/pull/628)  
**Feature branch:** `feat/group-chat-telegram-glass-phase1-20261129`  
**Latest verified code checkpoint:** `1ecd29d08fa9dcec5028d7619498e6abcd53f249`  
**Canonical branch observed:** `integration/fynx-single-apk-20261013` at `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`. The feature branch remains one commit behind and must be reconciled selectively; do not merge the divergent branch wholesale.

### Implemented on the feature branch

- Full-height Group tools destination, invitation flow, Group content, announcements, polls, events, and camera/gallery entry points.
- Poll create/vote, event create/RSVP, announcement publish, and post pin/unpin use the existing authenticated Group API contracts. A client action is only shown as successful after the corresponding server request succeeds.
- Native date and time pickers; strict event-time conversion rejects nonexistent local times during daylight-saving transitions and chooses the earlier offset consistently for ambiguous fall-back times.
- Searchable member directory loaded from the authenticated Group members endpoint, with role and join date.
- Member public-profile dialog loaded from the existing user-search endpoint; displays public avatar, name, username and Group role without exposing phone data.
- Confirmed promote/demote/remove actions follow the existing backend role boundaries. The owner and current account are protected from removal or role change. Moderators can remove regular members only; only admins can promote/demote.
- Group-member reporting uses the existing authenticated report endpoint and reports success only after server confirmation.
- Focused unit tests cover daylight-saving event times and member-action permission rules.

### Verification boundary

- Exact-code-head CI is green for `1ecd29d08fa9dcec5028d7619498e6abcd53f249`: Android Build run `46372329624` — success; Chat/Group Parity + Layout run `46372329754` — success; Chat Final Closure run `46372329626` — success.
- Chat Final Closure completed `testDebugUnitTest`, `lintDebug` and `assembleDebug` successfully. The main Android Build workflow completed its fast build/test/lint and exact-commit APK provenance checks successfully.
- The first build of the member-directory addition caught a duplicate enum name collision with the existing public `FynxGroupMemberAction` in `FynxGroupsBatch3.kt`. The new UI enum was renamed to `FynxGroupDirectoryAction`; the existing public contract was left unchanged, and the corrected exact-head build is green.
- Live backend reachability is not certified. A skipped backend probe is not a pass.
- The Android Build workflow explicitly skipped emulator instrumentation and runtime screenshot capture. No installed-device screenshots or completed emulator visual inspection are claimed by this workstream update.

### Remaining gates / coordination

- PR #588 still owns offline recovery and overlaps `ConversationPanel.kt`, `FynxGroupSettingsPanel.kt`, and `FynxGroupsPanel.kt`. No exact safe-file handoff has been supplied. Do not edit or reconcile those files until the owners coordinate.
- PRs #599/#623 contain separately owned call/realtime work. Do not fold group-call controls into this PR until the authenticated multi-participant signaling, participant authorization and lifecycle contract is agreed.
- The existing global user-block endpoint has not been verified to prevent Group message delivery. No Group-level Block control is presented until that behavior is implemented and tested end to end.
- Source review confirms the Group tools media callback reaches `sendGroupAttachment`, which stages media durably, scopes the send to the account/session, retains the item for retry after failure, and removes staged files after server confirmation. Real installed-app upload, retry, open/playback and delivery-state verification is still outstanding.
- The current settings panel reads and persists the `disappearingSeconds` permission value but has no visible duration selector. Adding it, plus final privacy/safety and destructive group-management affordances, is blocked on the #588-owned `FynxGroupSettingsPanel.kt` handoff.
- Member moderation, keyboard/small-screen/accessibility and safe-area journeys still require actual device/emulator inspection.
- Reconcile the feature branch against the latest canonical branch selectively, preserve #588 changes, then re-run exact-head checks. Keep PR #628 draft until required checks and runtime evidence are complete.

## 10. Group Info and owner handoff follow-up — 2026-11-30

- Added a dedicated full-screen Group Info destination. The group identity header (photo and title) opens it; it presents group identity, member roles, a direct searchable-directory action, permission-gated invite entry, Group tools/settings actions, and attachment counts from the loaded local conversation history. It explicitly states that a separate shared-links/files browser is not yet available.
- Added a single Group call icon and compact menu with Voice call / Video call entries kept disabled. The only Group calling implementation found is in closed, unmerged PR #623, so this branch does not expose fake or no-op call actions.
- Added a distinct Privacy & safety settings section, moved the group report action there, moved local-history clearing under Media & history, and documented why disappearing-message controls are withheld until message expiry is actually enforced.
- Chat 2 released the Group conversation-message/bubble/composer/scroll hunk in FynxGroupsPanel.kt to Chat 3 at the then-current PR #628 head. Chat 2 will not further edit that region or ConversationPanel.kt.
- Exact refresh-revision integration remains dependent on Chat 1's protected FynxGroupsStore additions in PR #631; no partial or non-compiling reference was added to this older branch. The feature PR still needs selective reconciliation against canonical.
- No installed-device screenshot or emulator visual certification is claimed. Exact-head CI and the runtime screenshot gate must be checked after this follow-up commit.

## 11. Final ownership cleanup and exact-head CI — 2026-11-30

- Restored ConversationPanel.kt from the current canonical branch so this PR no longer carries the historical Chat 2 private-chat presentation patch. Chat 3 remains the sole owner of private conversation UI.
- Added a thin Azure outline and Azure-tinted call glyphs to the single Group call menu. Voice and Video entries remain disabled until the separate calling stack is integrated.
- Exact-head verification for 932e4a53a035d7947abd7b5764bd2b701f3c7ba1: Android Build success (fast build/test/lint); Chat Final Closure success (unit tests, lint, assembleDebug); Chat Group Parity + Layout Safety success (contracts and Android regression build). Full Android build and emulator/runtime screenshot steps, and live backend reachability, were skipped. No installed-device screenshots are claimed.


## 12. Group refresh race closure — 2026-11-30

- Chat 1 published the exact foundation handoff in PR #631. The protected `FynxGroupsStore.revision(context, accountKey)` and `saveIfRevisionMatches(context, groups, accountKey, expectedRevision)` APIs are available on the foundation branch; the UI caller was updated in this PR without copying or modifying any protected foundation file.
- The Group list now captures the current account-scoped revision immediately before `loadMyGroups`, rechecks the initiating account/session, merges pending local groups from the latest local snapshot, and conditionally saves the remote result only if the revision still matches.
- If a local mutation wins while the request is in flight, the remote snapshot is discarded and the latest local list is reloaded into the UI.
- Commit: `01f9b005ff2f6b05d1580d2e8fd4063eb6f3f800`.
- This closes the source-level stale-refresh overwrite path. Exact-head Android build/unit tests and parity checks must pass before marking it verified. Emulator/device race reproduction and visual certification remain outstanding.
- Current canonical base observed: `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571`; PR #628 is now 2 commits ahead / 0 behind at the last compare. This is not a merge authorization.


## 13. Supervisor compiler-failure correction — 2026-11-30

- Exact-head red CI was traced in Android Build, Chat/Group Parity and Chat Final Closure to two source compilation faults: missing `androidx.compose.ui.draw.clip` in `FynxGroupInfoDialog.kt`, and an unresolved call to revision APIs that exist in Chat 1's unmerged #631 branch but are not present in this PR's canonical compile base.
- Added the missing Compose import.
- Replaced the unavailable cross-PR API calls with `FynxGroupListRefreshGuard`: it captures the local groups and pending-sync IDs immediately before the remote list request, then compares and saves under the same monitor used by the canonical `@Synchronized` `FynxGroupsStore` methods. A newer local group or pending-sync mutation makes the compare fail; the UI reloads the latest local list instead of accepting the stale remote snapshot. Chat 1's protected `FynxGroupsStore.kt` was not modified.
- Added regression tests for unchanged snapshots, locally changed groups and pending-sync changes.
- Group avatar and group title now each have their own labelled button hit target to open Group Info; the surrounding row is no longer the only clickable target.
- Voice and Video call choices remain disabled and are labelled unavailable; the menu explains that the calling stack is not integrated. No fake call action was added.
- Exact-head Android Build, Chat Final Closure and Group Parity checks are required on this grouped correction before it can be considered green.
