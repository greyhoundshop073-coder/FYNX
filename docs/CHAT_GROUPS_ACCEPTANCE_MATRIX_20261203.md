# FYNX Chat & Groups — consolidated acceptance matrix

**Date:** 2026-12-03  
**PR:** [#638](https://github.com/greyhoundshop073-coder/FYNX/pull/638)  
**Branch:** `feat/chat-groups-professional-layout-20261203`  
**Pre-batch audited head:** `80ea9593288da646ac63eec787b494ce90df46f1`  
**Canonical base:** `integration/fynx-single-apk-20261013`  
**Purpose:** one evidence-backed status for the complete assigned Chat/Groups scope. This matrix distinguishes code/contracts, automated tests, local emulator evidence and live-service proof.

## Acceptance status

| Area | Implementation and source evidence | Automated / runtime evidence | Status | Remaining acceptance |
|---|---|---|---|---|
| Chat directory and navigation | Active `ChatsPanel.kt`: All/Chats/Groups, search, archive/restore, pin/mute, unread/manual-unread indicators, draft previews and navigation to private/group conversations. | Chat/Group parity + layout gate passed; Android instrumentation 104 tests, 0 failed, 1 skipped; local fixture screenshot/navigation capture. | Implemented; local UI verified | Authenticated real-account navigation and cross-account refresh remain live-only. |
| Private conversation | `ConversationPanel.kt`, `FynxProductionMessaging.kt`, `FynxGroupRemoteClient.kt`: history paging/search, replies/reactions/edit/delete/forward/pin, media and voice, typing/presence, delivery/read state, drafts and retry. | Chat Final Closure and parity gates passed; backend CI private-message history pagination/isolation and Chat end-to-end integration gates passed; Android unit/instrumentation suite passed with one live-network test skipped. | Implemented; contract/unit coverage green | Real two-account send/receive, server receipt timing, push notification and remote media must be run against authenticated services. |
| Drafts, offline queue and reconnect | `FynxChatDraftStore.kt`, `FynxOfflineOutbox.kt`, `FynxOfflineSync.kt`, `FynxChatStore.kt`: account-scoped persistence, idempotency, typed retry policy, pending/failed/sent state and explicit retry. Group composer has its own `group_<id>` draft key and staged media retry. | Offline-send verifier, JVM tests and offline/outbox instrumentation included in green Android/closure/parity workflows. | Implemented; automated local recovery coverage | Live disconnect/reconnect and account-switch behavior still needs authenticated multi-account runtime proof. |
| Groups directory and lifecycle | `FynxGroupsPanel.kt`, `FynxGroupsStore.kt`, `FynxGroupRemoteClient.kt`, `groupMembershipRoutes.js`: create/list, member roster, add/promote/demote/remove, leave, ownership transfer, invites, join requests and approvals. | Backend CI group content/membership authorization and route-registration tests passed; local group create/persistence/creator-admin journey previously captured. | Implemented; backend contracts green | Validate real two-account invite/join/approval/leave/ownership journeys. |
| Group settings and permissions | `FynxGroupSettingsPanel.kt` and membership routes: send-message/media controls, add-member/invite controls, approval, history visibility, disappearing duration, photo, mute/notifications and appearance. Server is authority for role and permission checks. | Backend CI and Chat/Groups parity gate passed; settings source and route contracts inspected. | Implemented; contract verified | Live admin/member role matrix and permission-denial journeys remain unverified. |
| Group conversation | `FynxGroupsPanel.kt`: server-backed send/history/pagination/search, reply/edit/delete/reaction/pin, polls/events/posts, read receipts, realtime updates, draft/outbox/retry and attachment handling. | Backend group-content tests cover two-account send/reply/history/read receipt, idempotent retry, forbidden edits/pins/deletes, search/pagination and route authorization. Android parity/closure gates and instrumentation passed. | Implemented; backend contracts and local UI verified | Live multi-device delivery, realtime reconnect, actual participant receipt updates and notification delivery remain unverified. |
| Group member blocking | Backend `fynx_group_member_blocks`, `/api/groups/:groupId/blocks` endpoints, history/search/reply/read/shared-content filters and recipient-aware realtime broadcast. `FynxGroupSettingsPanel.kt` already exposed viewer-specific blocking. This batch fixes the separate Members dialog: it now uses the group-scoped endpoints, authoritative member IDs and account/token session checks; it no longer uses global account block/unblock. | Backend integration test covers viewer-specific block isolation, history filtering, reply denial, self/non-member rejection, unblock and restoration for the blocker while another member's view is unchanged. Parity gate updated in this batch; final batch CI pending. | Implemented in source; final CI pending | Verify final compile/parity and exercise two accounts to prove one viewer's block does not affect other members. |
| Shared Media / Files / Links | Group Info shared-content browser uses authenticated paginated endpoint; server checks membership, history visibility, expiry and viewer-specific blocks; client carries expiry metadata. | Backend tests cover shared links and non-member denial; backend CI passed. Android parity/closure passed. | Implemented; backend contracts green | Live protected-media access, download/cache cleanup and cross-account authorization need runtime verification. |
| Disappearing group messages | Group settings persist `disappearing_seconds`; server stamps `expires_at`; history/search/replies/read receipts/shared items/media authorization and realtime broadcast filter expired or blocked messages; client parses `expiresAt`, removes expired cached/realtime messages and passes expiry to remote media. | Backend tests cover expiry on send and metadata preservation through edit/reaction; Android tests cover expiry parser/behavior; CI green at pre-batch head. | Implemented; automated coverage green | Validate real server clock expiry across two devices, offline/reopen, cached media and provider deletion/cleanup. |
| Layout, accessibility and empty/error states | Chat/Groups layout, spacing, touch targets, insets, search, loading/error/offline and retry states are covered by the parity/layout verifier and active Compose code. | Chat Group Parity + Layout Safety passed; emulator screenshots and UI hierarchies captured on a disposable local fixture. Visual baseline comparison is pending approved baselines. | Implemented; local UI capture passed | Review uploaded screenshots on target device sizes and approve/establish visual baselines. |
| Group voice/video calls | Not implemented by design; group calls are not represented as working. | Explicitly documented as disabled. | Intentionally unavailable | Requires real multiparty signaling and media transport before enabling. |

## Exact-head CI and runtime evidence (pre-batch head)

| Check | Run | Result | Important qualification |
|---|---:|---|---|
| FYNX Backend CI | `47165893379` | Success | Production backend reachability step was skipped; automated backend/database contract tests ran. |
| FYNX Android Build | `47165893406` | Success | Fast build/test/lint passed. Emulator instrumentation: **104 tests, 0 failed, 1 skipped**. Separate full-build step skipped on the pre-batch head; the final-batch workflow condition now explicitly enables it for this branch. |
| Chat Group Parity + Layout Safety | `47165893384` | Success | Parity/layout and offline recovery contract checks passed. |
| Chat Final Closure | `47165893308` | Success | Closure checks, Android unit tests, lint and debug APK step passed. |

Android runtime log confirms:
- The skipped instrumentation case was `debugAndroidRuntimeCanReachLiveNeonFunction`.
- The runtime capture used a disposable local Chat/Groups fixture.
- The workflow explicitly disabled backend probing and stated that no server behavior was certified by that capture.
- Screenshots and UI hierarchy artifacts were uploaded by the workflow.
- The debug APK was built from the checked-out commit; no release APK was uploaded or published.

## Consolidated code change in this batch

1. Replace the Groups Members dialog's account-wide block-state fetch with `loadMembers` + `loadBlockedMembers` from the group-scoped API.
2. Retain authoritative member user IDs and derive blocked state from the viewer's group-specific blocked-ID set.
3. Make block/unblock available to any member for their own view, while keeping role changes/removal behind manager permissions.
4. Call only `blockMember` / `unblockMember` and guard late reads/mutations against account-key or token changes.
5. Update the parity gate to require this behavior and reject the previous global-block wiring.
6. Keep Marketplace untouched; do not merge, deploy, release or publish an APK without owner approval.

## Live acceptance still required

The following are **not** certified by local fixtures or CI alone:
- Two distinct authenticated accounts exchanging private and group messages on separate devices.
- Server-backed delivered/read receipts appearing only for the correct participants.
- Realtime delivery/reconnect and duplicate-send behavior under network loss.
- FCM delivery and per-chat/per-group notification suppression.
- Protected remote media fetch, download, cache invalidation and expiry/deletion.
- Viewer-specific group blocking across history, realtime and shared content, while other members still see the sender's messages.
- Account switching while a request is in flight.

A live run must use approved test accounts and configured services, record the exact app/backend commits and results, and must not alter production user data. If the environment cannot run that test, retain the status as **not verified** rather than claiming success.

## Handoff

After the consolidated batch is pushed:
1. Wait for every workflow on the final exact PR head.
2. Inspect every job and log; a skipped live check remains skipped, not passed.
3. Fix any new failure at its root cause and rerun affected checks on the new exact head.
4. Update this matrix and `CHAT_GROUPS_FOUNDATION_HANDOFF.md` with final head/run IDs.
5. Keep PR #638 open and unmerged until the owner explicitly approves merge/release.


## Extended user-journey audit — 2026-12-03

This extension covers the real interaction surface, not just feature presence. It was added after a deeper source review and must be closed with emulator evidence.

| Journey | Source findings | Required acceptance | Current status |
|---|---|---|---|
| Private voice recording | RECORD_AUDIO permission flow; AAC/M4A recorder; pause/resume/cancel/send; 120-second cap; durable attachment outbox and retry. | Exercise deny/grant permission, pause/resume, cancel, short recording, 120-second cap, send, offline retry, restart and account switch. | Source reviewed; full device journey pending. |
| Private received voice note | Audio bubble uses remote download/cache and MediaPlayer; initial player exposed play/pause and progress but lacked clear elapsed/total duration and seeking. | Play/pause/replay, seek, duration, completion, interrupted download, offline cache, error and lifecycle cleanup. | Player UX improved in this batch; device playback certification pending. |
| Group voice recording | Previously Stop immediately sent; no pause/cancel controls. | Same pause/resume/cancel/send model as private chat, paused-time-correct duration, short/failed recording handling, cleanup on exit. | Controls added in this batch; device journey pending. |
| Group received voice notes | Android now sends and maps voice duration; backend persists it in `voice_duration_ms`, returns it from send/history/read/action responses, and includes it in idempotency comparison. | PostgreSQL route test covers two-account send/history round-trip, same-payload retry and conflicting-duration rejection; Android audio presentation tests cover duration formatting. | Contract and presentation code updated; exact-head CI and live playback pending. |
| File/document messages | Previously the message bubble passed document attachments to the image/video renderer, which has no document branch and could remain in its loading placeholder. A dedicated authenticated document card now downloads to account-scoped cache and opens through Android FileProvider with the detected MIME type. | Send and receive PDF/Office/text files, open with installed handlers, no-handler error, download failure/retry, account switch, offline reopen and cache cleanup. | Dedicated document card and open flow added; Android device verification pending. |
| Photo/video messages | Private/group messages use shared remote media loader/viewer, authenticated download, cache, full-screen image preview, full-screen video playback with play/pause, optional gallery save and expiry cleanup for expiring group media. Image pinch-zoom and video seek timeline are not currently present. | Send and receive image/video, caption, tap preview/full-screen, playback/pause, seek expectations, save-to-gallery preference, denied storage/media permission, corrupt/oversize file, retry, cache eviction, expiry and offline reopen. | Basic viewer exists; zoom/timeline are identified UX gaps; visual/device journeys pending. |
| Profile navigation | Private header avatar/name route to Profile. Group message sender avatar/name, Group Info member rows and searchable Group Members directory now route to Profile through the same app-level destination. The originating chat/group and its LazyListState are hoisted so Back restores the prior reading position. | Tap incoming sender, group member, member-directory row and contact card; back returns to originating conversation at the prior reading position. | Return destination and scroll state wired; emulator round-trip test pending. |
| Message bubbles and status | Private/group bubbles support sender alignment, text/media content, timestamps, edited marker, reactions, reply gesture, delivery state and group read-by count. | Verify long text, multiline, links, emoji, reply/edit/delete/reaction/pin, pending/failed/retry, delivered/read and contrast/accessibility across screen sizes. | Source reviewed; screenshot and interaction matrix pending. |
| Chat/Groups integration | Chat list, Groups filter/manager, drafts, outbox, search, profile, notification/mute, shared content, permissions, invites and FYNX profile links share app-level state and services. | Verify navigation round trips, account switch, profile back stack, notification deep links, status/profile/avatar changes, and Marketplace handoff without regressions. | Integration map extended; cross-feature runtime certification pending. |

**Evidence rule:** source inspection and local emulator fixtures do not prove real delivery, remote media authorization, push notifications, or multi-account profile routing. Record each as unverified until exercised with approved test accounts and configured services.


### Follow-up implementation commits in the expanded audit

- `FynxRemoteAudio`: voice-note playback now labels the item, shows elapsed/total time, supports seeking, replay after completion, loading/error feedback and retains play/pause.
- Group voice recording now offers pause/resume/cancel/send, excludes paused time from duration, and automatically finishes at the same two-minute cap as private voice notes.
- Group voice duration now travels from the recorder through the offline staged message, Android API request, database column, idempotency check, server response/history/read/action serializers and back into the received audio player.
- Group sender avatars/names, Group Info member rows and the searchable Group Members directory now open the correct FYNX profile destination.
- The server integration test now exercises audio duration validation, two-account history round-trip, idempotent retry and rejection of a retry that changes the duration.
- A unit test covers voice-note duration labels. CI and emulator playback evidence on the final exact head are still required.


- Document attachment rendering is now explicit for both private and group conversations; it no longer falls through to the image/video loading state.


## Consolidated follow-up batch — 2026-12-04

- Group attachment actions now use a two-column phone-width layout so Gallery, Location and Contact remain readable instead of wrapping into narrow three-column buttons.
- The Android runtime certification now closes the group's inline attachment panel using its own **Close attachments** control. Android Back was incorrect here because it navigated out of the conversation and caused the Group Settings lookup to run on the Groups list.
- The captured group conversation accessibility tree confirms that the actual conversation exposes the **More** control; Group Settings is linked from that menu. This isolates the previous failure to the test's dismissal/navigation sequence rather than proving a missing app control.
- The previous run's Chat, Group conversation, Chat settings and attachment-menu screenshots are genuine emulator captures. Group Settings still requires a fresh screenshot from the corrected exact-head run.
- Voice duration was checked across the group message schema migration, send validation, INSERT, idempotency comparison, history/read/action SELECT projections and JSON serializer. Backend tests cover the two-minute bound, non-audio rejection, duration round-trip and idempotent retry.
- **Verification state:** the corrected batch is awaiting fresh exact-head CI and emulator screenshot certification. No live two-account delivery, FCM or production backend behavior is claimed by the local fixture.

Marketplace remains outside this workstream. PR #638 remains unmerged; no release or APK publication is authorized.


## Media viewer UX implementation — 2026-12-04

- Full-screen image preview now supports pinch zoom (1x–6x), drag-to-pan while zoomed, double-tap zoom/reset, and an explicit close control.
- Full-screen video preview now displays elapsed and total time, polls playback position while open, and supports seeking through a Material slider as well as play/pause. Closing the viewer resumes the inline player only when the conversation playback state permits it.
- These are implementation changes, not yet certified runtime outcomes. Exact-head Android build, unit/instrumentation tests, emulator screenshot inspection and playback interaction checks must pass before marking the UX verified.
- Live two-account delivery, authenticated media access, account-switch isolation and expiry remain unverified until exercised against approved test accounts.


## Full-screen video seek and close-position hardening — 2026-12-04

- The video timeline now keeps a local scrub preview while the user drags. Playback-position polling no longer overwrites the thumb during a drag, and the player seeks once when the user releases the slider rather than issuing repeated seeks for every pointer update.
- Closing the full-screen viewer synchronizes the inline player to the full-screen playback position before resuming it, and resumes only when the conversation playback state allows it.
- Seek targets are clamped to the valid media duration; JVM tests cover negative, in-range, over-duration and zero-duration positions.
- This is a focused follow-up to the image zoom/video timeline implementation. Exact-head Android build, unit/instrumentation tests and playback interaction certification are required before marking it runtime-verified. Live remote-media access remains a separate live-service check.


## Voice recorder lifecycle cleanup — 2026-12-04

- Private and group conversation disposal now reads the latest recorder, file and paused state rather than values captured when the realtime/group effect was first created.
- When a user leaves a conversation during recording, cleanup resumes a paused recorder when necessary, attempts to stop and release it safely, and deletes the partial cache file. This prevents stale recorder references and orphaned partial recordings.
- This is lifecycle cleanup, not interruption recovery: an in-progress recording is discarded on leaving the conversation and is not presented as a recoverable draft. A future recovery flow must explicitly preserve, identify and offer the user a choice to resume/send or discard.
- Exact-head Android/backend CI and emulator tests are required before treating the change as verified. Live two-account media delivery remains separate.

## Voice playback and account-cache isolation hardening — 2026-12-04

- Voice playback cleanup now follows the latest `MediaPlayer` reference, detaches callbacks and releases the active player when the audio message leaves composition. Temporary fallback downloads are deleted on disposal.
- Playback download/prepare callbacks are guarded against a disposed playback session and an account change during download or preparation. Cancellation is rethrown rather than converted into a misleading playback error.
- Shared media and document cache directories, plus the gallery-save preference key, now use a SHA-256 account-key segment instead of lossy character replacement. This avoids collisions between distinct account keys that normalize to the same folder name.
- Added a unit test for stable, distinct account cache segments alongside the existing voice duration-format tests.
- This is local lifecycle/cache-isolation hardening. Device playback, account-switch and offline retry interaction tests still need exact-head CI and approved multi-account runtime verification.

## Attachment reliability closure batch — 2026-12-04

| Area | Implementation now present | Automated evidence added | Remaining qualification |
|---|---|---|---|
| Private document metadata | Reads provider display name, MIME type and size; carries metadata in the private message payload through the durable outbox and API; displays filename/type/size hints in the receiver's document card. | JVM tests cover metadata payload serialization; exact-head Android and backend checks pending. | Live two-account document send/open, installed-handler behavior and offline restart remain to be exercised with approved accounts. |
| Group document metadata | Group message API persists filename, MIME type and byte size; history, read-receipt and action projections return the metadata; client renders the same document card. | PostgreSQL route test covers send/history round-trip and idempotent retry rejecting changed metadata. | Live group attachment upload/download and two-device display remain unverified. |
| Interrupted group attachments | Picker content is staged in account-and-group-specific app storage before send; retry can recover after app restart. Uploaded media IDs are durably recorded before message POST, so retry reuses the uploaded object rather than creating duplicate uploads. Staged files are retained for retry instead of silently expiring; staging is capped at 20 files and 100 MB per account/group, and files are removed after successful send or explicit local deletion. | JVM tests cover retryable recovery when the file exists, unavailable state when it is lost, and unchanged ordinary messages. | Real process-kill/reopen and low-storage scenarios still require Android-device execution. |
| Upload progress | Signed object-storage uploads are written in bounded chunks and report byte progress; private outbox and group send surfaces display percentage/progress. | Exact-head Android build, unit tests and parity/closure gates pending. | Legacy server-side upload fallback does not expose byte progress; it must not be represented as determinate progress. |
| Account isolation | Group local message preferences now use a SHA-256 account-key namespace; staged files and pending uploaded-media IDs are account/group scoped. | Existing cache-key unit test plus new source-level guards; exact-head tests pending. | Full live account-switch testing while upload/send is in flight remains unverified. |

**Current code head:** `6c5604d9079e53679fd828e359d9c782c99f7ae6` on `feat/chat-groups-professional-layout-20261203`, PR #638. The exact-head Android, Backend CI, Chat Final Closure and Chat/Group Parity workflows are running/queued; record final outcomes only after all complete.

The runtime fixture now seeds a private-chat document message with a sample PDF filename, MIME type and size so the emulator capture can show the actual document card. It remains a local, unauthenticated fixture: it proves presentation only, not server upload or remote document authorization.

**Not certified:** live multi-account delivery, realtime reconnect, push notifications, authenticated remote media access, process-kill recovery on a physical device, and production service behavior. These require approved test credentials/services and must remain marked unverified if unavailable.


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

## Plus-menu contact, location and video-note investigation — 2026-12-05

- **Group composer parity:** replaced the group's direct-to-gallery plus action with an attachment sheet exposing Camera, Gallery, Files, Location, Contact and Video note. The group composer previously had no location/contact share path.
- **Group contact sharing:** uses the Android contact picker, reads a selected phone contact, offers a confirmation card, optionally matches a FYNX username, then sends a structured group contact message. Contact details are limited to display name, phone and optional username.
- **Group location sharing:** requests foreground approximate/precise location, asks for confirmation, obtains a fresh one-shot location fix on Android 11+ (cached provider fallback on older Android), sends a structured location message and renders an Open map action.
- **Private-chat location hardening:** requests either approximate or precise permission, obtains a fresh one-shot location fix where supported rather than relying only on a potentially stale last-known fix, and adds an Open map action to received location cards.
- **Video-note dismissal:** closing the private camera now resets video-note mode so a later normal camera launch does not unexpectedly remain in video-note mode. Group camera dismissal already reset this state.
- **Group structured-message contract:** added persisted message_type and message_payload fields to group messages, including migration-safe schema additions, history/read/action/realtime projections, idempotency comparison and deletion cleanup. Client mapping and local draft persistence retain contact/location payloads. Added JVM regression tests for realtime/history-shaped contact and location message mapping and legacy text compatibility.
- **Remaining verification:** exact-head Android build, backend route CI, chat closure and parity checks are queued/running. Device-level contact-provider access, GPS permission variants, current-fix behavior, map app handoff, camera microphone permission and actual two-account group delivery still require emulator/physical-device or approved live-service validation. Do not mark these flows fully runtime-certified until those checks complete.
- Marketplace remains untouched. PR #638 remains draft and unmerged; no release, deployment or APK publication was performed.


## Active Chat & Groups parity closure repairs — 2026-12-05

**Implementation source head before this documentation update:** `375399fdc4ef44cfa09c54b363db189590dcdd1e` on `feat/chat-groups-professional-layout-20261203`. Re-fetch the PR head for the documentation commit that follows.

### Repaired active user journeys

| Journey | Code-level repair | Automated evidence | Remaining qualification |
|---|---|---|---|
| Private + Group contact sharing | Both active conversation surfaces use the Android system contact picker, read the selected phone record off the main thread, preview name/number and optional FYNX username, and send structured `contact` messages. Both render the same recipient card actions: Call (opens dialer), Save contact (opens Android contact editor), and View FYNX profile when matched. Picker state is account/conversation scoped; session changes are rejected and coroutine cancellation is preserved. | Backend group route test covers structured contact send/history round-trip and rejects a card without a phone number. Parity verifier requires the active Group picker, structured card and shared recipient actions. | Test contact-provider behavior, multiple phone-number contacts, installed dialer/contacts handlers and two-account delivery on devices. |
| Group location sharing | Replaced the active Group screen's manual place/details text form with approximate/precise permission handling, fresh current-location lookup, explicit coordinate preview/confirmation, structured latitude/longitude message and a validated Open map card. Current-location helper has a 12-second provider timeout, cancellation and a two-minute freshness boundary. Structured shares do not overwrite the text composer draft. | Backend group route tests cover valid location round-trip and reject out-of-range coordinates. JVM tests cover fresh/stale/future timestamp boundaries. Parity verifier checks permission, preview, structured send and map action. | Test permission denial/approximate-only/precise flows, GPS availability, provider timeout and map-app handoff on physical devices. |
| Group `@mentions` | Composer suggestions use current group members. Valid member mentions are highlighted in messages and tapping a mention opens that member's FYNX profile. Backend extracts complete handles, targets only current group members, excludes the author/non-members and blocked pairs, and queues a group notification with a stable message/member ID. Retries re-evaluate failed delivery; per-device SENT delivery records prevent duplicate pushes. | JVM tests cover member matching, case-insensitivity, email/embedded-handle boundaries, duplicate mentions and profile annotations. PostgreSQL route integration covers member-only notification, author/non-member exclusion and idempotent retry. Android FCM handling retains the existing group-notification and per-group mute checks. | Verify FCM delivery, tap-through and suppression with two real accounts/devices and configured notification credentials. |
| Private + Group shared contact cards | Shared reusable recipient actions are consistent across both conversation types: Call, Save contact and FYNX profile. The phone number is only used after the user explicitly selects and sends a contact. | Parity verifier requires the shared component in both active renderers and the Android dialer/contact-editor intents. | Verify installed-app handoff and contact-save confirmation on Android devices. |
| Circular video notes | Both active renderers clip video-note media to a circle. Group camera capture preserves the `video_note` attachment type and now sends it with an empty text caption, so the message remains media-only rather than showing the incorrect “Photo” label. | JVM tests cover the caption mapping; parity verifier requires video-note type, camera capture path and circular clip in both active renderers. | Verify front/back camera, microphone permission, record/cancel/send, received playback and lifecycle cleanup on devices. |
| Group recovery/error surfaces | Removed raw exception text from active Group conversation, Group Settings, Group tools and Group Info surfaces. Private contact selection now also uses friendly errors and account/session guards. | Chat Final Closure scans these active surfaces for raw exception messages. | Exercise server errors, permission denials, offline states and account switching in live/device journeys. |
| Group message refresh + structured shares | Refresh merges against the latest Compose message snapshot, preserving queued unsent messages. Contact/location shares no longer save over or clear the user's text draft. | JVM regression test covers queued-message preservation and unauthorized cached-history removal; backend tests cover structured contact/location metadata. | Physical-device process interruption and offline retry still require runtime proof. |

### Exact-head automated verification

The backend changes (structured contact/location and group mention notification delivery) passed Backend CI run `47511776232` on commit `8085802f02d7e4ce1e26e345b9413276415006aa`. This run includes the route integration assertions for contact, location and mention behavior.

The latest Android Build, Chat Final Closure and Chat Group Parity + Layout Safety runs for source head `94b24d989817f7ffa41acf040bd3c7245ae0de20` were queued/running when this entry was written:
- Android Build: `47512512559`
- Chat Group Parity + Layout Safety: `47512512527`
- Chat Final Closure: `47512512525`

Do not mark this repair batch green until those checks complete on the final documentation head and their logs are inspected. The exact-head Android run must include the JVM tests for group mention parsing/annotations and captionless video notes.

### Product and integration boundaries

- Multiparty Group voice/video calls remain intentionally unavailable because there is no production multiparty signaling/media transport. The inactive Call control was removed rather than presented as a broken button. Do not claim group calls are implemented.
- Real two-account private/group delivery, read receipts, realtime reconnect, FCM delivery, protected remote media, contact-provider access, GPS/map handoff, microphone/camera permissions and physical-device process-kill recovery remain **not live-certified**.
- The integration branch advanced from the PR's recorded base `f682b25e9d89ab4167a9b1aaf87b9fa38b61d571` to `ba8991776b64ce9ba72e9131a2dcc7593d21c610` (two commits). GitHub currently reports PR #638 `mergeable=false`, `mergeable_state=dirty`. This requires a deliberate conflict-aware sync with the integration branch; do not merge or overwrite other workstreams as part of Chat/Groups feature work.
- Marketplace production code remains untouched. PR #638 remains draft/open/unmerged; no release, deployment or APK publication was performed.


## Circular video-note capture framing — 2026-12-05

- **Capture preview parity:** the dedicated private/group video-note camera now frames the live camera preview in a centered 280 dp circular viewport; normal photo/video camera mode retains its full-screen preview. The outgoing private and group message renderers already clip received/sent video-note playback to circular containers.
- **Automated guard:** Chat Group Parity + Layout Safety now checks the video-note camera's conditional circular preview as well as the existing circular message renderers.
- **Device acceptance still required:** verify front/back camera framing, aspect-ratio crop, microphone permission, record/cancel/send, playback and lifecycle cleanup on supported Android devices. The source/CI check is not a substitute for physical-device verification.


## Exact-head verification and runtime capture — 2026-12-05 14:04 UTC (supersedes earlier pending-head entries)

**Implementation head verified:** `1a48412f1fd815ca8ffc7854ed7f2b10c506ae01` on `feat/chat-groups-professional-layout-20261203`, PR #638. This entry supersedes earlier statements in this historical log that the 2026-12-05 contact/video-note batch was still queued.

### Exact-head automated results

| Check | Run / job | Result |
|---|---|---|
| Chat Final Closure | run `47523521413`, job `145692954484` | Success |
| Android Build | run `47523521456`, job `145684866258` | Success |
| Backend CI | run `47523521356`, job `145684846806` | Success |
| Chat/Groups Parity + Layout Safety | run `47523521362`, job `145684846473` | Success; 126/126 parity checks |

All four check runs report the same exact head SHA above. Android instrumentation completed **104 tests, 0 failed, 1 skipped**; the skipped case is the live Neon/backend reachability test, so it is not a passed live-service test. The build log also contains transient emulator/ADB startup errors before the instrumentation runner recovered and completed successfully. The successful build and final test summary are authoritative for this run.

### Exact-head Android runtime artifact

Artifact: `FYNX-runtime-visual-check-1a48412f1fd815ca8ffc7854ed7f2b10c506ae01` (workflow run `47523521456`, artifact ID `15934946731`).

The artifact contains genuine ADB screenshots and UI hierarchy XML from the installed APK on **Android emulator-5554 (API 35, 1080×1920, density 420)**. It captured the Chat list, private conversation, private attachment menu, private Chat Settings, Groups list, in-app creation of a disposable local group, group conversation, group attachment menu and Group Settings. The private screenshot shows a rendered document message card with filename, PDF label, size and Open action.

**Important fixture limits observed in the artifact:** the private and group fixture uses debug-local entry and local app storage, not server authentication. Emulator Wi-Fi/mobile data were disabled for the group creation/send fixture. The group screenshot shows one local member and an unsent offline message with Retry; it proves local draft/message persistence and UI recovery, not group delivery or receipt by another account. The only attached ADB device was the emulator; no physical Android device was connected.

### Remaining evidence gaps — do not mark complete

- The document card is captured, but the **opened document preview/handler screen** is not in this artifact.
- No screenshot/interaction trace was captured for contact picker selection/confirmation, group @mention suggestions/highlighting/profile tap, video-note recording, or circular captured-video review.
- No physical-device verification of camera/microphone/contact-provider/GPS permissions or external dialer/contact/map/document handlers.
- No approved two-account live test for private/group delivery, server receipts, realtime reconnect, FCM/push, protected remote media, membership/role/blocking behavior or process-kill recovery.
- Legacy sanitized group-preference keys remain deliberately unmigrated where account ownership cannot be proven; see the account migration note above.

### PR/base integration status

GitHub reports PR #638 still **open, draft and unmerged**, with `mergeable=false`. Its base integration branch has advanced since the recorded PR base SHA. This requires a deliberate conflict-aware comparison/synchronization with the integration branch before merge; this Chat/Groups pass did not overwrite or merge other workstreams. Marketplace production code remains untouched. No merge, release, deployment or APK publication was performed.

**Acceptance conclusion:** implementation and exact-head automated CI are green; emulator UI capture is partial and clearly bounded; physical-device and live-service acceptance remains outstanding. Do not describe the whole Chat/Groups workstream as fully production-certified.


## GIPHY GIF integration — 2026-12-05

- Added authenticated backend routes `GET /api/gifs` and `GET /api/stickers` for trending/search results, with safe-rating filtering, bounded query/offset/limit inputs, provider quota budget, short-lived search cache, and server-only `GIPHY_API_KEY` access.
- Added authenticated `GET /api/gifs/media/:id` proxy. Android sends only a validated GIPHY ID; the backend resolves and fetches the media from an HTTPS GIPHY CDN hostname, enforces a 12 MB response cap, and never returns the provider API key or upstream media URL to the app.
- Private Chat GIF tab now searches and browses trending GIPHY items, previews them through the FYNX backend proxy, and sends structured `message_type=gif` messages containing provider + GIPHY ID. The same structured payload is retained by the private-chat offline outbox.
- Existing local FYNX Essentials sticker pack remains selectable; GIPHY sticker search endpoint is present but has not yet been wired into the Android sticker tab. Group GIF browsing/sending is also not included in this private-chat integration.
- Added `backend/verify-giphy-routes.mjs` and made Backend CI syntax-check and run it. Test coverage includes trending/search, sticker endpoint routing, invalid input/media IDs, missing-key behavior, secret non-disclosure and media-host allowlisting.
- The owner reports adding `GIPHY_API_KEY` to Railway. This environment value cannot be read from the GitHub repository; it has not been independently verified from Railway in this session. The code changes remain in PR #638 and have not been deployed. Railway project/service environment must contain the variable on the backend service that serves the app's configured production API URL.
- **Verification:** the GIPHY-specific Backend CI step passed on the exact-head workflow while the overall backend validation and Android/parity/closure workflows were still running. Do not treat the full exact-head suite as green until all four checks finish.
- **Live provider acceptance pending:** after the branch is deployed to the intended Railway backend, confirm authenticated `/api/gifs` returns results and the app can preview/send/receive an animated GIF on two approved accounts. Do not use a live production user account for test messages.
