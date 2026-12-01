# PCC-015E31E2 — strict dormant receipt codecs

Local implementation candidate based exactly on
`99b374557f00ea165b35df03c9f953fd79b40f47`, isolated worktree
`storecore-e31e2-codecs`, branch `feat/pcc015-e31e2-codecs`.
Repository AGENTS, STATUS, PROJECT, PATTERNS and active E30/E31 contracts read.
E31 and E3 remain open. No push, PR, merge, hosted CI or activation is claimed.

## Contract and implementation

The exact wire contract was frozen in `2-technical/e31e2-wire.md` before
production codec implementation. Snapshot and result decoding require a typed
admitted request context. Case restoration uses the domain restore factory;
snapshot recheck changes replay public observe/resolve transitions and compare
their entire resulting case projection. Snapshot/result restoration uses the
existing domain factories. No domain rules were copied or changed.

Explicit encoders write all required fields and nulls; no domain reflection or
Jackson Kotlin binding is used. Exact object projections check redundant wire
values against restored objects and their request context. Closed vocabulary
passes through fromWire; malformed, UNKNOWN, extra/missing/duplicate/trailing,
wrong scalar type, aliases, legacy V51 and E2 payloads return codec Unknown.
UTC timestamps require exactly six fractional digits and Z. Canonical UUID,
fingerprint and ASCII decimal Long rules remain at the existing typed boundary.

The shared infrastructure parser bounds complete input to 16,384 UTF-8 bytes,
object nesting depth 8, decoded strings/keys 128 UTF-16 code units, number
tokens 19, and forbids arrays. Every codec has valid exact-byte-cap and cap+1
tests using insignificant whitespace. Depth/string/number hostile fixtures
are rejected; no claim is made that a schema-valid receipt can exhaust those
other structural limits (the frozen schema itself is shallower and smaller).

## RED and GREEN

First sandbox Maven attempts aborted before compilation because Java could not
resolve the worktree real path; those attempts are not RED evidence. Authorized
escalated Maven reached tests with minimal codecs returning Unknown:

`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalReceiptCodecsTest" test`

RED: 7 tests, 1 failure and 4 errors, 0 skips, 01:48, finished
2026-12-01T01:54:03-03:00. Valid fixture casts failed because the stub returned
Unknown; the exact-cap valid document also failed admission. Initial GREEN
after implementation: 7 tests, 0 failures/errors/skips, 01:51, finished
2026-12-01T01:57:50-03:00. Corpus then expanded to 11 methods with nested proof
and case adversaries, exact byte boundaries for all three codecs, uncertain
sources and actual V51/E2 shape rejection. Fixtures are hand-written JSON,
independent of the production encoder; request binding values come from typed
request context. They assert exact expected JSON projections, beyond roundtrip.

Final affected regression command:

`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalReceiptCodecsTest,LoyaltyTerminalSnapshotTest,LoyaltyTerminalObservationTranslatorTest,LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalRequestCodecTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalAuthoritySealTest,LoyaltyEarningProjectionTest,LoyaltyEarningProjectionSnapshotCodecTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest,LoyaltyBoundTerminalContractMigrationTest" test`

BUILD SUCCESS: 102 tests, 0 failures/errors/skips, 02:13, finished
2026-12-01T02:00:27-03:00. Includes 11 new codec tests, B/C/D/E1 regression,
E2 projection codecs and real PostgreSQL 16 V52 clean/V51 upgrade tests. This
is affected regression, not the full backend suite or proof of SQL wire parity.

Raw local logs are outside the repository in
`C:/Users/agustin/Documents/Codex/2026-10-01/bien/output/`:

- `storecore-e31e2-red.log`: SHA-256 `1568c5ade3bca332a0486dde3c76d98b60395a763d24ac7105c89d379690d831`.
- `storecore-e31e2-green.log`: SHA-256 `4c030eebed7b52b2620d2aa326b116422fdec2933b5b697c8d972a56aa2e9b59`.
- `storecore-e31e2-regression.log`: SHA-256 `dfc254978d6906185c9eb136182ef4e9ef0eae25ea3c934e2b6992382a7f4de9`.

Repository hygiene tests: 11/11 passed. Scanner passed over 2,818 staged tracked
files before this evidence file and 2,819 with it. `git diff --cached --check` passed. Git safety
was scoped to the worktree/process; no global Git config was changed.

## Remaining gates

No SQL/JDBC/Spring registration, caller, grant or activation changes. Financial
proof references are receipts, not evidence of database membership, conservation
or transaction commit. SQL wire parity and E32/E33 remain future work. Exact-head
independent reviews, hosted verification and merge are pending; E31/E3 remain open.

## Rebase verification after E31E1 merge

After PR #510 merged, this candidate was rebased without conflicts from the
superseded stacked base onto exact StoreCore `master`
`c8950ee13fad2918de5047ea4b6476681d7e98e6`. The resulting code head was
`8f5df9d722266456bec5619b8d33f67e9d21bba3` before this evidence-only update.
The same affected regression command completed again with BUILD SUCCESS:
102 tests, 0 failures/errors/skips, 02:10, finished
2026-12-01T02:23:42-03:00. This rerun again included real PostgreSQL 16 clean
installation and V51-to-V52 upgrade coverage.

Repository hygiene reran on the rebased tree: 11/11 tests passed and the scanner
passed over 2,819 tracked files. `git diff --check HEAD^..HEAD` was clean. Two
independent exact-range reviews must still approve the rebased candidate before
the PR is eligible for hosted CI or merge; this section does not close E31/E3.

## Rebase verification after concurrent PR #507 merge

While PR #511 hosted gates were running, StoreCore `master` advanced to
`2bb81ebd55476582b68c334e62a0dfa8011fcbd5` through PR #507, an independent
media-broker attestation slice. The candidate was not merged stale. Its four
commits were rebased cleanly onto that exact master. `git range-diff` reported
all four old/new commits equivalent (`=`), with no rewritten patch content.

The complete affected regression ran again on the new base: BUILD SUCCESS,
102 tests, 0 failures/errors/skips, 02:02, finished
2026-12-01T03:03:45-03:00. Repository hygiene passed 11/11 and the scanner
passed over 2,830 tracked files; `git diff --check` against the new base was
clean. Exact-head independent review and hosted CI must be repeated before
merge. E31/E3 remain open.
