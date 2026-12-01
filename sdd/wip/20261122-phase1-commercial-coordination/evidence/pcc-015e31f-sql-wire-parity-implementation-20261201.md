# PCC-015E31F — pure SQL wire-parity implementation

## Baseline and authorization

The coordinator authorized GREEN after two APPROVED reviews of Phase 1 and the
astronomical-instant amendment. Those approvals do not review this new SQL.
Implementation starts from `e7a792908e39b1db87d350d34824ec8ad4bdbe1a`, rebased
on exact remote master `a846da7429798c70a1d6f20d6a324706266a7503`.
An immediate pre-edit `git ls-remote origin refs/heads/master` confirmed that
master still had that SHA and its tree had no V53. No overlapping media-broker
or shared STATUS path is changed.

## Delivered behavior

The only production change is forward
`V55__loyalty_bound_terminal_wire_parity.sql`.

### Reconciliation with published V53/V54 (2026-12-01)

PR #526 published `V54__loyalty_terminal_authority_guards.sql` after the
original E31F branch was cut. The combined tree retains that published V54
byte-for-byte and moves only the unpublished wire-helper migration to V55.
The regression test pins the published V53 and V54 Git blob identities and
keeps V54's unpaid/wallet authority probes. The focused PostgreSQL 16.14
migration run applied V53, V54, V55 in order and passed 6 tests with zero
failures, errors or skips (`mvn -B -Dtest=LoyaltyTerminalWireParityMigrationTest,LoyaltyTerminalReconciliationMigrationTest,LoyaltyBoundTerminalContractMigrationTest,LoyaltyBoundTerminalSettlementSchemaTest test`, completed 2026-12-01 13:25:37 -03:00). The new blob assertions were added during this run and require a fresh run before final gate closure.

This does not approve E31/E3, operational settlement, or activation. Exact-head
independent reviews, the complete backend suite and hosted Verify remain gates.
It adds the eight frozen signatures and five owner-only internal helpers:
ISO parsing, exact field-set checking, closed scalar translation, typed field
checking and positional row encoding. All thirteen functions are SECURITY
INVOKER, IMMUTABLE, fixed `search_path=pg_catalog,pg_temp`, migrator-owned and
explicitly revoked from PUBLIC/runtime. Calls, catalog functions and collation
references are qualified; no dynamic SQL, extension, application table read,
financial DML, writer, route, adapter, bean, scheduler or runtime grant is added.

The framing helper uses exact count/byte-length big-endian int32 framing,
nullable -1 markers and built-in SHA256. Money checks finite ARS, integral exact
centavos and signed-Long bounds before casting. The formatter covers every
finite PostgreSQL 16 TIMESTAMPTZ at microsecond resolution, with ISO astronomical
year0/negative/extended-year signs. The inverse parser uses exact UTC calendar
components and integer microsecond intervals, including both finite endpoints;
it neither converts through floating-point epochs nor truncates terminal time.

The request function reconstructs and verifies the hash. Observation encoding
validates complete supplied collections, sorts numeric identities, rejects
duplicates/UNKNOWN and retains known contradictory links; it never establishes
that supplied membership equals live database authority. Case/snapshot/result
validators mirror the frozen E31E2 variants and request correlation. Invalid
input returns NULL. Schema-number lexical distinctions, duplicate keys and raw
precision already discarded by JSONB/TIMESTAMPTZ remain outside this SQL
boundary, as frozen by the contract.

V41–V52 are unchanged. Both operational entrypoint definitions/ACLs are
preserved, and v1 still raises 0A000 for actual C-encoded valid requests as well
as null, malformed and historical V51 inputs. No old scaffold becomes
operational success. Hash verification is immutable-intent verification, not a
live stale-observation check or global UUID writer admission.

## Verification additions

The original independent fixture is unchanged by GREEN. Fixed byte/hash vectors
remain expectations, rather than production-generated golden replacements.
Additional metamorphic tests compare admitted/rejected Kotlin translations and
SQL for scalar/membership mutations; they do not rewrite fixed expected data.

The eight E31F tests now cover:

- independent frames, request/source variants, complete observation and
  receipt variants; every supplied scalar mutation, collection remove/add/
  duplicate, known-state changes, nullable references, supplementary UTF-16
  length and Unicode whitespace/control boundaries;
- receipt scalar mutations, every missing root field, extra field and wrong
  JSON types preserving numeric values, plus zero/positive commit, release,
  reconciliation, final/uncertain rechecks and all rejection variants including
  a stale resolved case;
- canonical integer/ARS boundaries, NaN/infinities, exact null/empty framing,
  noncanonical array shapes, full PostgreSQL astronomical endpoints and inverse
  parsing, three timezones and three DateStyles;
- clean/latest installation, V51/V52 forward upgrade, idempotent migrate and
  Flyway history/checksum preservation; fixed Git blob identities for all
  twelve published V41–V52 sources, and unchanged V49/v1 definitions/ACLs;
- all eight signatures: owner/configuration, no overload, default-ACL-aware
  expansion and effective privilege plus actual 42501 denial for PUBLIC-only,
  runtime and inherited-runtime probes; internal helper owner/ACL checks;
- owner invocation under malicious public/temporary SHA and temporary-parser
  shadows, and zero row changes across public commercial/loyalty tables.

The existing V52 historical-scaffold test is retained and extended through
V53, proving its real V51 receipt/evidence rows remain unchanged and the stub
still rejects them. Its target-V52 assertions remain intact. Three older
latest-version assertions (CFE, recovery, V51 schema) now require exactly 53;
their historical rows/constraints and all other expectations are unchanged.

Two initial expanded-gate failures were test setup issues, corrected without
weakening validation: a seeded customer needed the published Argon2 fixture
prefix, and pgjdbc refuses a non-ISO DateStyle ParameterStatus. The DateStyle
gate therefore asserts the formatter under the requested style inside one
server block and restores ISO before command completion. It still executes
SQL/German DateStyle checks rather than skipping them.

A numeric JSON afterRevision is explicitly rejected even when its textual
extraction equals the expected revision. Typed adversarial cases preserve the
numeric value so this guard cannot pass merely from a different number.

## Executed checks

Initial V53 GREEN: **8 tests, 0 failures/errors/skips**, PostgreSQL 16.14,
35.400 seconds, finished **2026-12-01T04:53:48-03:00**.
After gate expansion and setup corrections, an affected full Maven test run
passed **134 tests, 0 failures/errors/skips**, **05:28**, finished
**2026-12-01T05:08:51-03:00**.

A final current-source/current-SQL rerun includes the additional typed-invalid
cases and V51-receipt-through-V53 gate. Main Kotlin code is unchanged and
previously compiled; this command refreshes SQL resources and recompiles tests:

```powershell
mvn -B resources:resources kotlin:test-compile surefire:test '-Dtest=LoyaltyTerminalReceiptCodecsTest,LoyaltyTerminalSnapshotTest,LoyaltyTerminalObservationTranslatorTest,LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalRequestCodecTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyTerminalPlanningTest,LoyaltyTerminalAuthoritySealTest,LoyaltyEarningProjectionTest,LoyaltyEarningProjectionSnapshotCodecTest,LoyaltyEarningProjectionDormancyTest,JdbcLoyaltyEarningProjectionTest,LoyaltyProjectionCheckoutTranslatorTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest,LoyaltyBoundTerminalContractMigrationTest,LoyaltyTerminalGoldenVectorsTest,LoyaltyTerminalSqlWireParityTest,LoyaltyTerminalWireParityMigrationTest,CfeBaselineUpgradeMigrationTest,RecoveryDeliveryMigrationTest,LoyaltyBoundTerminalSettlementSchemaTest,LoyaltyTerminalSettlementMigrationTest,LoyaltyAccreditationEvidenceMigrationTest,LoyaltyEarningProjectionMigrationTest'
```

Final current-source/current-SQL rerun: **BUILD SUCCESS**, **134 tests,
0 failures, 0 errors, 0 skips**, **05:16**, finished
**2026-12-01T05:19:02-03:00**. This includes all **8 E31F tests** with the
expanded gates, real PostgreSQL **16.14**, and the extended V51 receipt upgrade.
Repository hygiene self-tests passed **11/11**; staged scanner passed
**2,845 tracked files**; staged diff whitespace checks passed.

Generated Surefire
reports remain local under backend/target/surefire-reports; this is affected
regression, not the full backend suite or hosted CI.

## Limits and remaining gates

E31 and E3 remain open. No current financial authority, wallet conservation,
ledger/witness/fence closure, transactional settlement or E32/E33 writer is
implemented/proved here. The SQL validates structure and immutable wire intent;
its proof references remain references. UNKNOWN and malformed input remain
fail-closed. Raw JSON and PostgreSQL representation limits remain explicit.

Two exact-head reviews of the implementation, hosted verification and honest
postmerge evidence remain future delivery gates. No push, PR, merge,
deployment, E2/E3 activation or external integration is claimed.

## Rebase verification after PR #513

Before publication, StoreCore `master` advanced through media-broker PR #513 to
`b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`. The four E31F commits were
rebased cleanly onto that exact commit. `git range-diff` reported all four old
and new commits equivalent (`=`); the concurrent change does not overlap
loyalty SQL, tests or E31F evidence.

The final affected regression reran on the rebased tree and completed BUILD
SUCCESS: **134 tests, 0 failures/errors/skips**, **05:00**, finished
**2026-12-01T05:29:39-03:00**. It again exercised PostgreSQL **16.14**, all
eight E31F tests, clean and historical upgrades through V53, and the complete
affected Kotlin/architecture set. Repository hygiene passed **11/11**, the
scanner passed over **2,851 tracked files**, and `git diff --check` against the
new base was clean. Exact-head independent re-review and hosted gates remain
required; E31/E3 remain open.

## Repository-wide migration-version regression

The pre-publication audit found thirteen additional migration test classes
whose latest-schema assertions still expected V52. Fifteen assertions were
updated mechanically from `52` to `53`; the tests' domain, historical-version,
constraint and data assertions are unchanged. The two assertions that
intentionally migrate only to historical V52 in
`LoyaltyBoundTerminalContractMigrationTest` remain pinned to V52.

The complete backend suite then ran from the rebased PR tree with real
PostgreSQL **16.14** and finished **BUILD SUCCESS** at
**2026-12-01T06:01:14-03:00**: **1,167 tests, 0 failures, 0 errors, 9 skipped**,
total time **21:02**. This repository-wide gate includes catalog, stock,
commerce, calendar, identity, notification, loyalty, clean-schema migrations,
historical upgrades and application startup. It replaces the earlier affected
suite as the strongest local regression evidence; it does not replace exact
final-head independent reviews, hosted CI or postmerge verification.

## Published V54 reconciliation and V55 local regression

The draft PR conflicted with published V54 authority guards. It was reconciled
on master without rewriting V53/V54: the unpublished parity helper is now
`V55__loyalty_bound_terminal_wire_parity.sql`, historical hash assertions
protect V53/V54, and latest-schema tests expect V55. Focused PostgreSQL 16.14
regression on `6d21967` passed 6/6. An external documentation/test correction
advanced the branch to `deb32ea9`; merging media inventory master
`066c29f` produced code head `f6fbf70` with backend Kotlin/SQL unchanged.
Two independent exact-code-head reviews returned APPROVED without P0–P3.

The complete local backend suite at `deb32ea9` with PostgreSQL 16.14 finished
**BUILD SUCCESS** at **2026-12-01T14:03:40-03:00**: **1,177 tests, 0 failures,
0 errors, 9 skipped**, total time **24:56**. Log:
`e31f-v55-full-test.log` in the local coordination workspace. This is not a
hosted Verify result or a final receipt-head review. E31/E3 and postmerge
evidence remain open.
