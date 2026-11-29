VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: Cursor
- model requested: grok-4.7-medium-fast
- model reported by the runner: grok-4.7-medium
- effort: medium
- substitute-for: gpt-5.6-sol-medium (user-authorized)
- lane: security
- subject: PCC-015E0 contract on master after #477 and #479
- PR: #477 MERGED https://github.com/AgustinFalcon/storecore/pull/477
- merge commit: `ef8828dec4b3de2ad4811336dd2172c1f70ea232`
- head SHA reviewed: `4e0eaf0951628c9f0350a048d97f11b8a936cb5c`
- `origin/master` at review time matched that SHA
- prior manual-equivalent receipts on #477 were not counted

## Findings

- **P0.** `VERIFIED_UNPAID` releases the reservation and then allowed a later credit observation as `BLOCKED_CONFLICT` that would not reacquire units. No table stored the fence. `ux_mp_checkout_attempts_active` ignores `TERMINAL_UNPAID_VERIFIED`, and `accredit` sets `payments.status='APPROVED'` and the order to `PAID` or `PAID_STOCK_REVIEW` with no prior-status guard. The discounted payment could still be approved after the points were released.
- **P1.** The amendment required current attempt state `ACCREDITED` and current `payments.status='APPROVED'` on top of the immutable row. `terminateUnpaid` rewrites the attempt with no prior-state guard and can insert `PAYMENT_REJECTED` or `PAYMENT_CANCELLED` while an accredited row already exists. `accredit` can also set `APPROVED` after an unpaid row. Mutable status could then block or admit a credit the immutable rows had already decided.
- **P1.** `reverse` only inserts `mp_order_reversal_cases` at `UNDER_REVIEW`. It does not change payment status, order status, or loyalty. The contract withheld only a "proven" funded reversal, so an open case could still satisfy an `APPROVED` checklist.
- **P2.** Replay was bound to a command UUID, but V47 `ck_loyalty_command_authority` allows SYSTEM only for `MATERIALIZE_EXPIRY` and `EXPIRE_RESERVATION`. `TERMINAL_SETTLE` was not a legal binding, and the named migration did not add it.

## Verified

#477 and #479 change only SDD files. The closeout does disclose that its two approvals were manual equivalents; that disclosure is not this verdict. `ux_mp_order_accredited_once` is one `PAYMENT_ACCREDITED` per order. Zero and unavailable cannot be V41 ledger rows because `points > 0`. Acceptance uses a fresh database observation, rejects a future `applied_at`, and keeps expiry at `accepted_at + 31536000` seconds. This cut adds no caller-supplied SYSTEM actor and no public SYSTEM route.

The follow-up commit on `cursor/pcc015e0-real-review-1de3` amends the contract. This verdict is for `4e0eaf0` only.
