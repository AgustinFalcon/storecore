# PCC-015E33L — terminal late-conflict provenance and versioned wire

Status: documentation-only plan cut; `reviews_as_go` for this semantic scope only.
This file does not add Flyway, Kotlin, grants, callers or activation.
It does not claim V58 SQL. Implementation is a later PR after this plan
merges and after V57 (PCC-015E34A2 / PR #564) merges.

Authority: `1-functional/spec.md` PCC-R20I/J/K, `2-technical/spec.md`
(E33-L), `3-tasks/plan.md` forward-allocation amendment, V56 writer
closeout, V57 exclusive CREATE/SEARCH owners.

**Candidate superseding decision, 2026-12-03:**
`e33l-effective-role-precondition.md` proposes direct runtime LOGIN and
V58 R0 → V59 E33-L → tentative, currently unassigned V60 wallet. That
reallocation is **not approved** and conflicts with #531's merged V58
E33-L reservation. References to V58 in the published semantic scope below
remain the binding reservation until a superseding amendment is reviewed
and merged; if accepted, the identical E33-L semantics move to V59. No SQL
or implementation is authorized by the candidate or this local branch.

## Motivo

A late official ACCREDIT after the bound reservation is already RELEASED,
or a late official REJECT/CANCEL after it is already COMMITTED, must
become durable directional evidence. Today's worker only mutates the
inbox processing row to `QUARANTINED` with generic
`ORDER_COMMERCIAL_CONFLICT`. That row is mutable, is not covered by the
V55 authority-observation hash, and cannot open an E30 case: V56 rejects
`LATE_CREDIT_AFTER_RELEASE` and `LATE_UNPAID_AFTER_COMMIT` on every v1
receipt, case and event at actual COMMIT.

E33-L records the contradiction without reopening the reservation,
rewriting the terminal receipt, issuing points, approving a discounted
payment, consuming stock, or inserting a second commercial application.

## Closed algebra

Direction is closed `LATE_CREDIT_AFTER_RELEASE | LATE_UNPAID_AFTER_COMMIT | UNKNOWN`.
UNKNOWN is translator fallback and is never persisted.

Derivation is locked reservation state plus the already-classified
official effect, never a caller string and never a V57 owner UUID:

| Official effect | Reservation state | Direction |
|---|---|---|
| ACCREDIT | RELEASED (r2 or r3) | `LATE_CREDIT_AFTER_RELEASE` |
| REJECT or CANCEL | COMMITTED (r2 or r3) | `LATE_UNPAID_AFTER_COMMIT` |
| ACCREDIT | COMMITTED | existing duplicate-credit path; not E33-L |
| REJECT or CANCEL | RELEASED | existing unpaid replay / fence path; not E33-L |
| any effect | PAYMENT_PENDING, RECONCILIATION_REQUIRED, QUOTED, EXPIRED, UNKNOWN | not E33-L |
| UNKNOWN effect or UNKNOWN reservation | any | Conflict; no provenance |

Direct terminal r2 (`PAYMENT_PENDING r1 -> COMMITTED|RELEASED r2`) and
reconciled terminal r3 (`… -> RECONCILIATION_REQUIRED r2 -> COMMITTED|RELEASED r3`)
are both in scope. The observed revision is recorded; it is not a second
direction.

## Two phases (implementation PR only after this plan)

### Phase A — commerce provenance (worker, `storecore_runtime`)

Both `accredit` and `terminateUnpaid` take `orders FOR UPDATE` then lock
**every** attempt of that order `ORDER BY id FOR UPDATE` before this
sequence. Today's `accredit` does not lock siblings; E33-L adds that lock.
Do **not** call `TerminalUnpaidAdmissionPolicy.decide` as the late-conflict
signal: `forTerminateUnpaid` returns `ORDER_COMMERCIAL_CONFLICT` on
`PAYMENT_ACCREDITED` before live-owner checks, so a hook on that Conflict
would write provenance while a CREATE/SEARCH owner is live.

Frozen evaluation order (pure, then JDBC):

1. Translate the official observation (`CommercialEffect`,
   `OfficialPaidAmount`). UNKNOWN effect or UNKNOWN reservation: E34A-style
   Conflict, no provenance.
2. From the locked attempts: live CREATE/SEARCH owner on target or sibling
   is Retryable (`REMOTE_WORK_OWNER_LIVE`); `RECOVER_SEARCH_IN_FLIGHT` is
   Retryable; unknown diagnostic, SUPERSEDED target, unsettled sibling
   terminal without coherent evidence stay E34-A2 Conflict/Retryable. None
   of these write provenance. V57 owner UUID is never proof.
3. Paid-amount gate for REJECT/CANCEL: not exact zero is
   `PAID_AMOUNT_NOT_ZERO|MISSING|INVALID` Conflict, no provenance.
   ACCREDIT does not require paid-amount zero.
4. SELECT the bound reservation state/revision (runtime already has SELECT
   on `loyalty_reservation_states`). Zero loyalty INSERT/UPDATE/DELETE.
   Zero `EXECUTE` on `loyalty_terminal_settle`, `loyalty_terminal_settle_v1`
   or the future late-conflict writer.
5. Only after 2–4: if the pair matches a late-conflict direction, persist
   provenance (below). `AccreditationRecorded`, unpaid fence/history, and
   an APPROVED local payment are **correlating evidence** on this path, not
   the admission signal. E34-A2 Replay (`TERMINAL_UNPAID_VERIFIED` with a
   durable `PAYMENT_CANCELLED`/`PAYMENT_REJECTED` application whose
   `provider_order_id` matches the attempt and whose confirmed amount is
   exactly zero — `7634c81e`) is still Replay: mark processed, zero
   effect rewrites, no provenance. Mismatched or accredited commercial
   rows stay unsettled (E34-A2 Conflict), not late-conflict authority.
6. Provenance INSERT and the inbox processed mark commit in the **same**
   `apply` transaction. INSERT failure rolls both back; the inbox stays
   retryable. Mutable `QUARANTINED` without a provenance row is not
   completion.

Provenance is two new append-only commerce relations (V58), not loyalty
tables and not `mp_order_incidents`. Incidents remain optional operational
notes and are not directional authority.

- **Episode header** `UNIQUE(order_id, reservation_id, direction)`: episode
  UUID; order; reservation; direction; observed terminal state
  `COMMITTED|RELEASED`; observed revision `2|3`; correlating fence order id
  (required when direction is `LATE_CREDIT_AFTER_RELEASE` and a fence row
  exists; NULL fence with RELEASED still admits the direction from
  reservation state); correlating prior `PAYMENT_ACCREDITED` application id
  (required for `LATE_UNPAID_AFTER_COMMIT`); first-seen full-precision
  `recorded_at`. CHECK that direction matches the state/effect pair.
- **Per-inbox binding** `UNIQUE(inbox_id)`, FK to episode: `attempt_id`;
  `provider_order_id`; classified effect `ACCREDIT|REJECT|CANCEL`; paid
  evidence as already decoded; full-precision `recorded_at`. REJECT and
  CANCEL of the same episode are two bindings on one header.

Exact replay of the same inbox returns the existing binding. A second
inbox for the same episode inserts another binding, not a second episode.
Runtime receives INSERT+SELECT on both relations only. No UPDATE/DELETE.
No GRANT on loyalty settle functions. V57 `remote_work_kind` /
`remote_work_id` are not columns of either relation and cannot satisfy a
CHECK, FK or hash.

### Phase B — owner-invoked versioned command (ungranted)

A new migrator-owned `SECURITY DEFINER` function
`public.loyalty_terminal_late_conflict_v1(JSONB)` is added by V58. It
does **not** replace the V56 body of `loyalty_terminal_settle_v1(JSONB)`.
The V49 `(UUID,BIGINT)` stub stays byte-for-byte unused. Runtime and
PUBLIC receive no `EXECUTE`.

The worker never calls this function. Only an owner test/invoker in the
implementation PR exercises it.

Request kind is `BOUND_LATE_CONFLICT` (closed with UNKNOWN fallback).
Canonical hash literal is `loyalty-bound-late-conflict-request-v1`,
schema decimal `1`, ordered length-framed UTF-8:

1. literal `loyalty-bound-late-conflict-request-v1`
2. schema `1`
3. request kind
4. lower-case command UUID
5. SYSTEM actor decimal `1`
6. operation `TERMINAL_SETTLE`
7. aggregate `ORDER`
8. canonical positive order decimal
9. lower-case reservation UUID
10. policy `loyalty-policy-v1`
11. expected reservation revision decimal (must equal the already-terminal revision)
12. direction
13. lower-case provenance episode UUID
14. 64-lower-hex provenance content hash (literal
    `loyalty-bound-late-conflict-provenance-v1`, rebuilt under lock; not
    the V55 payment-authority observation hash)

Provenance content-hash preimage, same E30 length-framing (`-1` for
null; otherwise UTF-8 byte length plus bytes), SHA-256, lowercase hex:

1. literal `loyalty-bound-late-conflict-provenance-v1`
2. schema `1`
3. lower-case episode UUID
4. canonical positive order decimal
5. lower-case reservation UUID
6. direction wire name
7. observed terminal state `COMMITTED|RELEASED`
8. observed revision decimal `2` or `3`
9. nullable fence order decimal
10. nullable prior accredited application decimal
11. binding count as canonical decimal
12. each binding sorted by inbox id: inbox decimal, attempt decimal,
    provider-order exact wire, effect `ACCREDIT|REJECT|CANCEL`, paid
    kind `EXPLICIT|MISSING|INVALID`, nullable checked ARS minor-unit
    decimal (EXPLICIT only; otherwise null frame), binding `recorded_at`
    as UTC ISO-8601 with exactly six fractional digits and `Z`
13. locked reservation state wire name
14. locked reservation revision decimal

A changed binding membership, paid evidence, or reservation
state/revision changes the hash (`STALE_OBSERVATION`). Extra keys,
missing keys, v1 SETTLEMENT/RECHECK envelopes, E2 envelopes and UNKNOWN
enums fail before a receipt. V55/E31E2 codecs remain byte-for-byte; they
do not decode this envelope.

Result discriminator `loyalty-bound-late-conflict-command-result-v1`,
schema `1`, outcome `APPLIED|REJECTED|UNKNOWN`. Rejection is
`UNCHANGED|STALE_CASE|STALE_OBSERVATION|UNKNOWN`. Outcome and rejection
`UNKNOWN` are translator fallback only and are **never persisted** as
receipt rows (same rule as direction `UNKNOWN` and V56). APPLIED is
case-only: OPEN revision 1, reason equal to the direction, resolution
NULL, new case UUID, receipt and audit, unchanged reservation
state/revision, NULL witness, NULL wallet revisions, `NONE+NONE`
effects, zero points, zero V42 history, zero effect claims, zero
fence/ledger/lot writes. REJECTED uses a known rejection with the same
no-mutation rule as v1. Exact replay returns the stored envelope before
live reassessment.

The V56 E30 case table is `UNIQUE(order_id,reservation_id)`, so a
terminal settlement case already occupies that key. V58 **must** add
new E33-L case/receipt/audit/event relations (option a). Those relations
allow `LATE_*` only with a provenance episode FK. They do not UPDATE the
prior E30 case, do not reopen RESOLVED, and do not put `LATE_*` into a
v1 SETTLEMENT/RECHECK receipt. V56 triggers that reject `LATE_*` on the
v1 relations stay in force. Forward-replacing only the V56 reject
trigger (former option b) is **not** authorized: a second case UUID
cannot insert under the published unique key, the case row has `reason`
not `request_kind`, and v1 receipts `CHECK(request_kind IN
('BOUND_SETTLEMENT','BOUND_RECHECK'))`. V1 owner forgeries must still
roll back on the V56 relations. The implementation PR proves both the
positive path on the new relations and the still-red v1 forgery tests.

## Worker mapping (no financial effects)

Do not branch on `MpOrderCommercialConflictPolicy` / today's `decide()`
Conflict. Follow Phase A order 1–6.

`MpOrderApplicationWorker.accredit`: lock order then every attempt.
After owner/in-flight/sibling exclusion, when the locked reservation is
RELEASED and the official effect is ACCREDIT, write
`LATE_CREDIT_AFTER_RELEASE` (episode + this inbox binding) and process
the inbox in the same transaction. Duplicate credit on COMMITTED stays
the existing duplicate-credit path. Unknown history stays E34A.

`MpOrderApplicationWorker.terminateUnpaid`: lock order then every
attempt. After owner/in-flight/sibling exclusion and the paid-amount
zero gate, when the locked reservation is COMMITTED and the official
effect is REJECT or CANCEL, write `LATE_UNPAID_AFTER_COMMIT` (episode +
this inbox binding) instead of payment/order/attempt mutation. A second
REJECT or CANCEL inbox appends a binding to the same episode. E34-A2
Replay still wins when the target is already `TERMINAL_UNPAID_VERIFIED`
with a matched zero-amount unpaid application (`7634c81e`). SUPERSEDED
targets and sibling terminals without that matched unpaid evidence stay
E34-A2 Conflict. Unknown history stays E34A.

Inbox disposition after durable provenance: processed. Not a new public
route. Not a second scheduler.

## Effective-role prerequisite — proposed 2026-12-03 amendment

The worker's promised runtime confinement is a separate pending gate,
defined in `e33l-effective-role-precondition.md` (PCC-015E33LR0/R1).
Application/Flyway currently share one default `storecore` datasource;
external production role settings are unknown. The first worker RED uses
synthetic commerce grants and same-connection runtime role switching,
so it does not establish the production effective login or privilege set.

The selected topology **candidate** is direct LOGIN `storecore_runtime`,
session_user=current_user, no ownership/privileged membership, runtime
Flyway false and offline owner-authorized migration credentials absent
from runtime. Offline bootstrap and a safe identity FOR SHARE refactor,
plus a full normal-datasource ACL manifest, are required before cutover.
Never start Spring as migrator or widen role-table UPDATE for a read lock.

If the reallocation is approved, R0's candidate V58 and R1 prerequisite
proof establish the direct-login/launcher/identity/bootstrap boundary on
PG16 pristine V58 and V57→V58 before cutover or a separate E33-L GREEN GO.
R1 publication proof then tests candidate V59 provenance ACLs and Phase B
after that schema exists. No rescue grants, manual test SET ROLE or owner
application login may establish either gate. R0/R1 and allocation approval
stay pending; no historic edits, broad grants or deployment change is
authorized, and the existing RED evidence is not rewritten as role proof.

## RED (capture failing output on V57 before GREEN SQL)

Names carry the expectation. PostgreSQL 16 Testcontainers. Owner-only
invoke of V56 settle first to reach the terminal fixture.

1. `LateConflictProvenanceAbsentTest` — after V56 RELEASED r2 and r3,
   worker ACCREDIT still only quarantines; zero provenance rows (RED).
   Same for COMMITTED r2/r3 plus worker REJECT and CANCEL.
2. `LateCreditAfterReleaseWorkerTest` — both r2 and r3 RELEASED: ACCREDIT
   writes one episode plus this inbox binding, zero payment/order/attempt/
   stock/application/loyalty mutation, inbox processed in the same
   transaction, replay of the same inbox inserts zero extra bindings.
3. `LateUnpaidAfterCommitWorkerTest` — both r2 and r3 COMMITTED: REJECT
   then CANCEL share one `LATE_UNPAID_AFTER_COMMIT` episode with two
   bindings, zero financial/loyalty mutation.
4. `LateConflictOwnerUuidIsNotProofTest` — a planted V57 CREATE/SEARCH
   owner on the target or a sibling does not create provenance and does
   not satisfy Phase B, even when history is `AccreditationRecorded`.
5. `LateConflictV1ForgeryStillRejectedTest` — existing
   `LoyaltyTerminalSettleLateReasonForgeryTest` and
   `LoyaltyTerminalSettleTerminalProbeTest` stay green on V56 relations.
6. `LateConflictVersionedRoundtripTest` — Phase B APPLIED envelope
   roundtrips; stale provenance hash is `STALE_OBSERVATION`; expected
   revision mismatch is `STALE_CASE`; exact replay is UNCHANGED-or-stored
   APPLIED without a second case.
7. `LateConflictCaseEpisodeTest` — prior E30 settlement case/receipt
   remain byte-identical; the late-conflict episode is a distinct case
   UUID; reservation/wallet/fence/REDEEM unchanged.
8. `LateConflictActualCommitClosureTest` — missing provenance FK,
   direction/state mismatch, duplicate episode, fabricated LATE_* v1
   bundle and crossed command identities fail at actual COMMIT.
9. `LateConflictLeastPrivilegeTest` — `SET ROLE storecore_runtime` and
   inherited role: INSERT+SELECT on provenance only; no EXECUTE on V49,
   V52/V56 settle or the new late-conflict function; no DML on E30
   relations or wallets.
10. `LateConflictUpgradeTest` — clean V56→V57→V58 and seeded upgrade;
    V41–V57 blobs/checksums unchanged.
11. `LateConflictUnknownNeverPersistedTest` — outcome/rejection `UNKNOWN`
    cannot INSERT on E33-L receipt relations (translator fallback only).

GREEN (implementation PR only): add V58 as reserved, Phase A writer,
Phase B function, Kotlin sealed request/result/codecs additive to
E31E2 (new files, no edit of frozen v1 codecs), worker hooks above.
No runtime EXECUTE. No E2 bean. No item-9 publication lock. No
`runCatching` removal.

## Gates

Current review instruction (2026-12-03): new E33-L amendments and subsequent
implementation use two independent **GPT-6.1 Sol medium** architecture and
security reviews on the exact head. This user choice supersedes the older
Grok wording below for future work; historical receipts are unchanged.
The effective-role amendment itself is proposed and unreviewed. R0/R1
remain pending and cannot be cleared by the conditional first worker RED.

- This plan PR: docs only. `git diff --name-only <base>...HEAD -- backend/src/main/resources/db/migration` is empty.
  Hosted Verify 7/7 on the exact head. Two independent **grok-4.7-medium**
  reviews (architecture and security) `VERDICT: APPROVED` with no P0–P3,
  recording provider, model, effort, reviewed head and base SHA. That is
  GO for this semantic scope only (`reviews_as_go`). It is not GO for V58
  SQL until the implementation PR repeats the same gate on its own head.
- Implementation PR: only after semantic, topology and allocation gates.
  Under binding #531, E33-L still owns V58; under the unapproved candidate
  it would own V59, only after R0 V58 merges/is verified. No SQL may use
  the proposed numbers until that amendment is reviewed and merged.
  Capture all required RED before a separate bounded GREEN GO, preceded by
  complete ACL/identity/bootstrap and R1 role prerequisites. E33-L-specific
  ACL/Phase B publication tests follow its schema, never form a circular
  condition for writing it. Published V41–V57 (and V58 once merged) stay immutable;
  two independent GPT-6.1 Sol medium APPROVED, Verify 7/7,
  SHA-pinned merge and post-merge Verify remain required. A documentary
  review does not approve SQL, deployment settings or activation.

## Fuera

- All candidate V58/V59/V60 SQL, Kotlin, worker hooks (later approved cuts).
- E34-B item 9 cached-redirect window and `JdbcCartService.attachRemoteCheckout` `runCatching`.
- E2 activation, settlement runtime grant, public SYSTEM route, scheduler
  other than the existing stuck-marker driver.
- Abandoned-owner recovery driver, Cloudinary, deploy, tag, secrets, publish.
- E31 parent closeout, E35, E3/E4 completion.
- Treating quarantine, incidents or V57 owners as late-conflict proof.
