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

## Exact-head review correction and final rerun

Two fresh exact-head GPT-6.1 Sol reviewers independently inspected candidate `e5eb0f6d98e7d6fe35d394dc93503f0000865e72` and agreed on one additional P2 before publication: V50 compared the provider identity across application, attempt and inbox but did not reject an identity made only of Unicode whitespace. The closed Kotlin translator rejects the same evidence as `Unknown`, so SQL could otherwise issue points from authority that the domain classifies as corrupt.

The first attempted regression was discarded as evidence because its fixture tried to mutate the immutable notification inbox and failed during setup. The corrected fixture creates the application, attempt and inbox with U+00A0 from the start. With production unchanged, the narrow command

`mvn -B '-Dtest=LoyaltyEarningProjectionMigrationTest' test`

then produced the intended RED on clean, V48 and V49 paths: 3 tests, 3 assertion failures, 0 errors; each expected `AUTHORITY_UNAVAILABLE` but observed the credited snapshot with no reconciliation value. V50 was corrected at its single persisted boundary to match the closed Kotlin translator: PostgreSQL `TEXT` supplies valid UTF-8, while the writer now rejects control characters, more than 128 characters and identities containing only the explicit Kotlin whitespace codepoint set. Equality correlation remains unchanged.

Repeating the narrow command produced GREEN: 3 tests, 0 failures, 0 errors, 0 skipped, total 02:40. The complete focused E2 gate then produced GREEN: 24 tests, 0 failures, 0 errors, 0 skipped, total 02:46.

The final `mvn -B test` process completed after the correction. Its console session detached during context compaction, so no synthetic Maven footer is claimed. The 187 new Surefire XML reports written from 2026-11-29 19:39:51 through 20:10:24 aggregate to exactly 1,086 tests, 0 failures, 0 errors and 9 skipped. No Java process from that run remained afterward; Testcontainers was managed by Ryuk.

The next fresh exact-head review of `2625a3aaed472e4d60779b22717ec0d5d0e25610` found a narrower residual of the same P2 before publication. SQL rejected an all-NBSP provider but still differed from Kotlin for Unicode whitespace at the edges and for non-BMP length: `NBSP + remote + NBSP` survives the historic ASCII `btrim`, and PostgreSQL `char_length` counts 65 emoji codepoints where Kotlin `String.length` counts 130 UTF-16 units. Both independent reviewers requested the correction and reported no other P0-P3 findings.

Tests were extended first to cover the all-whitespace, Unicode-edge and 65-emoji provider identities. With production unchanged, the narrow migration command produced the intended RED on clean, V48 and V49: 3 tests, 3 assertion failures, 0 errors, total 02:23; each observed a credited snapshot instead of `AUTHORITY_UNAVAILABLE`. V50 now counts supplementary codepoints as two UTF-16 units, rejects the explicit Kotlin whitespace set at either edge, and continues rejecting ISO controls anywhere. No function, privilege, invoker or runtime surface was added.

Final reruns on 2026-11-30:

- narrow migration GREEN: 3 tests, 0 failures, 0 errors, 0 skipped, `BUILD SUCCESS`, total 02:29;
- complete focused E2 GREEN: 24 tests, 0 failures, 0 errors, 0 skipped, `BUILD SUCCESS`, total 02:34;
- complete backend regression: 1,086 tests, 0 failures, 0 errors, 9 skipped, `BUILD SUCCESS`, total 20:49.

## Rebase and final hosted gates — 2026-11-30

The candidate was rebased onto master `fb2c9eb2e105faf89acf126c0770927583cf0d15`. On the rebased code, the migration narrow gate passed 3/3 in 02:53, the complete focused gate passed 24/24 in 02:47, and the complete backend regression passed 1,089 tests with zero failures/errors and nine skips in 20:22. Final commit `332d8be46ee52a484347b12a61e1451dbdf966a8` only corrected E1 review provenance; it did not change E2 code.

Two independent exact-head reviews approved with no P0-P3. PR #491 Verify `46475659525` passed 7/7. The PR merged as `fe7b31e809df6eb35a7263f2131f7745591735c4` with the same tree, and post-merge Verify `46481306901` passed 7/7. Receipts and the precise validation boundary are in `pcc-015e2-hosted-closeout-20261130.md`.

PCC-015E2 is complete only for this dormant scope. Projection invocation remains forbidden until E3 guards and a later explicit activation cut.
