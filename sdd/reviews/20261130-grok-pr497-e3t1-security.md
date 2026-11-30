VERDICT: APPROVED

# PR #497 (PCC-015E3 E3-T1) — security review

- Provider: grok
- Model: grok-4.7-medium
- Effort: medium
- Reviewed code head: `b64c6927be9dfe1e3829de572f7f395bbd73b693` (`cursor/pcc015e3-t1-worker-guards-1de3`)
- Base: `25c8438c0314a3732766a6bc912fc6467d4ac12f` (`origin/master`)
- Review agent: bc-bdaf0435-4d9a-5568-a40a-bf1e47b7b1b2
- Scope of this record: the code under review is `b64c692`. The commit that adds this file is documentation only.

## Validations

- PR title and body read. SDD `E3-T1` read. Full `git diff origin/master...HEAD` read. Worker read in full.
- Privilege read: `V49` fence table grants `SELECT` only to `storecore_runtime`; `loyalty_terminal_settle` and `loyalty_validate_unpaid_retry_fence` remain revoked. `V4` commercial applications are immutable and FK to `orders`.

## Security checks

- Fail-closed: an unknown stored transition throws before any payment, order, attempt, or stock write. The transaction rolls back and the inbox is retried, never applied.
- No bypass by a second `provider_order_id` on the same order: history is keyed by `order_id`.
- Race: `orders FOR UPDATE` is held; fence and application inserts take a `FOR KEY SHARE` on the order row through immediate FKs, so they serialize behind the worker transaction.
- SQL is bound. No payload, signature, or token is written into quarantine or error strings; the reason is a constant.
- `accredit` and `terminateUnpaid` both return on conflict before any PAID/APPROVED/stock-consume path. Stock consume joins the same transaction.
- No new grant, no `EXECUTE`, no migration, no loyalty write.

## Findings

None (P0–P3).

## Residual gaps (accepted for E3-T1)

- Fence-row integration case is not committed (V49 cannot represent fence-only); covered at policy level, to be hardened in E3-T3.
- E3-T2 entry-point fences, E3-T3 `V51`, E3-T4 settlement, E3-T5 activation are out of this diff.
