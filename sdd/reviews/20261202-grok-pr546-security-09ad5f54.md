Gating receipt for PR #546 head `09ad5f544b0ad82f45d77f85199be4e1c6a08609` (merged as `31abf95dd1ce7055ed3fa36de1e5f2b328c68cfd`). Live gate: grok-4.7-medium.

VERDICT: APPROVED


# PR #546 security re-gate — V56 settle at 09ad5f54

- Provider: xAI
- Model: grok-4.7
- Effort: medium
- Lane: security
- PR: https://github.com/AgustinFalcon/storecore/pull/546
- Repo: `/agent/repos/storecore`
- Branch: `cursor/e32-e33-operational-settle-e7e4`
- Head SHA: `09ad5f544b0ad82f45d77f85199be4e1c6a08609` (`git rev-parse HEAD` and GitHub `head.sha`)
- Base SHA: `4ea1cb21cbd5b9d53310773ca12b8bfa800fb77e` (PR base; `git merge-base HEAD` matches)
- Prior approved tip: `0a2361f92896a2acf62ebb9dc79bf7f047f5e216`
- Live gate: grok-4.7-medium. Sol is not the live gate for this lane.
- Reviewer id: `bc-be520946-944b-523c-8752-2d1b615c0898`
- Supersedes for this tip: `/cursor/stores/bc-7412aa9a-5147-40f4-a1df-8386c05db5dc/internal/pr546-security-0a2361f9.md`
- Scope: committed `09ad5f54` only. No merge. No git writes. Tip did not drift.

## P0

none

## P1

none

## P2

none

## P3

none

## Procedure evidence

1. PR title: `feat(loyalty): V56 dormant E32/E33 settle_v1 operational body`. GitHub head `09ad5f544b0ad82f45d77f85199be4e1c6a08609` and base `4ea1cb21cbd5b9d53310773ca12b8bfa800fb77e` match the assignment. Local `HEAD` is that SHA. The PR body still names the older tip `0a2361f9`; the commit on top of it is the CI fix. The checklist is not the verdict.
2. Full `4ea1cb21...09ad5f54`: 9 commits, 39 files, +2001/−25. Production path is only `backend/src/main/resources/db/migration/V56__loyalty_bound_terminal_operational_settle.sql`. No `src/main/kotlin` diff. `git diff --check` is clean. `git rev-parse HEAD` after the review was still `09ad5f544b0ad82f45d77f85199be4e1c6a08609`.
3. Delta `0a2361f9...09ad5f54` is three test lines and nothing under `backend/src/main`. The V56 blob hash is `69f33b5536baa4409a5ad3c8def946180e902f8d` at both tips. `git diff 0a2361f9 HEAD -- backend/src/main` is empty.

## Test-only delta

`09ad5f54` (`fix(test): accept V56 and digit-suffixed E30 table names`) changes only:

- `LoyaltyReservationCommandMigrationTest`: latest successful Flyway version expected `55` → `56`. The same test still asserts `storecore_runtime` lacks `EXECUTE` on `loyalty_quote_reservation`, `loyalty_cancel_reservation`, and `loyalty_expire_reservation`, and that a runtime call throws. It does not grant a privilege.
- `LoyaltyTerminalSqlWireParityTest` and `LoyaltyTerminalWireParityMigrationTest`: table-name guard `Regex("[a-z_]+")` → `Regex("[a-z0-9_]+")` before `public."$table"`. Names still come from `pg_catalog.pg_tables` in `public`, excluding `flyway_schema_history`. The class still excludes quotes, dots, and separators, so the quoted interpolation cannot break out. Digit suffix is what `loyalty_terminal_*_e30` needs; those tables stay inside the before/after snapshot instead of failing `require()`.

`LoyaltyTerminalSettleLeastPrivilegeTest` and `LoyaltyTerminalSettlementDormancyTest` are unchanged in this delta. The least-privilege test still expects `has_function_privilege` false for `storecore_runtime`, a public probe, and an inherited probe on `loyalty_terminal_settle_v1(jsonb)`, and SQLSTATE `42501` when runtime calls it.

## Privilege and dormancy (unchanged body)

V56 still has no `GRANT`. `loyalty_terminal_settle_v1(JSONB)` is `SECURITY DEFINER` with `search_path=pg_catalog, pg_temp`, owner `storecore_migrator`, and `REVOKE ALL` from `PUBLIC` and `storecore_runtime` (lines 565–567, 1171–1178). The same revoke covers the E30 claim, check, hash, and observation helpers. Dormancy remains: the production Kotlin tree is untouched, and the dormancy test still requires zero `loyalty_terminal_settle_v1` / JDBC / command-type references under `src/main/kotlin`.

The late-reason, binding-payment, lock-order, in-flight, and redeem-bijection closures recorded on `0a2361f9` apply to this tip because the function body is the same blob. This receipt is not an approval of E3, activation, or E33-L.
