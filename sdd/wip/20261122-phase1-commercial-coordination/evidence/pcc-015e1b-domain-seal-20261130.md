# PCC-015E1B — Pending seal and authority reasons (2026-11-30)

Base: master `943164b`. Scope: backend loyalty domain only. No migration, no wire contract, no persistence change.

## Why

The real architecture review of master `943164b` (`sdd/reviews/20261130-grok-master943164b-e1-e1a-architecture.md`, VERDICT: CHANGES_REQUIRED) found one P3 that was not waived:

- `LoyaltyTerminalAuthority.Pending` had a public constructor while `Accredited` and `VerifiedUnpaid` are internal. Any caller could forge a `Pending` with a reason the policy never decides.
- `LoyaltyTerminalAuthorityReason` carried ten cases, but `LoyaltyTerminalAuthorityPolicy` emits only `NO_APPLICATION` (everything ambiguous is `Unknown`, and `Unavailable` is not an authority).

## Change

- `Pending` now has an `internal` constructor, like the other witnessed authorities.
- `LoyaltyTerminalAuthorityReason` keeps only `NO_APPLICATION`. A future reason is added as a case together with the policy branch that emits it and its test.
- `LoyaltyTerminalSettlement` is unchanged: it already maps `Pending.reason` to `LoyaltyTerminalReconciliationCause.Authority`.

## RED then GREEN

New `LoyaltyTerminalAuthoritySealTest` (3 tests):

1. reasons list is exactly `[NO_APPLICATION]`;
2. `Pending` constructor visibility is `KVisibility.INTERNAL` (kotlin-reflect);
3. the policy returns `Pending(NO_APPLICATION)` for an order with no application and never an accredited or unpaid authority (characterization, green before and after).

RED on unchanged sources: 3 run, 2 failures (`expected <[NO_APPLICATION]> but was <[NO_APPLICATION, CORRUPT_EVIDENCE, ...]>` and `expected <INTERNAL> but was <PUBLIC>`).

GREEN after the change, local: `mvn "-Dtest=Loyalty*Test,ArchitectureBoundaryTest" test` — 156 tests, 0 failures, 0 errors, BUILD SUCCESS (includes the seal test 3/3, `LoyaltyTerminalPlanningTest` 24/24 and the Postgres/Flyway migration tests).

## Not claimed here

Hosted Verify and the two real reviews for this slice are recorded in the E1/E1A closeout after merge, not in this file, because a file inside the reviewed head cannot cite the review of that head.
