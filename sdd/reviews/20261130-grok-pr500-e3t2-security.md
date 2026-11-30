VERDICT: APPROVED

# PR #500 (PCC-015E3 E3-T2) — security / financial-integrity / concurrency review

- Provider: grok
- Model: grok-4.7-medium
- Effort: medium
- Reviewed head SHA: `33447567b8092423bbcaa7287e36dfb1518533b4` (`cursor/pcc015e3-t2-entry-fences-1de3`)
- Base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`origin/master`)
- SHA check: `git rev-parse HEAD origin/master` in `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\wt-e3-t2` returned those two values. They match the assigned SHAs. Merge-base is the base SHA.
- Review agent: bc-f54f2190-397e-5cad-8287-9a16db5b3dfa
- Read-only. No edits, commits, pushes, or GitHub writes.

## What was read, in order

- PR #500 title/body (`gh pr view 500 --repo AgustinFalcon/storecore`): fence every MP checkout entry point once `loyalty_unpaid_retry_fences` has a row; the two `sdd/reviews/20261130-grok-pr497-*` files are docs-only receipts for PR #497.
- SDD why: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` slice E3-T2 (lines 45–54), plus `AGENTS.md` and `sdd/STATUS.md` (E3 still required before any activation; this slice adds no writer, grant, scheduler, or route).
- Full `git diff origin/master...HEAD` (7 files, +261/−19): `MpCheckoutAttemptPolicy.kt`, `MpCheckoutAttemptService.kt`, `MpCheckoutAttemptPolicyTest.kt`, `MpOrdersCheckoutIntegrationTest.kt`, `LoyaltyCheckoutEvidenceMigrationTest.kt`, and the two PR #497 review receipts. No migration in this diff.

## Focused validations

- `C:\maven\bin\mvn.cmd -B -f backend/pom.xml test "-Dtest=MpCheckoutAttemptPolicyTest" "-Dsurefire.failIfNoSpecifiedTests=false"` from the worktree. Result: **BUILD SUCCESS**, `Tests run: 16, Failures: 0, Errors: 0, Skipped: 0`.
- Integration suites (`MpOrdersCheckoutIntegrationTest`, `LoyaltyCheckoutEvidenceMigrationTest`) were not re-run. CI owns the full suite. The integration assertions were read.

## Findings

Blocking: none.

Non-blocking:

1. **Post-commit URL window on replay (not a missing re-check).** `startForLocalOrder` reads the fence inside `selectLatestAttempt`'s `orders FOR UPDATE` transaction (`MpCheckoutAttemptService.kt:69-78`) and, on `ReturnExistingUrl`, returns that snapshot's URL after the transaction commits (`:53`). A fence insert cannot commit while that lock is held: `loyalty_unpaid_retry_fences.order_id` references `orders(id)` (`V49__loyalty_terminal_settlement_alignment.sql:17`), so the insert takes `FOR KEY SHARE` and waits. The leftover window is preemption after commit, the same class as `bind` returning its map after its own commit. `prepare` does re-check under the lock that covers the insert (`:83-118`, `FOR UPDATE OF o`, then `unpaidRetryFenced` before `propose`). A fence committed between the two transactions makes `prepare` throw and insert nothing.

2. **Provider POST sits outside the lock; bind re-checks.** `postAndBind` sets `POSTING` only after a locked fence read (`:144-150`), then calls `commands.create` after that transaction commits (`:151-153`). A fence committed in that gap can still reach the provider. It cannot leak a URL or bind: `bind` re-reads the fence under `orders FOR UPDATE` and then `mp_checkout_attempts FOR UPDATE`, and `allowsRemoteBinding` is false for every state when fenced (`MpCheckoutAttemptPolicy.kt:121-122`, service `:204-208`). The returned map has `checkoutUrl = null` and does not write `READY_FOR_REDIRECT`. `recover` matches this shape: locked read before `commands.search` (`:171-175`); `SearchDecision.Bind` goes through the same `bind`.

3. **Recovery/quarantine writers do not re-read the fence.** `markRecovery`, `markInconclusiveRecovery`, and `markQuarantined` (`:244-270`) lock the order and update attempt state with no second fence read. They run only after a provider call that already passed the pre-check, and only toward `RECOVERY_REQUIRED` or `QUARANTINED`. They do not set `provider_order_id`, `READY_FOR_REDIRECT`, or a URL. The next `start` / `prepare` / `postAndBind` / `recover` still sees the fence.

4. **`UNPAID_RETRY_FENCED` is an exception message, not the customer checkout body.** `prepare` throws `CommerceValidation(decision.reason.name)` (`MpCheckoutAttemptService.kt:118`). `CommerceExceptionAdvice.kt:54-55` publishes `CommerceException.message` as `errorCode`. The customer path does not do that: `CartController.kt:39` calls `JdbcCartService.attachRemoteCheckout` (`JdbcCartService.kt:218-223`), which only calls `startForLocalOrder` and `runCatching` drops failures. When the locked read already sees the fence, `start` returns `Blocked` and null without throwing (`MpCheckoutAttemptPolicy.kt:125`, service `:54`). The code would surface only if a future controller called `prepare` and let the exception out.

5. **Test fence seed is not a valid V49 row.** `insertUnpaidRetryFence` (`MpOrdersCheckoutIntegrationTest.kt:694-706`) sets `session_replication_role = replica` on a dedicated connection, which disables triggers and foreign keys, then interpolates `orderId` (a `Long`) and a random UUID. That does not mask the read-side assertion: the service uses other connections, with triggers on, and the tests assert no new attempt row and no provider call. It also does not prove `loyalty_validate_unpaid_retry_fence`. Production `storecore_runtime` has no insert privilege and cannot set that role. The `finally` restores `DEFAULT` before the connection is closed.

## Residual gaps (accepted for E3-T2)

- **Already-bound provider order and the notification worker.** If `provider_order_id` and `checkout_url` were stored before the fence, this slice stops a new replay (`start` returns null; `postAndBind` returns `checkoutUrl = null`). It does not clear the stored URL. The only production reader of that URL is `startForLocalOrder`. `MpOrderApplicationWorker` on this head does not read `loyalty_unpaid_retry_fences` (`accredit` at `MpOrderApplicationWorker.kt:138-191` still approves payment, consumes stock, and inserts `PAYMENT_ACCREDITED` for a bound attempt). A payment notification for an order that was bound before the fence still accredits. That is E3-T1, absent from this diff, and out of scope except as this interaction. A provider order created in the `postAndBind` gap and refused by `bind` stays unbound; the worker then quarantines `ATTEMPT_NOT_BOUND` (`:88-91`) and does not accredit it.
- **No production fence writer yet.** `storecore_runtime` is `SELECT`-only on the fence table (`V49` lines 52–56: `REVOKE ALL` from `PUBLIC` and `storecore_runtime`, then `GRANT SELECT`). The new statement is `SELECT EXISTS (SELECT 1 FROM loyalty_unpaid_retry_fences WHERE order_id=?)` (`MpCheckoutAttemptService.kt:287-288`), parameterized, no PII, no loyalty DML, no `EXECUTE` on `loyalty_validate_unpaid_retry_fence` or `loyalty_terminal_settle`. Entry points stay open until E3-T4 inserts a real row. `TERMINAL_UNPAID_VERIFIED` still maps to `CreateNew` when `unpaidRetryFenced` is false (`MpCheckoutAttemptPolicy.kt:133`).
- **Entry points do not also scan `mp_order_commercial_applications`.** A rejected or cancelled application without a fence row can still start an attempt. The plan's parenthetical is closed for this slice by the fence row, which V49 will not accept without that application. The database guard that rejects new `mp_checkout_attempts` after a fence is E3-T3 (`V51`), not this diff.
- **Lock order.** Unchanged and not inverted: `orders FOR UPDATE`, then `mp_checkout_attempts FOR UPDATE`. The fence read is a non-locking `SELECT` after the order lock. It does not take a loyalty row lock, so it does not add an `orders → attempts → loyalty` wait cycle. Fence inserts serialize on the order row via the foreign key.
- **`LoyaltyCheckoutEvidenceMigrationTest` stand-in is acceptable.** The test migrates a disposable container to V44 only (`LoyaltyCheckoutEvidenceMigrationTest.kt:30`). `reconcileProviderAndReporting` then runs `CREATE TABLE IF NOT EXISTS loyalty_unpaid_retry_fences(order_id BIGINT PRIMARY KEY)` (`:192`) so the V49-era `EXISTS` does not fail on a stage that predates the table. The table is empty, so the fence read is false and the V44 amount assertions still run. It is not the V49 table, it is not granted to `storecore_runtime`, and it does not replace or weaken the V44 constraints those assertions check.
- **PR #497 receipts** in `sdd/reviews/20261130-grok-pr497-e3t1-architecture.md` and `sdd/reviews/20261130-grok-pr497-e3t1-security.md` are documentation only. They were not treated as evidence for this head's code.

## Callers checked

Production references of `startForLocalOrder`, `prepare`, `postAndBind`, and `recover` on `MpCheckoutAttemptService`: the service itself and `JdbcCartService.attachRemoteCheckout`. No controller, worker, or scheduler calls `prepare`, `postAndBind`, or `recover` directly. `attachRemoteCheckout` cannot bypass the fence: it only uses the fenced `start` result, and a null or blank URL leaves the receipt without `checkoutUrl`.
