# PCC-015E1 / E1A / E1B grok-4.7-medium review receipts and hosted table — 2026-11-30

PR #493 (`ef6bdba`) already closed the dormant PCC-015E1 / PCC-015E1A / PCC-015E1B scope in `evidence/pcc-015e1-hosted-closeout-20261130.md`. This file records only the real `grok-4.7-medium` Cursor subagent review receipts for PR #487 and PR #488 and their hosted CI table without modifying `sdd/STATUS.md`, `tasks.json`, `2-technical/spec.md`, or `evidence/pcc-015e1-hosted-closeout-20261130.md`.

## Hosted CI table

| Slice | PR | Merge commit | Head merged | Hosted CI |
| --- | --- | --- | --- | --- |
| PCC-015E1 (domain and non-operative schema) | #480 | `9c9516a` | `e60f4e2` | PR run `46205657252` `cancelled`; not a 7/7 PR run. Fixed by #482. |
| Test-only V47 fix for E1 | #482 | `62f441b` | `330e95d` | Master run `46210914672` 7/7 |
| PCC-015E1A (alignment, V49 forward) | #486 | `943164b` | `6d665647` | PR run `46218885137` 7/7; master run `46221611420` 7/7 |
| PCC-015E1B (Pending seal) | #488 | `6538b39` | `87df04a` | PR run `46457632871` 7/7; master run `46464284412` 7/7 |
| E1/E1A review-receipt and evidence correction (docs) | #487 | `fb2c9eb` | `1176e51` | PR run `46462182668` 7/7; master run `46469090873` 7/7 |

## Real grok-4.7-medium review receipts

Every receipt below is a real `grok-4.7-medium` run through a Cursor subagent starting with `VERDICT:` and carrying the full identity block (provider, model, effort, head SHA, base SHA, subagent id). Earlier heads of PR #487 (`24d2843`, `f596ec5`, `819b8d0`) were superseded before merge and are preserved for completeness; only `1176e51` (#487) and `87df04a` (#488) passed both lanes on the merged head.

Reviews of the #487 docs closeout, all heads:

| Head | Architecture | Security |
| --- | --- | --- |
| `24d2843` | `sdd/reviews/20261130-grok-pr487-24d2843-architecture.md`: CHANGES_REQUIRED | `sdd/reviews/20261130-grok-pr487-24d2843-security.md`: CHANGES_REQUIRED |
| `f596ec5` | `sdd/reviews/20261130-grok-pr487-f596ec5-architecture.md`: APPROVED (superseded by security CHANGES_REQUIRED) | `sdd/reviews/20261130-grok-pr487-f596ec5-security.md`: CHANGES_REQUIRED |
| `819b8d0` | `sdd/reviews/20261130-grok-pr487-819b8d0-architecture.md`: CHANGES_REQUIRED | `sdd/reviews/20261130-grok-pr487-819b8d0-security.md`: CHANGES_REQUIRED |
| `1176e51` (merged) | `sdd/reviews/20261130-grok-pr487-1176e51-architecture.md`: APPROVED | `sdd/reviews/20261130-grok-pr487-1176e51-security.md`: APPROVED |

Reviews of PCC-015E1B (#488) on `87df04a` (merged as `6538b39`):

- `sdd/reviews/20261130-grok-pr488-87df04a-architecture.md`: APPROVED.
- `sdd/reviews/20261130-grok-pr488-87df04a-security.md`: APPROVED.

## Not claimed

This file records historical review receipts and hosted CI evidence only. It adds no receipts for its own PR, alters no task or status file, and grants no runtime capability or external activation.
