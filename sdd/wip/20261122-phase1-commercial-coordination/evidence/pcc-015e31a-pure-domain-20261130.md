# PCC-015E31A — initial pure terminal domain

Status: implementation candidate only. E31, E32, E33, E34 and E3 are not closed by this slice.

## Scope

Three new behavior-level test classes were added before production code. The slice adds pure Kotlin request/source variants, the complete positional authority-observation model, nullable canonical framing, case transition intents and the initial applied/rejected command-result model. The only constructible terminal snapshot in this initial slice is reconciliation; COMMITTED/RELEASED proof factories and strict persisted/JSON codecs remain later E31 work. No framework, JDBC, JSON library, SQL, invocation, grant or activation is introduced.

The existing `LoyaltyFingerprint.canonical(List<String>)` implementation is unchanged. E30 null frames use a separate encoder; non-null frames remain byte-compatible with the existing encoder. The independently encoded 16-field request fixture has SHA-256 `e1726ade48f171c52c7107bc3f901e75daab9dd94a0f5d05af4df32aeb3d4915`.

## RED

Command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest" test`.

The first sandbox execution could not resolve Java's working-directory real path. The escalated execution reached test compilation and failed on the expected absent request/observation/case/result/framing types before any production files were added. No passing RED or runtime assertion failure is claimed.

## GREEN

Command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest" test`.

Result: BUILD SUCCESS, 18 tests, zero failures, zero errors, zero skips; total 01:48. The three new classes contribute 9 tests; existing application/domain E2 suites, identity and architecture provide the remaining 9. The suite was not a full backend regression and proves no SQL parity, migration behavior or runtime settlement.

## Cross-review correction cycle

Two P2 findings were reproduced with tests before their production corrections. The three-class RED command above ran 12 tests with 2 failures and 1 error (01:43, finished 2026-11-30T21:49:21-03:00): result constructors were callable without factory validation, UNKNOWN rows acquired observations, and known foreign incident/application crosslinks were discarded. The fixes make result/case-change variants private and validate construction, derive case rejections from observation/CAS facts, retain complete known contradictory membership and hashes, and restrict those observations to `CONTRADICTORY_SET`. Malformed, duplicate and UNKNOWN facts remain rejected. The expanded GREEN command passed 21 tests (01:37).

An additional construction-boundary assertion was then added before closing request/snapshot inheritance. `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalCommandResultTest" test` failed with 4 tests, 1 failure, zero errors/skips (01:48, finished 2026-11-30T21:56:33-03:00). Requests now have nested private validated variants, and all four sealed roots have private constructors; the reconciliation constructor shares its factory predicate. Tests check non-synthetic constructor visibility and reject representative invalid reflective construction as well as invalid factory calls.

Final expanded GREEN command: BUILD SUCCESS, 21 tests, zero failures, errors or skips; total 01:48, finished 2026-11-30T21:58:59-03:00. The new classes contribute 12 tests and the existing E2/identity/architecture suites contribute 9. The golden fixture and old non-null E2 framing compatibility remain unchanged.

After rebasing the candidate onto master merge `4e76979`, the same expanded GREEN command passed again: 21 tests, zero failures, errors or skips; BUILD SUCCESS in 01:44, finished 2026-11-30T22:05:40-03:00.

## Remaining gates

Complete the remaining E31 snapshot/codec/persistence boundaries and forward-only V52+ reconciliation separately. Published V51 remains non-operational scaffold, not settlement authority. Exact-head independent reviews, hosted CI, merge and post-merge closeout remain required.
