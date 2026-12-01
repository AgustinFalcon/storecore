VERDICT: APPROVED

Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 9c33f7823c89a0bb48518c5ac252cdd4cf403da1
Base SHA: cd03d5df4ab297329233eb55d35610dacc1a0290
SHA check: MATCH. `git rev-parse HEAD` = 9c33f7823c89a0bb48518c5ac252cdd4cf403da1 and `git rev-parse origin/master` = cd03d5df4ab297329233eb55d35610dacc1a0290 on worktree `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\wt-e3-t3`, branch `cursor/pcc015e3-t3-v51-residuals-1de3`. HEAD commit subject: `fix(loyalty): unpaid fence takes order lock before validating (E3-T3 security review)`.

## What was read, in order

1. `gh pr view 502 --repo AgustinFalcon/storecore` (open; title `feat(loyalty): V51 bound terminal settlement schema and V50 residual fixes (PCC-015E3-T3)`).
2. SDD why: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` guardrails and E3-T3 (lines 1–77, exit gate 115–121) and `sdd/wip/20261122-phase1-commercial-coordination/2-technical/spec.md` PCC-014 / PCC-015E0 (lines 238–272), including “Bound held units remain redeemable after quote TTL or original lot expiry” and the exact reservation paths.
3. Full `git diff origin/master...HEAD` (20 files, +1151/−18): `V51__loyalty_bound_terminal_settlement.sql` (414 lines, read in full), `LoyaltyBoundTerminalSettlementSchemaTest.kt` (read in full), seventeen `50`→`51` schema-version assertion bumps, `LoyaltyEarningProjectionMigrationTest` default target pinned to `"50"`, and the carried #500 review receipts. Compared the replaced functions with published `V41` ledger/lot closure, `V42` reservation closure and `loyalty_check_lot_closure`, `V44` state/binding/order-evidence/`loyalty_assert_lot_closure`, `V49` fence and `loyalty_terminal_settle` stub, and `V50` projection receipt shape.
4. Validations below. Only then this verdict.

## Validations

- `C:\maven\bin\mvn.cmd -B -q -f backend/pom.xml test "-Dtest=LoyaltyBoundTerminalSettlementSchemaTest,LoyaltyEarningProjectionMigrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"` from the worktree. Exit 0. Elapsed ~248s. Flyway log shows migrate to version 51 (`loyalty bound terminal settlement`) and, for the pinned projection test, “Successfully applied 50 migrations … now at version v50” followed by validate of 51 migrations and “Schema public is up to date” at version 50. Quiet Surefire produced no failure.
- `git diff origin/master...HEAD --stat -- backend/src/main/resources/db/migration`: only `V51__loyalty_bound_terminal_settlement.sql` (+414). V41–V50 are byte-for-byte unchanged on this diff.

## Round-1 blocking item

Resolved. On `9003297` a REDEEM at or after `lot.expires_at` was rejected. At `9c33f78`, `loyalty_validate_evidence` still requires `NEW.recorded_at>=l.expires_at` only for `kind='EXPIRE'`. The REDEEM arm is `(NEW.kind='REDEEM' AND e.movement='REDEEM')` with no lot-expiry predicate (`V51__loyalty_bound_terminal_settlement.sql:39-40`).

`loyalty_assert_lot_closure` equates `p.redeemed` to REDEEM events and to COMMITTED allocation points and does not reject a post-expiry redeem (`:173-206`). History still forbids an early `EXPIRED` transition and does not forbid `COMMITTED` after `loyalty_reservations.expires_at` (`:89-96`). Binding still requires `bound_at<expires_at` for the original bind (`:114-117`), so the quote window constrains the bind, not later redemption of held units.

`LoyaltyBoundTerminalSettlementSchemaTest.redemptionEvidence` commits `COMMITTED` at `2027-12-01T00:00:00Z` (`:252-262`) against a lot that expires `2027-11-26` (`:570`) and a quote that expires `2026-11-26T00:15:00Z` (`:556`). That case is inside the suite that just passed. A REDEEM allocation hung on an `EXPIRE` ledger is still `23514` (`:245-251`). `REDEEM` with a direction still fails the published V41 direction check.

## Architecture / data-model / SDD

E3-T3 scope matches the plan: one forward migration, no edits to V41–V50, no runtime `EXECUTE` on `loyalty_terminal_settle`, stub body still `0A000` (`privileges` asserts that), no scheduler/route/bean. `loyalty_check_lot_closure` (V42) already delegates to `loyalty_assert_lot_closure`, so replacing the asserter is the closure the partition and allocation triggers actually run. `loyalty_check_ledger_closure` (V41:165-176) sums every allocation on a ledger with no kind filter, so a REDEEM ledger cannot absorb EXPIRE points and an EXPIRE ledger cannot absorb REDEEM points; the evidence trigger plus `UNIQUE(lot_id,ledger_id,kind)` and the source/points FK keep one redemption ledger’s points equal to its REDEEM events. Leaving that function unedited is correct.

State machine matches spec and plan: `QUOTED r0 → RELEASED|EXPIRED|PAYMENT_PENDING r1`; `PAYMENT_PENDING r1 → COMMITTED|RELEASED|RECONCILIATION_REQUIRED r2`; `RECONCILIATION_REQUIRED r2 → COMMITTED|RELEASED r3`. Protector, CHECKs, and history agree (`V51:54-97`). Terminal states have no outgoing edge. A same-state `RECONCILIATION_REQUIRED` update is rejected (test `:207-208`). `RELEASED` revision 1 stays the unbound cancel; payment-bound `RELEASED` is revision `>=2` and keeps its binding (`:109-111`). `loyalty_check_order_evidence` admits `COMMITTED` and payment-bound `RELEASED` on the existing binding (`:149-151`).

Residuals:

- Residual 1. `loyalty_validate_unpaid_retry_fence` is `SECURITY DEFINER` with `search_path=pg_catalog,pg_temp` and `orders FOR UPDATE` before any read (`V51:210-213`). It requires `RELEASED` and `revision>=2`, no `PAYMENT_ACCREDITED` application, no `ACCREDITED` witness, no reversal case, and every attempt `TERMINAL_UNPAID_VERIFIED`, all `23514` (`:230-239`). Owner stays `storecore_migrator` from V49 (`CREATE OR REPLACE` does not change owner); V49 already revoked `EXECUTE` from `PUBLIC` and `storecore_runtime`. `fenceWaitsForOrderLock` (`:107-127`) holds `orders FOR SHARE` on another connection and expects SQLSTATE `55P03` under `lock_timeout`. That test passed in this run.
- Residual 2. `BEFORE INSERT` on `mp_checkout_attempts` takes `orders FOR SHARE` and rejects when a fence or any terminal witness exists (`:244-254`). Checkout already locks `orders FOR UPDATE` before inserting an attempt (`MpCheckoutAttemptService.kt:70,85,282`, on this branch from E3-T2), so the trigger’s share lock is the same transaction’s lock, not a new deadlock edge. The guard is proven as the superuser and as `storecore_migrator` (`:129-147`). There is no `GRANT INSERT` on `mp_checkout_attempts` to `storecore_runtime`; revoking `EXECUTE` on the guard from runtime matches the other loyalty trigger functions.
- Residual 3. `CREDITED` outcomes and projections that carry wallet/ledger/lot are rejected for every `review_status` (`:257-276`). `ZERO_ELIGIBLE_EARNING` with a null issuance triple still inserts (test `:158-159`). That matches the V50 projection CHECK, which treats a null triple as non-issuance.
- Residual 4. `ALTER FUNCTION loyalty_terminal_settle SET search_path=pg_catalog,pg_temp` (`:8`) and every replaced or new V51 function pins the same path and schema-qualifies `public.*`. The test asserts `proconfig` for the hardened list (`:22-29,175-178`). The shadowing case builds `pg_temp` copies and still gets `23514` from the public `PAYMENT_PENDING` row (`:175-192`).

New tables are append-only via `loyalty_reject_evidence_mutation`, owned by `storecore_migrator`, with `REVOKE ALL` from `PUBLIC` and `storecore_runtime` (`:392-414`). Settlement receipts mirror the V50 projection pair (command `SYSTEM` / actor `1` / `TERMINAL_SETTLE` / `ORDER`, deferred audit closure). Reconciliation states are the closed contract set `OPEN|BLOCKED_CONFLICT|RESOLVED_EFFECT_APPLIED|RESOLVED_NO_EFFECT`. Deferred closure ties `OPEN` to `RECONCILIATION_REQUIRED`, `BLOCKED_CONFLICT` to `RELEASED` plus the fence, `RESOLVED_EFFECT_APPLIED` to `COMMITTED`, and `RESOLVED_NO_EFFECT` to `RELEASED` (`:368-390`). `BLOCKED_CONFLICT` cannot take a resolution revision (`:359-362`). The projection test’s new default target `"50"` keeps V50 semantics off the V51 withhold triggers.

## Findings

Blocking: none.

Non-blocking:

- `V51__loyalty_bound_terminal_settlement.sql:323` — reconciliation `reason` is a closed author set (`PAYMENT_PENDING|REVERSAL_WITHHELD|AUTHORITY_UNAVAILABLE|LATE_ACCREDITATION_AFTER_RELEASE|EVIDENCE_UNAVAILABLE`), not spec kind `RESERVATION_AUTHORITY|EARNING_AUTHORITY|CORRECTION_AUTHORITY|HELD_CORRECTION` (`2-technical/spec.md:244`). The plan’s required state set is what this slice persists. The PR already says a later change is a V52. No typed effect column; E3-T5 owns the Kotlin boundary.
- `V51__loyalty_bound_terminal_settlement.sql:192-200` — REDEEM closure correlates the committed reservation allocation and `source_type='REDEMPTION'` / `source_id=reservation_id`. It does not require `loyalty_terminal_authority_witnesses`. That correlation belongs to the T4 writer, which is still the `0A000` stub.
- `V51__loyalty_bound_terminal_settlement.sql:379-383` — `RESOLVED_NO_EFFECT` requires `RELEASED` and does not require the unpaid fence. `BLOCKED_CONFLICT` does require the fence (`:380-381`). A fenceless payment-bound release can still be recorded as no-effect until T4 writes both in one transaction.
- `V51__loyalty_bound_terminal_settlement.sql:318-325` — no uniqueness on `order_id`, so two cases for one order are representable. “An open case blocks a second effect” is writer policy, not a constraint.
- `V42__loyalty_reservation_evidence.sql:104-111` — `loyalty_check_lot_closure` still has `search_path=pg_catalog,public,pg_temp`. Its body only `PERFORM`s schema-qualified `public.loyalty_assert_lot_closure`, which V51 redefines with the hardened path. Not a shadowing hole.
- `V51__loyalty_bound_terminal_settlement.sql:95` — history rejects `recorded_at<previous_at`, so equal instants are allowed (non-decreasing, same predicate style as V42). Second-truncated settlement can record two revisions in one second.
- Witness insert is not order-locked by V51. The attempt guard locks the order (`:247`); a witness writer that does not lock `orders` can still race an attempt under READ COMMITTED. The PR states this honestly: the fence/accreditation race is the order-lock protocol plus `fenceWaitsForOrderLock`; a full fence-vs-accredit-vs-attempt service race is later E3 concurrency proof, not this schema slice.

## Residual gaps

T4 still replaces `loyalty_terminal_settle` (same signature, no runtime `EXECUTE`). T5 still adds the typed boundary and dormancy proof. E2 stays unactivated. The reason vocabulary, witness-less REDEEM rows, fenceless `RESOLVED_NO_EFFECT`, and multi-case cardinality are representable until that writer lands; none of them reopens the round-1 expiry defect or the four V50 residuals this migration claims to close.
