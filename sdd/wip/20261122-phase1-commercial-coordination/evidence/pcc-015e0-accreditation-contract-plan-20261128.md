# PCC-015E0 accreditation contract and RED plan — 2026-11-28

## Status, scope and evidence boundary

This record is the contract-first cut for PCC-015E. It is documentation only: no production code, migration, writer, projector, scheduler or provider activation. PCC-015E remains `pending` and PCC-015D remains `in_progress` until this contract is reviewed, merged and the implementation cuts E1 onward are merged.

The contract is required by the PCC-015D3 closeout (`pcc-015d3-hosted-closeout-20261128.md`), which states that the existing V44 state and closure rules stop before committed or bound-released terminal reservations, and that V41 source and ledger rows require positive points. This record closes those gaps on paper before any writer is added.

## Verified current state (read from master `580a95a`)

- Accreditation source: `mp_order_commercial_applications` (V4) records immutable `transition`, `confirmed_amount NUMERIC(14,2)`, `confirmed_currency CHAR(3)`, `applied_at TIMESTAMPTZ DEFAULT now()`, `order_id`, `attempt_id`, `provider_order_id`. It has no `payment_id`; the payment is reached through `mp_checkout_attempts.payment_id`. Partial unique index `ux_mp_order_accredited_once` allows at most one `PAYMENT_ACCREDITED` row per order.
- Accreditation writer (`MpOrderApplicationWorker.kt`): when the order is `PAID_STOCK_REVIEW` (stock not consumed), the worker still inserts the `PAYMENT_ACCREDITED` row and opens a `PAID_WITHOUT_STOCK` incident, but skips `emitVerified`. A `PAYMENT_ACCREDITED` row therefore does not by itself imply a stock-clean paid order.
- Unpaid terminal writer (`MpOrderApplicationWorker.terminateUnpaid`): on classifier effect `REJECT` or `CANCEL`, it sets the payment to `REJECTED` or `CANCELLED` only if it is `PENDING`, sets the order to `CANCELLED` only if `PENDING_PAYMENT`, and inserts an immutable commercial row with `transition = 'PAYMENT_REJECTED'` or `'PAYMENT_CANCELLED'`, `ON CONFLICT (provider_order_id, transition) DO NOTHING`, then emits a verified event. Because the `PAYMENT_ACCREDITED` guard is per order and this unpaid guard is per provider order and transition, an order can, in principle, hold both an accredited row and an unpaid row. The projector must treat that as a conflict.
- Classifier (`MpOrderCommercialPolicy.classify`): `failed` maps to `REJECT`, `canceled`/`cancelled` to `CANCEL`, `processed + accredited + paid matches expected` to `ACCREDIT`, and `processed + accredited` with a mismatched amount to `UNKNOWN`. It also emits `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD`. The persisted transition names for those are not audited in this record and are out of scope (see Non-goals).
- `payments.status` (`PaymentStatus`: `PENDING|APPROVED|REJECTED|CANCELLED|REFUNDED|CHARGED_BACK|UNKNOWN`) is mutable after the loyalty freeze. It is not earning or release authority. `UNKNOWN` exists only as a Kotlin fallback; the SQL check has no `UNKNOWN`.
- Readers of `PAYMENT_ACCREDITED` outside loyalty: `JdbcCartService`, `JdbcFulfillmentEvidence`, `JdbcOrderProjection`, `JdbcOverviewRepository`, `JdbcStoreCoreCreatedOrderReportRepository`. No loyalty Kotlin file reads it yet.
- Loyalty ledger (V41): `loyalty_source_applications.source_type IN ('PAYMENT_ACCREDITATION','ADMIN_ADJUSTMENT','EXPIRY')`, `CHECK(points > 0)`, `UNIQUE(source_type, source_id, policy_version)`, `UNIQUE(id, wallet_id, points)`. The ledger movement `EARN` must pair with `source_type = 'PAYMENT_ACCREDITATION'` (trigger in V41/V43). `loyalty_ledger` has `UNIQUE(source_application_id)`. `loyalty_lots.expires_at` must equal `accepted_at + interval '31536000 seconds'` exactly, with `accepted_at` truncated to the second.
- Earning rule: `LoyaltyPolicyV1.earn(finalEarning) = finalEarning / 100_000` (ARS minor units, one point per 1000 ARS, integer floor; `LoyaltyPoints.of` accepts zero). Any final earning below 1000 ARS yields zero points, which cannot be stored as a source application.
- Order snapshot (`loyalty_order_snapshots`, V44): `availability` is `AVAILABLE` or `UNAVAILABLE`. An `UNAVAILABLE` row forces `reservation_id IS NULL`, `quote_hash IS NULL`, `discount_minor = 0` and `final_earning_minor IS NULL`. An `AVAILABLE` row requires `final_earning_minor >= 0`. A reservation can only exist on an `AVAILABLE` snapshot. Closure already requires `orders.total * 100 = payments.amount * 100 = total_minor`.
- Wallet match: V44 enforces that the order customer owns the reservation wallet only when a reservation exists. Earning without a reservation has no such check in SQL today.
- Checkout binding (`loyalty_checkout_bindings`, V44): one row per reservation, order and payment; present iff the snapshot has a reservation.
- Reservation states: V42 limited `loyalty_reservation_states.state` to `QUOTED|RELEASED|EXPIRED`. V44 dropped the V42 state checks by discovery and added named checks `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d`, adding `PAYMENT_PENDING` (rev 1) and `RECONCILIATION_REQUIRED` (rev 2, only from `PAYMENT_PENDING`). `loyalty_protect_reservation_state` (V44) permits only `QUOTED -> {RELEASED, EXPIRED, PAYMENT_PENDING}` and `PAYMENT_PENDING -> RECONCILIATION_REQUIRED`. V45 writes `QUOTED -> PAYMENT_PENDING` at bind. `COMMITTED` does not exist in SQL. `PAYMENT_PENDING -> RELEASED`, `PAYMENT_PENDING -> COMMITTED` and any leave from `RECONCILIATION_REQUIRED` are rejected today.
- Lot closure (`loyalty_assert_lot_closure`, V44): counts held allocations only for `QUOTED`, `PAYMENT_PENDING` and `RECONCILIATION_REQUIRED`, and requires `redeemed = 0`. Commit therefore cannot be written without changing this function in the same forward migration.
- Finish function (`loyalty_finish_reservation`, V43): accepts only `QUOTED`; it moves held to free or expired. It has no held-to-redeemed path. A commit writer is new code, not a reuse.
- Domain enum `LoyaltyReservationState` (`LoyaltyValues.kt`) maps one revision per state: `QUOTED` 0, `PAYMENT_PENDING` 1, `RECONCILIATION_REQUIRED` 2, `RELEASED` 1, `EXPIRED` 1, `COMMITTED` null. A single per-state revision cannot describe `RELEASED` reached from both `QUOTED` and `PAYMENT_PENDING`. Domain `acceptsAuthority` in `LoyaltyReservation.kt` treats `RECONCILIATION_REQUIRED` as commitable and releasable; SQL does not allow that transition. E1 must align the domain with SQL.
- Command authority: `loyalty_command_bindings` (V41) admits principal `SYSTEM` only with operation `MATERIALIZE_EXPIRY`. `ck_loyalty_command_authority` (V47) has no accreditation operation. The existing system actor id is `1` (V43). Receipts constrain `outcome` (V41).
- Reconciliation enums exist in code (`LoyaltyReconciliationKind`, `LoyaltyReconciliationState`, `LoyaltyReconciliationEffect`, `LoyaltyReconciliationOperation`, `LoyaltyReleaseReason`) but no SQL table exists for them.
- Migration head: V47. The next forward migration is V48.

Not verified in this record (must be closed in E1 before the corresponding writer):

- Persisted transition names for `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD`.
- Whether `loyalty_protect_partition` (V41) admits a held-to-redeemed partition movement without changing invariants.
- Whether `PAID_STOCK_REVIEW` should ever be credited automatically (decided below as hold; confirm in review).

## Closed domain types (proposed)

All finite values are Kotlin `enum class` or `sealed interface`. The wire/SQL value is translated once at the boundary; unknown input maps to an `UNKNOWN` case that is never actionable.

- `AccreditationSource`: immutable fields only (`applicationId`, `orderId`, `paymentId` via attempt, `attemptId`, `confirmedMinor`, `confirmedCurrency`, `appliedAt`). No mutable status.
- `UnpaidTerminalSource`: `PAYMENT_REJECTED | PAYMENT_CANCELLED` commercial rows only.
- `AccreditationProjectionOutcome`: `CREDITED_WITH_RESERVATION`, `CREDITED_WITHOUT_RESERVATION`, `NO_EFFECT_ZERO_POINTS`, `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, `HOLD_RETAINED_STOCK_REVIEW`, `HOLD_RETAINED_UNKNOWN`, `RELEASED_UNPAID`, `RECONCILIATION_REQUIRED`, `BLOCKED_CONFLICT`, `UNKNOWN`.
- `ReservationTransition`: a closed table of `(from, to) -> revision`. No state carries its own revision.
- `AccreditationPrincipal`: `SYSTEM` only. No customer session and no USER/CUSTOMER realm crossing.

## Authority matrix

An earning or reservation effect is authorized only by the joined immutable evidence below. Any mismatch becomes `BLOCKED_CONFLICT`.

| Input | Required | Failing condition |
| --- | --- | --- |
| Accredited row | `mp_order_commercial_applications` with `transition = 'PAYMENT_ACCREDITED'`, at most one per order | More than one, or a different transition |
| Unpaid row | `transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED')` for the same order | Present together with an accredited row for the same order |
| Currency | `confirmed_currency = 'ARS'` | Any other currency |
| Amount | `confirmed_amount * 100 = snapshot.total_minor` exactly | Any difference, including rounding |
| Attempt and payment | `mp_checkout_attempts` row for the accredited row has `order_id` and `payment_id` equal to the snapshot | Mismatch |
| Order status | `orders.status = 'PAID'` for automatic credit | `PAID_STOCK_REVIEW` routes to a hold (see outcomes) |
| Snapshot | `loyalty_order_snapshots` row for the order with the same `payment_id` | Missing snapshot |
| Wallet | `loyalty_wallets.customer_id = orders.customer_id`, for both reservation and non-reservation earning | Missing wallet or customer mismatch |
| Binding | `loyalty_checkout_bindings` present iff `snapshot.reservation_id IS NOT NULL`, same order and payment | Binding without reservation, or the reverse |
| `payments.status` | Not used as authority | Never admits or blocks an effect on its own |

## Outcome matrix

| Evidence | Outcome | Effect |
| --- | --- | --- |
| Accredited, order `PAID`, snapshot `AVAILABLE`, earning points >= 1, reservation present, reservation `PAYMENT_PENDING` | `CREDITED_WITH_RESERVATION` | Reservation `PAYMENT_PENDING -> COMMITTED` (revision 2); held allocations move to redeemed; EARN source application and lots issued |
| Accredited, order `PAID`, snapshot `AVAILABLE`, earning points >= 1, no reservation | `CREDITED_WITHOUT_RESERVATION` | EARN source application and lots issued; no reservation change |
| Accredited, order `PAID`, snapshot `AVAILABLE`, earning points = 0 | `NO_EFFECT_ZERO_POINTS` | Reservation (if any) still commits because redemption was paid; no source application (`points > 0` is a schema rule); immutable outcome row records zero |
| Accredited, snapshot `UNAVAILABLE` | `NO_EFFECT_UNAVAILABLE_SNAPSHOT` | No guessed earning. A reservation cannot exist with an `UNAVAILABLE` snapshot (V44); if a binding is found, `BLOCKED_CONFLICT` |
| Accredited, order `PAID_STOCK_REVIEW` | `HOLD_RETAINED_STOCK_REVIEW` | No credit, no commit, no release. Reservation stays `PAYMENT_PENDING`. Held until the open `PAID_WITHOUT_STOCK` incident is resolved by an explicit reconciliation cut |
| Accredited, reservation already `RECONCILIATION_REQUIRED` | `BLOCKED_CONFLICT` | No commit, no release, no credit. Recorded immutably. Resolution is an explicit reconciliation cut (open decision) |
| Unpaid row (`PAYMENT_REJECTED` or `PAYMENT_CANCELLED`), no accredited row, reservation `PAYMENT_PENDING` | `RELEASED_UNPAID` | Reservation `PAYMENT_PENDING -> RELEASED` (revision 2); held allocations return to free |
| Unpaid row and accredited row for the same order | `BLOCKED_CONFLICT` | No effect either way |
| Neither accredited nor unpaid row, or unknown classifier effect | `HOLD_RETAINED_UNKNOWN` | Reservation remains `PAYMENT_PENDING`; no release and no expiry by the 900-second quote clock |
| Accredited after `RELEASED_UNPAID` | `BLOCKED_CONFLICT` | No automatic credit and no state change; immutable record for operator recheck |
| Binding, snapshot, wallet or commercial-row identities disagree | `BLOCKED_CONFLICT` | No effect |

Each outcome is written once as an immutable projection outcome row per order. Replays return the stored outcome and never re-derive it.

## Acceptance clock

- `accepted_at` for a lot and source application is `date_trunc('second', mp_order_commercial_applications.applied_at)`. It is taken from immutable evidence, not the projector's wall clock, so replay is deterministic.
- `expires_at = accepted_at + interval '31536000 seconds'` exactly, matching the V41 check. Calendar-day arithmetic is not used.
- Once `PAYMENT_PENDING`, the reservation is no longer subject to the 900-second quote expiry (`QUOTED` only). It stays held until accreditation, proven unpaid release, or explicit reconciliation. No scheduler is added.

## Terminal reservation revisions and forward-only V48 scope

The revision is determined by the transition, not by the state alone:

- `QUOTED` = 0.
- `QUOTED -> PAYMENT_PENDING` = 1 (existing).
- `QUOTED -> RELEASED` = 1 and `QUOTED -> EXPIRED` = 1 (existing).
- `PAYMENT_PENDING -> COMMITTED` = 2 (new).
- `PAYMENT_PENDING -> RELEASED` = 2 (new).
- `PAYMENT_PENDING -> RECONCILIATION_REQUIRED` = 2 (existing).

V48 must change, in one forward migration, all of the following. Partial changes are rejected by review:

1. `loyalty_reservation_states` and `loyalty_reservation_history` checks: drop the named `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d` and add replacements that admit the new transitions and revision 2 for `COMMITTED` and `RELEASED`.
2. `loyalty_protect_reservation_state` trigger: admit `PAYMENT_PENDING -> COMMITTED` and `PAYMENT_PENDING -> RELEASED` only.
3. `loyalty_assert_lot_closure`: count `COMMITTED` redeemed allocations and keep `held` for `QUOTED|PAYMENT_PENDING|RECONCILIATION_REQUIRED`. The `redeemed = 0` requirement must become an exact equality against committed allocations.
4. `ck_loyalty_command_authority`: admit principal `SYSTEM` with the new accreditation projection operation, and no other SYSTEM operation.
5. Accredited-but-reconciling is recorded immutably; no state change is admitted from `RECONCILIATION_REQUIRED`.

Reconciliation states `RECONCILIATION_REQUIRED -> *` remain rejected in V48.

## SYSTEM replay identity

- Principal: `SYSTEM` (existing actor id `1`), with no customer session.
- Named namespace: `storecore.loyalty.accreditation.v1`. The UUID literal derived from that name is pinned as a constant in E1 with a golden test.
- Projection key: `UUIDv5(namespace, "accreditation:" || order_id || ":" || application_id)`. This key identifies the order's accreditation projection. It is not reused for unpaid release.
- Source application id for an earning row is that UUID. `source_id` is pinned to `'accreditation:' || application_id`, and `source_type = 'PAYMENT_ACCREDITATION'`, so the V41 uniques `(source_type, source_id, policy_version)` and `id` both guard against duplicates.
- Request hash: SHA-256 over a canonical encoding of `(order_id, customer_id, wallet_id, payment_id, reservation_id or null, final_earning_minor, total_minor, applied_at truncated, policy_version)`.
- Exact replay returns the stored outcome. Same key with a different hash is `CONFLICT`. A second projection outcome for the same order is rejected by a unique constraint on the outcome table.

## Required RED proofs (before writers)

The following tests must exist and fail before the corresponding writer is added.

1. Payment commit followed by projector interruption: accredited row remains; projection absent; a recovery run produces exactly one outcome.
2. Duplicate projection: two runs produce one source application, one lot set, one outcome row.
3. Exactly-once per order: a second `PAYMENT_ACCREDITED` row for the same order is rejected by `ux_mp_order_accredited_once`.
4. Inconsistent identity, amount, currency or wallet: each yields `BLOCKED_CONFLICT` with no effect.
5. Zero points: `NO_EFFECT_ZERO_POINTS`, no source application, reservation commits when present.
6. Stock review: accredited row on `PAID_STOCK_REVIEW` yields `HOLD_RETAINED_STOCK_REVIEW`; reservation stays `PAYMENT_PENDING`; no credit.
7. Unknown outcome: reservation stays `PAYMENT_PENDING` at revision 1, unchanged after repeated runs.
8. Late valid accreditation after proven unpaid release: `BLOCKED_CONFLICT`, released reservation unchanged.
9. Proven unpaid terminal release: `PAYMENT_PENDING -> RELEASED` at revision 2, held partitions returned to free.
10. Unpaid row and accredited row coexisting for one order: `BLOCKED_CONFLICT`, no effect.
11. Accredited while reservation is `RECONCILIATION_REQUIRED`: `BLOCKED_CONFLICT`, no commit, no release.
12. Unavailable snapshot with a binding row: `BLOCKED_CONFLICT`, no guessed earning.
13. Immutable receipts: updates and deletes on outcome, source, ledger and lot rows are rejected by triggers.
14. Acceptance clock: `accepted_at` equals truncated `applied_at`; `expires_at` equals `accepted_at + 31536000 seconds`.
15. Commit lot closure: after `COMMITTED`, `loyalty_assert_lot_closure` accepts exact redeemed equality and rejects any residual held or redeemed mismatch.

## Open decisions for dual review

- Stock review: this record decides that `PAID_STOCK_REVIEW` accreditation holds rather than credits. Reviews must confirm that a held reservation with no resolution path is acceptable for E0 and that the reconciliation resolution is a later cut.
- Accredited while `RECONCILIATION_REQUIRED`: this record decides `BLOCKED_CONFLICT` with no state change. Resolution is deferred.
- Late accreditation after proven release: `BLOCKED_CONFLICT`, no automatic credit. The alternative (credit points without reservation effect) is not chosen here.
- Payment reversal, refund, chargeback and fraud after accreditation: out of scope for E0. The persisted transition names for those classifier effects are not audited here and must be enumerated before any reversal cut.
- Commit scope: V48 changes the lot-closure function and the reservation trigger together. Reviews must confirm the held-to-redeemed partition movement does not break `loyalty_protect_partition` invariants.

## Non-goals

- No provider activation, webhook change, redirect change, or new Mercado Pago call.
- No automatic scheduler or background job; recovery is an explicit invocation in a later cut.
- No DDL, writer, projector or invocation in this PR.
- No change to USER/CUSTOMER separation, no shared-tenant behavior, no fiscal or ARCA evidence.
- No refund, chargeback, fraud or reversal handling.

## Next bounded actions

1. Dual-review this contract (two independent real reviews on the exact head) and resolve the open decisions.
2. Close the three "not verified" items in an E1 evidence file before the V48 migration is written.
3. Implement E1 (V48 forward migration, aligned Kotlin transition table, command authority, lot-closure change) with the RED proofs above, in a separate PR.
