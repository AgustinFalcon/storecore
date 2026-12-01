# PCC-015E31D — complete persisted observation translation

Implementation scope authorized by the coordinator: pure application boundary only, based on master `fbc39e7`. E30 technical observation tuple and E31A domain factories are the contract. E1 authority translation remains unchanged.

The persisted DTO contains every application, inbox, attempt, distinct payment, transaction, reversal and incident plus optional fence and immutable binding identities. Lists and required fields have no defaults; null lists/rows fail closed. Canonical decimal identity text crosses existing domain scalar translators. Persisted NUMERIC monetary text is parsed as plain nonnegative decimal major units and converted exactly with `LoyaltyObservationScalars.minor`; subcent, overflow and non-ARS inputs fail closed. Applied timestamps use canonical UTC with six fractional digits. All enum text crosses its existing closed translator. Nullable references remain null; empty references are malformed. Binding/fence UUIDs and immutable hashes require canonical spelling. There is no input observation hash to trust.

Known correlation contradictions remain complete decoded observations, restricted by the domain to CONTRADICTORY_SET. NO_APPLICATION still includes every other collection. No settlement-owned state/revision is accepted. This boundary cannot establish database membership completeness; a future locked reader owns that proof. No JDBC, SQL, JSON, Spring, caller, grants, activation or terminal snapshot work belongs here.

Acceptance: independent domain fixture equality; row/order membership sensitivity for all collections; shared-payment attempts; null/unknown/malformed/duplicate rejection; Unicode/null/empty/microsecond boundaries; contradictions preserved; NO_APPLICATION with other evidence. Gates: focused RED/GREEN, E1/E31A and architecture regression, repository hygiene, diff check. Results follow.

## RED

Command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalObservationTranslatorTest" test`.

Sandbox Java could not compute the worktree real path. The same command outside the sandbox reached test compilation and failed on the absent E31D DTO, translator and closed result types before production code existed. This is a compilation RED, not a runtime assertion RED. The focused log is local `e31d-red.log` (not committed).

## Focused GREEN

The same Maven command passed: BUILD SUCCESS, 10 tests, zero failures/errors/skips, 01:58, finished 2026-11-30T23:28:40-03:00. No production correction was needed after this first GREEN. The local ignored log is `e31d-green.log`.

## Regression and final gates

Command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalObservationTranslatorTest,LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalAuthoritySealTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest" test`.

BUILD SUCCESS, 70 tests across 11 classes (the earning projection selector matches application and domain classes), zero failures/errors/skips, 01:54, finished 2026-11-30T23:30:52-03:00. The local ignored log is `e31d-regression.log`. E1 authority production bytes and E31A domain files remain unchanged.

Repository-native hygiene passed: `node --test .github/scripts/repository-hygiene.test.mjs` (11 tests) and `node .github/scripts/repository-hygiene.mjs` (2,792 tracked files). `git diff --cached --check` passed.

Only this narrow translation slice is locally verified. E31/E3 remain open. No full backend regression, SQL parity, database completeness, concurrency/role behavior, independent review, hosted CI, PR, push, merge, activation or snapshot gate is claimed. Those remain separate cuts and shipping gates; this change introduces no runtime invocation.

## Post-E31C rebase verification (2026-12-01)

After PR #508 merged, this slice was rebased without conflict onto `master` merge
`97430f1b41153d44d724ea4bc9ad907d80304305`. The rebased implementation head
before this evidence-only amendment was
`670f99e84d4f8da4766da54fef43dccda87496ed`.

Command:
`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalObservationTranslatorTest,LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalAuthoritySealTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalRequestTest,LoyaltyTerminalRequestCodecTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest,LoyaltyBoundTerminalContractMigrationTest" test`.

Result: `BUILD SUCCESS`, 78 tests, zero failures/errors/skips, 02:06, finished
2026-12-01T01:02:58-03:00. This jointly covers the E31D translator, prior E31
domain/request boundary and the real PostgreSQL 16 V52 clean and V51-to-V52
migration contract.

Repository hygiene: 11/11 tests passed; scanner PASS over 2,807 tracked files.
`git diff --check origin/master...HEAD` passed and the worktree was clean before
this evidence-only amendment. Hosted CI, exact final-head receipts and merge remain
pending and are not claimed here.
