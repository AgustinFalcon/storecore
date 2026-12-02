# PCC-015E33L — terminal late-conflict provenance and versioned wire

Status: documentation-only plan cut; `reviews_as_go` for this semantic scope only.
This file does not add Flyway, Kotlin, grants, callers or activation.
It does not claim V58 SQL. Implementation is a later PR after this plan
merges and after V57 (PCC-015E34A2 / PR #564) merges.

Authority: `1-functional/spec.md` PCC-R20I/J/K, `2-technical/spec.md`
(E33-L), `3-tasks/plan.md` forward-allocation amendment, V56 writer
closeout, V57 exclusive CREATE/SEARCH owners.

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

Under the existing order lock, after E34-A2 has locked every attempt of
that order for `terminateUnpaid` (and after `accredit` re-takes
`orders FOR UPDATE`):

1. Translate the official observation with the existing closed classifiers
   (`CommercialEffect`, `OfficialPaidAmount`, `TerminalUnpaidAdmissionPolicy`
   on the unpaid branch). E34-A2 Retryable/in-flight/sibling Conflict stays
   E34-A2: a live CREATE/SEARCH owner or `RECOVER_SEARCH_IN_FLIGHT` marker
   is not late-conflict authority.
2. SELECT the bound reservation state/revision (runtime already has SELECT
   on `loyalty_reservation_states`). Zero loyalty INSERT/UPDATE/DELETE.
   Zero `EXECUTE` on `loyalty_terminal_settle`, `loyalty_terminal_settle_v1`
   or the future late-conflict writer.
3. If the pair matches a late-conflict direction, INSERT one append-only
   commerce provenance row. Zero payment, order, attempt, stock,
   commercial-application, outbox, business-event or loyalty mutation.
4. Exact provenance replay (same inbox) returns the existing row and
   marks the inbox processed. A second inbox for the same
   `(order, reservation, direction)` binds to the same episode id and
   does not insert a second episode.
5. If provenance INSERT fails, the inbox stays retryable. Mutable
   `QUARANTINED` without a provenance row is not completion.

Provenance is a new commerce relation (V58), not a loyalty table and not
`mp_order_incidents`. Incidents remain optional operational notes and are
not directional authority.

Closed provenance fields: episode UUID; `order_id`; `reservation_id`;
direction; observed terminal state `COMMITTED|RELEASED`; observed revision
`2|3`; `inbox_id`; `attempt_id`; `provider_order_id`; classified effect
`ACCREDIT|REJECT|CANCEL`; explicit paid-amount evidence as already
decoded; correlating fence order id (required when direction is
`LATE_CREDIT_AFTER_RELEASE` and a fence row exists; NULL fence with
RELEASED still admits the direction from reservation state); correlating
prior `PAYMENT_ACCREDITED` application id (required for
`LATE_UNPAID_AFTER_COMMIT`); full-precision `recorded_at`; append-only
protection. Unique `(inbox_id)`. Unique `(order_id, reservation_id, direction)`
for the episode. CHECK that direction matches the
state/effect pair above.

Runtime receives INSERT+SELECT on that relation only. No UPDATE/DELETE.
No GRANT on loyalty settle functions. V57 `remote_work_kind` /
`remote_work_id` are not columns of provenance and cannot satisfy a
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
14. 64-lower-hex provenance content hash (rebuilt under lock from the
    provenance row plus the locked reservation state/revision; not the
    V55 payment-authority observation hash)

Null framing follows E30 (`-1` / byte length). Extra keys, missing keys,
v1 SETTLEMENT/RECHECK envelopes, E2 envelopes and UNKNOWN enums fail
before a receipt. V55/E31E2 codecs remain byte-for-byte; they do not
decode this envelope.

Result discriminator `loyalty-bound-late-conflict-command-result-v1`,
schema `1`, outcome `APPLIED|REJECTED|UNKNOWN`. APPLIED is case-only:
OPEN revision 1, reason equal to the direction, resolution NULL, new
case UUID, receipt and audit, unchanged reservation state/revision,
NULL witness, NULL wallet revisions, `NONE+NONE` effects, zero points,
zero V42 history, zero effect claims, zero fence/ledger/lot writes.
REJECTED uses `UNCHANGED|STALE_CASE|STALE_OBSERVATION|UNKNOWN` with the
same no-mutation rule as v1. Exact replay returns the stored envelope
before live reassessment.

The V56 E30 case table is `UNIQUE(order_id,reservation_id)`, so a
terminal settlement case already occupies that key. V58 introduces a
**separate late-conflict case episode** (new case UUID) for the same
order/reservation. It does not UPDATE the prior E30 case, does not
reopen RESOLVED, and does not put `LATE_*` into a v1 SETTLEMENT/RECHECK
receipt. V56 triggers that reject `LATE_*` on the v1 relations stay in
force for those relations; V58 either (a) adds new E33-L case/receipt
relations that allow those reasons only with a provenance FK, or (b)
forward-replaces only the reject trigger so `LATE_*` INSERT is allowed
solely when `request_kind='BOUND_LATE_CONFLICT'` and the provenance FK
validates. Option (b) must still keep v1 owner forgeries rolling back.
The implementation PR picks one and proves both the positive path and
the still-red v1 forgery tests.

## Worker mapping (no financial effects)

`MpOrderApplicationWorker.accredit`: after history translation, when
`forAccredit` is `UnpaidRetryFenced` or `UnpaidTerminalRecorded` **and**
the locked reservation is RELEASED, write `LATE_CREDIT_AFTER_RELEASE`
provenance and process the inbox. Otherwise keep today's quarantine /
duplicate-credit / happy paths. Unknown history stays E34A.

`MpOrderApplicationWorker.terminateUnpaid`: after E34-A2 admission
(including the a3cdaeee `Replay`/`SUPERSEDED`/`settledEvidenceCoherent`
gaps). When admission is Admit or when history is `AccreditationRecorded`,
**and** the locked reservation is COMMITTED, write
`LATE_UNPAID_AFTER_COMMIT` provenance instead of payment/order/attempt
mutation. E34-A2 Retryable (live owner, in-flight marker, unaccounted
sibling, non-zero paid) and E34-A2 Replay (target already
`TERMINAL_UNPAID_VERIFIED` with coherent unpaid application, zero effect
rewrites) still win: no provenance from a live owner, and Replay is not
late-conflict. Unknown history stays E34A. SUPERSEDED targets and
unsettled sibling terminals stay E34-A2 Conflict.

Inbox disposition after durable provenance: processed. Not a new public
route. Not a second scheduler.

## RED (capture failing output on V57 before GREEN SQL)

Names carry the expectation. PostgreSQL 16 Testcontainers. Owner-only
invoke of V56 settle first to reach the terminal fixture.

1. `LateConflictProvenanceAbsentTest` — after V56 RELEASED r2 and r3,
   worker ACCREDIT still only quarantines; zero provenance rows (RED).
   Same for COMMITTED r2/r3 plus worker REJECT and CANCEL.
2. `LateCreditAfterReleaseWorkerTest` — both r2 and r3 RELEASED: ACCREDIT
   writes one provenance episode, zero payment/order/attempt/stock/
   application/loyalty mutation, inbox processed, replay of the same
   inbox inserts zero extra rows.
3. `LateUnpaidAfterCommitWorkerTest` — both r2 and r3 COMMITTED: REJECT
   and CANCEL each write/reuse the `LATE_UNPAID_AFTER_COMMIT` episode,
   zero financial/loyalty mutation.
4. `LateConflictOwnerUuidIsNotProofTest` — a planted V57 CREATE/SEARCH
   owner on the target or a sibling does not create provenance and does
   not satisfy Phase B.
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

GREEN (implementation PR only): add V58 as reserved, Phase A writer,
Phase B function, Kotlin sealed request/result/codecs additive to
E31E2 (new files, no edit of frozen v1 codecs), worker hooks above.
No runtime EXECUTE. No E2 bean. No item-9 publication lock. No
`runCatching` removal.

## Gates

- This plan PR: docs only. `git diff --name-only <base>...HEAD -- backend/src/main/resources/db/migration` is empty.
  Hosted Verify 7/7 on the exact head. Two independent **grok-4.7-medium**
  reviews (architecture and security) `VERDICT: APPROVED` with no P0–P3,
  recording provider, model, effort, reviewed head and base SHA. That is
  GO for this semantic scope only (`reviews_as_go`). It is not GO for V58
  SQL until the implementation PR repeats the same gate on its own head.
- Implementation PR: only after this plan merges and after V57 merges.
  RED output captured before GREEN. V58 is the first and only migration
  in that PR. V41–V57 immutable. Two grok-4.7-medium APPROVED, Verify 7/7,
  SHA-pinned merge, post-merge Verify. Reviewer model follows the user
  grok override, not GPT-6.1 Sol.

## Fuera

- V58 SQL, Kotlin, worker hooks (later implementation PR).
- E34-B item 9 cached-redirect window and `JdbcCartService.attachRemoteCheckout` `runCatching`.
- E2 activation, settlement runtime grant, public SYSTEM route, scheduler
  other than the existing stuck-marker driver.
- Abandoned-owner recovery driver, Cloudinary, deploy, tag, secrets, publish.
- E31 parent closeout, E35, E3/E4 completion.
- Treating quarantine, incidents or V57 owners as late-conflict proof.
