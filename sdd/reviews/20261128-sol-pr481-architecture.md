VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: Cursor
- model requested: grok-4.7-medium-fast
- model reported by the runner: grok-4.7-medium-fast
- effort: medium
- substitute-for: gpt-5.6-sol-medium (user-authorized)
- lane: architecture
- PR: #481 OPEN https://github.com/AgustinFalcon/storecore/pull/481
- branch: `cursor/pcc015e0-real-review-1de3`
- head SHA reviewed: `a2860adf3c636cefbc1a4b65d98875fb589e23ac`
- base SHA: `4e0eaf0951628c9f0350a048d97f11b8a936cb5c`

## Findings

- **P1.** The `ACCREDITED` paragraph required no reversal row and also said any `review_status` withholds `CREDITED` only until a correction authority exists. V4 stores `OPEN|UNDER_REVIEW|RESOLVED|REJECTED`. `REJECTED` had no explicit arm, so E1 could treat a lasting row as a permanent bar or as a bar that disappears when correction authority exists.
- **P2.** The #479 closeout still said PCC-015E0 closed the contracts and that the file proves a reviewed contract, in the same file that says there is no approval. The contract summary still called the manual-equivalent lanes GPT-6.1 Sol medium.

## Verified fixed on this head

`PENDING` is an absence case and is not persisted. `UNAVAILABLE` is not an authority case. `CHECKOUT_EVIDENCE_UNAVAILABLE` matches the V44 unavailable snapshot and excludes stored `UNKNOWN` and any bound snapshot. The immutable `PAYMENT_ACCREDITED` row admits, `APPROVED` alone does not, and `REFUNDED` and `CHARGED_BACK` withhold. `loyalty_unpaid_retry_fences` is a real table and `accredit` must not approve a fenced or unpaid discounted order. `TERMINAL_SETTLE` is its own `SYSTEM`/`ORDER` arm. E1 revokes settlement `EXECUTE` from `PUBLIC` and `storecore_runtime`.

This verdict is for `a2860ad` only.
