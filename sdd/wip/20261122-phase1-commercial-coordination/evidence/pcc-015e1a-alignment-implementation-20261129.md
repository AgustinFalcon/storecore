# PCC-015E1A authority and dormant-schema alignment — 2026-11-29

## Scope

This cut aligns the merged, non-operative E1/V48 foundation with the corrected PCC-015E0 contract. It changes pure Kotlin authority and planning types and adds one forward-only V49 migration. V48 remains byte-for-byte unchanged. The cut adds no Spring bean, JDBC writer, route, scheduler, worker invocation, provider call, runtime write grant, deployment or homologation claim.

## RED-first evidence

- Domain RED ran with production sources unchanged: 49 tests, 11 failures and 1 error. Failures proved that malformed/contradictory evidence still became `Unavailable`, prior order-wide unpaid evidence could coexist with accreditation, `TERMINAL_SETTLE`/`ORDER` decoded as `UNKNOWN`, and a bound unavailable snapshot could reach a final earning outcome.
- Stable PostgreSQL RED ran after the domain sources were frozen: 2 tests, 0 assertion failures and 2 errors, both because Flyway target V49 did not exist. V49 was created only after that result.
- Build logs remain ignored artifacts under `backend/target/`; they are not committed as source evidence.

## Implemented contract

- `LoyaltyTerminalAuthority` is closed `Accredited|VerifiedUnpaid|Pending|Unknown`; there is no `Unavailable` authority case.
- The one persisted-input translator maps malformed, future, inconsistent and contradictory values to `Unknown`. Any order containing accreditation plus `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` is contradictory regardless of attempt or payment identity.
- A bound checkout with unavailable earning evidence yields `Reconciliation(INVALID_BOUND_EVIDENCE)` before terminal settlement.
- Command identity adds only `SYSTEM/TERMINAL_SETTLE/ORDER`; the order reference is a canonical positive signed-Long decimal.
- V49 preserves every published V48 object and checksum, extends the command constraints forward, and adds immutable `loyalty_unpaid_retry_fences` with exact order/reservation/application correlation. Runtime receives `SELECT` only and no write authority.
- `public.loyalty_terminal_settle(UUID,BIGINT) RETURNS JSONB` is migrator-owned, `SECURITY DEFINER`, not `STRICT`, uses the pinned search path, has no runtime/public execution grant and always raises SQLSTATE `0A000` without reading or writing business state.
- LOYALTY remains `DISABLED`; E2 execution stays blocked until the E3 payment-worker guards exist.

## Local green evidence

- Domain/application narrow rerun: the same 49 tests passed with zero failures, errors or skips.
- V49 clean-install plus explicit V48-to-V49 upgrade: 2 tests passed with zero failures, errors or skips. Tests cover the preserved command arms, canonical order reference, exact dormant-function metadata and ACL, null and non-null `0A000`, runtime `42501`, immutable valid/mismatched fence correlation, no effects, Flyway validate and idempotent second migrate.
- The initial combined regression found one additional numeric latest-schema assertion in `LoyaltyReservationCommandMigrationTest`; it was advanced from V48 to V49. The complete latest-schema inventory is 17 assertions across 15 suites. Explicit V48 upgrade targets remain unchanged.
- Final combined affected regression with recompiled stable sources: 38 suites, 270 tests, zero failures, errors or skips. It covers 15 domain/application suites (112 tests), 9 loyalty schema suites (34 tests) and 14 historical latest-schema suites (124 tests). The published V48 file retained SHA-256 `37561499DC9CDBD93A7622B5935B3D800B3E922496A4319602A8C592AC2950E2`.
- Repository architecture boundary: 2 tests, zero failures, errors or skips.
- Hosted gates were pending when this file was written. They are recorded below.

## Hosted and real-review evidence — 2026-11-30

- PR #486 merged `6d66564` as `943164b` at 2026-11-29T03:42:56Z. PR run `46218885137` on `6d66564`: 7/7 success. Post-merge master run `46221611420` on `943164b`: 7/7 success.
- The PR-time approvals are a PR comment that cannot be verified as real reviews and they are not counted (`sdd/reviews/20261130-pr486-review-provenance.md`). Those lanes also ran no new tests.
- Real, non-manual reviews on master `943164b` (base `4e0eaf0`), `grok-4.7-medium` (reported as "Grok 4.7"), medium effort: security/database/concurrency APPROVED with no findings and with focused validations run (9 loyalty schema suites, 34 tests, V48 SHA-256 unchanged, V48-to-V49 upgrade, clean install); architecture/domain/SDD CHANGES_REQUIRED with one P2 (stale evidence, corrected by the 2026-11-30 closeout docs) and two P3 (STATUS, corrected; `Pending` constructor and unemitted reasons in `LoyaltyTerminalAuthority.kt`, open). Receipts: `sdd/reviews/20261130-grok-master943164b-e1-e1a-security.md` and `sdd/reviews/20261130-grok-master943164b-e1-e1a-architecture.md`.
- Residual risks recorded by the security review: the security receipt's sentence that `accredit` and `terminateUnpaid` lack the guards and are safe because nothing in the E1/E1A cut calls them is kept there as history and is corrected here: the existing scheduled `MpOrderApplicationWorker` (`apply` calls both) is enabled whenever `storecore.integrations.mp-orders.adapter` is `OFFICIAL` or `FAKE` and is off only while the adapter is `unconfigured` or unknown, so there is no such safety. `accredit` already returns on an existing order-wide `PAYMENT_ACCREDITED` row, but it has no fence or unpaid-row check before it sets `APPROVED` and `PAID`/`PAID_STOCK_REVIEW`, and `terminateUnpaid` has no sibling `PAYMENT_ACCREDITED` rejection. The live worker race stays open and deferred, and E3 owns the missing fence and sibling guards. The other residuals: the fence trigger does not reject a sibling `PAYMENT_ACCREDITED` row; V48 attempt closure is a same-transaction deferred proof, not a lock against a later attempt; the reversal withhold is a domain flag and not a V48 CHECK; `loyalty_terminal_settle` pins `search_path` to include `public`, which matters only if a later body uses unqualified names. E3 must close these before any activation. The 38-suite / 270-test local regression was not independently reproduced.

## Remaining gates

PCC-015E1A remains `in_progress`. Its hosted gates and the security review are green, but the architecture review's P3 on `Pending` and the unemitted reasons required PCC-015E1B. PR #488 merged that implementation as `6538b39` with Verify 7/7, but no two real exact-head reviews are verifiable for its head; E1/E1A/E1B stay open until those reviews and the documentary closeout exist. PCC-015E2 may be reviewed only as dormant implementation; no projection may run before E3 installs the `accredit` and `terminateUnpaid` guards.
