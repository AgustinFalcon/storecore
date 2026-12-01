VERDICT: APPROVED
Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 8b56bb54a9ab30b817f80ffc12f12ff39b8ba550
Base SHA: a846da7429798c70a1d6f20d6a324706266a7503

PR: https://github.com/AgustinFalcon/storecore/pull/514
Repo: C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-v53-reconciliation
Diff: `git merge-base a846da7429798c70a1d6f20d6a324706266a7503 8b56bb54a9ab30b817f80ffc12f12ff39b8ba550` returned `a846da7429798c70a1d6f20d6a324706266a7503`. GitHub base and head match those SHAs. Head parent is `d068975ab5c8ecaedbc858d72556d7f7f364e210`. No checkout, commit, or push. The PR body was treated as a claim.

Findings: none

## Scope

E31 residuals in `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` (fence, reversal withhold, fixed search path, REDEEM/EXPIRE instants, inert V49 stub, inert V52 v1, E2 unactivated) were checked against the full three-dot diff, not only `d068975..8b56bb5`.

The three-dot diff is 20 files. Production SQL is only `backend/src/main/resources/db/migration/V53__loyalty_terminal_reconciliation.sql`. The rest are the V53 migration test, Flyway pins from 52 to 53, and two already-merged #506 review notes. No `src/main/kotlin` production file changes. No `GRANT`.

`git diff a846da74 8b56bb5` is empty for `V41`–`V52`. A Python `subprocess` `git cat-file -p` compare of those blobs, base versus head, was equal. The same call on the V53 blob returned 9867 bytes and 0 CR. PowerShell was not used to read that blob.

## Privileges

Replaced function: `public.loyalty_validate_unpaid_retry_fence()`. The new body is `SECURITY DEFINER` with `SET search_path=pg_catalog,pg_temp`. `CREATE OR REPLACE` kept the V49 owner and ACL.

New functions, both `SECURITY INVOKER`: `public.loyalty_withhold_positive_issuance_for_reversal()` and `public.loyalty_validate_terminal_timestamp()`. V53 sets both `OWNER TO storecore_migrator` and `REVOKE ALL` from `PUBLIC` and `storecore_runtime`. No `GRANT`.

Catalog after V1–V52, then the exact V53 blob, on ephemeral `postgres:16-alpine` (container `sc514rev`, removed after the probes):

| function | prosecdef | owner | proconfig | proacl | runtime EXECUTE | PUBLIC EXECUTE |
| --- | --- | --- | --- | --- | --- | --- |
| loyalty_validate_unpaid_retry_fence | true | storecore_migrator | search_path=pg_catalog, pg_temp | {storecore_migrator=X/storecore_migrator} | false | false |
| loyalty_withhold_positive_issuance_for_reversal | false | storecore_migrator | search_path=pg_catalog, pg_temp | {storecore_migrator=X/storecore_migrator} | false | false |
| loyalty_validate_terminal_timestamp | false | storecore_migrator | search_path=pg_catalog, pg_temp | {storecore_migrator=X/storecore_migrator} | false | false |

`SET ROLE storecore_runtime` on the two new helpers and on `loyalty_terminal_settle_v1(NULL)` returned `42501`. `information_schema.routine_privileges` lists `EXECUTE` only for `storecore_migrator`.

Every table reference in the three bodies is `public.`-qualified. `isfinite` and `date_trunc` are unqualified. With `pg_temp.date_trunc(text, timestamptz)`, `pg_temp.isfinite(timestamptz)`, and the same two functions in `public` all raising if called, a whole-second `EXPIRE` still passed the statement, and a fractional uncorrelated `EXPIRE` still failed `23514` with `only terminal settlement evidence may use a fractional instant`. The shadow exceptions did not fire. `infinity` failed `23514` with `loyalty evidence instant must be finite`.

## What V53 does not replace

Across the V53 apply, `prosrc` md5 stayed:

- `loyalty_terminal_settle(uuid, bigint)` `b48912cfd23f5295614c2a8f73867464`
- `loyalty_terminal_settle_v1(jsonb)` `3c5f9a481a5d43c2579d334eef29e7bd`
- `loyalty_project_unbound_earning(uuid, bigint, bigint, character varying)` `9ede4f846c204771b32b00b816b16811`

As `storecore_migrator`, the V49 stub and the V52 v1 body still raise `0A000` (`LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED` and `LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED`). E2 runtime `EXECUTE` stays false. No production caller is in the diff.

The `date_trunc`/`recorded_at` checks dropped are only those on `loyalty_ledger` and `loyalty_allocation_events`. After V53, none remain. The new timestamp trigger is `BEFORE INSERT OR UPDATE` (`tgtype` 23) and covers finite plus whole-second, with the fractional exception below.

## Fractional EXPIRE

`loyalty_validate_terminal_timestamp` returns immediately when `date_trunc('second', recorded_at) = recorded_at`. Otherwise:

- Ledger `EXPIRE` requires an `EXPIRY` source whose `source_id` equals `loyalty_checkout_bindings.reservation_id::text`, that order's witness `observed_at` equal to `recorded_at` (`order_id` is unique on the witness table), and a reservation allocation whose lot has `recorded_at >= expires_at`.
- Allocation `EXPIRE` requires that ledger row, the same witness and source, `loyalty_reservation_allocations.lot_id = NEW.lot_id`, and `recorded_at >= expires_at` on that lot.

Live probes on the migrated database:

- Uncorrelated fractional `EXPIRE` and fractional `EARN`: `23514` fractional instant.
- Fractional `EXPIRE` whose `source_id` is not the reservation: `23514` fractional instant.
- Fractional `EXPIRE` allocation onto a different lot of the same wallet, with `expires_at` also at or before that instant: `23514` fractional instant.
- Fractional `EXPIRE` whose source is that reservation and whose allocation lot is that reservation's lot: inserted and the transaction committed (`CORRELATED_EXPIRE_OK`).
- Whole-second `EXPIRE` without a witness: statement accepted (`WHOLE_SECOND_EXPIRE_STATEMENT_OK`).

## Fence and reversal withhold

`loyalty_validate_unpaid_retry_fence` still requires `RELEASED` at `revision >= 2` and a same-snapshot history row at that revision with `to_state = 'RELEASED'`. It still rejects a `PAYMENT_ACCREDITED` application, an `ACCREDITED` witness, any `mp_order_reversal_cases` row for the order, and any attempt whose state is not `TERMINAL_UNPAID_VERIFIED`. Paid orders `PAID` and `PAID_STOCK_REVIEW` hit `unpaid retry fence rejects paid or contradictory payment authority`.

Paid payments are rejected on both paths. The bound payment must be `PENDING`, `REJECTED`, or `CANCELLED`, so `APPROVED`, `REFUNDED`, and `CHARGED_BACK` fail the correlation check (`23514`). A second `APPROVED` payment, while the bound payment stayed `PENDING`, hit the explicit paid-authority check (`23514`).

Probes:

- Fence after `RELEASED` state and before the history insert: `23514` `unpaid retry fence requires the released reservation history`.
- Second attempt `AWAITING_RESULT` (attempt guard disabled only for that insert): `23514` `unpaid retry fence requires every attempt to be unpaid verified`.
- Sibling `PAYMENT_ACCREDITED`: `23514` accreditation forbidden.
- Reversal case: `23514` reversal forbidden.
- `PAYMENT_ACCREDITATION` source insert with review status `OPEN`, `UNDER_REVIEW`, `RESOLVED`, and `REJECTED`: `23514` `reversal case withholds positive earning issuance`.
- `EARN` ledger insert after the source row already existed and a `RESOLVED` reversal was added later: same `23514`.

The attempt-authority guard was re-enabled by rollback (`tgenabled = O`) before the container was removed.

`PENDING` on the bound payment still passes the fence. That is the correlation allow-list and the migration test's success path. It is not a paid status. The domain policy is stricter (`REJECTED` or `CANCELLED` matching the unpaid transition). This cut does not claim that stricter match, and the inert `0A000` writer is unchanged. Not filed.

Maven was not run. The pass is the blob compare plus these catalog and row probes.
