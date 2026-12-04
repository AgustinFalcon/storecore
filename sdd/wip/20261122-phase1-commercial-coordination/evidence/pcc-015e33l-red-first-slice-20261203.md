# PCC-015E33L first RED slice — 2026-12-03

Historical first attempt at `eac62498ea8ec27ec5618ce32d30ba7be7c94f6a`.
Superseded by `pcc-015e33l-red-worker-20261203.md`, which records the
corrected 22-case behavioral RED and the separate runtime-role prerequisite.

Status at that attempt: test source compiled; PostgreSQL 16 behavioral RED was **BLOCKED** by
Docker HTTP 500. This is not a passing gate or captured assertion RED.
No production implementation, migration, push, PR, activation or completion.
`PCC-015E33L` remains pending.

## Scope and baseline

Branch `feat/storecore-e33l-v58` starts at master
`c2dd830277b7001bbf43bedcfe9918136678bd0d`, after V57 (#564) and the
semantic plan (#567). Authority is the merged
`3-tasks/e33l-late-conflict-contract.md`, functional PCC-R20I/J/K and
the technical E33-L delivery prerequisite.

Only `backend/src/test/kotlin/com/storecore/schema/LateConflictProvenanceAbsentTest.kt`
and this evidence are added. No published SQL or Kotlin production file changes.

The test adds six worker cases: late ACCREDIT on RELEASED r2/r3 and late
REJECT/CANCEL on COMMITTED r2/r3. Another 24 cases place CREATE/SEARCH owners
on the target/sibling for every effect and terminal revision. Each scenario
has an isolated PostgreSQL 16 Testcontainers database and real Flyway schema.

Terminal fixtures invoke the real V56 writer and commit as migrator before
the worker runs. Reconciled r3 fixtures first open a genuine no-application
case and then resolve it through the V56 recheck. Tests do not fabricate
terminal rows or bypass deferred closure.

The real worker executes on one physical connection with `SET ROLE
storecore_runtime`, verified by `current_user`, and a
`SingleConnectionDataSource` shared with its transaction manager. The valid
`LoyaltyTerminalSettleSupport.settle` path likewise sets migrator role and
executes its statement on the same connection. The unrelated existing
`asMigrator` helper is not used: setting role on one connection and querying
the original pooled template would not prove that role.

Official provider observations and the capability decision are controlled
test ports; this does not activate production capabilities. Inventory calls
throw if attempted. Before/after snapshots compare every loyalty relation,
orders/items/payments, all attempts, commercial applications/provider
transactions/business events, and inventory balance/reservation/ledger rows.
Late contradictions must be processed with a durable episode and matching
inbox binding. Live owners must remain retryable with
`REMOTE_WORK_OWNER_LIVE` and no provenance, even with contradictory history.

Provenance observer SQL proposes the names `mp_order_late_conflict_episodes`
and `mp_order_late_conflict_inbox_bindings` and their relevant columns in the
test only. The merged semantic spec freezes their meaning, not these SQL
identifiers. These are not published tables or an approval of V58 DDL;
the later implementation must align the observer with its reviewed schema.
The test does not silently count missing relations as empty evidence.

## Execution and exact output

From the isolated worktree's `backend` directory:

```powershell
mvn -o '-Dtest=LateConflictProvenanceAbsentTest' test
```

On 2026-12-03 at 03:01:29 America/Buenos_Aires, Maven exited 1 after
02:12. Production and test Kotlin compilation completed; Surefire discovered
all 30 invocations. Its result was **30 tests, 0 assertion failures, 30 errors,
0 skipped**. Every error occurred during Testcontainers Docker discovery,
before database startup, migration, fixture construction, role checks or
behavioral assertions. Therefore none of those runtime claims is verified yet.

Exact relevant console lines are retained in
`pcc-015e33l-red-first-slice-20261203-output.txt`. Full raw output remains
local at `backend/target/e33l-red-run.log` (ignored build artifact), SHA-256:
`46ECB073D134386DD038A2A6B80FB981270F3B49875427AA365668F0C6277A80`.
Surefire reports remain under `backend/target/surefire-reports/`.

Independent `docker version` checks also returned HTTP 500 from
`dockerDesktopLinuxEngine` at both client API 1.52 and downgraded API 1.41.
No daemon restart, Docker Desktop launch, container creation or PostgreSQL
service was initiated by this work; there is no task-created runtime to stop.

Static baseline inspection predicts the desired behavioral RED: current
worker branches quarantine these contradictions as
`ORDER_COMMERCIAL_CONFLICT`, and history Conflict precedes owner admission.
That prediction is not reported as executed RED. Rerun these tests on V57
with healthy Docker and validate fixture/admission behavior before GREEN.

## Remaining gates

- Capture genuine assertion RED on V57; the environment failure above does
  not satisfy RED-before-GREEN.
- Complete episode/binding same-inbox replay and REJECT/CANCEL shared-episode
  tests, failure atomicity, owner/in-flight/paid-amount exclusions and races.
- Preserve v1 exact replay and late-reason forgery/terminal-probe refusal.
- Add Phase B versioned request/result/hash tests, stale case/observation,
  and exact stored-envelope replay equality (normative contract, not the
  weaker RED-list wording “UNCHANGED-or-stored APPLIED”). Owner UUIDs must
  also fail to satisfy Phase B.
- Prove distinct case/receipt/audit/event episodes, actual-COMMIT closure,
  full real-role least privilege including inherited runtime and PUBLIC,
  Unknown refusal, pristine/seeded upgrade and every V41–V57 blob/checksum.
- Only a later authorized GREEN cut may add V58 and implementation. Its
  review gate follows the user's current **GPT-6.1 Sol** choice in place of
  the older Grok wording; this evidence does not claim reviews or GO.
  Exact-head independent architecture/security approvals, hosted Verify,
  SHA-pinned merge and postmerge verification remain outstanding.

E33-L, E3/E35, E2 activation, item 9 and #572's forward-migration dependency
remain open. No task completion status or merge gate is changed here.
