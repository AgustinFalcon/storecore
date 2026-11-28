# PCC-015E0 accreditation contract and RED plan — 2026-11-28

## Status, scope and evidence boundary

This record is the contract-first cut for PCC-015E. It is documentation only: no production code, migration, writer, projector, scheduler or provider activation. PCC-015E remains `pending` and PCC-015D remains `in_progress` until this contract passes dual review, is merged, and the implementation cuts E1 onward are merged.

The contract is required by the PCC-015D3 closeout (`pcc-015d3-hosted-closeout-20261128.md`), which states that the existing V44 state and closure rules stop before committed or bound-released terminal reservations, and that V41 source and ledger rows require positive points. This record closes those gaps on paper before any writer is added.

Scope split for the implementation:

- E1 (first implementation cut): accreditation projection for paid orders, commit of paid reservations, zero-point and unavailable no-effect, stock-review hold, conflict recording. Does not implement unpaid release.
- E1b (separate cut, blocked on a product decision): unpaid release. See Open decisions.

## Verified current state (read from master `580a95a`)

- Accreditation source: `mp_order_commercial_applications` (V4) records immutable `transition`, `confirmed_amount NUMERIC(14,2)`, `confirmed_currency CHAR(3)`, `applied_at TIMESTAMPTZ DEFAULT now()`, `order_id`, `attempt_id`, `provider_order_id`. It has no `payment_id`; the payment is reached through `mp_checkout_attempts.payment_id`. Partial unique index `ux_mp_order_accredited_once` allows at most one `PAYMENT_ACCREDITED` row per order. The row id is `BIGINT`.
- Accreditation writer (`MpOrderApplicationWorker.kt`): it sets the order to `PAID` or `PAID_STOCK_REVIEW` without an order-status predicate, inserts the `PAYMENT_ACCREDITED` row, and opens a `PAID_WITHOUT_STOCK` incident in the stock-review case. It skips `emitVerified` in that case. A `PAYMENT_ACCREDITED` row therefore does not by itself imply a stock-clean paid order. The missing order-status predicate on accreditation is a residual outside E0 (see Open decisions).
- Unpaid writer (`MpOrderApplicationWorker.terminateUnpaid`): on classifier effect `REJECT` or `CANCEL`, it sets the payment to `REJECTED` or `CANCELLED` only if `PENDING`, sets the order to `CANCELLED` only if `PENDING_PAYMENT`, and inserts a commercial row with `transition = 'PAYMENT_REJECTED'` or `'PAYMENT_CANCELLED'` using `ON CONFLICT (provider_order_id, transition) DO NOTHING`. It does not check for an accredited row. An order can hold both an accredited row and an unpaid row.
- Classifier (`MpOrderCommercialPolicy.classify`): `failed` maps to `REJECT`, `canceled`/`cancelled` to `CANCEL`, `processed + accredited + paid matches expected` to `ACCREDIT`, and `processed + accredited` with a mismatched amount to `UNKNOWN`. It also emits `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD`. Their persisted transition names are not audited here and are out of scope.
- `payments.status` (`PaymentStatus`: `PENDING|APPROVED|REJECTED|CANCELLED|REFUNDED|CHARGED_BACK|UNKNOWN`) is mutable after the loyalty freeze. It is not earning or release authority. `UNKNOWN` exists only as a Kotlin fallback; the SQL check has no `UNKNOWN`.
- Readers of `PAYMENT_ACCREDITED` outside loyalty: `JdbcCartService`, `JdbcFulfillmentEvidence`, `JdbcOrderProjection`, `JdbcOverviewRepository`, `JdbcStoreCoreCreatedOrderReportRepository`. No loyalty Kotlin file reads it yet.
- Loyalty ledger (V41): `loyalty_source_applications.source_type IN ('PAYMENT_ACCREDITATION','ADMIN_ADJUSTMENT','EXPIRY')`, `CHECK(points > 0)`, `UNIQUE(source_type, source_id, policy_version)`, `UNIQUE(id, wallet_id, points)`. The ledger movement `EARN` must pair with `source_type = 'PAYMENT_ACCREDITATION'`. `loyalty_ledger` has `UNIQUE(source_application_id)`. `loyalty_lots.expires_at` must equal `accepted_at + interval '31536000 seconds'` exactly, with `accepted_at` truncated to the second.
- Earning rule: `LoyaltyPolicyV1.earn(finalEarning) = finalEarning / 100_000` (ARS minor units, one point per 1000 ARS, integer floor; `LoyaltyPoints.of` accepts zero). Any final earning below 1000 ARS yields zero points, which cannot be stored as a source application.
- Order snapshot (`loyalty_order_snapshots`, V44): `availability` is `AVAILABLE` or `UNAVAILABLE`. An `UNAVAILABLE` row forces `reservation_id`, `quote_hash` and `final_earning_minor` to null and `discount_minor = 0`. An `AVAILABLE` row requires `final_earning_minor >= 0`. A reservation can only exist on an `AVAILABLE` snapshot with `discount_minor > 0`. Closure already requires `orders.total * 100 = payments.amount * 100 = total_minor`, and freezes `subtotal`, `shipping_cost`, `total`, `currency`, `customer_id` and payment amount, currency and order id.
- Wallet match: V44 enforces that the order customer owns the reservation wallet only when a reservation exists. `loyalty_wallets.customer_id` is `UNIQUE`. Earning without a reservation has no such check in SQL today.
- Checkout binding (`loyalty_checkout_bindings`, V44): one row per reservation, order and payment; present iff the snapshot has a reservation.
- Reservation states: V42 limited `loyalty_reservation_states.state` to `QUOTED|RELEASED|EXPIRED`. V44 dropped the V42 state checks by discovery and added named checks `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d`, adding `PAYMENT_PENDING` (rev 1) and `RECONCILIATION_REQUIRED` (rev 2, only from `PAYMENT_PENDING`). `loyalty_protect_reservation_state` (V44) admits exactly `QUOTED -> {RELEASED, EXPIRED, PAYMENT_PENDING}` and `PAYMENT_PENDING -> RECONCILIATION_REQUIRED`. V45 writes `QUOTED -> PAYMENT_PENDING` at bind. `COMMITTED` does not exist in SQL.
- Lot closure (`loyalty_assert_lot_closure`, V44): `held` counts allocations of reservations in `QUOTED|PAYMENT_PENDING|RECONCILIATION_REQUIRED`; the partition must satisfy `redeemed = 0` and `free = issued - reversed - expired - held`. Committing a reservation therefore changes both equalities.
- Finish function (`loyalty_finish_reservation`, V43): accepts only `QUOTED`; it moves held to free or expired. It has no held-to-redeemed path. A commit writer is new code.
- Command tables (V41/V47): `loyalty_command_bindings` and `loyalty_command_receipts` are the shared USER/CUSTOMER/SYSTEM command authority. The live `ck_loyalty_command_authority` admits six rows, including `SYSTEM/MATERIALIZE_EXPIRY/WALLET` and `SYSTEM/EXPIRE_RESERVATION/RESERVATION`. The receipt outcome check has no `BLOCKED_CONFLICT`. This record does not reuse or modify these tables.
- Domain enum `LoyaltyReservationState` (`LoyaltyValues.kt`) maps one revision per state (`QUOTED` 0, `PAYMENT_PENDING` 1, `RECONCILIATION_REQUIRED` 2, `RELEASED` 1, `EXPIRED` 1, `COMMITTED` null). A single per-state revision cannot describe `RELEASED` reached from both `QUOTED` and `PAYMENT_PENDING`. Domain `acceptsAuthority` in `LoyaltyReservation.kt` treats `RECONCILIATION_REQUIRED` as commitable and releasable; SQL does not allow that transition. E1 must align the domain with SQL.
- Reconciliation enums exist in code (`LoyaltyReconciliationKind`, `LoyaltyReconciliationState`, `LoyaltyReconciliationEffect`, `LoyaltyReconciliationOperation`, `LoyaltyReleaseReason`) but no SQL table exists for them.
- Migration head: V47. The next forward migration is V48.

Not verified in this record (must be closed in E1 before the corresponding writer):

- Persisted transition names for `REFUND_TOTAL`, `REFUND_PARTIAL`, `CHARGEBACK` and `FRAUD`.
- Whether `loyalty_protect_partition` (V41) admits a held-to-redeemed partition movement without changing invariants beyond the lot-closure equalities.

## Closed domain types (proposed)

All finite values are Kotlin `enum class` or `sealed interface`. The wire/SQL value is translated once at the boundary; unknown input maps to an `UNKNOWN` case that is non-actionable and never mutates state.

- `AccreditationEvidence`: immutable fields only (`evidenceId BIGINT`, `orderId`, `attemptId`, `paymentId` via attempt, `providerOrderId`, `confirmedMinor`, `confirmedCurrency`, `appliedAt`). No mutable status.
- `AccreditationDecision` (non-persisted evaluation result): `CREDIT`, `NO_EFFECT`, `HOLD`, `BLOCKED`.
- `AccreditationOutcome` (persisted, closed): `CREDITED_WITH_RESERVATION`, `CREDITED_WITHOUT_RESERVATION`, `NO_EFFECT_ZERO_POINTS`, `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, `BLOCKED_CONFLICT`. Only these five are persisted. `HOLD` is never persisted.
- `ReservationTransition`: a closed table of `(from, to) -> revision`. No state carries its own revision.

## Authority matrix

An effect is authorized only by the joined immutable evidence below. Any mismatch is a `BLOCKED` decision with a persisted `BLOCKED_CONFLICT` outcome.

| Input | Required | Failing condition |
| --- | --- | --- |
| Accredited evidence | `mp_order_commercial_applications` row with `transition = 'PAYMENT_ACCREDITED'`, id = `evidenceId` | Not that transition |
| Unpaid coexistence | No `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` row for the same order | Any unpaid row for the order exists |
| Currency | `confirmed_currency = 'ARS'` | Any other currency |
| Amount | `confirmed_amount * 100 = snapshot.total_minor` exactly | Any difference, including rounding |
| Attempt and payment | `mp_checkout_attempts` row has `order_id` and `payment_id` equal to the snapshot | Mismatch |
| Order status | `orders.status = 'PAID'` for credit or commit | `PAID_STOCK_REVIEW` is a hold; other statuses are a conflict |
| Snapshot | `loyalty_order_snapshots` row for the order with the same `payment_id` | Missing snapshot |
| Wallet | `loyalty_wallets.customer_id = orders.customer_id`, for both reservation and non-reservation earning | Missing wallet or customer mismatch |
| Binding | `loyalty_checkout_bindings` present iff `snapshot.reservation_id IS NOT NULL`, same order and payment | Binding without reservation, or the reverse |
| Earned points (AVAILABLE snapshots only) | `earned_points = floor(snapshot.final_earning_minor / 100000)` | Any difference |
| `payments.status` | Not used as authority | Never admits or blocks an effect on its own |

## Precedence and outcome matrix

Rules are evaluated in order; the first match decides.

1. Any authority mismatch in the matrix above → `BLOCKED_CONFLICT` (persisted).
2. Unpaid coexistence (an unpaid row exists for the order) → `BLOCKED_CONFLICT` (persisted).
3. Snapshot `UNAVAILABLE` → `NO_EFFECT_UNAVAILABLE_SNAPSHOT` (persisted). A binding cannot exist for this snapshot (V44); if one is found, step 1 applies.
4. Order status `PAID_STOCK_REVIEW` → `HOLD` (not persisted). Reservation, if any, stays `PAYMENT_PENDING`. Re-evaluated on a later run.
5. Order status `PAID` and a reservation exists:
   - reservation `PAYMENT_PENDING` → commit: `CREDITED_WITH_RESERVATION` if `earned_points >= 1` (persisted), or `NO_EFFECT_ZERO_POINTS` if `earned_points = 0` (persisted). Commit `PAYMENT_PENDING -> COMMITTED` (revision 2) in both cases; redemption was paid.
   - reservation `COMMITTED` → exact replay returns the stored outcome; otherwise `BLOCKED_CONFLICT`.
   - reservation `QUOTED`, `EXPIRED`, `RELEASED` or `RECONCILIATION_REQUIRED` → `BLOCKED_CONFLICT` (persisted). No commit, no release.
6. Order status `PAID` and no reservation: `CREDITED_WITHOUT_RESERVATION` if `earned_points >= 1` (persisted), or `NO_EFFECT_ZERO_POINTS` if `earned_points = 0` (persisted). No reservation change.
7. Any other order status → `BLOCKED_CONFLICT` (persisted).

No row is ever written for `HOLD`. A held evaluation changes nothing, so repeated runs are idempotent by construction.

Unknown classifier effects, or any evidence that does not match a case above, return `HOLD` without a persisted row. They never commit, credit or release. This is the fail-closed default.

## Persistence design (E1)

Accreditation does not reuse `loyalty_command_bindings` or `loyalty_command_receipts`. It uses a dedicated append-only table:

- `loyalty_accreditation_outcomes`:
  - `evidence_id BIGINT PRIMARY KEY REFERENCES mp_order_commercial_applications(id)` (one terminal outcome per accredited evidence row; at most one such row per order by `ux_mp_order_accredited_once`);
  - `order_id`, `wallet_id`, `payment_id`, `reservation_id` (nullable), `final_earning_minor` (nullable), `earned_points` (nullable), `total_minor`, `confirmed_minor`, `applied_at` (second-truncated), `request_hash CHAR(64)`, `outcome` (closed CHECK over the five persisted values), `recorded_at`;
  - shape CHECKs: `earned_points` and `final_earning_minor` are null only for `NO_EFFECT_UNAVAILABLE_SNAPSHOT`; for AVAILABLE outcomes `earned_points = final_earning_minor / 100000` (integer division); `CREDITED_*` requires `earned_points >= 1`; `NO_EFFECT_ZERO_POINTS` requires `earned_points = 0`; `reservation_id` is non-null only for `CREDITED_WITH_RESERVATION`, `NO_EFFECT_ZERO_POINTS`, and `BLOCKED_CONFLICT` rows where a reservation was found;
  - immutable: update and delete triggers reject.
- Source application and lots are written only for `CREDITED_*` outcomes with `earned_points >= 1`, in the same transaction as the outcome row.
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

1. Replace `loyalty_protect_reservation_state` keeping every existing arm and adding `PAYMENT_PENDING -> COMMITTED` at revision 2. The existing arms are `QUOTED -> {RELEASED, EXPIRED, PAYMENT_PENDING}` and `PAYMENT_PENDING -> RECONCILIATION_REQUIRED`. `PAYMENT_PENDING -> RELEASED` is E1b.
2. Replace the named `ck_loyalty_reservation_state_d` and `ck_loyalty_reservation_history_d` checks, keeping every existing pair and adding `COMMITTED` at revision 2 from `PAYMENT_PENDING`.
3. Replace `loyalty_assert_lot_closure`: `held` keeps `QUOTED|PAYMENT_PENDING|RECONCILIATION_REQUIRED`; add `committed` as the sum of allocations of `COMMITTED` reservations; require `redeemed = committed` and `free = issued - reversed - expired - held - committed`.
4. Create `loyalty_accreditation_outcomes` with its triggers and checks (see Persistence design).
5. Do not modify `loyalty_command_bindings`, `loyalty_command_receipts`, `ck_loyalty_command_authority` or `ck_loyalty_command_aggregate`.

`RECONCILIATION_REQUIRED -> *` remains rejected.

## SYSTEM replay identity

- Principal: `SYSTEM`, with no customer session. It is recorded only through the outcome table; no command-binding row is written.
- Namespace: `storecore.loyalty.accreditation.v1`. The UUID literal derived from that name is pinned as a constant in E1 with a golden test.
- Source application id: `UUIDv5(namespace, "accreditation:" || evidence_id)`.
- `source_id = 'accreditation:' || evidence_id`, `source_type = 'PAYMENT_ACCREDITATION'`. V41 uniques `(source_type, source_id, policy_version)` and `id` both guard duplicates.
- Request hash: SHA-256 over a canonical, versioned encoding of, in fixed order: `evidence_id`, `order_id`, `customer_id`, `wallet_id`, `payment_id`, `reservation_id` or empty, `final_earning_minor`, `earned_points`, `total_minor`, `confirmed_minor`, `confirmed_currency`, `applied_at` (truncated, ISO-8601 UTC), `policy_version`. The encoding is a `|`-separated UTF-8 string, with the field order and format pinned by a golden test.
- Exact replay (same evidence, same hash) returns the stored outcome. Same `evidence_id` with a different hash is `BLOCKED_CONFLICT`, not an overwrite.

## Required RED proofs (before writers)

1. Payment commit followed by projector interruption: accredited row remains; no outcome; a recovery run produces exactly one outcome and one source application set.
2. Duplicate projection: two runs produce one outcome row, one source application, one lot set.
3. Exactly-once per order: a second `PAYMENT_ACCREDITED` row for the same order is rejected by `ux_mp_order_accredited_once`.
4. Inconsistent identity, amount, currency, wallet or `earned_points`: each yields `BLOCKED_CONFLICT`, no effect.
5. Zero points with reservation: `NO_EFFECT_ZERO_POINTS`, no source application, reservation `PAYMENT_PENDING -> COMMITTED` at revision 2.
6. Stock review: `PAID_STOCK_REVIEW` accreditation yields `HOLD`; no row; reservation stays `PAYMENT_PENDING` at revision 1; repeated runs unchanged.
7. Unknown or unmatched evidence: `HOLD`, no row, no state change.
8. Unpaid row coexisting with an accredited row for one order: `BLOCKED_CONFLICT`, no commit, no credit.
9. Accredited while reservation is `RECONCILIATION_REQUIRED`, `QUOTED`, `EXPIRED` or `RELEASED`: `BLOCKED_CONFLICT`, no state change.
10. Unavailable snapshot without binding: `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, no reservation change.
11. Unavailable snapshot with a binding row: `BLOCKED_CONFLICT`.
12. Credit without reservation: one EARN source application with `PAYMENT_ACCREDITATION`, lots issued, no reservation row change.
13. Immutability: updates and deletes on outcome, source, ledger and lot rows are rejected by triggers.
14. Acceptance clock: `accepted_at` equals truncated `applied_at`; `expires_at` equals `accepted_at + 31536000 seconds`.
15. Commit lot closure: after `COMMITTED`, `loyalty_assert_lot_closure` accepts exact `redeemed = committed` and `free` equality, and rejects any mismatch.
16. Command tables unchanged: a migration test asserts `ck_loyalty_command_authority` and `ck_loyalty_command_aggregate` are byte-identical before and after V48.
17. Replay golden test: the UUIDv5 namespace literal and the canonical hash encoding match pinned fixtures.

## Open decisions for dual review and user

- Unpaid release (E1b, blocked): the contract does not implement `RELEASED_UNPAID`. The open question is what happens if a provider accreditation arrives after an unpaid terminal and the points were already freed. This record proposes `BLOCKED_CONFLICT` with no automatic credit and no automatic re-hold. The alternative of crediting points after release is not chosen here. Because this is a product and money policy decision, the user must decide it before E1b.
- Accreditation writer residual (outside E0): `MpOrderApplicationWorker` accredits without an order-status predicate, so a `PAYMENT_ACCREDITED` row can follow a `CANCELLED` order. E0 handles that as `BLOCKED_CONFLICT`. Fixing the worker is a separate change and is not part of this PR.
- Stock review hold: E0 holds rather than credits `PAID_STOCK_REVIEW`. The consequence is that a held reservation has no automatic resolution path until a reconciliation cut exists. Reviews must confirm this is acceptable for E1.
- Accredited while `RECONCILIATION_REQUIRED`: `BLOCKED_CONFLICT`, no state change. Resolution is deferred to a reconciliation cut.
- Payment reversal, refund, chargeback and fraud after accreditation: out of scope for E0. The persisted transition names for those classifier effects are not audited here and must be enumerated before any reversal cut.

## Non-goals

- No provider activation, webhook change, redirect change, or new Mercado Pago call.
- No automatic scheduler or background job; recovery is an explicit invocation in a later cut.
- No DDL, writer, projector or invocation in this PR.
- No change to USER/CUSTOMER separation, no shared-tenant behavior, no fiscal or ARCA evidence.
- No refund, chargeback, fraud or reversal handling.
- No change to command authority tables.

## Next bounded actions

1. Dual-review this contract on the exact head and resolve the open decisions.
2. Close the two "not verified" items in an E1 evidence file before the V48 migration is written.
3. Implement E1 (V48 forward migration, aligned Kotlin transition table, outcome table, RED proofs above) in a separate PR.
4. Obtain the user's decision on unpaid release before E1b is scoped.
