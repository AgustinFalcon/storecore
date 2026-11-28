VERDICT: APPROVED

# PR #473 — loyalty explicit-null security/privacy review

- Provider: Cursor (xAI Grok runtime)
- Requested model: GPT-6.1 Sol medium. That reviewer was unavailable. This receipt is the user-approved grok-4.7-medium-fast fallback.
- Actual reviewer model: grok-4.7-medium-fast
- Effort: medium
- PR URL: https://github.com/AgustinFalcon/storecore/pull/473
- Reviewed head SHA: `023b3f690ace67f32518f547f80b76038d7193df`
- Reviewed base SHA: `4e91ab8ea2b3b6d3a7c03bdb3c2a33aa234b207f` (`git merge-base origin/master HEAD`)

## Validations

- `git rev-parse HEAD` = `023b3f690ace67f32518f547f80b76038d7193df`
- `git merge-base origin/master HEAD` = `4e91ab8ea2b3b6d3a7c03bdb3c2a33aa234b207f`
- `git diff --check origin/master...HEAD` — exit 0, clean
- `frontend/`: `npx ng test --watch=false --include src/app/features/cart/cart.store.spec.ts --include src/app/features/cart/cart-loyalty.store.spec.ts` — exit 0, 2 files, 43 passed / 43

Full diff is two files: `frontend/src/app/features/cart/cart.store.ts` and `cart.store.spec.ts`. No tracked source was edited by this review. This file is untracked.

## Authority and money

`acceptCartResponse` (`cart.store.ts:454-459`) sets `loyaltySelection` to `CheckoutLoyaltySelection.None` only when there is no `attemptCommand`, the selection is not already `None`, a held reservation exists, and `loyaltyReservation.fingerprint !== cart.revision`. `None.toWire()` is `null` (`checkout-loyalty-selection.ts:9`, `:31-33`). The next idle checkout copies `loyaltySelection` into the command (`cart.store.ts:271-277`). The HTTP body keeps the field and sends `loyaltyReservation: null` (`cart-http.repository.ts:27-30`).

Server contract, unchanged by this diff: explicit JSON null is `CheckoutLoyaltySelection.None`; a missing field is invalid (`CheckoutLoyaltySelection.kt:23-26`, `CheckoutHttpTranslator.kt:61`). `prepare` passes a reservation id only for a `Reservation` selection. For `None` it passes null, and `loyalty_prepare_checkout` returns 0 without `BIND_CHECKOUT` (`LoyaltyCheckoutEvidenceService.kt:35-59`, `V46__loyalty_boundary_admission.sql:95-98`). A non-null reservation whose `cart_fingerprint` differs raises `LOYALTY_QUOTE_CHANGED` before the reservation state is updated (`V46` `:102-103`, rechecked at `:127-130`), which the service maps to `CheckoutContextChanged`. Releasing the stale choice therefore cannot bind or spend points the customer did not re-select. The held reservation object stays in memory and is not placed on the command.

## Idempotency, replay, actor fencing, privacy

The patch does not write `attemptCommand`, `idempotencyKey`, or the checkout journal. An in-flight or retryable attempt has `attemptCommand` set, so the release predicate is false and the frozen command, its reservation id, expected revision, cart revision, and idempotency key stay the object captured at submit. Journal bytes are written only by `begin` / `release` / `invalidate` (`checkout-attempt.journal.ts`), none of which this path calls. Replay identity on the server includes `loyaltySelection.replayIdentity` (`JdbcCartService.kt:129`); this client change does not rewrite a frozen command, so it does not retarget that fingerprint.

The actor/epoch subscription (`cart.store.ts:100-131`) is outside the diff. A principal or epoch change still invalidates journals, bumps `cartRequestGeneration`, and replaces state. `acceptCartResponse` returns before the loyalty patch when `request.generation` does not match (`cart.store.ts:450`).

The diff adds no log, storage key, or response field. The new specs use the existing synthetic reservation fixture.

## Tests

`checks out with explicit null after the held reservation fingerprint changes` (`cart.store.spec.ts:93-108`) asserts `CheckoutLoyaltySelection.None`, `toWire() === null`, and the new cart revision on the command. On the pre-fix assignment to `Unknown`, `known` is false (`checkout-loyalty-selection.ts:8`), `submitCheckout` refuses (`cart.store.ts:263`), and both the `None` expectation and `toHaveBeenCalledOnce` fail.

`leaves a frozen checkout selection unchanged when the cart fingerprint changes` (`cart.store.spec.ts:110-127`) asserts the same `attemptCommand` object after the reload and `toWire()` equality with the pre-change selection, which is `{reservationId, expectedReservationRevision}`.

No P0-P3 findings.
