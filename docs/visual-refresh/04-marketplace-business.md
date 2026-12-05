# Workstream 04 — Marketplace and business

## Outcome
Make discovery, shopping, selling and delivery feel like one professional commerce experience.

## Scope
Marketplace home/discovery/categories/search/filters, product cards/details/gallery, seller profiles/storefronts, My Shop, add/edit products/inventory, cart/checkout, orders/tracking, delivery, returns/refunds, reviews/saved products, business profiles, seller centre, earnings/reports and advertising surfaces.

## Implementation approach
- Standardise product imagery, price hierarchy, seller identity, availability, badges and action placement.
- Use consistent filter sheets, product detail sections, cart summaries, checkout steps and order timelines.
- Make seller/admin actions distinct from buyer actions.
- Keep delivery status and fulfilment information scannable.
- Reuse shared surfaces and navigation without redesigning payment or order state machines.

## Protected behaviour
Preserve listing ownership and visibility, inventory, cart calculations, checkout, payment verification, order lifecycle, delivery assignment/tracking, refunds, seller privacy, advertising permissions and all Paystack approval/safety gates. Do not enable pending payout or money movement features as part of visual work.

## Acceptance
- Browse and open a real listing, including gallery and seller profile.
- Add/remove cart items and verify totals.
- Exercise checkout with safe test fixtures and verify payment status handling.
- Verify seller listing management, order lifecycle and delivery tracking.
- Verify empty/loading/offline states and role-based visibility.

## Implementation progress

Migrated category selectors to shared clickable surfaces, retaining selected-state colours, borders and the existing category callback. Product, checkout and seller runtime certification remain pending.
