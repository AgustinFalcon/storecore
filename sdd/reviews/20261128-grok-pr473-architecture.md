VERDICT: APPROVED

# PR #473 — architecture/domain review

- Provider: Cursor (user-approved fallback lane)
- Requested model: GPT-6.1 Sol medium — unavailable; this receipt is the user-approved grok-4.7-medium-fast fallback
- Actual reviewer model: grok-4.7-medium-fast
- Effort: medium
- PR URL: https://github.com/AgustinFalcon/storecore/pull/473
- Reviewed head SHA: `023b3f690ace67f32518f547f80b76038d7193df`
- Reviewed base SHA: `4e91ab8ea2b3b6d3a7c03bdb3c2a33aa234b207f` (`git merge-base origin/master HEAD`; PR base ref `master`)

## Validations

- `git rev-parse HEAD` = `023b3f690ace67f32518f547f80b76038d7193df`
- `git diff --check origin/master...HEAD` — exit 0 (clean). Diff is `cart.store.ts` (+7/−3) and `cart.store.spec.ts` (+38/−1).
- `frontend/`: `npx ng test --watch=false --include src/app/features/cart/cart.store.spec.ts --include src/app/features/cart/cart-loyalty.store.spec.ts` — exit 0, 2 files, 43 passed / 43.

## Review

`acceptCartResponse` sets `CheckoutLoyaltySelection.None` only when `attemptCommand` is null, the selection is not already `None`, a loyalty reservation is present, and `loyaltyReservation.fingerprint !== cart.revision` (`cart.store.ts:454-459`). A non-null `attemptCommand` leaves both the selection and the frozen command in place. The assignment compares closed-type singletons, not status strings.

`Unknown` stays at the boundary. `CheckoutLoyaltySelection.fromWire` returns `Unknown` for corrupt wire and `toWire()` throws when `known` is false (`checkout-loyalty-selection.ts:17-33`). `CheckoutCommandIntent.fromWire` rejects `!loyaltyReservation.known` as a null command (`checkout-command-intent.ts:15-20`). A corrupt journal read is `{ state: Unknown, command: null }` and does not install a selection (`checkout-attempt.journal.ts:13-26`). The domain types do not import Angular, HTTP, or UI.

`canPay` / `canPay$` and `submitCheckout` already gate on `loyaltySelection.known` (`checkout-page.view.ts:54-59`, `cart.store.ts:144` and `263-277`). `None.known` is true and `None.toWire()` is null, so after a fingerprint change Pay and submit both proceed and the HTTP body sends `loyaltyReservation: null` (`cart-http.repository.ts:27-30`). `Unknown` still fails closed. Retry uses `attemptCommand.loyaltyReservation`, so a frozen attempt is not rewritten. No view change was required.

The new spec "checks out with explicit null after the held reservation fingerprint changes" (`cart.store.spec.ts:93-108`) fails on the old `staleSelection → Unknown` line: the selection would be `Unknown`, and `submitCheckout` would not call checkout because `Unknown.known` is false. The fixture fingerprint is `a`×64, so `selectLoyalty()` really binds before the `b`×64 reload. "leaves a frozen checkout selection unchanged…" (`cart.store.spec.ts:110-127`) locks the `attemptCommand` guard. That guard already existed, so this second test stays green on the pre-fix assignment; it is a regression lock, not the bug repro. The first test is the one that turns red on the old line.

Cart reload and add-line both go through `acceptCartResponse`. Delivery changes do not alter loyalty selection. Journal recovery still restores selection only together with a command, and a later load cannot drop that selection while `attemptCommand` is set. Default `None` selections are left alone, so quote-invalidation and empty-cart retry behaviour is unchanged.

No P0-P3 findings.
