# PCC-015E3 Implementation Plan — Bound Terminal Settlement, Payment Guards, and Security Residual Closure

## Scope, Authority, and Non-Activation Invariants

This document is the RED-first implementation plan for **PCC-015E3** (`loyalty-accreditation-bound`), derived from `2-technical/spec.md` (`PCC-014`, `PCC-015E0`, `PCC-015E20`), `1-functional/spec.md` (`PCC-R20B`–`PCC-R20E`), `sdd/STATUS.md`, and `sdd/reviews/20261130-grok-master943164b-e1-e1a-security.md`. Creating or merging this plan claims no implementation, schema change, or review approval for future E3 code.

### Mandatory Guardrails

1. **E2 stays unactivated until E3 lands.** PR #491 (`fe7b31e`) delivered the complete dormant E2 unbound earning projection (`V50__loyalty_unbound_earning_projection.sql`, `JdbcLoyaltyEarningProjection`, and `LoyaltyEarningProjectionDormancyTest`; only E2's separate post-merge closeout PR remains). Per `PCC-R20E` and `2-technical/spec.md`, E2 (`loyalty_project_unbound_earning` and `JdbcLoyaltyEarningProjection`) **must remain strictly non-operative** — zero `EXECUTE`/DML grant to `storecore_runtime`, zero Spring bean, zero route, zero `@Scheduled`, and zero worker/production caller — until E3 installs the `accredit`/`terminateUnpaid` guards, payment entry-point fence checks, and security residual fixes on `master`, and a later separately reviewed activation gate explicitly grants execution.
2. **Keep `BLOCKED_CONFLICT` unchanged.** `LoyaltyReconciliationState` (`backend/src/main/kotlin/com/storecore/loyalty/domain/LoyaltyValues.kt`) and `2-technical/spec.md` (`PCC-014`, `PCC-015E0`) already define `BLOCKED_CONFLICT` (`OPEN | RESOLVED_EFFECT_APPLIED | RESOLVED_NO_EFFECT | BLOCKED_CONFLICT | UNKNOWN`). E3 uses `BLOCKED_CONFLICT` unchanged for a later accreditation observation on an already released/fenced order: it never reacquires released units, never writes `CREDITED`, and never leaves the discounted payment approved.
3. **Preserve published Flyway migrations (`V41`–`V50`) byte for byte.** All schema changes for E3 land forward-only in a new migration (`V51__loyalty_bound_terminal_settlement.sql` at the reviewed base). Never edit `V41`–`V50`, never grant `EXECUTE` on `public.loyalty_terminal_settle(UUID, BIGINT)` to `PUBLIC` or `storecore_runtime` in E3 (`EXECUTE` remains reserved for a later activation cut per `2-technical/spec.md`), and leave no stale function overload.
4. **No provider, scheduler, route, or capability activation.** E3 activates the defensive payment-worker and checkout-attempt guards on existing payment flows, and implements the forward `V51` bound-settlement schema/procedure and typed domain/JDBC adapters without adding any Spring scheduler, public `SYSTEM` route, or runtime `EXECUTE` grant for terminal settlement.

---

## Current Baseline Verified on `master`

- **Delivered**:
  - `PCC-015E0` (PR #485), `PCC-015E1` / `E1A` / `E1B` dormant scope (PRs #480, #482, #486 `V49`, #488 `Pending` seal, closed in `evidence/pcc-015e1-hosted-closeout-20261130.md`).
  - `PCC-015E20` / `PCC-015E2` dormant unbound projection (PR #491 `fe7b31e`, `V50`; awaiting only its own post-merge closeout PR). No separate E2 implementation plan is required.
- **Missing on `master` (E3 scope)**:
  1. `MpOrderApplicationWorker.accredit` (`MpOrderApplicationWorker.kt:138-192`) only checks for an existing `PAYMENT_ACCREDITED` row; it does **not** block on `loyalty_unpaid_retry_fences` or prior `PAYMENT_REJECTED`/`PAYMENT_CANCELLED` applications.
  2. `MpOrderApplicationWorker.terminateUnpaid` (`MpOrderApplicationWorker.kt:253-270`) does **not** block on a prior `PAYMENT_ACCREDITED` row for `order_id`.
  3. Payment entry points (`MpCheckoutAttemptPolicy.kt`, `MpCheckoutAttemptService.kt`, and `JdbcCartService.attachRemoteCheckout`) have zero references to `loyalty_unpaid_retry_fences`; `MpCheckoutAttemptPolicy.start` (`line 127`) returns `CreateNew` on `TERMINAL_UNPAID_VERIFIED` without fence awareness, and `prepare`, `startForLocalOrder`, `postAndBind`, `bind`, and `recover` do not enforce the unpaid retry fence.
  4. `public.loyalty_terminal_settle(UUID, BIGINT)` (`V49`) is still the `0A000` dormant stub; no writer atomically inserts `loyalty_unpaid_retry_fences` with bound `RELEASED`, updates `V44` reservation state/history/closure constraints for `COMMITTED`/`RELEASED`/`RECONCILIATION_REQUIRED` (r2/r3) + `REDEEM` allocation events, or persists bound reconciliation cases (`BLOCKED_CONFLICT`, `OPEN`, etc.).
  5. The four security residuals from `sdd/reviews/20261130-grok-master943164b-e1-e1a-security.md` remain open.

---

## RED-First Task List

Every implementation task below **must start with failing RED tests** proving the missing guard, race, constraint, or transition fails on the unpatched baseline before any GREEN production code or `V51` SQL is written.

### E3-T1 — Payment Worker Guards (`MpOrderApplicationWorker.accredit` & `terminateUnpaid`)

- **RED tests first** (`MpOrdersCheckoutIntegrationTest` + focused `MpOrderApplicationWorkerGuardTest` / unit policy tests):
  1. **Fence blocks `accredit`**: Given a discounted order with a `loyalty_unpaid_retry_fences` row (and/or a `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` row in `mp_order_commercial_applications`), invoking `MpOrderApplicationWorker` with a later `ACCREDIT` notification does **not** set `payments.status = 'APPROVED'`, does **not** set `orders.status` to `'PAID'` or `'PAID_STOCK_REVIEW'`, does **not** consume stock, does **not** set `mp_checkout_attempts.state = 'ACCREDITED'`, and does **not** insert `PAYMENT_ACCREDITED` or emit `mp_verified_business_events` (RED: unpatched `accredit` mutates payment, stock, order, attempt, and commercial applications).
  2. **Prior unpaid application blocks `accredit` (even without a fence row)**: Given an order with `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` in `mp_order_commercial_applications`, a later `ACCREDIT` does not set `payments.status = 'APPROVED'` or `orders.status IN ('PAID', 'PAID_STOCK_REVIEW')`, does not consume stock, and does not emit `PAYMENT_ACCREDITED` / `mp_verified_business_events`.
  3. **Prior accreditation blocks `terminateUnpaid`**: Given an order with `PAYMENT_ACCREDITED` in `mp_order_commercial_applications`, invoking `terminateUnpaid` for a competing/late `REJECT` or `CANCEL` does not mutate `payments.status`, does not set `orders.status = 'CANCELLED'`, does not set `mp_checkout_attempts.state = 'TERMINAL_UNPAID_VERIFIED'`, and does not insert `PAYMENT_REJECTED`/`PAYMENT_CANCELLED` (RED: unpatched `terminateUnpaid` updates `mp_checkout_attempts` and inserts the unpaid application).
  4. **Worker conflict boundary (zero loyalty DML)**: The worker runs as `storecore_runtime` (which has no loyalty DML and no `EXECUTE` on `loyalty_terminal_settle`). Both worker contradictions (`accredit` after fence/unpaid; `terminateUnpaid` after `PAYMENT_ACCREDITED`) refuse the payment/order/attempt/stock/commercial-application mutation, may record an existing `mp_order_incidents` row for operational visibility, and perform **zero loyalty DML**. (`LoyaltyReconciliationState.BLOCKED_CONFLICT` is persisted exclusively inside owner-invoked `public.loyalty_terminal_settle(UUID, BIGINT)` in E3-T4.)
- **GREEN implementation**:
  - Update `MpOrderApplicationWorker.accredit` and `MpOrderApplicationWorker.terminateUnpaid` under the existing `orders FOR UPDATE` -> `mp_checkout_attempts FOR UPDATE` lock order to check `loyalty_unpaid_retry_fences` and all order-wide `mp_order_commercial_applications` rows (`PAYMENT_ACCREDITED`, `PAYMENT_REJECTED`, `PAYMENT_CANCELLED`) before any payment/order/attempt/stock mutation.
  - Extract pure conflict-classification rules into a closed domain helper (`MpOrderCommercialPolicy` / closed decision type, no raw status strings).

### E3-T2 — Payment Entry-Point Fence Enforcement (`create`, `start`, `retry`, `redirect`, `recover`)

- **RED tests first** (`MpCheckoutAttemptPolicyTest` + `MpOrdersCheckoutIntegrationTest` + `JdbcCartService` checkout/attach tests):
  1. **Domain policy**: `MpCheckoutAttemptPolicy.start(...)` and `MpCheckoutAttemptPolicy.propose(...)` fail closed (`Blocked`) when `unpaidRetryFenced = true` (even if latest attempt is `TERMINAL_UNPAID_VERIFIED`), while preserving existing `TERMINAL_UNPAID_VERIFIED -> CreateNew` behavior only when `unpaidRetryFenced = false`.
  2. **`prepare` (create)**: Calling `MpCheckoutAttemptService.prepare(orderId, key)` when `loyalty_unpaid_retry_fences` (or a discounted order's `PAYMENT_REJECTED`/`PAYMENT_CANCELLED` / `RELEASED` fence condition) exists fails closed and inserts zero rows in `mp_checkout_attempts`.
  3. **`startForLocalOrder` (start/retry)**: Calling `MpCheckoutAttemptService.startForLocalOrder(orderId)` (including via `JdbcCartService.attachRemoteCheckout`) on a fenced order returns `null` without creating an attempt, posting to `OfficialOrderCommandPort`, or returning a redirect URL.
  4. **`postAndBind` / `bind` (redirect)**: Calling `postAndBind` or `bind` when a fence exists (including a race where a fence is committed before `bind` acquires `orders FOR UPDATE`) blocks transition to `READY_FOR_REDIRECT` and withholds any `checkoutUrl`.
  5. **`recover` (recovery)**: Calling `MpCheckoutAttemptService.recover(attemptId)` on a fenced order fails closed without binding a `provider_order_id` or returning `READY_FOR_REDIRECT`.
- **GREEN implementation**:
  - Extend `MpCheckoutAttemptPolicy` (`start`, `propose`, `bind`/fence check) with explicit closed fence input (`AttemptBlockReason.UNPAID_RETRY_FENCED` or dedicated closed reason) and enforce `SELECT 1 FROM loyalty_unpaid_retry_fences WHERE order_id = ?` (and prior-unpaid/bound checks where applicable) inside `orders FOR UPDATE` transactions across `selectLatestAttempt`, `startForLocalOrder`, `prepare`, `postAndBind`, `bind`, and `recover` in `MpCheckoutAttemptService.kt`.

### E3-T3 — Forward Schema `V51` & Closing the 4 Security Residuals

- **RED tests first** (`LoyaltyTerminalSettlementMigrationTest`, `LoyaltyAccreditationEvidenceMigrationTest`, and new E3 adversarial Postgres Testcontainers tests):
  - Prove each of the following fails on `V50` before adding `V51`:
    1. **Residual 1 (Fence vs sibling `PAYMENT_ACCREDITED`)**: On `V49`/`V50`, `loyalty_validate_unpaid_retry_fence()` allows inserting a fence row even when a sibling `PAYMENT_ACCREDITED` row exists for the same `order_id`. RED test proves `V51` rejects such an insert with SQLSTATE `23514` (and rejects when any `mp_order_reversal_cases` row exists, when any attempt is not unpaid-proven, or when `loyalty_reservation_states.state` for `NEW.reservation_id` is not `'RELEASED'` in the current transaction snapshot).
    2. **Residual 2 (V48 attempt closure vs post-witness attempt insert)**: On `V48`–`V50`, inserting a new `mp_checkout_attempts` row after a `loyalty_terminal_authority_witnesses` row (or `loyalty_unpaid_retry_fences` row) already committed succeeds without failing. RED test proves `V51` blocks inserting any new `mp_checkout_attempts` row when a `loyalty_unpaid_retry_fences` or `loyalty_terminal_authority_witnesses` row exists for that `order_id`, and `MpCheckoutAttemptService.prepare` acquires `orders FOR UPDATE` before `mp_checkout_attempts`.
    3. **Residual 3 (`fundedReversal` domain flag vs V48/V51 DB constraint)**: On `V48`–`V50`, inserting `loyalty_accredited_earning_outcomes` with `outcome = 'CREDITED'` succeeds even when an `mp_order_reversal_cases` row exists for an attempt of that `order_id` (across `OPEN`, `UNDER_REVIEW`, `RESOLVED`, `REJECTED`). RED test proves `V51` DB trigger rejects `CREDITED` (and `loyalty_earning_projections` positive issuance) whenever any `mp_order_reversal_cases` row exists for that order in **any** `review_status`.
    4. **Residual 4 (`loyalty_terminal_settle` `search_path` hardening)**: Prove `V49`'s `SET search_path = pg_catalog, public, pg_temp` exposes `public` in `pg_proc.proconfig` and would allow `public` shadowing if unqualified names were used. RED test proves `V51` sets `SET search_path = pg_catalog, pg_temp` on `public.loyalty_terminal_settle(UUID, BIGINT)` (and all new `V51` functions) and uses strictly schema-qualified `public.*` / `pg_catalog.*` references, verified against a `pg_temp` / `public` shadowing adversary.
    5. **Forward `V44` terminal states, binding closure, & `REDEEM` conservation**: On `V44`–`V50`, `loyalty_reservation_states` (`V44:180-182`) rejects `COMMITTED` and `revision = 3`, `loyalty_check_binding_state()` (`V44:305`) rejects settled `COMMITTED`/`RELEASED` states while a binding exists, and `loyalty_allocation_events` (`V41:66`) rejects `kind = 'REDEEM'`.
- **GREEN implementation (`V51__loyalty_bound_terminal_settlement.sql`)**:
  - Never modify `V41`–`V50`; drop and recreate only named constraints/triggers forward-only as done in `V44`/`V49`:
    - Update `ck_loyalty_reservation_state_d`, `ck_loyalty_reservation_history_d`, `loyalty_protect_reservation_state()`, `loyalty_validate_reservation_history()`, `loyalty_check_binding_state()`, and `loyalty_check_order_evidence()` to admit:
      - `PAYMENT_PENDING (r1) -> COMMITTED | RELEASED | RECONCILIATION_REQUIRED (r2)`
      - `RECONCILIATION_REQUIRED (r2) -> COMMITTED | RELEASED (r3)`
      - Terminal immutability for `COMMITTED`, `RELEASED`, `EXPIRED`; no self-transition history row on unchanged `RECONCILIATION_REQUIRED` recheck; `loyalty_checkout_bindings` valid across `PAYMENT_PENDING`, `RECONCILIATION_REQUIRED`, `COMMITTED`, `RELEASED`.
    - Extend `loyalty_allocation_events.kind` (`ISSUE`, `REVERSE`, `EXPIRE`, `REDEEM`), `loyalty_validate_evidence()`, and `loyalty_assert_lot_closure()` so `COMMITTED` creates `REDEEM` allocation events correlated to `loyalty_reservation_allocations` + `loyalty_checkout_bindings` + `loyalty_terminal_authority_witnesses` (`held -> redeemed`) and `RELEASED` first materializes due `free -> expired` expiry on implicated lots at post-lock `recorded_at = date_trunc('second', observed_at)` (matching `LoyaltyLotAllocator.expire`) and moves `held -> free` if `lot.expires_at > recorded_at` or `held -> expired` with an `EXPIRE` allocation event if `lot.expires_at <= recorded_at` in the same transaction, preserving `issued = free + held + redeemed + expired + reversed`.
    - Enforce explicit write ordering for fence insertion: `UPDATE public.loyalty_reservation_states SET state = 'RELEASED', ...` and `INSERT INTO public.loyalty_reservation_history` **must** execute before `INSERT INTO public.loyalty_unpaid_retry_fences` in the same transaction so `loyalty_validate_unpaid_retry_fence()` observes `'RELEASED'` in the active transaction snapshot.
    - Add bound settlement operational linkage, command receipts/audit, and `loyalty_reconciliation_cases` / case evidence supporting `OPEN | RESOLVED_EFFECT_APPLIED | RESOLVED_NO_EFFECT | BLOCKED_CONFLICT`, owned by `storecore_migrator` with `REVOKE ALL FROM PUBLIC, storecore_runtime`, append-only triggers, and deferred closure checks.
    - Close all 4 security residuals in `V51` (`loyalty_validate_unpaid_retry_fence`, post-witness/post-fence `mp_checkout_attempts` DB guard, reversal-case DB withhold trigger across `OPEN|UNDER_REVIEW|RESOLVED|REJECTED`, and `SET search_path = pg_catalog, pg_temp` + strictly qualified names).

### E3-T4 — Atomic Bound Settlement & Fence Insert (`public.loyalty_terminal_settle(UUID, BIGINT)`)

- **RED tests first** (Testcontainers Postgres + domain/application tests; baseline `V49` `42501` runtime-denial and single-signature checks remain preserved as regression invariants while the settlement tests below start RED against `V49`'s `0A000` stub):
  1. **Null handling & least-privilege contract**: Verify `NULL` arguments raise controlled `22023` (not `0A000`) once `loyalty_terminal_settle(UUID, BIGINT)` is replaced; verify `storecore_runtime` continues to be denied `EXECUTE` (`42501`) and direct DML on protected loyalty tables; verify exact single signature `(UUID, BIGINT)` with no stale overload.
  2. **Admission & exact replay / UUID collision**: Kill switch active/corrupt or unknown configuration denies mutation before any write (`ADMISSION_DENIED`); valid `TERMINAL_SETTLE` allowed in `ACTIVE`, `READ_ONLY`, `PAUSED`, `ERROR`, `DISABLED` when kill switch is `CLEAR`; exact replay of `(command_id, order_id)` returns original immutable JSONB receipt before state/clock checks; reused `command_id` with different `(actor, operation, aggregate, request_hash)` returns `IDEMPOTENCY_CONFLICT`.
  3. **Canonical total lock order, deadlock freedom & post-wait reread**: Acquire locks in exact global order matching `2-technical/spec.md`, `V45`, `V46`, and `V50`:
     1. `loyalty_admission_context('TERMINAL_SETTLE')` (configuration fencing)
     2. `pg_advisory_xact_lock(hashtextextended(p_command_id::text, 0))` + `loyalty_command_bindings` / replay check
     3. `orders FOR UPDATE` (existing order authority)
     4. `mp_checkout_attempts ORDER BY id FOR UPDATE`, `payments ORDER BY id FOR UPDATE`, plus `mp_order_commercial_applications`, `mp_order_notification_inbox`, `mp_order_reversal_cases`, `mp_order_incidents`, `loyalty_unpaid_retry_fences`, `loyalty_checkout_bindings`
     5. `loyalty_wallets FOR UPDATE` (wallet lock **before** reservation/state/lots, matching `V45` and `V46`)
     6. `loyalty_reservations FOR UPDATE`, `loyalty_reservation_states FOR UPDATE`, and `loyalty_reconciliation_cases FOR UPDATE` (when present)
     7. `loyalty_lots l JOIN loyalty_lot_partitions p ... ORDER BY l.id FOR UPDATE OF l, p` and `loyalty_reservation_allocations ORDER BY lot_id FOR UPDATE` (canonical `ORDER BY l.id` matching `V46` and `V50`)
     - After all lock waits, **reread** mutable facts (`orders`, `payments`, `mp_checkout_attempts`, `mp_order_commercial_applications`, `mp_order_reversal_cases`, `mp_order_incidents`, `loyalty_unpaid_retry_fences`, `loyalty_wallets`, `loyalty_reservation_states`, `loyalty_lots`/`partitions`) and reread `observed_at := clock_timestamp()`, computing `recorded_at := date_trunc('second', observed_at)`. Reject future `applied_at > observed_at`; set `accepted_at = recorded_at` and `expires_at = accepted_at + interval '31536000 seconds'`.
     - Include RED concurrency/deadlock tests racing `loyalty_terminal_settle` against `V45` `loyalty_prepare_checkout` and `V46` cancel/expire.
  4. **Bound `ACCREDITED` path**: Validates final bound snapshot (`AVAILABLE` only; bound `UNAVAILABLE` rejected/reconciled), runs due `free -> expired` expiry on implicated lots at `recorded_at`, commits `PAYMENT_PENDING (r1)` or `RECONCILIATION_REQUIRED (r2)` -> `COMMITTED (r2|r3)`, moves `held -> redeemed` + inserts `REDEEM` allocation events, persists `CREDITED` (with new V41 issuance linkage, `recovery_applied = 0`, `new_lot_issued = points`) or `ZERO_ELIGIBLE_EARNING` (no zero-point lot/ledger), **increments `loyalty_wallets.revision` by `+1` once for every effective `Settled` accreditation (`CREDITED` and `ZERO_ELIGIBLE_EARNING`)**, resolves any open reconciliation case to `RESOLVED_EFFECT_APPLIED`, and writes receipt + audit atomically.
  5. **Bound `VERIFIED_UNPAID` path + atomic fence insert**: Runs due `free -> expired` expiry on implicated lots at `recorded_at`, transitions `PAYMENT_PENDING (r1)` or `RECONCILIATION_REQUIRED (r2)` -> `RELEASED (r2|r3)` + writes `loyalty_reservation_history`, moves `held -> free` when `lot.expires_at > recorded_at` or `held -> expired` (+ `EXPIRE` allocation event) when `lot.expires_at <= recorded_at`, **increments `loyalty_wallets.revision` by `+1` once**, inserts one immutable `loyalty_unpaid_retry_fences` row in the **same** order-locked transaction (after the `RELEASED` state update), creates no earning outcome, resolves any open case to `RESOLVED_NO_EFFECT`, and writes receipt + audit atomically.
  6. **Uncertainty, reversal, `BLOCKED_CONFLICT`, & rollback**:
     - `PENDING` transitions `PAYMENT_PENDING (r1) -> RECONCILIATION_REQUIRED (r2)` once (no wallet revision increment); repeated unchanged recheck leaves reservation at `r2` with no history self-transition, no wallet revision increment, and returns deterministic `409` receipt.
     - Reversal case (`OPEN | UNDER_REVIEW | RESOLVED | REJECTED`) or `REFUNDED`/`CHARGED_BACK` payment withholds `CREDITED` (both in domain policy and V51 DB trigger) and opens/retains reconciliation.
     - Late accreditation on an already `RELEASED` + fenced order records `BLOCKED_CONFLICT` in `loyalty_reconciliation_cases` / evidence without reacquiring released units, without writing `CREDITED`, and without approving discounted payment.
     - Partial failure / overflow / closure violation rolls back the complete loyalty transaction without leaving partial ledger, lot, partition, fence, or receipt rows, and without rolling back committed payment evidence.
     - Historical `V48`/`V49`/`V50` upgrade preserves existing reservations, quotes, bindings, and receipts intact.
- **GREEN implementation**:
  - Replace the body of `public.loyalty_terminal_settle(p_command_id UUID, p_order_id BIGINT)` forward-only in `V51` (same signature, `SECURITY DEFINER`, `CALLED ON NULL INPUT`, `SET search_path = pg_catalog, pg_temp`, `storecore_migrator`-owned, `EXECUTE` revoked from `PUBLIC` and `storecore_runtime`), reusing `LoyaltyTerminalSettlementPlanner` semantics and exact `LoyaltyFingerprint.canonical` UTF-8 SHA-256 framing.

### E3-T5 — Typed Kotlin Boundary, Dormancy Proof, and Regression Verification

- **RED tests first**:
  - Architecture / dormancy test (mirroring `LoyaltyEarningProjectionDormancyTest`) proving any E3 settlement JDBC/application classes have zero `@Service`/`@Component`/`@Repository`/`@Bean`/`@Scheduled`/controller annotations and zero production callers until E4/activation, while `MpOrderApplicationWorker` and `MpCheckoutAttemptService` guards ARE wired and active.
- **GREEN implementation & full verification**:
  - Add pure domain/application/JDBC boundary types (`JdbcLoyaltyTerminalSettlement`, typed translator/receipt mapper) using closed domain enums/sealed types and one wire translator.
  - Run focused suites (`LoyaltyTerminal*`, `LoyaltyCheckout*`, `MpOrdersCheckoutIntegrationTest`, `LoyaltyEarningProjection*`, schema clean + upgrade suites), full `mvn -B test`, and repository hygiene (`node --test .github/scripts/repository-hygiene.test.mjs`, `node .github/scripts/repository-hygiene.mjs`, `git diff --check`).

---

## E3 Exit Gate (Before E2 Activation or E4)

E3 is complete only after:
1. All RED-first tests above pass locally (domain, PostgreSQL 16 Testcontainers clean + V40/V48/V49/V50->V51 upgrade, concurrency/lock/deadlock/rollback, and `SET ROLE storecore_runtime` least-privilege checks) and in full `mvn -B test`.
2. `V41`–`V50` checksums/contents remain byte-for-byte unchanged on `master`.
3. `public.loyalty_terminal_settle(UUID, BIGINT)` and `public.loyalty_project_unbound_earning(UUID, BIGINT, BIGINT, VARCHAR)` remain without runtime `EXECUTE` grants (`E2` remains unactivated until E3 lands on `master` and a subsequent reviewed activation cut grants execution).
4. Two independent `grok-4.7-medium` (or Sol) reviews (`architecture` and `security`) return `APPROVED` with no P0–P3 on the exact E3 PR head, hosted Verify passes 7/7 on that exact head, the PR merges pinned, and post-merge evidence is recorded.
