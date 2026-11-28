VERDICT: CHANGES_REQUIRED

# PR #471 — PCC-015D3 architecture/domain review

- Provider: Cursor
- Requested model: GPT-6.1 Sol medium (unavailable: quota exhausted; fallback approved by user)
- Actual reviewer model: Grok 4.7
- Effort: medium
- Lane: architecture
- PR URL: https://github.com/AgustinFalcon/storecore/pull/471
- Reviewed head SHA: `eebc3bb873974ada2e43f3b25aeb7930f11c2a82`
- Reviewed base SHA: `7faa0c1421b754e85e70be88a89065e515706229` (`git merge-base origin/master HEAD` and `git rev-parse origin/master` both returned this SHA)
- Hosted Verify run: `46183062571` on this head (`https://github.com/AgustinFalcon/storecore/actions/runs/46183062571`). Observed conclusion: `completed` / `cancelled`. Jobs `repository-hygiene`, `media-broker`, `frontend`, `unified-access-real-e2e` and `productive-routes-real-e2e` succeeded. `backend` reached a successful "Test backend" step and was then cancelled on "Reject the previous real artifact against managed media schema". `media-broker-pid1` was cancelled on "Start derived tmpfs and worker units through PID 1". The run is not green. The pull request object on that payload already pointed at a later head `34a78daf1937a408cd02ca2ee0582a222ee35057`. This review did not wait for a replacement run.
- Focused validations:
  - `git diff --check origin/master...HEAD` — exit 0, no whitespace errors.
  - `node .github/scripts/repository-hygiene.mjs` — exit 0, `Repository hygiene PASS (2670 tracked files)`.
  - `cd backend; mvn -B -q "-Dtest=CheckoutHttpTranslatorTest,CheckoutHttpBoundaryTest,PriceProfileHttpTranslatorTest,LoyaltyActionAdmissionTest" test` — exit 0. Surefire: CheckoutHttpBoundaryTest 1, CheckoutHttpTranslatorTest 4, LoyaltyActionAdmissionTest 2, PriceProfileHttpTranslatorTest 2. Total 9 tests, 0 failures, 0 errors, 0 skipped.

## Evidence read

PR title and body for `feat(loyalty): deliver strict customer boundary` (head OID matches the reviewed SHA, base `master`). `AGENTS.md`. Contract sections "Capability, HTTP and frontend contract", "PCC-015D3", and RED matrix items 12–14, 16 and 17 in `sdd/wip/20261122-phase1-commercial-coordination/evidence/pcc-015d-contract-plan-20261127.md`. `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/tasks.json` (`PCC-015D3` remains `in_progress`). Review shape `sdd/reviews/20261127-sol-pr453-architecture.md`. Implementation plan and wire amendment for D3. Full `origin/master...HEAD` stat (120 files, +4696/−143) and the production Kotlin, SQL and Angular diff, plus the focused translator, boundary and admission tests. Closed-domain rules and the hexagonal rule (domain must not import Spring, JDBC or HTTP) applied as binding. Backend standards used as the layering reference; StoreCore's existing infrastructure placement of JDBC services was not treated as a new violation where the domain stayed free of framework imports.

## Findings

### P2 — A cart change after an explicit reservation selection blocks no-loyalty checkout

- File: `frontend/src/app/features/cart/cart.store.ts:454-456`
- Also: `frontend/src/app/features/cart/checkout-page.view.ts:54-59`; `frontend/src/app/features/cart/checkout-page.view.html:37-48`; `frontend/src/app/features/cart/checkout-page.component.ts:12-24`
- Impact: RED item 1 requires no-loyalty checkout to stay usable when redemption is unavailable. The checkout command's closed selection includes explicit null (`CheckoutLoyaltySelection.None`). After the customer selects a held reservation, `acceptCartResponse` replaces that selection with `CheckoutLoyaltySelection.Unknown` whenever the cart fingerprint changes and no attempt is frozen. `canPay` requires `loyaltySelection.known`, and `Unknown.known` is false, so Pay does not send explicit null. The view can quote, select, cancel and recover; it has no action that sets `None`. In-app cart reload calls the same `acceptCartResponse` and keeps `Unknown`. Cancelling the hold or completing another quote is what returns the selection to null. A quantity or line change therefore blocks a purchase the server still accepts with `loyaltyReservation: null`.
- Required fix: when the held reservation fingerprint no longer matches the cart and no checkout attempt is frozen, set `CheckoutLoyaltySelection.None` so the next checkout is the explicit-null command. Keep `Unknown` for corrupt wire or journal evidence only. Cover the cart-refresh path with a store test that asserts the following checkout body contains `loyaltyReservation: null` and that a frozen in-flight attempt is left unchanged.

## Residual non-blocking notes

- `com.storecore.loyalty.domain` has no Spring, JDBC or HTTP imports. `LoyaltyActionAdmission.decide` matches the closed action/actor/state/kill matrix, including spending only in `ACTIVE`, safety actions after a clear switch when the module is `DISABLED`/`ERROR`/`PAUSED`/`READ_ONLY`, and denial for `UNKNOWN`, operator, public, and a blocked or corrupt kill. `LoyaltyActionAdmissionTest` enumerates every cell. `loyalty_require_action` repeats that state/kill gate inside `RESERVE`, `BIND_CHECKOUT`, `CANCEL_HELD` and `READ_SELF`. Exact checkout replay in `JdbcCartService.checkout` returns before `BIND_CHECKOUT` admission. Explicit null does not call that admission.
- Checkout, customer-loyalty and price-profile requests each have one strict translator: 8192-byte cap, duplicate/trailing rejection, exact fields, and `Unknown`/null wire results rejected before mutation. `CheckoutLoyaltySelection.fromWire` keeps missing distinct from explicit null. Angular views label through the closed types (`state.label`, `loyaltySelection.label`, `ReservationState` identity).
- `LoyaltyQuoteEvidenceStep.freeze` in `CustomerLoyaltyService.quote` passes the requested points as the available balance. `loyalty_quote_checkout_reservation` recomputes the wallet cap and, when the wallet is short, commits the typed 409 receipt. The quote hash does not include the cap. Checkout recomputes the hash from the stored points and the lines reread under the catalog locks.
- `loyalty_quote_checkout_reservation` inserts the caller-supplied profile id and revision after `loyalty_lock_checkout_catalog`. The production caller rereads the head in that same transaction after the lock, so a concurrent profile append cannot commit a newer head underneath it. Bind rechecks `catalog_loyalty_price_profile_heads` inside `loyalty_prepare_checkout` after the same lock. Profile append locks product, then variant, then the current head, matching that order.
- `GRANT SELECT` on `loyalty_price_profile_audit` matches the existing runtime read grant on loyalty evidence tables. Insert/update/delete/truncate stay revoked. The HTTP read path is `loyalty_read_price_profile_command`, which rechecks USER ADMIN catalog authority and actor ownership.
- V46 promotes `LOYALTY.future_optional` to false only when the installation row is already `DISABLED` with schema 1 and `{}`, and it leaves `module_configurations` unchanged. PCC-015D3 stays `in_progress`. No scheduler, accreditation writer or new external provider is introduced.
