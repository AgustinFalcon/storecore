# PCC-015E33L first worker slice — genuine RED, 2026-12-03

Status: **22 assertion failures, zero setup errors**, on the V57 baseline
with explicitly synthetic base-commerce role prerequisites. This captures
the first behavioral RED only. It is not full E33-L RED, implementation GO,
production-role proof, V58 publication or E3/E35 completion.

## Execution

Base: `c2dd830277b7001bbf43bedcfe9918136678bd0d` (published V57, merged
E33-L semantic spec). Worktree: `work/storecore-e33l-v58`, branch
`feat/storecore-e33l-v58`. Only tests/evidence change; published migrations
and all production source remain untouched.

Command, from `backend`:

```powershell
mvn -o '-Dtest=LateConflictProvenanceAbsentTest' test
```

After Docker recovery, the first 30-case rerun completed all V57 migrations
but reported **30 errors, zero assertion failures**. Those are test-harness
errors, not behavioral RED: the bare runtime role lacked commerce access,
and inserting a sibling after terminal settlement correctly hit V51's
`no checkout attempt may follow terminal payment authority` guard.
Its raw log remains `backend/target/e33l-red-rerun.log`, SHA-256
`15D94DC9BD61BF821C7A6C02F65ED3BE9C0415C06CFA295F1EC86493CA795571`.
Its Surefire report is preserved as
`backend/target/e33l-red-rerun-setup-errors.txt`.

The corrected run finished at **2026-12-03T03:22:25-03:00**, duration
**04:55**, exit 1, with **22 tests, 22 failures, 0 errors, 0 skipped**.
Each case starts isolated `postgres:16-alpine`, applies all 57 migrations,
and commits real V56 settlement/recheck before calling the real worker.

- Six cases: ACCREDIT after RELEASED r2/r3, REJECT/CANCEL after COMMITTED
  r2/r3. Each reaches the worker and fails `expected: <PROCESSED> but was:
  <QUARANTINED>`.
- Sixteen owner cases: CREATE/SEARCH on the target in both directions at
  r2/r3; additionally CREATE/SEARCH on a sibling for RELEASED r2/r3.
  Each fails `expected: <RETRYABLE> but was: <QUARANTINED>`.

Before those failures, every case passes real terminal state/revision
checks, same-connection `current_user = storecore_runtime`, and the
before/after commerce and loyalty snapshots. Owner cases also return zero
processed items. Inventory tables are empty in these fixtures, so their
snapshot equality does not prove preservation of populated stock records.
The provenance observers and owner `last_error` assertion are downstream
of the failing disposition assertion and were **not executed**.

Exact relevant output, including each V57 migration completion and all 22
failure summaries, is in `pcc-015e33l-red-worker-20261203-output.txt`.
Full raw log remains locally in `backend/target/e33l-red-corrected.log`,
SHA-256 `3A7328DE42A3E6E28B24775BDBAD22F68C253CBB7ED729EC85E4F767DAA74CFE`.
The retained raw logs are ignored build artifacts, not published artifacts.

## Honest fixture matrix

No trigger is disabled and no terminal row is fabricated. A RELEASED
sibling is inserted **before** terminal authority with a matched
zero-amount unpaid application and coherent provider/inbox identity.
V56 then settles normally using the later target application. Only after
that committed settlement does the fixture plant the target/sibling owner.
Planting an owner on a terminal attempt is a deliberate stale/inconsistent
defensive input permitted by the V57 column CHECK; it is not a claim that
the normal remote-work lifecycle can legitimately create that state.

Eight original permutations (COMMITTED + sibling, REJECT/CANCEL × r2/r3 ×
CREATE/SEARCH) cannot be reached with honest V56 fixtures. V56 rejects
`credit_count = 1 AND unpaid_app_count > 0` as authority conflict, while its
accredited branch also requires every sibling to have exactly one matched
unpaid application. A sibling without that evidence also refuses commit.
V51 prevents inserting a sibling after terminal authority. These eight
contract scenarios remain **unproved**; narrowing this first slice does
not waive the contract matrix or authorize a published-SQL rewrite.

## P2: effective runtime role is a separate prerequisite

The fixture applies a **synthetic projection of intended worker access**:
SELECT on `mp_order_notification_processing`, `mp_order_notification_inbox`,
`orders`, `mp_checkout_attempts`, `payments`,
`mp_order_commercial_applications`, `mp_order_payment_transactions`;
UPDATE on the processing projection; UPDATE(id) on orders, attempts and
payments solely to permit the worker's `SELECT ... FOR UPDATE` locks.
It adds no loyalty grant, no settlement EXECUTE, no migrator membership,
and no future provenance grant. Explicit preconditions retain denial of
v1 settle EXECUTE and reservation-state UPDATE. New provenance permissions
are not supplied by this fixture and remain a separate V58 gate.

These grants are not present as base-commerce runtime grants in published
migrations. `application.yml:12` defaults the single datasource to
`${STORECORE_DB_USERNAME:storecore}`; Flyway uses that same datasource.
Hosted `verify.yml` supplies `storecore` as the PostgreSQL/application login.
No worker-specific datasource or production Kotlin `SET ROLE` establishes
the runtime role. Actual external production settings are unknown.
Therefore this conditional real-role test does **not** establish current
production effective-role confinement or deployability.

Before V58 GO, a reviewed SDD contract amendment and separate pristine/
seeded-upgrade real-role tests must establish `session_user/current_user`,
no migrator membership, the exact base-commerce grants, denied settlement
EXECUTE and wallet/E30 DML, and INSERT/SELECT-only access to the new
provenance relations. Do not silently repair that prerequisite by granting
migrator membership or broad privileges in these tests or published SQL.

## Remaining work and cleanup

All later groups listed in the first-slice evidence remain open: episode
deduplication/shared bindings, failure atomicity and races, Phase B typed
versioned wire/hash/exact stored replay, distinct case/receipt/audit/event,
actual-COMMIT closure, full real-role privilege matrix, Unknown refusal,
pristine/seeded upgrades and all V41–V57 checksums. The eight unreachable
COMMITTED+sibling inputs and the effective-role prerequisite also remain.
The user's current review choice is GPT-6.1 Sol; no reviews or GO are
claimed here. E33-L task status stays pending.

After both recovered runs exited, 54 task-created container IDs (52
PostgreSQL fixtures plus two Ryuk containers) were extracted from those
logs and compared with `docker ps -a --no-trunc`: **zero remained**.
Only task-created IDs were checked; no unrelated container, Docker Desktop
instance or PostgreSQL service was stopped.
