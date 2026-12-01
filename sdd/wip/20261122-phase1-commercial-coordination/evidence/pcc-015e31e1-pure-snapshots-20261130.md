# PCC-015E31E1 — pure terminal snapshot algebra

Status: local implementation candidate. This slice closes neither E31 nor E3 and grants no operational authority.

## Contract and invariants

Base: `1651228ade2f02b4290e2f411ef0f61f9516e3b6` (master's docs-only successor to E31A / `fbc39e7`). Read the repository AGENTS, STATUS, PROJECT, PATTERNS and E30/E31 technical contract and plan before editing. Work is isolated in `storecore-e31e1-pure`.

- Snapshot result, wallet effect and earning effect have closed enum vocabularies with UNKNOWN only as translator fallback. Private sealed variants choose compatible effects; callers cannot pass arbitrary combinations.
- COMMITTED requires accredited witness, checkout snapshot id/hash, binding, REDEEM ledger and allocation-set references. Its zero and positive earning variants select `REDEEMED + ZERO_ELIGIBLE_EARNING` and `REDEEMED_AND_CREDITED + CREDITED` respectively.
- RELEASED requires verified-unpaid witness, complete attempt membership, unpaid application, binding, quote id/hash, allocation-set hash, matching fence order and release-disposition hash. Released points equal selected points. Its type has neither earning proof nor REDEEM proof.
- Every final variant requires a positive wallet id and exact checked `after = before + 1`. Overflow, unchanged and skipped revisions fail admission. Reservation paths remain PAYMENT_PENDING r1 to final r2 or RECONCILIATION_REQUIRED r2 to final r3.
- RECONCILIATION has only NONE/NONE and zero issued points. It has no wallet or terminal proof fields. The existing E31A factory remains valid only for initial settlement; recheck requires a validated `Advanced` transition, including prior OPEN case, expected revision and changed admitted observation.
- Typed case restoration and construction share one predicate: valid identities/reason, OPEN/NONE at revision >=1 or RESOLVED/COMMITTED-or-RELEASED at revision >=2. UNKNOWN never produces a case.
- Applied command envelopes bind exact request identity and time and retain null envelope case fields. Rejected envelopes have no snapshot and retain the same exact case object in before/after projections where required.

Proof objects retain validated receipt references. They do not execute or prove database membership, ledger bijection, conservation, witness authority or transaction commit; those remain E32/E33 and SQL closure gates. Existing binding identity is the reservation UUID and checkout snapshot identity is its order id, matching V44, without adopting V51 semantics.

## RED and implementation

New `LoyaltyTerminalSnapshotTest` was written before production changes. Command:

`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalSnapshotTest" test`

The sandbox run could not resolve Java's working-directory real path. The authorized escalated run reached test compilation and failed because final snapshot/proof/effect APIs and typed case restore did not exist. No runtime assertion RED is claimed for those absent APIs. Raw local output: ignored `e31e1-red.log`.

The first implementation check failed at compilation because the Python launcher was unavailable and extraction of the old snapshot class had not happened before compilation began. PowerShell completed the extraction; no domain workaround was introduced. Raw local output: ignored `e31e1-green.log`.

Initial expanded GREEN passed 58 tests with zero failures, errors or skips in 01:46 (`e31e1-green2.log`). Contract review identified an extra OPEN guard on all rejected envelopes. A stale recheck must also be able to return an already RESOLVED case unchanged. The focused test was changed before production correction, then `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalSnapshotTest" kotlin:test-compile surefire:test` ran 10 tests with one expected error: the resolved-case `STALE_CASE` envelope factory returned null. Runtime RED is recorded in ignored `e31e1-red-resolved.log` (01:04). The guard now applies only to UNCHANGED; STALE_CASE retains the genuine expected-revision mismatch and identical before/after case projection for OPEN or RESOLVED cases.

## Validation

Final command:

`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalSnapshotTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalAuthoritySealTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest" test`

BUILD SUCCESS: 58 tests, zero failures, errors or skips; 01:37, finished 2026-11-30T23:52:28-03:00. Includes ten new tests (with all 48 state/resolution/revision restoration combinations), E31A request/observation/result regression, terminal planner and authority seals, E2 projections, command identity and architecture boundaries. Raw local output is ignored `e31e1-final-green.log`. This is affected regression, not the full backend suite.

`node --test .github/scripts/repository-hygiene.test.mjs`: 11 tests passed, zero failures/skips.

`git diff --check`: passed for tracked edits. The later staged check also included new files and caught an extra blank line at the test file EOF; it was removed in the follow-up local cleanup commit. Final staged `git diff --cached --check` passes.

`node .github/scripts/repository-hygiene.mjs`: PASS, 2,798 staged tracked files. The process received a worktree-scoped `safe.directory` Git configuration because sandbox and host use different Windows identities; no global Git configuration was changed.

## Remaining scope

E31E2 owns exact persisted/JSON field decoding and encoding, UNKNOWN/extra/missing field rejection, codec round trips and SQL parity. No Jackson, JDBC, SQL, Spring registration, adapter, caller, grants or migration changes are part of E31E1. Published V51 remains dormant legacy scaffolding. No push, PR, merge, hosted CI or activation is claimed. This evidence does not mark E31/E3 complete.

## Post-E31D rebase verification (2026-12-01)

After PR #509 merged, this slice was rebased without conflict onto `master` merge
`9d3197c68015285b7429e384fc493fc143680641`. The rebased implementation head
before this evidence-only amendment was
`4ee199599272cf8a031486cc9133f81661a94334`.

Command:
`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalSnapshotTest,LoyaltyTerminalObservationTranslatorTest,LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalRequestCodecTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalAuthoritySealTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest,LoyaltyBoundTerminalContractMigrationTest" test`.

Result: `BUILD SUCCESS`, 88 tests, zero failures/errors/skips, 02:10, finished
2026-12-01T01:44:57-03:00. This jointly covers E31E1 pure snapshot/case/result
algebra, E31D complete observation translation, E31C strict request decoding and the
real PostgreSQL 16 V52 clean and V51-to-V52 migration contract.

Repository hygiene: 11/11 tests passed; scanner PASS over 2,813 tracked files.
`git diff --check origin/master...HEAD` passed and the worktree was clean before
this evidence-only amendment. Hosted CI, exact final-head receipts and merge remain
pending and are not claimed here.
