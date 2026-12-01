VERDICT: APPROVED

Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 9c33f7823c89a0bb48518c5ac252cdd4cf403da1
Base SHA: cd03d5df4ab297329233eb55d35610dacc1a0290
SHA check: match. `git rev-parse HEAD` = 9c33f7823c89a0bb48518c5ac252cdd4cf403da1 and `git rev-parse origin/master` = cd03d5df4ab297329233eb55d35610dacc1a0290 in worktree `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\wt-e3-t3` (branch `cursor/pcc015e3-t3-v51-residuals-1de3`). PR #502 head and base are those same SHAs.

Read in order:
1. PR #502 title/body (`gh` / GitHub API, read-only).
2. `AGENTS.md`.
3. `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` E3-T3 (lines 56-77) and E3-T4 lock order for residual context.
4. `sdd/wip/20261122-phase1-commercial-coordination/2-technical/spec.md` lines 240-270 (accreditation, `VERIFIED_UNPAID` fence, bound held units redeemable after quote TTL or lot expiry, lock order).
5. Full `git diff origin/master...HEAD` (20 files, +1151/-18). Full `V51__loyalty_bound_terminal_settlement.sql`. Full `LoyaltyBoundTerminalSettlementSchemaTest.kt`.
6. Then the writers and the constraints they depend on: `MpOrderApplicationWorker.kt`, `MpCheckoutAttemptService.kt`, `MpOrderCommercialConflictPolicy.kt`, `V4__mp_orders_checkout.sql` (application and reversal FKs), `V41` ledger/partition/allocation checks, `V42` allocation uniqueness, `V48` witness table, `V49` fence function grants/owner, `V50` projection writer lock section.

Validations:
- `C:\maven\bin\mvn.cmd -B -q -f backend/pom.xml test "-Dtest=LoyaltyBoundTerminalSettlementSchemaTest,LoyaltyEarningProjectionMigrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"` exit 0, wall about 250s.
- Surefire: `LoyaltyBoundTerminalSettlementSchemaTest` 1 test, 0 failures, 23.4s. `LoyaltyEarningProjectionMigrationTest` 3 tests, 0 failures, 60.1s. Postgres 16 Testcontainers.

Blocking findings: none.

## Round-1 fence race

Closed for every current writer.

`loyalty_validate_unpaid_retry_fence` (`V51` lines 210-241) is the first statement of the BEFORE INSERT trigger and takes `orders FOR UPDATE` before it reads applications, witnesses, reversal cases, or attempts. `FOR UPDATE` conflicts with the attempt guard's `FOR SHARE` (`V51` line 247) and with the foreign-key `FOR KEY SHARE` taken by any insert into `mp_order_commercial_applications.order_id` or `loyalty_terminal_authority_witnesses.order_id` (`V4` line 118, `V48` line 8). The round-1 hole was that `FOR SHARE` does not conflict with `FOR KEY SHARE`, so a fence and an accreditation could both pass their reads. That pair now conflicts.

Writers, and whether they lock the order before the insert the fence reads:

- `MpOrderApplicationWorker.apply` locks `orders FOR UPDATE` at line 97 before `accredit`, `terminateUnpaid`, or `reverse`. `accredit` locks again (line 143), then `MpOrderCommercialConflictPolicy.forAccredit` refuses a fence or an unpaid application (policy lines 32-36, worker lines 144-147) before the `PAYMENT_ACCREDITED` insert (lines 186-188).
- `MpCheckoutAttemptService.prepare` locks `orders FOR UPDATE OF o` (line 85), checks the fence (line 112), then inserts the attempt (line 130). The new trigger also rejects the insert if a fence or any witness already exists.
- `reverse` inserts `mp_order_reversal_cases` (worker lines 314-318) only after `apply`'s order lock. This table's FK is to `mp_checkout_attempts`, not `orders` (`V4` lines 165-167), so a lock-free insert would not block on the fence. There is no other production insert.
- `ACCREDITED` witnesses are not inserted from Kotlin. The only writer is dormant `loyalty_project_unbound_earning`, which locks `orders FOR UPDATE` (`V50` line 257), excludes a fence, an unpaid application, a reversal, and any checkout binding (`V50` lines 265-270), and only then inserts the witness (`V50` lines 398-399). Runtime has no `EXECUTE`. `loyalty_terminal_settle` is still the `0A000` stub, so there is no settlement writer yet.

DB protection is sufficient for the concurrent race those writers can actually run. While the fence transaction holds `FOR UPDATE`, an application or witness insert cannot finish its FK check, and an attempt insert cannot take `FOR SHARE`. After an accreditation, witness, non-terminal attempt, or reversal commits under the order lock, the fence's next read sees it and raises `23514`. After the fence commits, the attempt guard raises `23514` the other way. Accreditation the other way is refused by the worker's conflict check, which runs only after the worker has acquired the same order lock. A raw `PAYMENT_ACCREDITED` insert that skipped the worker would still succeed once the fence had committed: there is no trigger on `mp_order_commercial_applications` or on witnesses that rejects a row because a fence already exists. That is defense-in-depth for T4, not an open race with the current writers.

`fenceWaitsForOrderLock` (`LoyaltyBoundTerminalSettlementSchemaTest.kt` lines 107-127) is sound. The holder takes `orders FOR SHARE` and leaves the transaction open. The waiter inserts a fence with `lock_timeout` 300ms and gets `55P03`. The FK `FOR KEY SHARE` does not conflict with the held `FOR SHARE`, and the insert's `application_id=1` is never reached, so the timeout is the trigger's `FOR UPDATE`, not a validation or FK failure. It does not also drive `accredit` or `prepare` on the second connection. That broader proof remains an E3 concurrency test, as the PR says.

## SECURITY DEFINER

`V49` created `loyalty_validate_unpaid_retry_fence` owned by `storecore_migrator` and revoked `EXECUTE` from `PUBLIC` and `storecore_runtime`. `V51` replaces it with `SECURITY DEFINER` and `search_path=pg_catalog,pg_temp`. `CREATE OR REPLACE` keeps owner and grants. The privilege test denies `storecore_runtime` `EXECUTE` on this function; a restored `PUBLIC` execute grant would have failed that check.

The body only locks `orders` and reads. It writes nothing except returning `NEW` for the insert the caller already requested. Names are schema-qualified, and `pg_temp` is pinned last, so a caller temp object does not shadow `pg_catalog` or the qualified `public` relations. Direct execution outside a trigger has no `NEW`. Runtime cannot insert into `loyalty_unpaid_retry_fences` (`V49` revoke, `SELECT` only), so runtime cannot invoke the definer body to lock orders. The attempt guard is also `SECURITY DEFINER` for a real reason: runtime cannot read `loyalty_terminal_authority_witnesses`, and the guard must. It returns only a generic `23514`. Neither function grants a new read or write path.

## REDEEM after expiry

Allowed, and it does not double-spend.

`loyalty_validate_evidence` (`V51` lines 39-40) accepts `kind='REDEEM'` with a `REDEEM` ledger and does not compare `recorded_at` to `lot.expires_at`. The `EXPIRE` arm still requires `recorded_at >= expires_at`. A directional `REDEEM` ledger still fails the V41 direction check. The late-settlement fixture (`test` lines 252-261) commits a `REDEEM` at `2027-12-01`, after the fixture lot expiry `2027-11-26`, moving `held` to `redeemed`. Commit succeeding means `loyalty_assert_lot_closure` passed.

Closure (`V51` lines 174-206) blocks the three bad cases:

- Double-redeem: one `REDEMPTION` source per reservation (`V41` unique source), one ledger per source, one event per `(lot_id, ledger_id, kind)`, and one allocation row per `(reservation_id, lot_id)` (`V42` lines 21-22). `redeemed` events must equal the sum of `COMMITTED` allocation points, and `issued = free + held + redeemed + expired + reversed`. A second event overshoots that sum. The partial 500-vs-600 fixture fails `23514`.
- Freed units: a `REDEEM` event must match a `COMMITTED` allocation on that lot with the same points and `source_id` equal to that reservation id (`V51` lines 192-200). `RELEASED` is terminal in `loyalty_protect_reservation_state` (lines 74-78). The fixture that redeems without `COMMITTED` fails `23514`.
- Already expired units: an `EXPIRE` event keeps `expired` equal to the expire sum. Counting those same points again as `redeemed` makes `free` negative, which the partition check rejects. Held units may be redeemed after `expires_at` without an expire event. That is the spec, not a second spend of an expired bucket.

Closure does not force the T4 split (all `held` to `redeemed`, and only `free` to `expired`). A writer could expire part of a held balance and redeem the rest if the numbers still balance. Conservation holds; the settlement policy has to be enforced by `loyalty_terminal_settle`.

## Other residuals

- Attempt guard: BEFORE INSERT, `FOR SHARE`, rejects a fence or any witness, `23514`. Runtime `EXECUTE` revoked. Test covers fence, witness, a normal insert, and the guard as `storecore_migrator`.
- Reversal withhold: `CREDITED` outcomes and any projection row with a wallet, ledger, or lot are rejected for every `review_status`. `ZERO_ELIGIBLE_EARNING` and a projection row with all three null stay allowed, which matches the contract's withhold of `CREDITED` and of issuance. The projection fixture inserts the reversal under `session_replication_role=replica` only so the later origin-mode insert is the statement under test.
- `search_path`: the fifteen replaced or new functions, including the settle stub, store `search_path=pg_catalog, pg_temp`. The stub still raises `0A000`. No runtime `EXECUTE` on it.
- New tables `loyalty_settlement_receipts`, `loyalty_settlement_audit`, `loyalty_reconciliation_cases`, and `loyalty_reconciliation_case_events` are migrator-owned, revoked from `PUBLIC` and `storecore_runtime`, and append-only via `loyalty_reject_evidence_mutation`. Receipt closure requires the matching audit row. Case closure ties `OPEN` to `RECONCILIATION_REQUIRED`, `BLOCKED_CONFLICT` to `RELEASED` plus the fence, `RESOLVED_EFFECT_APPLIED` to `COMMITTED`, and `RESOLVED_NO_EFFECT` to `RELEASED`. `BLOCKED_CONFLICT` cannot be resolved (`revision=1` requires a previous `OPEN`). V41-V50 checksums are compared before V51, and the V50 suite stays pinned to target 50.

Non-blocking:

- `residualFourSearchPath` builds temp `loyalty_reservation_states` (`RELEASED`) and `mp_order_reversal_cases`, but the order is still `PAYMENT_PENDING` from `bound()`. The fence fails `23514` either way. The function body is qualified; the test does not by itself prove the shadow was ignored.
- `loyalty_check_lot_closure` is still the V42 wrapper with `public` in its search path. Its body only calls qualified `public.loyalty_assert_lot_closure`, which V51 hardens. V51 does not replace the wrapper.
- The privilege test does not query `proowner` for the replaced fence function. Owner and the V49 revoke survive `CREATE OR REPLACE`, and the runtime `EXECUTE` denial covers a restored public grant.

## Residual risks for T4/T5

- T4 must keep the published lock order, with `orders FOR UPDATE` held across the authority reread, the reservation update, and the fence insert. The fence trigger locks the order again in that same transaction.
- T4 is the first writer that will insert an `ACCREDITED` or `VERIFIED_UNPAID` witness for a bound order. It must refuse a fence that committed while it waited, and it must not insert `PAYMENT_ACCREDITED` or approve the payment on that path. The schema will not reject an accredited application or an accredited witness merely because a fence row already exists.
- A future reversal insert that does not lock `orders` can still commit beside an in-flight fence check. `reverse` does lock first. T4 should keep that protocol.
- Lot closure will not choose `held → redeemed` versus `held → expired`. T4 has to.
- Reconciliation has no one-open-case-per-order constraint, and a settlement receipt checks the command binding and snapshot type, not the resulting reservation state. T4's writer and tests own those invariants.
- Service-level fence-versus-accredit-versus-attempt races are not executed in this PR. `fenceWaitsForOrderLock` only proves the trigger lock.
