# PCC-015D3 review receipts and P2 correction — 2026-11-28

## Scope

This record supplements `pcc-015d3-hosted-closeout-20261128.md`, which reached master through PR #475 (merge `4b64746`). It does not replace or edit that file. It adds three facts the merged closeout does not state:

1. The real, non-manual architecture review of PR #471 found a P2 blocker on the reviewed head `eebc3bb`. That P2 was not fixed on the merged head `9a6f25a`; it was fixed by PR #473.
2. The two reviews of the `9a6f25a` head (`20261128-sol-pr471-architecture-domain.md`, `20261128-sol-pr471-database-security.md`) are manual-equivalent. They are not independent runtime-attested reviews.
3. Commit `34a78da` was merged to #471 without a real exact-head review. A targeted real review now covers it.

## Merged history

| Item | Value |
| --- | --- |
| PR #471 merge | `4e91ab8ea2b3b6d3a7c03bdb3c2a33aa234b207f` (second parent `9a6f25a`) |
| #471 chain | `eebc3bb` reviewed; `34a78da` code fix; `9a6f25a` receipt-only |
| #471 hosted Verify | run `46184956919` on `9a6f25a`, 7/7 success |
| PR #473 merge | `caa839af21550471e2e267e07827d936b19e2d56` (reviewed head `023b3f690ace67f32518f547f80b76038d7193df`, base `4e91ab8`) |
| #473 hosted Verify | run `46189738080` on `023b3f6`, 7/7 success |

## Review receipts

| Receipt | Head | Verdict | Status |
| --- | --- | --- | --- |
| `sdd/reviews/20261128-sol-pr471-architecture.md` | `eebc3bb` | CHANGES_REQUIRED (P2: explicit-null checkout blocked after a held-reservation fingerprint change) | Real, non-manual. Model recorded as `Grok 4.7` (Cursor runtime). GPT-6.1 Sol medium was requested; quota exhausted; substitution user-approved. P2 fixed by #473. |
| `sdd/reviews/20261128-sol-pr471-security.md` | `eebc3bb` | APPROVED | Real, non-manual. Model recorded as `Grok 4.7`. |
| `sdd/reviews/20261128-grok-pr473-architecture.md` | `023b3f6` | APPROVED, no P0-P3 | Real, non-manual. `grok-4.7-medium-fast`. Covers the P2 fix. |
| `sdd/reviews/20261128-grok-pr473-security.md` | `023b3f6` | APPROVED, no P0-P3 | Real, non-manual. `grok-4.7-medium-fast`. Covers the P2 fix. |
| `sdd/reviews/20261128-grok-pr471-34a78da-delta.md` | code delta `eebc3bb..34a78da` | No P0-P3 on the code delta | Real, non-manual targeted review. Requested `grok-4.7-medium-fast`; self-reported `Grok 4.7`, effort high; runtime identity not attested. |
| `sdd/reviews/20261128-sol-pr471-architecture-domain.md` (on `9a6f25a`) | `34a78da` | APPROVED | Manual-equivalent. **Not a real review.** |
| `sdd/reviews/20261128-sol-pr471-database-security.md` (on `9a6f25a`) | `34a78da` | APPROVED | Manual-equivalent. **Not a real review.** |

## Correction to the merged closeout

The merged closeout's statement that the two architecture/database lanes "approved without P0-P3 findings" applies only to the manual-equivalent receipts on `9a6f25a`. The real architecture lane on `eebc3bb` returned CHANGES_REQUIRED for the P2 explicit-null defect. That defect is closed on master by PR #473, not by the #471 merge. PCC-015D3 completion depends on both the #471 implementation and the #473 fix.

## Closeout gate for this record

This record is docs-only. Its hosted Verify must be 7/7 on its exact head, and its own exact-head real reviews are recorded in the PR review lanes. The exact closeout head is recorded in PR #476, not in this file.

## Unchanged scope

PCC-015D3 is completed by the merged closeout (`tasks.json`, unchanged here). PCC-015D, PCC-015E, PCC-015F, PCC-016, PCC-017 and PCC-018 remain open. No provider activation, scheduler, deployment, tag or publication is claimed.
