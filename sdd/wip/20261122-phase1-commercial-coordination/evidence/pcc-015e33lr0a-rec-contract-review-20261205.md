# REC contract review and artifact classification — 2026-12-05

Base: `master` at `d4106bb125f18e09a871f7351904529e4fdb1a59` (PR #596).
Scope: documentary review of
[`e33l-r0a-artifact-reconciliation.md`](../3-tasks/e33l-r0a-artifact-reconciliation.md),
the REC task ledger, and the historical-artifact classification previously
recorded by the coordinator. This is a review/evidence cut only; it does not
implement REC-02A or authorize the overall REC-02 evaluator.

## Review result

The bounded contracts for REC-02B and REC-02C preserve source consistency,
explicit captured-principal selection, exact identities, `Unknown` on
unsupported or incomplete evidence, and `Unknown` coverage. Their completion
does not establish full authority, confinement, historical ownership, runtime
identity, or a PG16 semantic oracle. The larger proposal continues to keep
these distinct from REC-03/04/05, R0A/R0B/R0C/R1, and runtime activation.

The review found two documentation inconsistencies and corrected them in this
cut: the contract still said every REC task was pending even though REC-02B/C
are complete, and its exit text said publication/merge were outside the
documentary cut while the repository requires each completed cut to use a PR.
The task remains `pending`: its separate REC-02 implementation-approval gate
has not been granted. REC-02A remains `in_progress`; REC-03/04/05 and R0A remain
pending. No task status was advanced.

## Historical artifact classification

The coordinator located and inspected the hosted artifact from run
[47424025882](https://github.com/AgustinFalcon/storecore/actions/runs/47424025882),
artifact `15888473398`, produced from source head
`d296c203e4407bace88d0e839af6f5eb053110e3`. That is the workflow PR-head
identity, not the capture checkout commit: the workflow base was
`1b2f391a960e3ff969531a4f70e966014026614b`, and GitHub's synthetic merge was
`c0fcf5d645cb8c7c48c18b20328e61ed37afbab3`. The catalog's own `commit` field
records that synthetic merge, which is the checkout identity reported by the
capture script. Both the event head and checked-out merge must remain distinct
in any provenance binding. GitHub reported the ZIP digest
`sha256:8739732da33ff3cac9318dd29565bef93ab18f32fe30674d3725c7b667857930`.
The extracted catalog digest matched its `catalog.sha256` sidecar at
`d40dd8cd7088624a743ceeccdfc9d72b75180b84e7ea7a07a3583b24085d5a19`.

The catalog describes a fresh synthetic `pristine_catalog` database at snapshot
`858:858:`. Its observer/current identity and database owner are
`offline_observer`; that captured role is `SUPERUSER`, `CREATEROLE`, `CREATEDB`,
`REPLICATION`, and `BYPASSRLS`. The 57 successful Flyway rows report
`installed_by=offline_observer`. The artifact records 17 roles and 566 public
relations: `offline_observer` owns 482 and `storecore_migrator` owns 84. Its own
limitations classify it as a raw pristine observation, with no runtime
GO/effective-privilege verdict, and leave historical mixed ownership pending.
It captures only the public schema for application objects.

Therefore this artifact proves a fresh synthetic observation only. It does not
identify the original deployed checkpoint, actual historical owners, or the
authorized historical offline migration executor. The user's instruction to
keep those historical proofs unavailable remains in force. No customer dump,
credential, DB connection, SQL, migration, grant, runtime or activation was
used in this review.

## Validation and remaining gates

- Contract/task-ledger edits are documentation only; `tasks.json` keeps the
  REC task pending and records this receipt as its evidence path.
- `tasks.json` parses successfully; `node .github/scripts/repository-hygiene.mjs`
  passed against the staged index (3,160 tracked files); staged
  `git diff --check` passed.
- The receipt's contract link and the new task evidence path resolve in this
  checkout. The task JSON parser confirms the REC task remains pending.
- The Desktop SDD-kit conflict checker was invoked twice through Git Bash for
  the candidate/baseline attempt, but emitted no result during 50 seconds. The
  process was interrupted to stop the stalled validator. There is no exit
  verdict, no candidate list, and no PASS claim. Both relevant functional and
  technical spec blobs are byte-identical to base `d4106bb`; this proves the
  contract-only cut did not alter those specs, but does not replace a validator
  result or establish baseline equivalence.
- Initial independent review on base `d4106bb125f18e09a871f7351904529e4fdb1a59`,
  head `49092021a8834c96976552b848e0009251755c24`: architecture APPROVE; security
  REQUEST_CHANGES (P2) because the captured `offline_observer` role's elevated
  attributes and 482 relation ownership were omitted. This revision adds those
  observed facts. Both reviewers lacked verifiable model/effort metadata. Fresh
  reviews on the corrected exact head are required; the initial approval does
  not apply to it. The architecture follow-up also requested a distinction
  between workflow PR head and synthetic merge commit actually checked out
  during capture. This receipt now states event head, base, and capture checkout
  identity separately; that finding also requires fresh review.
- Verify runs `47579057100` and `47579536682` targeted superseded heads
  `49092021a8834c96976552b848e0009251755c24` and
  `406cd3df5e00cef9984b008eea23332d322b2fa0`; both were cancelled after later
  corrections and neither is a pass. This receipt intentionally makes no
  time-sensitive claim about the current run. Check status must be read from
  the hosted run bound to the exact PR head under review. No green CI, merge, or
  task completion is claimed here.
- REC-02 implementation approval, historical fixture provenance, PG16 oracle,
  complete ACL/manifest reconciliation, and runtime readiness remain open.
