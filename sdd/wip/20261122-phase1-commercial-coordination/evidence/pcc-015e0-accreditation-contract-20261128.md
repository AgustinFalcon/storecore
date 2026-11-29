# PCC-015E0 accreditation contract evidence — 2026-11-28

## Scope

This file summarizes the #477 contract as corrected on top of merged E1 (#480, `9c9516a`). It is not a completed close. The correction changes only SDD text. It adds no migration, bean, route, runtime grant, provider call, scheduler, worker hook, deployment or homologation claim.

## Coordinated review inputs

Two read-only lanes were asked to inspect PCC-014/D1-D3, payment application/attempt persistence, V41/V44/V46 constraints and the task graph. Bugbot and the Security runner were unavailable, so those lanes were manual equivalents. They are not GPT-6.1 Sol reviews and they are not grok-4.7 reviews.

Both lanes agreed that the reporting gross classifier is insufficient for spendable points, that verified unpaid must fence future payment attempts atomically, that E2 must exclude bound redemption, and that V44 state/history/binding/lot closures must evolve together. Those lanes were manual equivalents. They are not the real-review gate. Real reviews of master `4e0eaf0` are recorded in `sdd/reviews/20261128-sol-pr477-architecture.md` and `sdd/reviews/20261128-sol-pr477-security.md`; both asked for changes.

PR #481 carried a first correction on `4e0eaf0`. Master then merged E1 (#480), #481 conflicted, and #481 was closed unmerged. Its review records stay on its branch and describe text this correction replaces. This correction starts from `9c9516a` and aligns the contract with the merged E1 code.

## Contract decisions

- `LoyaltyTerminalAuthority` is the merged sealed `Accredited|VerifiedUnpaid|Pending(reason)|Unavailable(reason)|Unknown`. Only `ACCREDITED` and `VERIFIED_UNPAID` own a witness and are persisted (V48). `Unavailable` carries a closed reason, settles nothing, writes no earning outcome and leads to reconciliation. The immutable `PAYMENT_ACCREDITED` row is the financial accreditation. Current `payments.status`, including `APPROVED`, does not admit spendable earning.
- An unpaid row on the credited attempt is `COMPETING_ATTEMPT`. An earlier attempt proven unpaid (`TERMINAL_UNPAID_VERIFIED`, own unpaid row, zero paid) stays admissible, as E1 implements.
- Commercial applications are scanned directly; absence of a business event is not absence of stock-review accreditation.
- Any `mp_order_reversal_cases` row for the order withholds spendable earning at `OPEN`, `UNDER_REVIEW`, `RESOLVED`, and `REJECTED`. The future JDBC boundary maps any such row to the E1 input `fundedReversal = true`. `RESOLVED` and `REJECTED` do not lift it. E1 through E4 do not write `CREDITED` while the row exists. Only PCC-015F, which is outside this contract, can lift it.
- Verified unpaid releases the reservation and, in that same transaction, E3 inserts immutable `loyalty_unpaid_retry_fences`. E3 creates that table; E1 and V48 do not contain it. The fence blocks later payment entry points and blocks `accredit` from approving the discounted order. A later credit observation is reconciliation `BLOCKED_CONFLICT`, not an earning outcome.
- E3 adds the `SYSTEM` / `TERMINAL_SETTLE` / `ORDER` command arm and the settlement function with `EXECUTE` granted to nobody. V46 already admits the action.
- Financial accreditation is separate from earning evidence. `CHECKOUT_EVIDENCE_UNAVAILABLE` is only a V44 unavailable snapshot with a named reason other than `UNKNOWN`, no reservation, and no discount. A bound snapshot cannot use it. Persisted earning outcomes are `CREDITED`, `ZERO_ELIGIBLE_EARNING`, or `CHECKOUT_EVIDENCE_UNAVAILABLE` (V48). The translator fallback `UNKNOWN` is never inserted. Zero and unavailable never fabricate a V41 ledger row or lot. VERIFIED_UNPAID creates no earning outcome.
- Positive acceptance begins at the first committed projection using fresh full-precision database time, then floors to seconds for the exact 365-day lifetime.
- Bound earning and reservation settlement are one transaction; payment commitment remains independent.
- Terminal revisions, history, immutable binding, REDEEM evidence and lot conservation are upgraded coherently.
- SYSTEM settlement is bounded and explicit; no timer, public SYSTEM route, provider activation or automatic invocation is introduced.

## Delivery cuts

1. E1 — closed pure authority/settlement policy, RED tests and non-operative V48 schema. Merged in #480; see `evidence/pcc-015e1-domain-schema-20261128.md`.
2. E2 — unbound positive/zero/unavailable durable projection and replay.
3. E3 — bound atomic commit/release, REDEEM evidence, terminal history, the fence table and insert, the `TERMINAL_SETTLE` arm, and the `accredit` / `terminateUnpaid` guards. No cut is activated until those exist.
4. E4 — bounded SYSTEM candidate/recheck ports plus crash, race, replay and least-privilege proof.

## Required gates per cut

Each implementation cut requires local domain/database tests, clean-install and forward-upgrade proof when persistence changes, two independent real exact-head reviews (GPT-6.1 Sol medium or the user-authorized grok-4.7 medium substitute, with the model actually run named in the record), hosted CI and post-merge evidence before the next cut is closed. No task becomes completed from planning evidence alone. Manual equivalents do not count.
