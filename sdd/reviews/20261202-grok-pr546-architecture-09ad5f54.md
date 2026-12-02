Gating receipt for PR #546 head `09ad5f544b0ad82f45d77f85199be4e1c6a08609` (merged as `31abf95dd1ce7055ed3fa36de1e5f2b328c68cfd`). Live gate: grok-4.7-medium.

VERDICT: APPROVED


# PR #546 — V56 dormant E32/E33 settle body, architecture re-gate after CI pin

## Evidence identity

- Provider: xAI
- Model: grok-4.7
- Effort: medium
- Lane: architecture
- PR: https://github.com/AgustinFalcon/storecore/pull/546
- Repo: `/agent/repos/storecore`
- Branch: `cursor/e32-e33-operational-settle-e7e4`
- Head SHA: `09ad5f544b0ad82f45d77f85199be4e1c6a08609` (`git rev-parse HEAD`, `origin/cursor/e32-e33-operational-settle-e7e4`, GitHub `head.sha`)
- PR base SHA: `4ea1cb21cbd5b9d53310773ca12b8bfa800fb77e` (GitHub `base.sha`; merge-base with HEAD)
- Tip did not drift. Title: `feat(loyalty): V56 dormant E32/E33 settle_v1 operational body`. Nine commits, 39 files, +2001/−25.
- Prior approved reading: `/cursor/stores/bc-7412aa9a-5147-40f4-a1df-8386c05db5dc/internal/pr546-architecture-0a2361f9.md` on `0a2361f92896a2acf62ebb9dc79bf7f047f5e216`.
- V56 git blob at `0a2361f9` and at HEAD: `69f33b5536baa4409a5ad3c8def946180e902f8d`. Production SQL is unchanged.
- `0a2361f9..HEAD` is three test lines in `LoyaltyReservationCommandMigrationTest.kt`, `LoyaltyTerminalSqlWireParityTest.kt`, and `LoyaltyTerminalWireParityMigrationTest.kt`.
- Live gate: grok-4.7-medium. Sol is not the live gate for this lane.
- Reviewer id: `bc-f7b67403-f6e0-567f-bcd9-c5d57762140a`
- Scope: committed `09ad5f54` only. No git writes. `git diff --check` on `4ea1cb21...09ad5f54` is clean.

## P0

none

## P1

none

## P2

none

## P3

none

## Procedure evidence

1. HEAD, origin tip, and GitHub PR #546 head are `09ad5f54`. Base is `4ea1cb21`. The range is one new migration plus tests. `git diff` of `backend/src/main/kotlin` is empty. `git grep loyalty_terminal_settle_v1` under `backend/src/main/kotlin` is empty. Migration name-only versus the PR base is only `backend/src/main/resources/db/migration/V56__loyalty_bound_terminal_operational_settle.sql`. The V41–V55 name-only diff is empty. No V57.
2. SDD why read before scoring the delta. Plan section `E32 / E33 — Dormant v1 Accredited Commit, Verified-Unpaid Release, and Recheck` and the Gates paragraph in `/agent/repos/storecore/sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` (lines 169–211): V56 is the dormant ungranted body; V41–V55 stay immutable; E33-L, E2 activation, and stuck-marker stay outside this cut. The committed Gates paragraph still names a documentary Sol review for the plan PR. That wording is not the live gate for this lane and is not scored.
3. `sdd/PATTERNS.md` PostgreSQL runtime integrity (lines 48–54): invariant triggers use a fixed search path at least as narrow as `public, pg_temp`, and runtime receives only the grants a real writer needs. V56 `loyalty_terminal_settle_v1(JSONB)` is `SECURITY DEFINER`, `search_path=pg_catalog,pg_temp`, owner `storecore_migrator`, and `REVOKE ALL` from `PUBLIC` and `storecore_runtime` (lines 565–567 and 1171–1178). The same revoke covers the new E30 helpers. No new domain type, Spring bean, or controller.

## CI delta

- **Latest-schema pin.** `LoyaltyReservationCommandMigrationTest` still migrates the full classpath and still asserts that `storecore_runtime` lacks `EXECUTE` on `loyalty_quote_reservation`, `loyalty_cancel_reservation`, and `loyalty_expire_reservation`, then that a runtime call throws. The only change is `max(version)` from 55 to 56, which is the version V56 installs. Other full-schema pins in this PR already expect 56. Remaining `55` assertions are partial Flyway targets (`LoyaltyBoundTerminalContractMigrationTest` stops at 55; `LoyaltyTerminalReconciliationMigrationTest` stops at 54; wire-parity keeps an explicit V55 baseline before the forward step). `ChannelReportCsvPreparationTest` `assertEquals(55, …)` counts CSV items and is outside this range.
- **Table-name allowlist.** Both wire-parity scanners read `pg_tables` in `public`, reject a name that fails the regex, then interpolate it only as `public."$table"`. `[a-z0-9_]+` admits the five V56 relations `loyalty_terminal_*_e30` and still rejects quotes, dots, spaces, and statement separators, so a digit cannot break out of the quoted identifier. The before/after JSON snapshot, the financial no-write check, and the shadow-function probes are unchanged. `LoyaltyBoundTerminalContractMigrationTest` still uses `[a-z_]+` and only scans `loyalty_*` tables on a V51–V55 target, before V56 creates the digit-suffixed relations, so that require stays reachable and is not a second CI failure.

## Architecture reading

Scope that holds: one new migration, V56, byte-identical to the body approved at `0a2361f9`. The V49 `(UUID, BIGINT)` stub is not replaced. Effect claims are not authorized by a session GUC. Admission and the advisory lock precede mutation; exact replay returns the stored `result_json` before the order lock. Runtime has no `EXECUTE` on `loyalty_terminal_settle_v1(JSONB)` and no production Kotlin caller. The quote-writer dormancy assertion now tracks schema 56 and still fails closed if that function is granted. No Spring registration, E2 activation, E33-L, or stuck-marker scheduler is in the diff. Single-tenant core is unchanged.

This receipt is not an approval of E3, E35, activation, or E33-L.
