# PCC-015E0 accreditation contract and RED plan — 2026-11-28

## Status, scope and evidence boundary

This record is the contract-first cut for PCC-015E. It is documentation only: no production code, no migration, no writer, projector, scheduler or provider activation. PCC-015E remains `pending` and PCC-015D remains `in_progress` until this contract is reviewed, merged and the implementation cuts E1 onward are merged.

The contract is required by the PCC-015D3 closeout (`pcc-015d3-hosted-closeout-20261128.md`), which states that the existing V44 state and closure rules stop before committed or bound-released terminal reservations, and that V41 source and ledger rows require positive points. This record closes those gaps on paper before any writer is added.

## Verified current state (read from master `580a95a`)

Facts below were read from the repository. Items in the last section were not verified and must be closed before the corresponding writer is coded.

- Accreditation source: `mp_order_commercial_applications` (V4) records immutable `transition`, `confirmed_amount NUMERIC(14,2)`, `confirmed_currency CHAR(3)`, `applied_at TIMESTAMPTZ DEFAULT now()`, `order_id`, `attempt_id`, `provider_order_id`. Unique index `ux_mp_order_accredited_once` allows at most one `PAYMENT_ACCREDITED` row per order. `mp_verified_business_events` and `mp_order_outbox` sit downstream of it.
- Current code reads `PAYMENT_ACCREDITED` only through projections and reporting (`JdbcCartService`, `JdbcFulfillmentEvidence`, `JdbcOrderProjection`). No loyalty code reads it yet.
- Mutable payment status (`PaymentStatus`: `PENDING|APPROVED|REJECTED|CANCELLED|REFUNDED|CHARGED_BACK|UNKNOWN`, read from `payments.status`) is not earning authority.
- Loyalty ledger: `loyalty_source_applications` (V41) accepts `source_type` in `PAYMENT_ACCREDITATION|ADMIN_ADJUSTMENT|EXPIRY` with `CHECK(points>0)`. A zero-point earning therefore cannot be stored as a source application. `loyalty_ledger` keys one source application per row through `UNIQUE(source_application_id)`. `loyalty_lots` requires `expires_at = accepted_at + 31536000 seconds` and `accepted_at` truncated to the second.
- Earning rule: `LoyaltyPolicy.earn(finalEarning) = finalEarning / 100_000` (ARS minor units, one point per 1000 ARS, integer floor). Any final earning below 1000 ARS yields zero points.
- Order snapshot: `loyalty_order_snapshots` (V44) stores `order_id`, `payment_id` (`UNIQUE`), `cart_fingerprint`, `availability` `AVAILABLE|UNAVAILABLE`, `unavailable_reason`, `reservation_id` (nullable), `quote_hash`, `net_subtotal_minor`, `shipping_minor`, `total_minor`, `discount_minor`, `final_earning_minor` (non-null when AVAILABLE). An order without a reservation is allowed (`reservation_id IS NULL`, `discount_minor = 0`). Earning can therefore exist without a reservation.
- Checkout binding: `loyalty_checkout_bindings` (V44) binds `reservation_id`, `order_id`, `payment_id`, `snapshot_revision`, `bound_at`. It is one-to-one with the order and the payment.
- Reservation states: V42 limited `loyalty_reservation_states.state` to `QUOTED|RELEASED|EXPIRED` with revisions 0 and 1. V44 replaced the constraint to add `PAYMENT_PENDING` (rev 1) and `RECONCILIATION_REQUIRED` (rev 2, only from `PAYMENT_PENDING`). V45 writes `QUOTED -> PAYMENT_PENDING` at bind. `COMMITTED` does not exist in SQL. `PAYMENT_PENDING -> RELEASED` and `PAYMENT_PENDING -> COMMITTED` are not allowed by any constraint.
- Domain enum `LoyaltyReservationState` in `LoyaltyValues.kt` maps one revision per state (`COMMITTED` = null, `RELEASED` = 1, `EXPIRED` = 1). A single per-state revision cannot describe `RELEASED` reached from both `QUOTED` and `PAYMENT_PENDING`.
- Reconciliation enums exist in code (`LoyaltyReconciliationKind`, `LoyaltyReconciliationState`, `LoyaltyReconciliationEffect`, `LoyaltyReconciliationOperation`, `LoyaltyReleaseReason`) but no SQL table exists for them.
- Migration head: V47 (`loyalty_price_profile_commands`). The next forward migration is V48.

Not yet verified (must be closed in E1 before any writer):

- Body of `loyalty_finish_reservation` (V43) and whether its held-to-redeemed partition movement is reusable at commit.
- The `loyalty_command_receipts` operation check constraint and whether a new projector operation value can be added forward-only.
- The complete set of payment transitions the inbox classifier can persist. Only `PAYMENT_ACCREDITED` and `PAYMENT_REVERSED` appear in projections. No unpaid-terminal transition name was found.

## Closed domain types (proposed)

All finite values are Kotlin `enum class` or `sealed interface`. The wire/SQL value is translated once at the boundary; unknown input maps to an `UNKNOWN` case that is never actionable.

- `AccreditationSource`: the immutable row fields (`applicationId`, `orderId`, `paymentId`, `attemptId`, `confirmedMinor`, `confirmedCurrency`, `appliedAt`). No mutable status.
- `AccreditationProjectionOutcome`: `CREDITED_WITH_RESERVATION`, `CREDITED_WITHOUT_RESERVATION`, `NO_EFFECT_ZERO_POINTS`, `NO_EFFECT_UNAVAILABLE_SNAPSHOT`, `RELEASED_UNPAID`, `HOLD_RETAINED_UNKNOWN`, `RECONCILIATION_REQUIRED`, `BLOCKED_CONFLICT`, `UNKNOWN`.
- `ReservationTransition`: a closed table of `(from, to) -> revision` (see Terminal revisions). No state carries its own revision.
- `AccreditationPrincipal`: `SYSTEM` only. No customer session or USER/CUSTOMER realm crossing.

## Authority matrix

An earning or reservation effect is authorized only by the joined immutable evidence below. All keys must match exactly; any mismatch becomes `BLOCKED_CONFLICT`.

| Input | Required | Failing condition |
| --- | --- | --- |
| `mp_order_commercial_applications` row | `transition = 'PAYMENT_ACCREDITED'`, one per order | Missing row, duplicate row, or transition other than the one named |
| `confirmed_currency` | `ARS` | Any other currency |
| `confirmed_amount` vs snapshot | `confirmed_amount * 100 = total_minor` exactly | Any difference, including rounding |
| `loyalty_order_snapshots` | `order_id`, `payment_id` match the attempt payment; `availability = AVAILABLE` | Snapshot missing, `UNAVAILABLE`, or payment mismatch |
| `loyalty_checkout_bindings` | Present iff `reservation_id IS NOT NULL` on the snapshot; same order and payment | Binding without snapshot reservation or the reverse |
| `payments.status` | Not used as authority | Never admits or blocks an effect on its own |

## Outcome matrix

| Evidence | Outcome | Effect |
| --- | --- | --- |
| Accredited, AVAILABLE, `final_earning_minor >= 100000`, reservation present | `CREDITED_WITH_RESERVATION` | Reservation `PAYMENT_PENDING -> COMMITTED`; redeemed partitions finalized; EARN source application and lots issued |
| Accredited, AVAILABLE, earning points >= 1, no reservation | `CREDITED_WITHOUT_RESERVATION` | EARN source application and lots issued; no reservation change |
| Accredited, AVAILABLE, earning points = 0 | `NO_EFFECT_ZERO_POINTS` | Reservation (if any) still commits because redemption was paid; no source application (points > 0 is a schema rule); immutable outcome row records zero |
| Accredited, snapshot `UNAVAILABLE` | `NO_EFFECT_UNAVAILABLE_SNAPSHOT` if no reservation; `RECONCILIATION_REQUIRED` if a reservation exists | No guessed earning; no backfill |
| Proven unpaid terminal, no accreditation | `RELEASED_UNPAID` | Reservation `PAYMENT_PENDING -> RELEASED`; held partitions returned to free |
| Neither accredited nor proven unpaid | `HOLD_RETAINED_UNKNOWN` | Reservation remains `PAYMENT_PENDING`; no release, no expiry by the 900-second quote clock |
| Accredited after `RELEASED_UNPAID` | `BLOCKED_CONFLICT` | No automatic credit and no state change; an explicit reconciliation case is recorded for operator recheck |
| Binding/snapshot/commercial-row identities disagree | `BLOCKED_CONFLICT` | No effect |

Each outcome is written once as an immutable projection outcome row per order. Replays return the stored outcome and never re-derive it.

## Acceptance clock

- `accepted_at` for a lot and source application is `date_trunc('second', mp_order_commercial_applications.applied_at)`. It is taken from immutable evidence, not the projector's wall clock, so replay is deterministic.
- `expires_at = accepted_at + 365 days` (existing V41 rule).
- Once `PAYMENT_PENDING`, the reservation is no longer subject to the 900-second quote expiry. It stays held until accreditation, proven unpaid release, or explicit reconciliation. No scheduler is added.

## Terminal reservation revisions

The revision is determined by the transition, not by the state alone:

- `QUOTED` = 0.
- `QUOTED -> PAYMENT_PENDING` = 1 (existing).
- `QUOTED -> RELEASED` = 1 and `QUOTED -> EXPIRED` = 1 (existing).
- `PAYMENT_PENDING -> COMMITTED` = 2 (new).
- `PAYMENT_PENDING -> RELEASED` = 2 (new).
- `PAYMENT_PENDING -> RECONCILIATION_REQUIRED` = 2 (existing).

`COMMITTED` and the `PAYMENT_PENDING` terminal transitions require forward-only V48 changes to `loyalty_reservation_states` and `loyalty_reservation_history` constraints, plus a closed Kotlin transition table that mirrors them. Existing rows and existing constraint names remain untouched; V48 replaces constraints via the same named-constraint discovery pattern V44 used.

The Kotlin `LoyaltyReservationState.evidenceRevision` single-value mapping must be replaced by the transition table in the E1 cut. Until then `COMMITTED` remains unavailable in code.

## SYSTEM replay identity

- Principal: `SYSTEM`, with no customer session.
- Projection key: deterministic `UUIDv5(namespace, "loyalty-accreditation:" || order_id || ":" || application_id)`.
- Source application id for an earning row is the same deterministic UUID, so a retry cannot create a second earning row.
- Request hash: SHA-256 over a canonical encoding of `(order_id, payment_id, reservation_id or null, final_earning_minor, total_minor, applied_at truncated, policy_version)`.
- Exact replay returns the stored outcome. Same key with a different hash is `CONFLICT`. A new projection key for an order that already has a projection outcome is rejected by the unique constraint.

## Required RED proofs (before writers)

The following tests must exist and fail before the corresponding writer is added. Each is an acceptance proof, not a unit detail.

1. Payment commit followed by projector interruption: accredited row remains; projection absent; a recovery run produces exactly one outcome.
2. Duplicate projection: two runs produce one source application, one lot set, one outcome row.
3. Exactly-once per order: a second `PAYMENT_ACCREDITED` row for the same order is rejected by the unique index.
4. Inconsistent identity, amount or currency: each yields `BLOCKED_CONFLICT`, no effect.
5. Zero points: `NO_EFFECT_ZERO_POINTS`, no source application, reservation commits when present.
6. Stock-review or unpaid transitions under the strict classifier: no effect unless the classifier admits the exact terminal transition.
7. Unknown outcome: reservation stays `PAYMENT_PENDING` at revision 1, unchanged after repeated runs.
8. Late valid accreditation after proven unpaid release: `BLOCKED_CONFLICT`, released reservation unchanged.
9. Proven unpaid terminal release: `PAYMENT_PENDING -> RELEASED` at revision 2, held partitions returned.
10. Immutable receipts: updates and deletes on outcome rows, source rows, ledger rows and lots are rejected by triggers.
11. Unavailable snapshot with reservation: `RECONCILIATION_REQUIRED`, never a guessed earning.
12. Acceptance clock: `accepted_at` equals truncated `applied_at`; `expires_at` equals `accepted_at + 365 days`.

## Open decisions for dual review

These are the contract choices most likely to be challenged. The reviews must decide them before E1 is coded.

- Unpaid-terminal authority: which immutable transition or verified business event proves an unpaid terminal state. This is not enumerated in the current classifier. Until it is, `RELEASED_UNPAID` must not be implemented.
- Late accreditation after a proven release: this record proposes `BLOCKED_CONFLICT` plus an explicit reconciliation case with no automatic credit. The alternative is to credit points without reservation effect. That alternative is not chosen here.
- Redeemed partition movement at commit: reuse of `loyalty_finish_reservation` must be confirmed against V43/V46 semantics in E1.
- Payment reversal after accreditation (`PAYMENT_REVERSED`, `REFUNDED`, `CHARGED_BACK`): out of scope for E0. It is a reversal of earned points and belongs to a later cut (PCC-015F or a dedicated E-reversal cut). Until then it is not admitted and does not change earnings.

## Non-goals

- No provider activation, webhook change, redirect change, or new Mercado Pago call.
- No automatic scheduler or background job; recovery is an explicit invocation in a later cut.
- No DDL, writer, projector or invocation in this PR.
- No change to USER/CUSTOMER separation, no shared-tenant behavior, no fiscal or ARCA evidence.

## Next bounded actions

1. Close the four "not yet verified" items above by reading the named SQL and code, recorded in an E1 evidence file.
2. Dual-review this contract (two independent real reviews on the exact head) and resolve the open decisions.
3. Implement E1 (V48 forward migration and Kotlin transition table) with the RED proofs above, in a separate PR.
