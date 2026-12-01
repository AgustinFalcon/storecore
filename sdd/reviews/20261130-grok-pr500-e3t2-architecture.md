VERDICT: APPROVED

# PR #500 (PCC-015E3 E3-T2) — architecture / domain-model review

- Provider: grok
- Model: grok-4.7-medium
- Effort: medium
- Reviewed head SHA: `33447567b8092423bbcaa7287e36dfb1518533b4` (`cursor/pcc015e3-t2-entry-fences-1de3`)
- Base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`origin/master`)
- SHA check: `git rev-parse HEAD origin/master` in `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\wt-e3-t2` matches both assigned SHAs. They do not differ.
- Review agent: bc-d0a48bbd-f1cb-51b3-95b7-b93adec6ca83
- Read-only. No edit, commit, push, merge, or GitHub write.

## What was read, in order

1. PR #500 title and body (`gh pr view 500 --repo AgustinFalcon/storecore`): fence every checkout entry once `loyalty_unpaid_retry_fences` has a row, read under `orders FOR UPDATE`, so a fenced order cannot be re-paid.
2. SDD why: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` slice E3-T2 (lines 45–54), plus `AGENTS.md` and `sdd/STATUS.md`. E3-T2 is the entry-point fence only. The legal fence insert, V51, and the DB attempt guard stay in E3-T3/E3-T4. E2 stays dormant.
3. Full `git diff origin/master...HEAD` (7 files, +261/−19). The two `sdd/reviews/20261130-grok-pr497-e3t1-*` files are receipts for already-merged-pending PR #497. Docs only; they do not change this verdict. Implementation commit is `68a7183`. Head `3344756` only adds those receipts.

## Focused validations

- Ran: `C:\maven\bin\mvn.cmd -B -f backend/pom.xml test "-Dtest=MpCheckoutAttemptPolicyTest" "-Dsurefire.failIfNoSpecifiedTests=false"`
- Result: BUILD SUCCESS. `MpCheckoutAttemptPolicyTest`: Tests run: 16, Failures: 0, Errors: 0, Skipped: 0.
- Not re-run (CI / author-attested): `MpOrdersCheckoutIntegrationTest`, `LoyaltyCheckoutEvidenceMigrationTest`. This review did not execute the Postgres fence seed.

## Architecture

Closed domain. `AttemptBlockReason.UNPAID_RETRY_FENCED` is a new enum constant (`MpCheckoutAttemptPolicy.kt:190`). `propose` returns `Blocked(UNPAID_RETRY_FENCED)` before attempt-number, idempotency, and active-attempt rules (`:33`). `start` takes a required `unpaidRetryFenced: Boolean` with no default (`:124-125`) and returns the existing sealed `CheckoutAttemptStartDecision.Blocked` before `CreateNew`, `RetryCreate`, or `ReturnExistingUrl`. `ProposeAttemptInput.unpaidRetryFenced` is required (`:159-160`); the only production constructor is the service, and it passes the SQL read. `allowsRemoteBinding(state, fenced)` is `!fenced && state.allowsRemoteBinding` (`:121-122`). Unknown attempt wire still becomes `CheckoutAttemptState.UNKNOWN` via `fromWire` (`:184`), and `UNKNOWN` neither redirects nor binds. The policy file has no Spring, JDBC, or other I/O.

Layering. The domain decides. `MpCheckoutAttemptService` (infrastructure) reads `SELECT EXISTS (... loyalty_unpaid_retry_fences WHERE order_id=?)` (`:287-288`) and passes a boolean in. Non-fenced decisions are the previous `start`/`propose`/`allowsRemoteBinding` branches unchanged.

Lock order. Every entry reads the fence inside the transaction that already holds `orders FOR UPDATE`:

- `selectLatestAttempt` / `startForLocalOrder`: order lock, then fence, then latest attempt (`:69-78`, used at `:45-52`).
- `prepare`: `FOR UPDATE OF o`, then attempt snapshot, then fence, then `propose` (`:83-113`). The insert is in that same transaction, so a fenced `prepare` throws `CommerceValidation(UNPAID_RETRY_FENCED)` and writes nothing.
- `postAndBind`: `lockAttemptOrder` (attempt id lookup, then `orders FOR UPDATE`), then fence, and only then the `POSTING` update (`:144-149`). Provider `commands.create` runs only if that transaction returns not-fenced (`:150-153`).
- `recover`: same lock, fence read, return before `commands.search` (`:171-175`).
- `bind`: fence read under the order lock before `mp_checkout_attempts FOR UPDATE` and before any `provider_order_id` / `checkout_url` / `READY_FOR_REDIRECT` write (`:204-216`).

V49's fence row references `orders(id)` (`V49__loyalty_terminal_settlement_alignment.sql:17`), so an insert takes `FOR KEY SHARE` on the order and cannot commit while this transaction holds `FOR UPDATE`. The fence read is a plain `SELECT` (no extra row lock). Lock acquisition stays orders, then attempts. That matches E3-T2's "orders first" rule. The loyalty table is not locked and is not written.

Entry points when the row is already visible under that lock:

- `prepare` does not insert.
- `startForLocalOrder` returns null and does not call `prepare` or `postAndBind`. `JdbcCartService.attachRemoteCheckout` (`JdbcCartService.kt:218-223`) only copies a non-blank URL from that method onto a receipt whose `checkoutUrl` defaults to null, so a fenced start adds no redirect. A race that makes `prepare` throw is swallowed by the existing `runCatching` and still returns the receipt without a URL.
- `postAndBind` and `recover` do not call the provider and return `checkoutUrl = null`.
- `bind` does not persist `provider_order_id` and does not return a stored URL.

`CheckoutAttemptState.entries` is covered by the policy tests for both `start` and `allowsRemoteBinding`. `TERMINAL_UNPAID_VERIFIED` still proposes `Create` and `start` still returns `CreateNew` when `unpaidRetryFenced` is false (`MpCheckoutAttemptPolicyTest.kt:22` and `:55`).

Tests. The new policy tests assert a decision per state, not a mirror of the implementation. The integration test expects `UNPAID_RETRY_FENCED` rather than `ACTIVE_ATTEMPT_EXISTS`, so a missed fence read fails. It compares attempt rows, `provider_order_id`, and `Fakes.createRequests` before and after `prepare`, `startForLocalOrder`, `postAndBind`, and `recover`, including a URL that was `READY` before the fence (`MpOrdersCheckoutIntegrationTest.kt:614-678`). RED-first is not a separate commit (tests and production land together in `68a7183`); the new `start` parameter would not compile on the old signature, and the integration assertions would fail if the service ignored the row.

Fixture honesty. `insertUnpaidRetryFence` (`:694-706`) sets `session_replication_role = replica` on one pool connection, inserts, and resets the role in `finally`. That bypasses V49's `loyalty_validate_unpaid_retry_fence` (the trigger requires a bound discounted order and a `PAYMENT_REJECTED`/`PAYMENT_CANCELLED` application). The comment says so. The tests check the read side. The legal insert remains E3-T3/V51. `LoyaltyCheckoutEvidenceMigrationTest` stays targeted at V44 and creates an empty `loyalty_unpaid_retry_fences(order_id BIGINT PRIMARY KEY)` stand-in (`:191-192`) so the new `EXISTS` does not fail the pre-V49 schema. The stand-in is empty, so those assertions stay on the non-fenced path. Flyway history is not rewritten.

## Findings

Blocking: none.

Non-blocking:

1. `MpCheckoutAttemptService.kt:144-166` and `:169-180`. The fence transaction commits before `commands.create` / `commands.search`. A fence that commits in that gap is still sent to the provider. `bind` (`:204-208`) takes `orders FOR UPDATE` again and will not write `provider_order_id` or return a URL. This is the race E3-T2 names for `bind`. There is no concurrent test of that interleaving.
2. `MpCheckoutAttemptService.kt:45-53`. `ReturnExistingUrl` uses the snapshot from `selectLatestAttempt` after that transaction has committed. A fence committed in that gap can still be replayed once. The next `postAndBind`/`bind` rechecks. No second reader of `checkout_url` exists outside this service.
3. `MpCheckoutAttemptService.kt:244-271`. `markRecovery`, `markInconclusiveRecovery`, and `markQuarantined` lock the order and do not re-read the fence. They cannot set a provider id or a checkout URL. They can still move attempt state if a fence appears during the provider call.
4. `MpOrdersCheckoutIntegrationTest.kt:1824` and `:644`. `Fakes.search` does not count calls. The recover test proves no row change and no create call. It would still pass if `recover` searched and `bind` then refused. The early return before `commands.search` is in the service (`:175`).
5. No test calls `JdbcCartService.attachRemoteCheckout` with a fence. Production checkout goes through it, and it only forwards `startForLocalOrder`.
6. `CheckoutAttemptStartDecision.Blocked` (`MpCheckoutAttemptPolicy.kt:148`) still carries no reason. `UNPAID_RETRY_FENCED` is visible on `propose` and on the `prepare` exception. `startForLocalOrder` maps every `Blocked` to null. That matches the E3-T2 wording for `start`.

## Residual gaps

- E3-T3/V51 is still the real fence insert and the DB guard that rejects a new `mp_checkout_attempts` row after a fence. This PR does not add that trigger. On V49 the seeded fence is not a legal row.
- E3-T1 worker guards are not in this diff. `origin/master` at the reviewed base still has `MpOrderApplicationWorker.accredit` / `terminateUnpaid` without a fence read. Accreditation of a checkout that already obtained a URL before the fence exists stays on #497, not on this PR.
- E3-T4 `loyalty_terminal_settle` and E2 activation are untouched. V41–V50 are untouched.
- Provider call and URL replay after the order lock is released, as in non-blocking findings 1 and 2.
