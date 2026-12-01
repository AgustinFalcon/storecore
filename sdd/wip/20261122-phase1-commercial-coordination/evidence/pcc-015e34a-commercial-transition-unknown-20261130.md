# PCC-015E34A — closed unknown commercial transition repair

Status: implementation candidate; E34 and E3 remain pending until their complete separately reviewed cuts.

## Scope

This bounded repair closes the persisted `mp_order_commercial_applications.transition` translator without changing schema, payment semantics, worker activation, loyalty activation, provider calls, grants or scheduling.

- `CommercialTransition` adds terminal fallback `UNKNOWN`.
- Its single `fromWire(String?)` boundary accepts only exact known literals and maps null, empty, padded, differently-cased and unrecognized values to `UNKNOWN`.
- `OrderCommercialConflict.UnknownHistory` is a closed, non-actionable domain result.
- Both accreditation and terminal-unpaid policies give `UNKNOWN` precedence over known facts and deny the mutation.
- The existing worker path translates persisted text once and quarantines every non-`None` conflict as `ORDER_COMMERCIAL_CONFLICT`; no new framework or JDBC dependency enters the domain.

The database keeps `transition NOT NULL`; nullable translation is covered at the boundary without weakening persistence. This cut does not claim the cached-URL, prepare, remote-in-flight, recovery, bind, release-race, inherited-role, settlement or activation work required for complete E34/E3.

PR #502 landed independently before this PR opened and published V51 from a superseded pre-E30 plan. Review found its terminal closure, fence, generic receipts, old case algebra and V49 configuration incompatible with the frozen E30 contract. It has no runtime settlement grant/writer activation, so this cut preserves it byte-for-byte as non-operational scaffold, adopts none of its rows/fixtures as success, and records that reconciliation must be forward-only in V52 or higher. E34A changes no migration and does not claim that remediation.

## RED evidence

Before the domain change, the focused test compilation failed because `CommercialTransition.UNKNOWN`, `OrderCommercialConflict.UnknownHistory` and nullable `fromWire` did not exist. The prior test instead required an exception for `PAYMENT_MYSTERY`, which violated the repository-wide closed-type rule.

Command:

`mvn -f backend/pom.xml -Dtest=MpOrderCommercialConflictPolicyTest test`

Observed failure: unresolved `UNKNOWN`/`UnknownHistory` and non-null translator mismatch.

## GREEN evidence

- Pure policy suite: 9 tests, 0 failures.
- PostgreSQL/Spring integration: ACCREDIT, REJECT and CANCEL each encounter an existing `PAYMENT_MYSTERY`, quarantine once, remain terminal on replay, and preserve complete snapshots of payment, order, attempt, inventory balance/reservation/ledger, provider transactions, commercial applications, business events, outbox/delivery, incidents, reversals and every `loyalty_*` relation.
- The integration also proves the processing retry counter does not advance after quarantine.

Focused command:

`mvn -f backend/pom.xml "-Dtest=MpOrderCommercialConflictPolicyTest,MpOrdersCheckoutIntegrationTest#*unknown persisted commercial history*" test`

Observed result: 10 tests, 0 failures, build success.

## Delivery gate

No completion or activation is claimed here. The candidate still requires two independent exact-head GPT-6.1 Sol reviews, hosted Verify, merge and post-merge Verify. E34/E3 remain pending after this repair.
