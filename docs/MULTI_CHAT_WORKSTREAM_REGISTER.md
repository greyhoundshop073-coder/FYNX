# FYNX Multi-Chat Workstream Register

**Purpose:** shared coordination ledger for all parallel ChatGPT conversations, coding agents, and human contributors.
**Canonical delivery branch:** `integration/fynx-single-apk-20261013`
**Register rule:** update this file when claiming, changing scope, making a meaningful delivery, handing off, opening/merging a PR, or discovering a blocker.

> This is a coordination snapshot, not live GitHub state. Every session must re-check branches, PRs, commits, and CI before acting. Blank/unknown fields mean **not verified**, not complete. Do not infer active ownership from an old entry.

## How to use this register

1. Before editing, claim an available workstream by adding the chat/session label, date, bounded scope, branch, and current canonical base SHA.
2. Check for file/API/schema overlap with other active rows. Coordinate before overlapping edits.
3. Use one feature branch per workstream and a PR targeting the canonical branch.
4. Update the row after meaningful progress and before handing work to another chat.
5. When ownership changes, record the handoff and new owner. Do not delete history of prior work.
6. Only use the protocol's status vocabulary. Link evidence; do not report an old CI run as current.
7. A workstream may be split into smaller rows if independent contributors can work without overlapping files/contracts.

## Active workstreams

| Workstream | Session/owner label | Scope / acceptance outcome | Feature branch | PR (base must be canonical) | Base SHA / latest head SHA | Files or shared contracts touched | Status | Current CI / runtime evidence | Blocker / next action | Last updated |
|---|---|---|---|---|---|---|---|---|---|---|
| Mirror Glass System | Chat — Mirror Glass | App-wide reflective glass foundation for backgrounds, shared floating controls, navigation, panels and screen-level surfaces; acceptance requires real backdrop blur, neutral silver/white reflections, readable content, graceful fallback, and emulator screenshots across major journeys | feat/fynx-mirror-glass-preview-20261206 | [PR #663](https://github.com/greyhoundshop073-coder/FYNX/pull/663) — base canonical | Base SHA 34d8671eb3c86337b3471cb1e57685f76e46cb99; feature head 594c03cf70c2801bdaccee6b839eaf5c09cf1478 | FynxCustomizationBackground.kt, FynxGlassHeader.kt, FynxGlassBottomBar.kt, new FynxMirrorGlass.kt, app/build.gradle.kts, visual verification and handoff docs | In progress | Initial Android CI started; the old opaque-bar regression assertion was incompatible with the requested transparent glass treatment and is being updated | Fix mirror-glass-aware regression expectation, run full emulator certification and capture screenshots; then expand remaining screen surfaces; do not build/release APK before owner approval | 2026-12-06 |
| Home & Feed | Unclaimed — verify current owner | Feed, posts, comments, media and interactions; verify real user journeys and preserve existing work | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Avatar & Profile | Unclaimed — verify current owner | Profile/avatar behavior and integration; preserve existing implementation | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Chat & Groups | Unclaimed — verify current owner | Messaging, group workflows, parity, permissions and regressions | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Private Voice/Video Calls | Unclaimed — verify current owner | One-to-one call flows, signaling, media permissions, reconnect/end-call behavior | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Marketplace Buyer/Seller | Unclaimed — verify current owner | Discovery, listings, details, cart/orders, delivery/refunds and buyer/seller journeys | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| My Shop | Unclaimed — verify current owner | Private seller management and public storefront separation; verify shop workflows | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Marketplace Proof Video Calls | Unclaimed — verify current owner | Buyer-to-seller product inspection call flow; verify invitation, permissions, signaling and completion | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Status / Stories | Unclaimed — verify current owner | Create/view/reply/share flows, media and expiry behavior | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| Wallet & Payments | Unclaimed — verify current owner | App-side ledger/UI and sandbox/provider flows; no real-money activation without approvals | Not verified | Not verified | Not verified | Must inspect before claiming | Not verified | Not verified | Check current canonical state and open PRs before assignment | 2026-11-24 |
| More / Feature Directory | Chat — More Redesign (current session) | Redesign every distinct More feature as a colour-coded two-column grid; remove shortcuts duplicated by bottom navigation, Marketplace or Profile settings; preserve Owner/Admin role gating and keep screen rendering local/lightweight | `feat/fynx-more-feature-grid-20261124` | PR opening next — base canonical | Base SHA `c1b06c4ee187f23aacada0b8d1a18fa33cefb055`; latest feature head `26f89527280228d8820eda9a5e2f30f82311b98f` | `FynxApp.kt` (More route/composable entry only), new `FynxFeaturesPanel.kt`, `FynxExtraToolsPanel.kt`, More reliability verifier, Compose UI tests, this register | In progress | Compose test source added; full-runtime CI not yet run | Open full-runtime PR, inspect each CI job, fix failures, and capture Owner/ordinary-user runtime proof if authenticated test setup permits | 2026-11-24 |
| Owner/Admin Control Center | Existing handoff says PR #527; re-verify | Continue existing PR #527 work; do not restart or create parallel implementation | `admin/control-center-complete-20261112` (historical handoff; verify current) | [PR #527](https://github.com/greyhoundshop073-coder/FYNX/pull/527) (verify current) | Historical handoff SHA: `40a83bcf72a5df742d1804fab5c68229999dc5a3`; re-fetch current head | Admin routes/client/panels/contracts; inspect current diff | Not verified — historical handoff only | Historical CI snapshot is stale; fetch current checks | Resume `docs/ADMIN_CONTROL_CENTER_CONTINUATION.md` after verifying current PR state | 2026-11-24 |
| Backend / API / Auth | Unclaimed — verify current owner | Shared APIs, auth integration, authorization and health; preserve working login | Not verified | Not verified | Not verified | Shared API contracts require coordination | Not verified | Not verified | Check current canonical state and deployed Railway commit/health; do not assume live | 2026-11-24 |
| Storage / Media / Realtime | Unclaimed — verify current owner | Upload/finalize/fetch/delete, protected media, reconnect and durable fallback | Not verified | Not verified | Not verified | Shared storage abstractions/contracts require coordination | Not verified | Not verified | Check current canonical state and provider configuration; identify live-only blockers | 2026-11-24 |
| Performance / App Isolation | Unclaimed — verify current owner | Measure startup, memory, scrolling, network/media contention and cross-feature isolation | Not verified | Not verified | Not verified | Shared profiling/build config may overlap; coordinate | Not verified | Not verified | Establish reproducible baseline before recommending changes | 2026-11-24 |
| Integration / APK / Release | Unclaimed — verify current owner | Canonical integration, cross-feature regression, artifact provenance and release verification | Not verified | Not verified | Not verified | Build/release workflows and canonical branch | Not verified | Not verified | Fetch current canonical head, open PRs, workflows and artifact provenance | 2026-11-24 |

## Handoff log

Append newest entries at the top. Include date, workstream, outgoing/incoming owner labels, branch/PR, exact head SHA, completed tests, remaining work, and any files/contracts requiring coordination.

| Date | Workstream | From → To | Branch / PR / head SHA | Verified work and tests | Remaining work / coordination notes |
|---|---|---|---|---|---|
| 2026-11-24 | More / Feature Directory | Chat — More Redesign | `feat/fynx-more-feature-grid-20261124`, base `c1b06c4ee187f23aacada0b8d1a18fa33cefb055` | Confirmed canonical feature registry, existing Owner/Admin role lookup, and redundant shortcuts; identified PR #599 shared-file overlap, will preserve its separate call changes | Implement lazy two-column grid, role-gated Owner/Admin card, remove duplicate Marketplace/Privacy/Saved Products/Seller Center shortcuts; remove duplicate Notifications shortcut because Home bell opens the same activity feed and Calendar duplicate under Extra Tools, add UI tests and run full-runtime CI |
| 2026-11-24 | Protocol setup | Repository documentation | `docs/multi-chat-engineering-protocol-20261124` — PR #600 merged | Added protocol and register on an isolated branch; PR #600 merged to canonical | Register protocol setup as completed; do not reuse historical PR state |

## Decision log

| Date | Decision | Reason |
|---|---|---|
| 2026-11-24 | Multiple ChatGPT chats are supported; each must use bounded ownership, isolated feature branches, a shared register and the same canonical PR destination. | The owner uses multiple sessions due to Free-plan limits, latency and parallel workload. Restricting the project to one conversation would reduce throughput without solving coordination. |
| 2026-11-24 | The canonical APK remains tied to `integration/fynx-single-apk-20261013`. | Prevent competing APK snapshots and preserve a single source of truth. |
