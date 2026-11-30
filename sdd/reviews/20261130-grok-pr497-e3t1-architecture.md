VERDICT: APPROVED

# PR #497 (PCC-015E3 E3-T1) — architecture review

- Provider: grok
- Model: grok-4.7-medium
- Effort: medium
- Reviewed code head: `b64c6927be9dfe1e3829de572f7f395bbd73b693` (`cursor/pcc015e3-t1-worker-guards-1de3`)
- Base: `25c8438c0314a3732766a6bc912fc6467d4ac12f` (`origin/master`)
- Review agent: bc-b121e7f0-a514-5d53-b21b-9964dd59d27f
- Scope of this record: the code under review is `b64c692`. The commit that adds this file is documentation only.

## Validations

- PR title and body read. SDD `E3-T1` in `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` read.
- Full `git diff origin/master...HEAD` read: `MpOrderCommercialConflictPolicy.kt`, `MpOrderApplicationWorker.kt`, `MpOrderCommercialConflictPolicyTest.kt`, `MpOrdersCheckoutIntegrationTest.kt`. No migration path.
- Suites were author-attested (not re-run by the reviewer): policy 7/7, `MpOrderCommercialPolicyTest` 4/4, `MpOrdersCheckoutIntegrationTest` 44/44, `CommerceHttpIntegrationTest` 37/37, `InboxApplicationWorkerTest` 4/4, `MpCheckoutAttemptPolicyTest` 13/13. RED: both new integration tests returned `process() == 1` on the unpatched worker.

## Architecture checks

- Closed types: `CommercialTransition` and `OrderCommercialConflict` are enum and sealed-interface types. The policy has no framework imports.
- Unknown wire transitions fail closed through `CommercialTransition.fromWire`.
- Lock order is preserved: `orders FOR UPDATE` before `mp_checkout_attempts`. New reads are plain `SELECT`s after those locks.
- The guard runs before any payment, order, attempt, stock, or application write in both `accredit` and `terminateUnpaid`.
- No loyalty DML. No migration. V41–V50 untouched. E2 and `loyalty_terminal_settle` untouched.
- Duplicate accredit for an already `PAYMENT_ACCREDITED` order keeps the pre-existing path.

## Findings

None (P0–P3).

## Residual gaps (accepted for E3-T1)

- Fence-only (no unpaid application) is covered at unit level only. On `V49`, `loyalty_validate_unpaid_retry_fence` requires a `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` application, so the fence-only state is not representable until E3-T3 `V51`.
- `PAYMENT_CANCELLED` integration fixture is unit-only; the seeded integration case uses `PAYMENT_REJECTED`.
- An unknown stored transition is retried (`RETRYABLE`) rather than quarantined. It never applies.
