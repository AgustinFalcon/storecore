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
- Hosted gates are pending and must be recorded before this task can close.

## Remaining gates

PCC-015E1A remains `in_progress`. The final local combined regression is green; it still requires two independent exact-head GPT-6.1 Sol medium approvals, exact-head hosted Verify 7/7, merge, and post-merge Verify. PCC-015E2 must not start or invoke projection before this cut is merged and reviewed; no projection may run before E3 installs the `accredit` and `terminateUnpaid` guards.
