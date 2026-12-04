# Paystack onboarding and live-money readiness

This note records the FYNX implementation and the controls required before Paystack live activation. It is an engineering/compliance handoff, not a claim that Paystack or a regulator has approved any feature.

## Marketplace

- FYNX is implemented as a multi-vendor commerce marketplace. Independent sellers publish listings; buyers browse, create orders and complete checkout.
- Single-order and multi-seller checkout initialize Paystack-hosted transactions from the backend.
- Payment confirmation is reconciled through the backend's verification and signed-webhook paths before orders are marked paid.
- Order workflows include seller fulfilment, delivery or pickup, buyer confirmation, dispute handling and refund reconciliation.
- The current seller-settlement implementation is delayed: after order completion and payout eligibility, the backend creates a separate Paystack transfer to the seller's verified bank recipient.
- This is **not** currently implemented as Paystack split payments/subaccounts. Do not describe it as Paystack escrow or claim Paystack has approved the delayed-settlement/custody model. Obtain Paystack's written confirmation before enabling seller transfers. If Paystack requires subaccounts/split payments, implement and test that model before representing it as available.

## FYNX Wallet

The app contains a Wallet interface for balance and transaction history. The backend code includes potential capabilities for:
- Card and USSD funding;
- a dedicated bank funding account;
- spending a cleared Wallet balance on FYNX Marketplace orders; and
- withdrawals to a user's verified bank account.

The inspected backend does not expose a user-to-user/peer-to-peer Wallet transfer route.

These capabilities are implemented behind separate provider, custody, compliance and feature approvals. Their presence in source code does not mean they are active in production or approved by Paystack. During initial marketplace onboarding, real-money Wallet funding, spending and withdrawals must remain disabled. The Wallet interface may remain available to explain that money movement is not yet enabled.

Test mode is separate and may only simulate card funding when the testing environment and Paystack test credentials are explicitly configured. Test balances must never be spendable, transferable or withdrawable.

## Mandatory fail-closed controls

Real-money Wallet operations now additionally require:

- `FYNX_WALLET_LIVE_MONEY_APPROVED=true`
- `FYNX_WALLET_PROVIDER_APPROVED=true`
- `FYNX_WALLET_CUSTODY_APPROVED=true`
- `FYNX_WALLET_COMPLIANCE_APPROVED=true`
- the individual funding, spending or withdrawal feature approvals required by that operation.

Wallet Marketplace spending uses the same live-money master approval gate.

Seller bank transfers now additionally require:

- `FYNX_MARKETPLACE_SETTLEMENT_MODEL_APPROVED=true` — set only after Paystack confirms the proposed seller-settlement model in writing;
- `FYNX_PAYSTACK_REGISTERED_BUSINESS_APPROVED=true`;
- `FYNX_MARKETPLACE_PAYOUTS_APPROVED=true`; and
- configured Paystack credentials.

Both new approval flags default to disabled because only the literal value `true` enables them. Do not set either flag during initial onboarding.

## Accurate answers to Paystack's questions

1. **Marketplace:** describe the multi-vendor listings, buyer checkout, order management, fulfilment, support, dispute and refund workflows.
2. **Wallet:** disclose the implemented funding/spending/withdrawal capabilities, state clearly that real-money Wallet operations are disabled for initial launch pending approval, and state that no peer-to-peer transfer feature is offered.
3. **Buyer-to-seller payments:** state that buyers pay through Paystack-hosted checkout. Explain that the current code's proposed seller payout is a separate delayed Paystack transfer after order completion, and explicitly ask Paystack to confirm whether this is permitted or whether they require a different supported marketplace settlement model. Do not call the arrangement an approved escrow service.
4. **Business presence and address:** supply the real public FYNX Facebook URL and an unaltered, recent proof-of-address document that visibly contains the owner's full name, complete address and issue date. Never fabricate or edit these documents.

## Operational verification still required

- Inspect the live deployment environment to confirm the new flags are absent/false and no previously created pending transfer will be initiated unexpectedly.
- Confirm the actual Paystack merchant account activation status and the written settlement guidance.
- Do not enable Wallet or seller-payout approval flags based only on source-code readiness.
- Keep marketplace buyer checkout separate from Wallet funding and Wallet spending.
