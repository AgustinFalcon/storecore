# PCC-015E2 unbound projection implementation — 2026-11-29

## Scope

Implement the corrected E20 contract through closed Kotlin types, one persisted checkout translator, V50 operational-link schema, dedicated projection receipt/audit, an explicitly constructed JDBC adapter and PostgreSQL acceptance tests. The cut adds no Spring bean, route, invoker, worker, scheduler, provider call, runtime execute/write grant, deployment or homologation.

## RED-first evidence

Before production types or V50 existed, focused tests were added for closed zero-recovery admission, canonical SYSTEM/TERMINAL_SETTLE/ORDER request identity, projection port/result, strict AVAILABLE/UNAVAILABLE reconstruction and V50 migration/upgrade behavior.

The canonical Maven RED ran from `backend` outside the restricted filesystem sandbox because Maven could not resolve the worktree real path inside it. `mvn -B '-Dtest=LoyaltyEarningProjectionTest' test` reached Kotlin test compilation and failed after 4:32 only because `LoyaltyRecoveryAdmission`, projection command/port/result and persisted-checkout translator types were absent. Production remained unchanged until that result. Duplicate exploratory Maven sessions were stopped and are not claimed as evidence.

## Implemented behavior

- Closed Kotlin types model recovery admission, exclusions, reconciliation, wallet effects, snapshots and results. Unknown wire values fail closed at one persisted boundary.
- V50 adds the owner-only unbound projection writer, canonical request/evidence hashing, sorted order/payment/attempt/wallet/lot locks, a fresh clock after waits, exact replay and UUID collision handling.
- Positive outcomes revise the real wallet once and close V41 source/ledger/lot/partition/ISSUE evidence. Zero and legitimate unavailable outcomes create no wallet. Uncertainty records a typed immutable projection case without inventing a financial result.
- Projection receipt/audit and generic command receipt commit atomically. Deferred constraints reject incomplete or cross-correlated evidence. V48/V49 remain unchanged and historic scaffolds cannot be adopted.
- The JDBC adapter uses an independent transaction so deferred closure commits before a result is published. It and its orchestration have no Spring registration, route, scheduler or production invoker. Runtime and PUBLIC retain no table DML or function execution.

## Focused GREEN

Command from `backend`:

`mvn -B '-Dtest=LoyaltyEarningProjectionTest,LoyaltyProjectionCheckoutTranslatorTest,LoyaltyEarningProjectionMigrationTest,JdbcLoyaltyEarningProjectionTest,LoyaltyEarningProjectionSnapshotCodecTest,LoyaltyEarningProjectionDormancyTest,ArchitectureBoundaryTest' test`

Result on 2026-11-29: `BUILD SUCCESS`, 24 tests, 0 failures, 0 errors, 0 skipped, total 03:56. The migration suite used PostgreSQL 16 Testcontainers and proved clean install plus explicit V48 and V49 upgrades.

## Full regression baseline and review corrections

The first full backend regression after the initial GREEN ran with `mvn -B test` and completed with `BUILD SUCCESS`: 1,086 tests, 0 failures, 0 errors, 9 skipped, total 23:51. This is a pre-review baseline, not the final candidate gate.

Three independent pre-commit lanes then inspected domain behavior, SQL/concurrency and security. They agreed on one concrete P2: SQL accepted a source reference consisting only of Unicode NBSP while the closed Kotlin boundary rejected it with `isBlank()`. They also required the E20 acceptance corpus to prove same-order/same-wallet races, fresh time after lock waits, all binding/fence/unpaid/reversal exclusions, `pg_temp` shadow resistance and AVAILABLE/authority cross-language hash parity. E2 remains open while those corrections and their rerun evidence are completed.

The correction uses a deterministic SQL codepoint predicate matching Kotlin `isBlank()` plus `isISOControl`, remains owner-only, and is covered by a persisted NBSP no-wallet regression. The expanded PostgreSQL corpus covers the other required adversaries with real transactions and lock waits. The focused command above was rerun after those corrections and completed with `BUILD SUCCESS`: 24 tests, 0 failures, 0 errors, 0 skipped, total 03:54; `LoyaltyEarningProjectionMigrationTest` completed its three clean/V48/V49 cases in 52.11 seconds.

A subsequent E3 dependency audit exposed another E2 P2 before commit: the initial writer treated the stock-only `PAID_WITHOUT_STOCK` incident as conflicting financial authority, contrary to the approved contract. RED fixtures were added before changing V50. `mvn -B '-Dtest=LoyaltyEarningProjectionMigrationTest' test` then failed in all three clean/V48/V49 cases exactly at `financialIncidentAdmission`: `OPEN` expected `CREDITED` but produced no earning outcome; 3 tests, 3 failures, 0 errors, total 04:09. The interrupted full-suite attempt preceding this discovery is not claimed as evidence.

V50 was then corrected to allow the recognized stock-only incident, block unresolved `DUPLICATE_REMOTE_CREDIT`, and fail closed for any future incident kind or review state. Repeating the same narrow test produced `BUILD SUCCESS`: 3 tests, 0 failures, 0 errors, total 04:44. The full focused command subsequently passed 24 tests with 0 failures/errors/skips in 06:34; its PostgreSQL migration class completed all three paths in 95.34 seconds.

The definitive full backend regression ran after every correction with `mvn -B test`: `BUILD SUCCESS`, 1,086 tests, 0 failures, 0 errors, 9 skipped, total 33:21. Expected rollback-fixture stack traces were asserted by their tests and did not produce Maven errors.

## Remaining gates

The task remains open until two fresh exact-head reviews, hosted Verify, merge and post-merge Verify. Projection invocation remains forbidden until E3 guards and a later explicit activation cut.
