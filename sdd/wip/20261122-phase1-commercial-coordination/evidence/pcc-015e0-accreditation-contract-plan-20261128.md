# PCC-015E0 accreditation contract and RED plan — 2026-11-28

## Status, scope and evidence boundary

This record is the contract-first cut for PCC-015E. It is documentation only: no production code, migration, writer, projector, scheduler or provider activation. PCC-015E remains `pending` and PCC-015D remains `in_progress` until this contract passes dual review, is merged, and the implementation cuts E1 onward are merged.

The contract is required by the PCC-015D3 closeout (`pcc-015d3-hosted-closeout-20261128.md`), which states that the existing V44 state and closure rules stop before committed or bound-released terminal reservations, and that V41 source and ledger rows require positive points. This record closes those gaps on paper before any writer is added.

Scope split:

- E1 (first implementation cut): accreditation projection for paid orders, commit of paid reservations, zero-point and unavailable no-effect, stock-review hold, conflict recording. Merged as non-operative code: no invocation, no scheduler, no provider call.
- E1b (separate cut, blocked on a product decision): unpaid release. See Open decisions.
- E2 (separate cut, required before any activation): compensation after a credit. A refund, chargeback, fraud or unpaid row that arrives after a stored credit must revoke or hold the earned points. E1 does not do this. See Activation gate.

## Verified current state (read from master `580a95a`)

- Accreditation source: `mp_order_commercial_applications` (V4) records immutable `transition`, `confirmed_amount NUMERIC(14,2)`, `confirmed_currency CHAR(3)`, `applied_at TIMESTAMPTZ DEFAULT now()`, `order_id`, `attempt_id`, `provider_order_id`. It has no `payment_id`; the payment is reached through `mp_checkout_attempts.payment_id`. Partial unique index `ux_mp_order_accredited_once` allows at most one `PAYMENT_ACCREDITED` row per order. The row id is `BIGINT`.
- Accreditation writer (`MpOrderApplicationWorker.kt`): it sets the order to `PAID` or `PAID_STOCK_REVIEW` without an order-status predicate, inserts the `PAYMENT_ACCREDITED` row, and opens a `PAID_WITHOUT_STOCK` incident in the stock-review case. It skips `emitVerified` in that case. A `PAYMENT_ACCREDITED` row therefore does not by itself imply a stock-clean paid order. The missing order-status predicate is a residual outside E0 (see Open decisions).
- Unpaid writer (`MpOrderApplicationWorker.terminateUnpaid`): on classifier effect `REJECT` or `CANCEL`, it sets the payment to `REJECTED` or `CANCELLED` only if `PENDING`, sets the order to `CANCELLED` only if `PENDING_PAYMENT`, and inserts a commercial row with `transition = 'PAYMENT_REJECTED'` or `'PAYMENT_CANCELLED'` using `ON CONFLICT (provider_order_id, transition) DO NOTHING`. It does not check for an accredited row. An order can hold both an accredited row and an unpaid row.
- Reversal writer (`MpOrderApplicationWorker.reverse`): for `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` or `FRAUD`, it writes `mp_order_reversal_cases` with `review_status = 'UNDER_REVIEW'`. The table has no `order_id` column: it has `attempt_id` (V4), so the order is reached through `mp_checkout_attempts.order_id`. It does not change the order status (whatever it was) or the loyalty state. A reversal therefore can arrive after a loyalty credit has already been stored.
- Classifier (`MpOrderCommercialPolicy.classify`): `failed` maps to `REJECT`, `canceled`/`cancelled` to `CANCEL`, `processed + accredited + paid matches expected` to `ACCREDIT`, and `processed + accredited` with a mismatched amount to `UNKNOWN`. It also emits `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD`.
- `payments.status` (`PaymentStatus`: `PENDING|APPROVED|REJECTED|CANCELLED|REFUNDED|CHARGED_BACK|UNKNOWN`) is mutable after the loyalty freeze. It is not earning or release authority. `UNKNOWN` exists only as a Kotlin fallback; the SQL check has no `UNKNOWN`.
- Readers of `PAYMENT_ACCREDITED` outside loyalty: `JdbcCartService`, `JdbcFulfillmentEvidence`, `JdbcOrderProjection`, `JdbcOverviewRepository`, `JdbcStoreCoreCreatedOrderReportRepository`. No loyalty Kotlin file reads it yet.
- Loyalty ledger (V41): `loyalty_source_applications.source_type IN ('PAYMENT_ACCREDITATION','ADMIN_ADJUSTMENT','EXPIRY')`, `CHECK(points > 0)`, `UNIQUE(source_type, source_id, policy_version)`, `UNIQUE(id, wallet_id, points)`. The ledger movement `EARN` must pair with `source_type = 'PAYMENT_ACCREDITATION'` (`loyalty_validate_evidence`). `loyalty_ledger` has `UNIQUE(source_application_id)`. `loyalty_lots.expires_at` must equal `accepted_at + interval '31536000 seconds'` exactly, with `accepted_at` truncated to the second.
- Partition trigger (V41 `loyalty_protect_partition`): it rejects DELETE and any change to `lot_id`, `wallet_id` or `issued`. It does not reject a movement between `held`, `redeemed` or `free`. The lot-closure equalities (V44 `loyalty_assert_lot_closure`) are therefore the real gate for a held-to-redeemed move.
- Earning rule: `LoyaltyPolicyV1.earn(finalEarning) = finalEarning / 100_000` (ARS minor units, one point per 1000 ARS, integer floor; `LoyaltyPoints.of` accepts zero). Any final earning below 1000 ARS yields zero points, which cannot be stored as a source application.
- Order snapshot (`loyalty_order_snapshots`, V44): `availability` is `AVAILABLE` or `UNAVAILABLE`. An `UNAVAILABLE` row forces `reservation_id`, `quote_hash` and `final_earning_minor` to null and `discount_minor = 0`. `total_minor` stays `NOT NULL` on an `UNAVAILABLE` row. An `AVAILABLE` row requires `final_earning_minor >= 0`. A reservation can only exist on an `AVAILABLE` snapshot with `discount_minor > 0`. Closure freezes `subtotal`, `shipping_cost`, `total`, `currency`, `customer_id` and payment amount, currency and order id, and requires `orders.total * 100 = payments.amount * 100 = total_minor`.
- Wallet match: V44 enforces that the order customer owns the reservation wallet only when a reservation exists. `loyalty_wallets.customer_id` is `UNIQUE`. Earning without a reservation has no such check in SQL today; the projector must check it. No migration in V4–V47 inserts into `loyalty_wallets`.
- Checkout binding (`loyalty_checkout_bindings`, V44): one row per reservation, order and payment; present iff the snapshot has a reservation. Bindings are immutable.
- Reservation state triggers that enumerate `PAYMENT_PENDING` and must change for `COMMITTED`:
  - `loyalty_check_binding_state` (V44, deferred on `loyalty_reservation_states` and `loyalty_checkout_bindings`): requires state in `{PAYMENT_PENDING, RECONCILIATION_REQUIRED}` exactly when a binding row exists. This is the trigger that rejects a `COMMITTED` state while a binding exists today.
  - `loyalty_check_order_evidence` (V44, deferred on snapshot, line and binding inserts): for a reservation-linked snapshot, requires a binding whose reservation state is in `{PAYMENT_PENDING, RECONCILIATION_REQUIRED}`.
  - `loyalty_assert_lot_closure` (V44): `held` counts reservations in `{QUOTED, PAYMENT_PENDING, RECONCILIATION_REQUIRED}`.
  - `loyalty_protect_reservation_state` (V44) and the named checks `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d` (V44).
- Reservation states: V42 limited `loyalty_reservation_states.state` to `QUOTED|RELEASED|EXPIRED`. V44 dropped the V42 state checks by discovery and added the named checks above, adding `PAYMENT_PENDING` (rev 1) and `RECONCILIATION_REQUIRED` (rev 2, only from `PAYMENT_PENDING`). `loyalty_protect_reservation_state` admits exactly `QUOTED -> {RELEASED, EXPIRED, PAYMENT_PENDING}` and `PAYMENT_PENDING -> RECONCILIATION_REQUIRED`. V45 writes `QUOTED -> PAYMENT_PENDING` at bind. `COMMITTED` does not exist in SQL.
- Lot closure (`loyalty_assert_lot_closure`, V44): the partition must satisfy `redeemed = 0` and `free = issued - reversed - expired - held`. Committing changes both equalities.
- Finish function (`loyalty_finish_reservation`, V43): accepts only `QUOTED`; it moves held to free or expired. It has no held-to-redeemed path. A commit writer is new code.
- Function privileges (V41, V44): helper trigger functions are revoked from `PUBLIC` and `storecore_runtime` and owned or executed by `storecore_migrator`. A new SECURITY DEFINER function is not private by default: `EXECUTE` is granted to `PUBLIC` unless revoked.
- Command tables (V41/V47): `loyalty_command_bindings` and `loyalty_command_receipts` are the shared USER/CUSTOMER/SYSTEM command authority. The live `ck_loyalty_command_authority` admits six rows, including `SYSTEM/MATERIALIZE_EXPIRY/WALLET` and `SYSTEM/EXPIRE_RESERVATION/RESERVATION`. The receipt outcome check has no `BLOCKED_CONFLICT`. This record does not reuse or modify these tables.
- Domain enum `LoyaltyReservationState` (`LoyaltyValues.kt`) maps one revision per state (`QUOTED` 0, `PAYMENT_PENDING` 1, `RECONCILIATION_REQUIRED` 2, `RELEASED` 1, `EXPIRED` 1, `COMMITTED` null). A single per-state revision cannot describe `RELEASED` reached from both `QUOTED` and `PAYMENT_PENDING`. Domain `acceptsAuthority` in `LoyaltyReservation.kt` treats `RECONCILIATION_REQUIRED` as commitable and releasable; SQL does not allow that transition. E1 must align the domain with SQL.
- Reconciliation enums exist in code (`LoyaltyReconciliationKind`, `LoyaltyReconciliationState`, `LoyaltyReconciliationEffect`, `LoyaltyReconciliationOperation`, `LoyaltyReleaseReason`) but no SQL table exists for them.
- Migration head: V47. The next forward migration is V48.

Not verified in this record (must be closed in E1 before the corresponding writer):

- Persisted transition names for `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD` in the commercial table. Only the reversal case table is confirmed above.
- Where loyalty wallets are created at runtime (Kotlin path, not migrations). The contract assumes wallet absence is retryable (see rule 2b).

## Closed domain types (proposed)

All finite values are Kotlin `enum class` or `sealed interface`. The wire/SQL value is translated once at the boundary. Unknown input maps to an `UNKNOWN` case of the wire-level type; `UNKNOWN` is non-actionable and never mutates state.

- `AccreditationEvidence`: immutable fields only (`evidenceId BIGINT`, `orderId`, `attemptId`, `paymentId` via attempt, `providerOrderId`, `confirmedMinor`, `confirmedCurrency`, `appliedAt`). No mutable status.
- `ClassifierEffect` (wire input): the classifier effects, plus `UNKNOWN`. An `UNKNOWN` effect yields `HOLD` in evaluation.
- `AccreditationDecision` (non-persisted evaluation result): `CREDIT`, `NO_EFFECT`, `HOLD`, `BLOCKED`, `BLOCKED_CONFLICT`. Only `CREDIT`, `NO_EFFECT` and `BLOCKED_CONFLICT` produce persisted rows; `HOLD` and `BLOCKED` never do.
- `AccreditationOutcome` (persisted, closed): `CREDITED_WITH_RESERVATION`, `CREDITED_WITHOUT_RESERVATION`, `NO_EFFECT_ZERO_POINTS`, `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, `BLOCKED_CONFLICT`. Only these five are persisted.
- `ReservationTransition`: a closed table of `(from, to) -> revision`. No state carries its own revision.

## Authority matrix

An effect is authorized only by the joined immutable evidence below. The matrix defines what a credit or commit requires; the precedence section defines what happens when a requirement fails.

| Input | Required for credit or commit | Failing condition |
| --- | --- | --- |
| Accredited evidence | `mp_order_commercial_applications` row with `transition = 'PAYMENT_ACCREDITED'`, id = `evidenceId` | Not that transition |
| Unpaid coexistence | No `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` row for the same order | Any unpaid row for the order exists |
| Reversal | No `mp_order_reversal_cases` row whose `attempt_id` belongs to the order (join through `mp_checkout_attempts.order_id`) | Any reversal case exists, at any `review_status` |
| Currency | `confirmed_currency = 'ARS'` | Any other currency |
| Amount | `confirmed_amount * 100 = snapshot.total_minor` exactly | Any difference, including rounding |
| Attempt and payment | `mp_checkout_attempts` row has `order_id` and `payment_id` equal to the snapshot | Mismatch |
| Order status | `orders.status = 'PAID'` for a credit; `PAID_STOCK_REVIEW` only for the hold | Handled by precedence rules 1 and 3, not here |
| Snapshot | `loyalty_order_snapshots` row for the order with the same `payment_id` | Missing snapshot (persisted, rule 2a) |
| Wallet | `loyalty_wallets.customer_id = orders.customer_id`, for both reservation and non-reservation earning | Missing wallet (retryable, rule 2b); customer mismatch (persisted, rule 2a) |
| Binding | `loyalty_checkout_bindings` present iff `snapshot.reservation_id IS NOT NULL`, same order and payment | Binding without reservation, or the reverse |
| Earned points (AVAILABLE snapshots only) | `earned_points = floor(snapshot.final_earning_minor / 100000)` | Any difference |
| `payments.status` | Not used as authority | Never admits or blocks an effect on its own |

## Precedence and outcome matrix

Rules are evaluated in order; the first match decides. The evaluation locks the order row (`SELECT ... FOR UPDATE`) so it serializes with the worker's status writes.

0. Stored outcome already exists for the evidence row: same request hash → return the stored outcome (no write); different hash → `BLOCKED` (not persisted). Checked first, so replay never re-evaluates or re-persists, including after a later reversal case.
1. Order status `PAID_STOCK_REVIEW` and no failing requirement in the authority matrix → `HOLD` (not persisted). Reservation, if any, stays `PAYMENT_PENDING`. A stock-review order with any failing requirement goes to rule 2 and is persisted as a conflict; the stock-review hold never masks a real mismatch.
2a. Any failing fact → `BLOCKED_CONFLICT` (persisted): unpaid coexistence, reversal case, currency, amount, attempt or payment mismatch, binding mismatch, earned-points mismatch on an AVAILABLE snapshot, missing snapshot, or wallet customer mismatch. A persisted conflict is terminal for that evidence row and needs a reconciliation cut to clear.
2b. Missing wallet row (and no 2a failure) → `BLOCKED` (not persisted). Nothing is written; the next run re-evaluates. A wallet that never appears is reported by reconciliation, not by a row here.
3. Order status not `PAID` and not `PAID_STOCK_REVIEW` (for example `CANCELLED` or `PENDING_PAYMENT`) → `BLOCKED_CONFLICT` (persisted).
4. Snapshot `UNAVAILABLE` (no binding possible, per V44) → `NO_EFFECT_UNAVAILABLE_SNAPSHOT` (persisted). A reversal on an `UNAVAILABLE` order is caught by rule 2a first, so its row carries the snapshot total with null earnings.
5. Order status `PAID` and a reservation exists (AVAILABLE snapshot):
   - reservation `PAYMENT_PENDING` → commit in the same transaction as the outcome: `CREDITED_WITH_RESERVATION` if `earned_points >= 1`, or `NO_EFFECT_ZERO_POINTS` if `earned_points = 0`. Commit `PAYMENT_PENDING -> COMMITTED` (revision 2) in both cases; redemption was paid.
   - reservation `COMMITTED` with no stored outcome for this evidence → `BLOCKED_CONFLICT` (persisted). Stored outcomes are handled by rule 0.
   - reservation `QUOTED`, `EXPIRED`, `RELEASED` or `RECONCILIATION_REQUIRED` → `BLOCKED_CONFLICT` (persisted). No commit, no release.
6. Order status `PAID` and no reservation: `CREDITED_WITHOUT_RESERVATION` if `earned_points >= 1`, or `NO_EFFECT_ZERO_POINTS` if `earned_points = 0` (persisted). No reservation change.

No row is ever written for `HOLD` or for a non-persisted `BLOCKED`. A held evaluation changes nothing, so repeated runs are idempotent by construction.

An `UNKNOWN` classifier effect, or evidence that matches no case above, evaluates to `HOLD` without a persisted row. It never commits, credits or releases. This is the fail-closed default.

Post-credit events are not handled by these rules. Once a `CREDITED_*` row exists, a later unpaid row, reversal case or refund is not reflected in E1 (rule 0 returns the stored outcome). This is why E1 has an activation gate (see below).

## Persistence design (E1)

Accreditation does not reuse `loyalty_command_bindings` or `loyalty_command_receipts`. It uses a dedicated append-only table:

- `loyalty_accreditation_outcomes`:
  - `evidence_id BIGINT PRIMARY KEY REFERENCES mp_order_commercial_applications(id)`: one terminal outcome per accredited evidence row. At most one such row per order by `ux_mp_order_accredited_once`.
  - `principal TEXT NOT NULL CHECK (principal = 'SYSTEM')`: the only principal this table records.
  - `outcome` (closed CHECK over the five persisted values), `recorded_at`, `request_hash CHAR(64)`.
  - `order_id BIGINT NOT NULL`, `confirmed_minor BIGINT NOT NULL`, `applied_at` (second-truncated) `NOT NULL`: always known from the accredited evidence row.
  - `total_minor BIGINT` is nullable: it comes from the snapshot, so it is `NULL` only when no snapshot exists (rule 2a missing snapshot).
  - `wallet_id BIGINT` and `payment_id BIGINT`: `NOT NULL` for `CREDITED_*` and `NO_EFFECT_*`; nullable only for `BLOCKED_CONFLICT`, where the failing requirement may be the wallet or payment itself.
  - `reservation_id UUID` (nullable): `NOT NULL` for `CREDITED_WITH_RESERVATION`; `NULL` for `CREDITED_WITHOUT_RESERVATION` and `NO_EFFECT_UNAVAILABLE_SNAPSHOT`; either for `NO_EFFECT_ZERO_POINTS` and `BLOCKED_CONFLICT`, according to whether a reservation was committed or found.
  - `final_earning_minor BIGINT` and `earned_points BIGINT` (nullable): `NULL` for `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, and for `BLOCKED_CONFLICT` when the snapshot is missing or `UNAVAILABLE`. Non-null for every other outcome. For AVAILABLE outcomes, `earned_points = final_earning_minor / 100000` (integer division). `CREDITED_*` requires `earned_points >= 1`; `NO_EFFECT_ZERO_POINTS` requires `earned_points = 0`.
  - immutable: update, delete and truncate triggers reject, as the V44 evidence tables do.
- One evaluation is one transaction. The projector locks the order row and the reservation row, computes the decision, and writes every row the decision needs: the reservation commit, the partition movement, the source application, the ledger rows, the lots and the outcome row. Any failure rolls back all of them, including the outcome row, so the next run re-evaluates from scratch. A rollback can never leave a commit without its outcome.
- Source application and lots are written only for `CREDITED_*` outcomes, in that same transaction.
- `loyalty_source_applications.id` and `source_id` are derived from the evidence row (see Replay identity).

## Acceptance clock

- `accepted_at` for a lot and source application is `date_trunc('second', mp_order_commercial_applications.applied_at)`. It is taken from immutable evidence, not the projector's wall clock, so replay is deterministic.
- `expires_at = accepted_at + interval '31536000 seconds'` exactly, matching the V41 check.
- A `PAYMENT_PENDING` reservation is not subject to the 900-second quote expiry (`QUOTED` only). It stays held until a commit or an explicit reconciliation. No scheduler is added.

## Terminal reservation revisions and forward-only V48 scope

The revision is determined by the transition, not by the state alone:

- `QUOTED` = 0.
- `QUOTED -> PAYMENT_PENDING` = 1 (existing).
- `QUOTED -> RELEASED` = 1 and `QUOTED -> EXPIRED` = 1 (existing).
- `PAYMENT_PENDING -> COMMITTED` = 2 (new, E1).
- `PAYMENT_PENDING -> RELEASED` = 2 (new, E1b only).
- `PAYMENT_PENDING -> RECONCILIATION_REQUIRED` = 2 (existing).

V48 changes, in one forward migration, and nothing else:

1. Replace `loyalty_protect_reservation_state`, keeping every existing arm and adding `PAYMENT_PENDING -> COMMITTED` at revision 2. `PAYMENT_PENDING -> RELEASED` is E1b.
2. Replace the named `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d` checks, keeping every existing pair and adding `COMMITTED` at revision 2 from `PAYMENT_PENDING`.
3. Replace `loyalty_check_binding_state` so that `COMMITTED` keeps the binding: the binding must exist iff the state is in `{PAYMENT_PENDING, RECONCILIATION_REQUIRED, COMMITTED}`. The quote-TTL and binding-history checks are unchanged.
4. Replace `loyalty_check_order_evidence` so that the reservation-linked state set is `{PAYMENT_PENDING, RECONCILIATION_REQUIRED, COMMITTED}`. Every other check in that function is unchanged.
5. Replace `loyalty_assert_lot_closure`: `held` keeps `{QUOTED, PAYMENT_PENDING, RECONCILIATION_REQUIRED}`; add `committed` as the sum of allocations of `COMMITTED` reservations; require `redeemed = committed` and `free = issued - reversed - expired - held - committed`.
6. Create `loyalty_accreditation_outcomes` with its triggers, checks and grants: `REVOKE ALL ... FROM PUBLIC, storecore_runtime` and `GRANT SELECT ... TO storecore_runtime`, following the V44 evidence-table pattern.
7. Create the projector function owned by `storecore_migrator`, declared `SECURITY DEFINER` with a pinned `search_path` (the V41 pattern). It is revoked from `PUBLIC` and `storecore_runtime`, and no role receives `EXECUTE` in E1. Only the activation cut grants it, to the recovery invoker, after E2 exists.
8. Do not modify `loyalty_command_bindings`, `loyalty_command_receipts`, `ck_loyalty_command_authority` or `ck_loyalty_command_aggregate`.

Completeness gate: before V48 is written, E1 must run a repository search for every occurrence of `PAYMENT_PENDING` in migrations V41 through V48 and record, in the E1 evidence file, that each occurrence is either unchanged by design or replaced by V48. An unlisted occurrence blocks the PR.

`RECONCILIATION_REQUIRED -> *` remains rejected.

## SYSTEM replay identity

- Principal: `SYSTEM`, with no customer session. It is recorded only through the outcome table (`principal = 'SYSTEM'`); no command-binding row is written.
- Namespace: `storecore.loyalty.accreditation.v1`. The UUID literal derived from that name is pinned as a constant in E1 with a golden test.
- Source application id: `UUIDv5(namespace, "accreditation:" || evidence_id)`.
- `source_id = 'accreditation:' || evidence_id`, `source_type = 'PAYMENT_ACCREDITATION'`. V41 uniques `(source_type, source_id, policy_version)` and `id` both guard duplicates.
- Request hash: SHA-256 over the UTF-8 string `v1|` followed by fields separated by `|`, in fixed order: `evidence_id`, `order_id`, `customer_id`, `wallet_id`, `payment_id`, `reservation_id`, `final_earning_minor`, `earned_points`, `total_minor`, `confirmed_minor`, `confirmed_currency`, `applied_at` (truncated, ISO-8601 UTC), `policy_version`. Any null field is encoded as the single character `-`. The `v1|` prefix, field order, null token and format are pinned by a golden test.
- Exact replay (same evidence, same hash) returns the stored outcome. A different hash for an existing `evidence_id` writes nothing and returns `BLOCKED`; it does not overwrite and does not insert a second row.

## Required RED proofs (before writers)

1. Payment commit followed by projector interruption: accredited row remains; no outcome, no commit, no source application; a recovery run produces exactly one outcome and one source application set.
2. Duplicate projection: two runs produce one outcome row, one source application, one lot set.
3. Exactly-once per order: a second `PAYMENT_ACCREDITED` row for the same order is rejected by `ux_mp_order_accredited_once`.
4. Inconsistent identity, amount, currency, wallet customer or `earned_points`: each yields `BLOCKED_CONFLICT` (persisted), no effect.
5. Zero points with reservation: `NO_EFFECT_ZERO_POINTS`, no source application, reservation `PAYMENT_PENDING -> COMMITTED` at revision 2 and the outcome row in the same transaction, binding still present, and the deferred triggers accept the commit.
6. Stock review: `PAID_STOCK_REVIEW` accreditation with clean facts yields `HOLD`; no row is written; reservation stays `PAYMENT_PENDING` at revision 1; repeated runs unchanged. The same order with any failing fact (for example a reversal case) yields `BLOCKED_CONFLICT` (persisted), never `HOLD`.
7. Unknown or unmatched evidence: `HOLD`, no row, no state change. An `UNKNOWN` classifier effect is covered the same way.
8. Unpaid row coexisting with an accredited row for one order: `BLOCKED_CONFLICT`, no commit, no credit.
9. Reversal case present before evaluation (joined through `attempt_id`, at any `review_status`): `BLOCKED_CONFLICT`, no commit, no credit.
10. Accredited while reservation is `RECONCILIATION_REQUIRED`, `QUOTED`, `EXPIRED` or `RELEASED`: `BLOCKED_CONFLICT`, no state change.
11. Unavailable snapshot without binding and order `PAID`: `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, no reservation change, nullable earning fields accepted.
12. Unavailable snapshot with a binding row: `BLOCKED_CONFLICT`.
13. Credit without reservation: one `PAYMENT_ACCREDITATION` EARN source application, lots issued, no reservation row change.
14. Immutability: updates, deletes and truncates on outcome, source, ledger and lot rows are rejected by triggers.
15. Acceptance clock: `accepted_at` equals truncated `applied_at`; `expires_at` equals `accepted_at + 31536000 seconds`.
16. Commit lot closure: after `COMMITTED`, `loyalty_assert_lot_closure` accepts exact `redeemed = committed` and `free` equality, and rejects any mismatch.
17. Command tables unchanged: a migration test asserts `ck_loyalty_command_authority` and `ck_loyalty_command_aggregate` are byte-identical before and after V48.
18. Replay golden test: the UUIDv5 namespace literal and the canonical hash encoding (`v1|` prefix, `-` null token, field order) match pinned fixtures.
19. Replay with changed hash: `BLOCKED`, no write, no second row. Replay of a stored `CREDITED_*` outcome after a later reversal case returns the stored outcome with no new write (rule 0 before rule 2a).
20. Missing wallet row: `BLOCKED` (not persisted), no row, no state change; a subsequent run after the wallet exists evaluates normally.
21. Nullability: `total_minor` is null only when the snapshot is missing; `final_earning_minor` and `earned_points` are null only for `NO_EFFECT_UNAVAILABLE_SNAPSHOT` and for `BLOCKED_CONFLICT` with a missing or `UNAVAILABLE` snapshot; non-null otherwise. Every other combination is rejected by the table checks.
22. Order status not PAID or stock review (for example `CANCELLED`) with an unavailable snapshot: `BLOCKED_CONFLICT`, not `NO_EFFECT_UNAVAILABLE_SNAPSHOT`.
23. Privileges: `PUBLIC` and `storecore_runtime` have no `EXECUTE` on the projector function; `storecore_runtime` has no INSERT, UPDATE, DELETE or TRUNCATE on `loyalty_accreditation_outcomes` and can SELECT it.

## Activation gate

E1 may merge only as non-operative code: no invocation path, no scheduler, no call from checkout, webhook or any runtime route, and no `EXECUTE` grant on the projector. Activation (any production invocation) is blocked until all of the following exist and are reviewed:

- E2 compensation: a refund, chargeback, fraud or unpaid row, or a reversal case, that arrives after a stored `CREDITED_*` outcome revokes or holds the earned points and reverses or holds any committed redemption, with its own immutable outcome.
- Privilege posture verified in migration tests (RED proofs 6 and 23): `storecore_runtime` has no direct DML on `loyalty_accreditation_outcomes`, accreditation writes to `loyalty_source_applications`, `loyalty_ledger` and `loyalty_lots` happen only through the reviewed projector function, and the activation cut is the only place that grants its `EXECUTE`.
- The worker accreditation predicate: `MpOrderApplicationWorker` must not accredit an order that is already `CANCELLED`, or must record the conflict, so that an accredited row cannot follow a cancellation silently.
- The user's decision on unpaid release (E1b).

## Open decisions for dual review and user

- Unpaid release (E1b, blocked): the contract does not implement `RELEASED_UNPAID`. The open question is what happens if a provider accreditation arrives after an unpaid terminal and points were already freed. This record proposes `BLOCKED_CONFLICT` with no automatic credit and no automatic re-hold. The alternative of crediting points after release is not chosen here. This is a product and money policy decision for the user before E1b.
- Post-credit reversal and cancellation (E2, activation gate): the design for revoking earned points and reversing committed redemption after a refund, chargeback, fraud or later unpaid row is not decided here. It is required before any activation.
- Dismissed reversal cases: any reversal case blocks, at any `review_status`, including `REJECTED` or `RESOLVED`. This is the fail-closed choice. A dismissed review does not unblock a persisted conflict; clearing it needs the reconciliation cut. The user must confirm this policy.
- Pre-loyalty paid orders without a snapshot: rule 2a persists `BLOCKED_CONFLICT` for a missing snapshot. If legacy paid orders exist without snapshots, they would all be recorded as conflicts. The user must confirm whether that is acceptable or whether they need a separate no-effect outcome.
- Accreditation writer residual (outside E0): `MpOrderApplicationWorker` accredits without an order-status predicate, so a `PAYMENT_ACCREDITED` row can follow a `CANCELLED` order. E0 handles that as `BLOCKED_CONFLICT` (rule 3). Fixing the worker is a separate change, and it is part of the activation gate.
- Stock-review hold: E0 holds rather than credits `PAID_STOCK_REVIEW`. A held reservation has no automatic resolution path until a reconciliation cut exists. Reviews must confirm this is acceptable for E1.
- Accredited while `RECONCILIATION_REQUIRED`: `BLOCKED_CONFLICT`, no state change. Resolution is deferred to a reconciliation cut.
- Reversal race: the projector locks the order row, but `reverse` does not lock it. A reversal committed after a credit is the post-credit case (E2). A reversal committed during evaluation is ordered by the transaction and seen on the next run, not in the same one.

## Non-goals

- No provider activation, webhook change, redirect change, or new Mercado Pago call.
- No automatic scheduler or background job; recovery is an explicit invocation in a later cut.
- No DDL, writer, projector or invocation in this PR.
- No change to USER/CUSTOMER separation, no shared-tenant behavior, no fiscal or ARCA evidence.
- No post-credit reversal, refund, chargeback or fraud handling in E0 or E1. The pre-credit reversal check (rule 2a, RED proof 9) is in scope.
- No change to command authority tables.

## Next bounded actions

1. Dual-review this contract on the exact head and resolve the open decisions.
2. Close the "not verified" items in an E1 evidence file before the V48 migration is written, and run the completeness search for `PAYMENT_PENDING`.
3. Implement E1 (V48 forward migration, aligned Kotlin transition table, outcome table, RED proofs above) as non-operative code in a separate PR.
4. Obtain the user's decisions on unpaid release (E1b), post-credit compensation (E2), dismissed reversal cases, and pre-loyalty orders without a snapshot before any activation is scoped.
