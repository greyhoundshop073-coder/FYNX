# Workstream 07 — Privacy, security, admin and final certification

## Outcome
Complete the visual adoption across the remaining app and certify the integrated experience.

## Scope
Privacy dashboard, account security, sessions, passwords, verification, block/report, safety centre, moderation, permissions, device management, admin dashboard/user management/reports/moderation/announcements/statistics/business management/system/support, plus all remaining shared dialogs, forms, pickers, toasts, prompts and error/empty states.

## Implementation approach
- Apply the shared design contract to every remaining surface and remove inconsistent local styling where safe.
- Make security status, destructive actions, permissions and moderation outcomes unmistakable.
- Keep admin controls dense but organised, with role-appropriate visibility and clear confirmation flows.
- Run a full screen inventory to identify any remaining screen that does not use the shared system.
- Produce a final visual and functional regression report.

## Protected behaviour
Preserve authentication, session revocation, verification, role/permission checks, block/report/moderation, admin authorization, audit events, privacy settings and platform controls.

## Acceptance
- Verify user and admin roles see only authorised actions.
- Exercise security settings, session management, block/report and permission prompts.
- Verify dialogs, sheets, pickers, toasts, loading/empty/error/offline states.
- Full regression across all seven workstreams in light/dark, narrow/large-font and key navigation journeys.
- No unresolved build, lint, unit, instrumentation or runtime failures; skipped tests must be explicitly explained.

## Implementation progress

Migrated Safety Center, reporting, reports, appeals, blocked-user and privacy-choice surfaces to the shared glass components. Permission and security runtime certification remains pending.
