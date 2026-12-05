# Workstream 06 — Wallet, AI and productivity

## Outcome
Give financial, AI and productivity tools a calm, trustworthy and consistent interface.

## Scope
Wallet dashboard, balance, transactions/details, add money, withdrawals, transfers, payment confirmation/receipts, beneficiaries, bank accounts, bills, airtime/data, payment methods, spending/budgets/Money Planner, calendar, tasks, notes, reminders, AI assistant/voice, music/audio player and related history/settings.

## Implementation approach
- Use strong information hierarchy, clear amounts, labels, status and confirmation steps.
- Distinguish available, pending, failed and reversed financial states.
- Use compact cards for summaries and clear full-width forms for consequential actions.
- Apply the same shared surfaces and controls to calendar, tasks, AI and audio without making them look like banking screens.
- Keep irreversible actions visually distinct and require explicit confirmation where already required.

## Protected behaviour
Do not change ledger/accounting, balance sources, transaction state, payment initiation/verification, authentication, limits, bank linking, payout approval, Paystack integration, AI permissions, calendar persistence, reminders or audio playback. Pending external approval remains pending.

## Acceptance
- Verify wallet loading, balance and transaction history against real/test fixtures.
- Exercise safe payment states, receipts and error/retry handling without bypassing approval gates.
- Verify Money Planner, calendar/task create/edit/reminder flows.
- Verify AI prompt/history/voice and music queue/player controls.
- Check numeric alignment, large text and contrast.

## Implementation progress

Migrated the wallet explanatory guidance panel to the shared subtle surface. Ledger, payment, payout and account behaviour were not changed. Wallet runtime certification remains pending.
