# PCC-015E1 / E1A / E1B hosted closeout — 2026-11-30

## Status moved

- PCC-015E1: `in_progress` -> `completed`.
- PCC-015E1A: `in_progress` -> `completed`.
- PCC-015E1B: `in_progress` on master `fe7b31e` (PR #491) -> `completed`, evidence `evidence/pcc-015e1b-domain-seal-20261130.md`.
- PCC-015E and PCC-015E2 are `in_progress`, and PCC-015E3 and PCC-015E4 are `pending`. PCC-015E2 is `in_progress` on master through PCC-015E20/E2 (PR #491), which this closeout does not modify. This closeout plans none of them.

The move is conditional on post-merge Verify 7/7 on the master head that contains all three slices. That head is `fb2c9eb`, and its run `46469090873` finished 7/7 green.

## Merged slices

| Slice | PR | Merge commit | Head merged | Hosted CI |
| --- | --- | --- | --- | --- |
| PCC-015E1 (domain and non-operative schema) | #480 | `9c9516a` | `e60f4e2` | PR run `46205657252` `cancelled`; not a 7/7 PR run. Fixed by #482. |
| Test-only V47 fix for E1 | #482 | `62f441b` | — | Master run `46210914672` 7/7 |
| PCC-015E1A (alignment, V49 forward) | #486 | `943164b` | — | PR run `46218885137` 7/7; master run `46221611420` 7/7 |
| PCC-015E1B (Pending seal) | #488 | `6538b39` | `87df04a` | PR run `46457632871` 7/7; master run `46464284412` 7/7 |
| E1/E1A review-receipt and evidence correction (docs; did not set tasks to completed) | #487 | `fb2c9eb` | `1176e51` | PR run `46462182668` 7/7; master run `46469090873` 7/7 |

PR #480 merged before its Verify finished. Its PR run was `cancelled`, so no 7/7 existed on that head. The E1 evidence records this as history.

## Real review receipts

Every receipt is a real `grok-4.7-medium` run through a Cursor subagent. Each receipt added by this closeout (`sdd/reviews/20261130-grok-pr487-*` and `20261130-grok-pr488-*`) starts with `VERDICT:` and carries the identity block (provider, model, effort, head SHA, base SHA, subagent id). The older review-provenance records (`20261130-pr480-review-provenance.md`, `pr485`, `pr486`) are not counted as real reviews and keep their own `RECORD: PROVENANCE` format.

Reviews of the E1/E1A state on master `943164b`:

- `20261130-grok-master943164b-e1-e1a-architecture.md`: CHANGES_REQUIRED. Its P2 and P3 items were fixed in #487, and its remaining P3 was delivered by #488.
- `20261130-grok-master943164b-e1-e1a-security.md`: APPROVED, no findings. Its residuals are listed below for E3.

Reviews of the #487 closeout, all heads:

| Head | Architecture | Security |
| --- | --- | --- |
| `24d2843` | `20261130-grok-pr487-24d2843-architecture.md`: CHANGES_REQUIRED | `20261130-grok-pr487-24d2843-security.md`: CHANGES_REQUIRED |
| `f596ec5` | `20261130-grok-pr487-f596ec5-architecture.md`: APPROVED (same head also CHANGES_REQUIRED on security) | `20261130-grok-pr487-f596ec5-security.md`: CHANGES_REQUIRED |
| `819b8d0` | `20261130-grok-pr487-819b8d0-architecture.md`: CHANGES_REQUIRED | `20261130-grok-pr487-819b8d0-security.md`: CHANGES_REQUIRED |
| `1176e51` (merged) | `20261130-grok-pr487-1176e51-architecture.md`: APPROVED | `20261130-grok-pr487-1176e51-security.md`: APPROVED |

Reviews of PCC-015E1B on `87df04a` (merged as `6538b39`):

- `20261130-grok-pr488-87df04a-architecture.md`: APPROVED.
- `20261130-grok-pr488-87df04a-security.md`: APPROVED.

Earlier heads `24d2843`, `f596ec5` and `819b8d0` are superseded and are not counted toward the merge gate. Only `1176e51` (#487) and `87df04a` (#488) passed both lanes on the merged head.

## Residuals carried to E3 and not closed here

These are the security review's residuals, recorded in `evidence/pcc-015e1a-alignment-implementation-20261129.md` and in the E3 obligation of `2-technical/spec.md`:

- The V49 fence trigger accepts a sibling `PAYMENT_ACCREDITED` row.
- V48 attempt closure is a same-transaction deferred proof, not a lock against a later attempt.
- The reversal withhold is the `fundedReversal` domain flag, not a V48 CHECK.
- `loyalty_terminal_settle` pins a `search_path` that includes `public`.
- `accredit` and `terminateUnpaid` lack the fence and sibling guards. The scheduled `MpOrderApplicationWorker` calls both when the adapter is `OFFICIAL` or `FAKE`. E3 adds the guards before any activation.

## Naming note

The PCC spec already defines a reconciliation conflict state in its reconciliation outcome list and in the `VERIFIED_UNPAID` clause (`2-technical/spec.md`, around lines 244 and 256). That wording predates this closeout and is unchanged here. It is the PCC spec's own term, not the #478 table. Whether E3 keeps the wording is an open question for the user.

## Not claimed

No provider activation, homologation, deployment, tag, secret or publish is claimed. No projector, writer, settlement worker, scheduler, route or activation was added. PCC-015E2 and PCC-015E3 are not planned here.
