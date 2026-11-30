# PCC-015E0 accreditation contract evidence — 2026-11-28

## Scope

This file summarizes the #477 contract. It is not a completed close. It adds no migration, bean, route, runtime grant, provider call, scheduler, worker hook, deployment or homologation claim.

## Coordinated review inputs

Two read-only lanes were asked to inspect PCC-014/D1-D3, payment application/attempt persistence, V41/V44/V46 constraints and the task graph. Bugbot and the Security runner were unavailable, so those lanes were manual equivalents. They are not GPT-6.1 Sol reviews and they are not grok-4.7 reviews.

Both lanes agreed that the reporting gross classifier is insufficient for spendable points, that verified unpaid must fence future payment attempts atomically, that E2 must exclude bound redemption, and that V44 state/history/binding/lot closures must evolve together. Those lanes were manual equivalents. They are not the real-review gate. Real reviews of master `4e0eaf0` are recorded in `sdd/reviews/20261128-sol-pr477-architecture.md` and `sdd/reviews/20261128-sol-pr477-security.md`.

## Contract decisions

- A closed `LoyaltyTerminalAuthority` is `ACCREDITED|VERIFIED_UNPAID|PENDING|UNKNOWN`. The immutable `PAYMENT_ACCREDITED` row is the financial accreditation. Current `payments.status`, including `APPROVED`, does not admit spendable earning. `PENDING` and `UNKNOWN` are not persisted.
- Commercial applications are scanned directly; absence of a business event is not absence of stock-review accreditation.
- Any `mp_order_reversal_cases` row for the order withholds spendable earning at `OPEN`, `UNDER_REVIEW`, `RESOLVED`, and `REJECTED`. `RESOLVED` and `REJECTED` do not lift it. E1 through E4 do not write `CREDITED` while the row exists. Only PCC-015F, which is outside this contract, can lift it.
- Verified unpaid releases the reservation and, in that same transaction, E3 inserts immutable `loyalty_unpaid_retry_fences`. The fence blocks later payment entry points and blocks `accredit` from approving the discounted order. A later credit observation is reconciliation `BLOCKED_CONFLICT`, not an earning outcome.
- Financial accreditation is separate from earning evidence. `CHECKOUT_EVIDENCE_UNAVAILABLE` is only a V44 unavailable snapshot with a named reason other than `UNKNOWN`, no reservation, and no discount. A bound snapshot cannot use it. Persisted earning outcomes are `CREDITED`, `ZERO_ELIGIBLE_EARNING`, or `CHECKOUT_EVIDENCE_UNAVAILABLE`. The translator fallback `UNKNOWN` is never inserted. Zero and unavailable never fabricate a V41 ledger row or lot. VERIFIED_UNPAID creates no earning outcome.
- Positive acceptance begins at the first committed projection using fresh full-precision database time, then floors to seconds for the exact 365-day lifetime.
- Bound earning and reservation settlement are one transaction; payment commitment remains independent.
- Terminal revisions, history, immutable binding, REDEEM evidence and lot conservation are upgraded coherently.
- SYSTEM settlement is bounded and explicit; no timer, public SYSTEM route, provider activation or automatic invocation is introduced.

## Delivery cuts

1. E1 — closed pure authority/settlement policy, RED tests and non-operative schema.
2. E2 — unbound positive/zero/unavailable durable projection and replay.
3. E3 — bound atomic commit/release, REDEEM evidence, terminal history, the fence insert, and the `accredit` / `terminateUnpaid` guards. E2 does not run until those guards exist.
4. E4 — bounded SYSTEM candidate/recheck ports plus crash, race, replay and least-privilege proof.

PR #480 merged a non-operative V48 E1 foundation against the earlier draft and is preserved as history. PR #486 (PCC-015E1A, `943164b`) aligned the closed types and tests with this contract and added forward-only V49 without changing V48: the `SYSTEM/TERMINAL_SETTLE/ORDER` command arm, the immutable `loyalty_unpaid_retry_fences` table and the dormant `loyalty_terminal_settle(UUID,BIGINT)` function with `EXECUTE` granted to nobody. E3 still owns the fence insert and the `accredit` / `terminateUnpaid` guards. PCC-015E1 and PCC-015E1A were `in_progress` until PCC-015E1B (sealing `Pending` and dropping the reasons the policy never emits) merged and the E1/E1A closeout was recorded in `evidence/pcc-015e1-hosted-closeout-20261130.md`; both are now `completed`. See `evidence/pcc-015e1-domain-schema-20261128.md` and `evidence/pcc-015e1a-alignment-implementation-20261129.md`.

## Required gates per cut

Each implementation cut requires local domain/database tests, clean-install and forward-upgrade proof when persistence changes, two independent exact-head reviews at GPT-6.1 Sol medium or the user-authorized grok-4.7-medium-fast substitute, hosted CI and post-merge evidence before the next cut is closed. No task becomes completed from planning evidence alone. Manual equivalents do not count.
