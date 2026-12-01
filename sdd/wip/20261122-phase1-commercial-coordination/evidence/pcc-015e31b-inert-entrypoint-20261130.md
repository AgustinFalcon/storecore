# PCC-015E31B initial inert entrypoint slice

This candidate adds only the forward V52 `public.loyalty_terminal_settle_v1(JSONB)` stub and its focused PostgreSQL tests. It does not implement the E30 operational schema, request codec, settlement writer, full terminal closure, JDBC adapter, caller or activation. Published V41-V51 files are unchanged. V51 legacy receipts remain scaffolds; this stub cannot read, adopt or mutate them.

## RED before production

Command from `backend`:

`mvn -B '-Dtest=LoyaltyBoundTerminalContractMigrationTest' test`

Before V52 existed, the class compiled and both tests failed for the intended missing migration: `No migration with a target version 52 could be found`. Result: 2 tests, 0 assertion failures, 2 errors, 0 skipped; `BUILD FAILURE`, 02:31, finished `2026-11-30T21:37:03-03:00`. The V51 upgrade fixture had already created a valid legacy bound receipt/audit without disabling triggers before reaching the missing-V52 gate.

## Verification scope

The tests require clean V52 plus V51-to-V52, exactly one migrator-owned non-STRICT SECURITY DEFINER v1 JSONB signature, fixed `pg_catalog,pg_temp` search path, no non-owner EXECUTE, owner `0A000` for SQL NULL/JSON null/malformed and representative E30-shaped envelopes, and real `42501` execution denial for runtime, an ordinary PUBLIC-only probe and a role inheriting runtime.

Before and after migration/invocation, all loyalty rows are compared in deterministic order. V49 effective function definition/configuration/ACL inherited from V51 is preserved, old Flyway checksums remain identical, and normalized published V49/V51 source hashes are pinned. No valid operational receipt or activation can be produced by the stub.

Repeating the same command after the minimal V52 function passed: 2 tests, 0 failures, 0 errors, 0 skipped; `BUILD SUCCESS`, 02:08, finished `2026-11-30T21:39:34-03:00`. The tests exercised PostgreSQL 16.14 clean installation and V51 upgrade, real owner/runtime/probe role execution, unchanged old receipts and no-backfill snapshots.

Repository hygiene tests passed 11/11 and the hygiene gate passed.

## Full-suite integration correction

The first complete backend run reached 1,110 tests and reported exactly one failure, zero errors and nine skipped tests. The only failure was `LoyaltyReservationCommandMigrationTest.latest schema installs quote writer without runtime activation`: its integration assertion still expected latest Flyway version `51` after the forward-only V52 migration. All other 1,109 tests passed. The assertion was updated to `52`; no production SQL or runtime behavior changed.

The focused integration rerun then executed `LoyaltyReservationCommandMigrationTest` together with `LoyaltyBoundTerminalContractMigrationTest` against PostgreSQL 16.14. Result: 17 tests, zero failures, zero errors, zero skipped; `BUILD SUCCESS`, 03:11, finished `2026-11-30T22:43:24-03:00`.

The final complete backend rerun then passed: 1,110 tests, zero failures, zero errors and nine expected skips; `BUILD SUCCESS`, 24:18, finished `2026-11-30T23:08:38-03:00`. This run exercised clean and partial-upgrade Flyway paths through V52, Spring integration tests and PostgreSQL 16.14. Hosted CI and the exact post-rebase focused gate remain required before merge.

Complete E31/E32/E33/E34 and activation remain pending.
