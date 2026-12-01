VERDICT: APPROVED
Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 8b56bb54a9ab30b817f80ffc12f12ff39b8ba550
Base SHA: a846da7429798c70a1d6f20d6a324706266a7503

Findings: none.

## What was read, in order

1. PR #514, open, title `feat(loyalty): reconcile terminal residuals in V53`. GitHub head `8b56bb54a9ab30b817f80ffc12f12ff39b8ba550`, base `a846da7429798c70a1d6f20d6a324706266a7503`, `mergeable` true, `mergeable_state` unstable. The body is a forward-only V53 reconciliation after inert V52: label the four V51 settlement and reconciliation tables `contract_generation = V51_SCAFFOLD`; require a visible `RELEASED` history row before the fence; reject paid or contradictory local payment authority; withhold positive `PAYMENT_ACCREDITATION` issuance and `EARN` rows while any reversal case exists; keep whole-second evidence and allow a fractional instant only for witness-correlated `REDEEM` or `EXPIRE`. Out of scope: replacing the V49 stub, replacing the V52 inert v1 body, activating E2, and editing published V41–V52.
2. Plan `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md`, E31 (lines 64–90), especially the REDEEM/EXPIRE vocabulary rule and the expiry predicate `recorded_at = observed_at >= lot.expires_at` (lines 84–87), plus E32/E33 item 1 (the V49 stub and the inert JSONB v1 body stay untouched) and exit-gate item 3. This cut adds no view, codec, or screen.
3. Full three-dot diff `a846da7429798c70a1d6f20d6a324706266a7503...8b56bb54a9ab30b817f80ffc12f12ff39b8ba550`. `git merge-base` of those two SHAs is `a846da7429798c70a1d6f20d6a324706266a7503`. Checkout was already at `8b56bb5` (`fix(loyalty): bind fractional EXPIRE evidence to its witness`); it was not switched. Two commits: `d068975` and `8b56bb5`. 20 files, +550/−18. Production SQL is only new `V53__loyalty_terminal_reconciliation.sql` (144 lines). The parent P2 was re-read against `d068975` and was not assumed fixed.
4. `LoyaltyTerminalReconciliationMigrationTest` (including the new EXPIRE cases at lines 65–72) and V51 `loyalty_validate_evidence` / `loyalty_assert_lot_closure`, V44 binding uniqueness, V48 witness uniqueness, and V41 append-only triggers.
5. The migration test was run after that read. Result below. It passed, including the EXPIRE cases. Skipped: 0.

## Validations

- `git diff --check` on the three-dot range: clean.
- `git diff --name-only` of `backend/src/main/resources/db/migration` is only added `V53__loyalty_terminal_reconciliation.sql`. `git diff --exit-code` on V41 through V52 is empty. Blob ids are identical at the base and at `8b56bb5`: V41 `44015345505cbc224f282365823143c854e41445`, V49 `65c1efeb0868cb2dd68ccff262fd4cac7aa1b6bd`, V52 `96b3746fdbd20d047dd5f53e2d1347b385b8092f`.
- From `backend`: `mvn -B -Dtest=LoyaltyTerminalReconciliationMigrationTest test`. Exit 0. `BUILD SUCCESS`. Surefire: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 17.01 s. Testcontainers `postgres:16-alpine`, PostgreSQL 16.14. Flyway applied 52 migrations to v52, then V53 to v53, then `validate` succeeded. This is a pass, not a skip.

## EXPIRE fix

The previous P2 was real on `d068975`: the ledger `EXPIRE` arm joined any allocation on the wallet whose lot was already due and whose reservation had a witness, without requiring `source_id` to be that reservation. The allocation arm then accepted `kind='EXPIRE'` on any lot once that ledger timestamp matched. V51 `loyalty_assert_lot_closure` balances `expired` quantities and still does not require the expired lot's reservation to be the witnessed one, so the old pair could commit.

At `8b56bb5` that path is closed in `loyalty_validate_terminal_timestamp`.

- Whole-second `recorded_at` still returns before either arm (`date_trunc('second', NEW.recorded_at) = NEW.recorded_at`). Historical whole-second `EXPIRE` and `REDEEM` do not gain a witness requirement. V51 `loyalty_validate_evidence` still requires an `EXPIRE` allocation to have `recorded_at >= lot.expires_at`. Non-finite instants still raise `23514`. Fractional `EARN`, `MANUAL_ADJUSTMENT`, `ISSUE`, and `REVERSE` still fall through to the exception.
- Fractional ledger `EXPIRE` now requires `source_type='EXPIRY'`, `loyalty_checkout_bindings.reservation_id::text = source_id`, a witness on that binding's `order_id` with `observed_at = recorded_at`, and a `loyalty_reservation_allocations` row of that same reservation whose lot satisfies `recorded_at >= expires_at`. `reservation_id` is the binding primary key and `order_id` is unique on both the binding and `loyalty_terminal_authority_witnesses`, so the source id is that order's one witnessed reservation. A due lot on another reservation of the wallet no longer satisfies the `EXISTS`.
- Fractional allocation `EXPIRE` is no longer accepted from the ledger timestamp alone. It requires that same source reservation, `loyalty_reservation_allocations.lot_id = NEW.lot_id`, `recorded_at` equal to the `EXPIRE` ledger instant, and `recorded_at >=` that lot's `expires_at`. A different lot, including another due lot on the same wallet that is not allocated to the witnessed reservation, fails the timestamp trigger before lot closure can balance it.
- `REDEEM` is unchanged: the ledger source id must be the bound reservation, and the allocation instant must equal the `REDEEM` ledger instant. Lot closure still requires that reservation to be `COMMITTED` on the allocated lot.

The new test, after V53, rejects a fractional `EXPIRE` whose source id is a random UUID (`23514`), rejects a fractional `EXPIRE` of another due lot on the same wallet that is not the reservation's allocation (`23514`, message contains `fractional`), and accepts `2027-11-26T00:00:00.500Z` on the reservation's own lot, which expires at `2027-11-26T00:00:00Z`. On published V52 the same fractional shape is still `23514`. Ledger and allocation rows stay append-only under `loyalty_reject_evidence_mutation`.

## Rest of the cut

V53 does not activate settlement or E2. It does not `CREATE OR REPLACE` `loyalty_terminal_settle(UUID, BIGINT)` or `loyalty_terminal_settle_v1(JSONB)`, and it has no `GRANT`. The test still expects the V49 body text `LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED`, the V52 body text `LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED`, runtime `EXECUTE` on `loyalty_project_unbound_earning(uuid,bigint,bigint,character varying)` false, migrator `0A000` on both settle calls, and runtime `42501` on v1. No production Kotlin file is in the diff.

The scaffold column, the fence history and paid-authority predicates, and the reversal withhold on `PAYMENT_ACCREDITATION` / `EARN` are the same shapes already reviewed on `d068975` aside from the timestamp function. They still match E31 residuals 1 and 3, and they do not replace the V49 stub or the V52 inert v1 body. New helpers are owned by `storecore_migrator`, use `search_path=pg_catalog,pg_temp`, and are revoked from `PUBLIC` and `storecore_runtime`. `pg_catalog` is first, so `isfinite` and `date_trunc` are not shadowed by `pg_temp`.

## Deferred, not findings

E31 codecs, the E32/E33 operational body, and E2 activation remain outside this claim. CI `mergeable_state` unstable is not treated as a pass.
