VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: Cursor
- model requested: grok-4.7-medium-fast
- model reported by the runner: grok-4.7-medium
- effort: medium
- substitute-for: gpt-5.6-sol-medium (user-authorized)
- lane: architecture
- subject: PCC-015E0 contract on master after #477 and #479
- PR: #477 MERGED https://github.com/AgustinFalcon/storecore/pull/477
- merge commit: `ef8828dec4b3de2ad4811336dd2172c1f70ea232`
- head SHA reviewed: `4e0eaf0951628c9f0350a048d97f11b8a936cb5c`
- `origin/master` at review time matched that SHA
- prior manual-equivalent receipts on #477 were not counted

## Findings

- **P1.** `LoyaltyTerminalAuthority` included `PENDING` and `UNAVAILABLE`, and the amendment said one JDBC translator reads persisted values once. `MpOrderCommercialPolicy.classify` returns `CommercialEffect`. The worker can reach `PAYMENT_ACCREDITED` and `PAYMENT_REJECTED` / `PAYMENT_CANCELLED`. Nothing persists authority `PENDING` or `UNAVAILABLE`. Missing evidence was defined as reconciliation, not unavailable, so E1 would have had to invent when those two cases are emitted.
- **P1.** The amendment called a frozen `CHECKOUT_EVIDENCE_UNAVAILABLE` header valid exactly as V44 requires, including for a bound accreditation. V44's unavailable reasons are `MISSING_PROFILE`, `MISSING_TAX_EVIDENCE`, `WRONG_CURRENCY`, `CONTRADICTORY_BREAKDOWN`, `STALE_SOURCE`, `CART_CHANGED`, `DISCOUNT_PRESENT`, and `UNKNOWN`. An unavailable snapshot has null `reservation_id`, `discount_minor = 0`, and null `final_earning_minor`. A bound snapshot cannot be that header. Stored reason `UNKNOWN` would have made `UNKNOWN` actionable.
- **P2.** The paragraph above the amendment says mutable payment status is inadmissible. The amendment then required live `payments.status = APPROVED` and named only `PENDING`, `REJECTED`, unproven `CANCELLED`, and unknown as contradictory. V1 also allows `REFUNDED` and `CHARGED_BACK`. `reverse` leaves `APPROVED` and opens `UNDER_REVIEW`. Those two sentences did not meet.
- **P2.** `pcc-015e0-hosted-closeout-20261128.md` said two GPT-6.1 Sol medium lanes returned APPROVE and, in the same paragraph, that those lanes were manual equivalents. This SHA had no `sdd/reviews/*477*` file.

## Verified

Stock-review accreditation still inserts `PAYMENT_ACCREDITED` and can skip the business event. The acceptance clock matches the V41 31,536,000-second expiry. V44 has no `COMMITTED` and no edge out of `RECONCILIATION_REQUIRED`; the amendment's revision table matches that gap. `VERIFIED_UNPAID` creates no earning outcome. The cut stays single-tenant, separates USER, CUSTOMER, and SYSTEM, and adds no fiscal adapter.

The follow-up commit on `cursor/pcc015e0-real-review-1de3` amends the contract. This verdict is for `4e0eaf0` only.
