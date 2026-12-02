VERDICT: APPROVED

# PR #561 — independent security review

- Date: 2026-12-02.
- Provider: Codex.
- Requested model: GPT-6.1 Sol. Requested effort: medium.
- Runtime identity: the runtime does not expose an independently verifiable exact model/effort identifier; the requested identity is recorded without claiming attestation.
- Reviewer lane: security, independent from the architecture lane.
- PR: https://github.com/AgustinFalcon/storecore/pull/561 — Fence private CUSTOMER order reads to the active session.
- Code HEAD reviewed: `2e27e123828265de18c88ec5ed14bb77aecf07be`.
- Base / origin/master reviewed: `5d4583696da6444750495402f1355d569f8a2555`.

## Ordered review and evidence

This receipt follows a fresh ordered pass required by `.cursor/rules/pr-dual-sol-review.mdc`, without inheriting earlier approvals:

1. Read the current PR title/body through the GitHub connector and the functional/technical contracts and rationale in `sdd/wip/20261202-customer-order-session-fence/`. The problem is private CUSTOMER snapshots remaining visible while the asynchronous logout POST is pending. Read repository AGENTS.md and canonical SDD guidance; existing review receipts were used as evidence-format guidance, without transferring their verdicts.
2. Read the complete `git diff 'origin/master...HEAD'`, including changes to tests, presentation and SDD. Quoting the revision argument was necessary in this PowerShell environment. The verified refs match the exact base and code HEAD above.
3. Re-executed focused validation after reading PR and diff: six Angular suites, **49/49 tests PASS**, completed at 2026-12-02 18:04 America/Buenos_Aires. Command: `npm run test -- --include=src/app/features/orders/customer-orders-session-fence.store.spec.ts --include=src/app/domain/order/customer-order-read-state.spec.ts --include=src/app/features/orders/customer-order-detail.store.spec.ts --include=src/app/features/detail-read-cancellation.spec.ts --include=src/app/features/orders/order-list-controls.component.spec.ts --include=src/app/features/cart/checkout-result.view.spec.ts`. The tests ran with sandbox escalation because Windows sandbox directory access had blocked the earlier attempt. `git diff --check 'origin/master...HEAD'` also passed.
4. Then reviewed the security implementation again: session fence, both stores, real CustomerSession and AccessCoordinator logout ordering, AccessMutationFence, closed authority/read types, all three presentation paths and browser assertions.

## Security assessment

No P0–P3 findings identified in the reviewed diff.

The fence admits and accepts responses only with active, permitted CUSTOMER context, an identifiable actor, the same authentication epoch, no pending CUSTOMER revocation and the current local request revision. Live revalidation covers the synchronous interval before authentication notifications publish. A new request invalidates the previous revision before cancellation, and session changes clear the snapshot before teardown can initiate another read. The focused tests exercise reentrant cancellation, retained logout responses, failed revocation, late success/error, replacement actor, same-actor new epoch and route replacement.

List reset clears orders, counts, truncation, query, loading and errors. Detail reset clears the order, errors, loading and refresh phase; checkout result shares that protected store. Refresh preserves an order only while its authority remains current. Views gate private content by the closed authority type and distinguish Idle/Loading/Failed from an authorized empty response. Neutral status announcements and explicit native buttons provide recovery without presenting discarded private data as an empty account. CUSTOMER supplies explicit pagination phase; shared USER controls retain their existing default behavior.

The change does not install authentication, force probes, select realms, alter CSRF, change backend authorization or introduce another order cache. CSRF-only changes, equivalent accepted session notifications and USER-only events retain valid CUSTOMER state; selecting USER invalidates it. New finite states use private constructors, static cases and Unknown translation; domain types do not import Angular, HTTP or UI frameworks.

## Limits and merge gate

This lane personally ran the six suites and diff hygiene above. It did not run the full frontend verify, backend, hosted CI or Chromium. Browser scenarios in the diff use controlled transport and synthetic actors; they are frontend evidence, not provider or backend authentication homologation. CI claims in the PR body were not substituted for independent execution.

Approval covers the exact code HEAD and base identified above. This receipt itself is metadata added afterward; any later code changes or rebase require a new exact-head review. This is not a GitHub approval click and does not satisfy the separate architecture review or hosted CI gate by itself. No commit, merge, deployment, secrets, tag or publication was performed by this lane.
