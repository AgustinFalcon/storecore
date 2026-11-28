# PCC-015E0 accreditation contract evidence — 2026-11-28

## Scope

This cut closes the contract before implementation. It adds no migration, bean, route, runtime grant, provider call, scheduler, worker hook, deployment or homologation claim.

## Coordinated review inputs

Two independent GPT-6.1 Sol medium read-only lanes inspected PCC-014/D1-D3, payment application/attempt persistence, V41/V44/V46 constraints and the task graph. The configured Bugbot and Security Review runners were not available to the subagents, so they performed transparent manual equivalents using the same strict code/domain and database/security criteria and shared blockers before this amendment was written.

Both lanes agreed that the reporting gross classifier is insufficient for spendable points, that verified unpaid must fence future payment attempts atomically, that E2 must exclude bound redemption, and that V44 state/history/binding/lot closures must evolve together. No business ambiguity remains for the conservative E0 contract.

## Closed decisions

- A closed `LoyaltyTerminalAuthority` translates persisted values once and admits only fully correlated APPROVED/ACCREDITED or order-wide VERIFIED_UNPAID witnesses; contradictory current payment states fail closed.
- Commercial applications are scanned directly; absence of a business event is not absence of stock-review accreditation.
- Historical funded reversal is not spendable earning until an approved correction authority exists.
- Verified unpaid closes every order attempt and installs an irreversible retry fence for that discounted order in the same transaction as RELEASED.
- Financial accreditation is separate from earning evidence: AVAILABLE validates every line, while a valid D3 UNAVAILABLE header has no lines and a null earning basis. Final accredited earning outcome is append-only and closed CREDITED, ZERO_ELIGIBLE_EARNING or CHECKOUT_EVIDENCE_UNAVAILABLE; zero/unavailable never fabricates a V41 ledger row or lot. VERIFIED_UNPAID creates no earning outcome.
- Positive acceptance begins at the first committed projection using fresh full-precision database time, then floors to seconds for the exact 365-day lifetime.
- Bound earning and reservation settlement are one transaction; payment commitment remains independent.
- Terminal revisions, history, immutable binding, REDEEM evidence and lot conservation are upgraded coherently.
- SYSTEM settlement is bounded and explicit; no timer, public SYSTEM route, provider activation or automatic invocation is introduced.

## Delivery cuts

1. E1 — closed pure authority/settlement policy, RED tests and non-operative schema.
2. E2 — unbound positive/zero/unavailable durable projection and replay.
3. E3 — bound atomic commit/release, REDEEM evidence, terminal history and attempt fence.
4. E4 — bounded SYSTEM candidate/recheck ports plus crash, race, replay and least-privilege proof.

## Required gates per cut

Each implementation cut requires local domain/database tests, clean-install and forward-upgrade proof when persistence changes, two independent exact-head GPT-6.1 Sol medium approvals, hosted CI and post-merge evidence before the next cut is closed. No task becomes completed from planning evidence alone.
