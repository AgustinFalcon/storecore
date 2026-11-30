VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: architecture
- independent of the security lane (this review did not read a PR #489 security receipt)
- PR: #489, `docs(media): persist PR #470 reviews and close out 4C Ready attestation`
- URL: https://github.com/AgustinFalcon/storecore/pull/489
- branch: `cursor/media-pr470-closeout-a0e4`
- base branch: `master`
- base SHA: `67c66c7fb800906dea09e7ad6df2fcd76508e325` (parent of the head; `gh pr view 489` `baseRefOid`; three-dot merge-base)
- head SHA: `befb8281968fab166dfabac1897b079c62284cf4`
- exact range: `67c66c7fb800906dea09e7ad6df2fcd76508e325...befb8281968fab166dfabac1897b079c62284cf4` (`git diff origin/master...befb8281968fab166dfabac1897b079c62284cf4`, one commit)
- diff stat: 5 files changed, 253 insertions(+), 15 deletions(-). numstat: `sdd/STATUS.md` 16/13, `sdd/reviews/20261130-sol-pr470-architecture.md` 99/0, `sdd/reviews/20261130-sol-pr470-security.md` 119/0, `4-implementation/progress.md` 15/0, `meta.md` 4/2
- `git diff --check origin/master...befb8281968fab166dfabac1897b079c62284cf4` exited 0 with no output
- `git rev-parse origin/master` and `git ls-remote origin refs/heads/master` are `6538b39efcc30ef4d1be50902e31276bab4bc1a2` (`fix(loyalty): seal Pending authority and drop unemitted reasons (PCC-015E1B) (#488)`). `git merge-base origin/master befb8281968fab166dfabac1897b079c62284cf4` is `67c66c7fb800906dea09e7ad6df2fcd76508e325`. `67c66c7f` is an ancestor of that tip. The tip does not touch `sdd/STATUS.md` (empty diff `67c66c7f..6538b39e` for that path). `git merge-tree --write-tree` of the tip and this head exited 0
- hosted Verify run `46462237827` is `success` / `completed`, event `pull_request`, workflow Verify, on exact head `befb8281968fab166dfabac1897b079c62284cf4`. 7/7 jobs `success`: repository-hygiene `142001293185`, media-broker `142001511299`, backend `142001511355`, unified-access-real-e2e `142001511395`, frontend `142001511419`, productive-routes-real-e2e `142001511448`, media-broker-pid1 `142001511680`
- no checkout, commit, push, or merge was performed. The worktree stayed on `cursor/media-normalize-004-adversarial-corpus-a0e4`
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 489 --json title,body` matches the assignment. PR #470 merged as `67c66c7fb800906dea09e7ad6df2fcd76508e325` (candidate `704c1f6baf931abd0c01fbb4ffd7063251d20790`, base `943164bbb12424cee41f79d8054d671e5804abf7`, Verify `46454504531` 7/7). This docs PR persists the two exact-head receipts and records that merge in `sdd/STATUS.md`, WIP `progress.md`, and WIP `meta.md`. It does not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or #7. `tasks.json` and `plan.md` stay unchanged. No code, HTTP, secrets, deploy, tag, publish, or ADR change. The body does not cite post-merge master Verify `46461998844`.

`AGENTS.md` keeps the single-tenant baseline and the dual-review close-out rule. On this head the WIP remains `implementation_in_progress` (functional spec: ADMIN catalog upload and variant gallery, StoreCore as association authority, no public object URLs). `plan.md` still has `[ ]` for TASK-005, TASK-006, `MEDIA-NORMALIZE-003B`, `MEDIA-NORMALIZE-003B-4`, `003B-4B`, `003B-4B-3`, `003B-4B-4`, `MEDIA-NORMALIZE-003B-4C`, and `MEDIA-NORMALIZE-004`. `tasks.json` still has TASK-005 `pending`. TASK-005 still closes only after the four normalize sub-cuts, and none of them enable HTTP.

## Hosted Verify and focused validations

Commands run, and results:

- `git rev-parse HEAD` → `6ec10089a7282a63f0c6fb408d771b69c7893a9d` on `cursor/media-normalize-004-adversarial-corpus-a0e4` (left there)
- `git fetch origin cursor/media-pr470-closeout-a0e4 master` succeeded
- `git rev-parse befb8281968fab166dfabac1897b079c62284cf4` → that SHA; parent is `67c66c7fb800906dea09e7ad6df2fcd76508e325`
- `git rev-parse origin/master` → `6538b39efcc30ef4d1be50902e31276bab4bc1a2` (not `67c66c7f`)
- `git merge-base origin/master befb8281968fab166dfabac1897b079c62284cf4` → `67c66c7fb800906dea09e7ad6df2fcd76508e325`
- `git ls-remote origin refs/heads/master` and `gh api repos/AgustinFalcon/storecore/commits/master --jq .sha` → `6538b39efcc30ef4d1be50902e31276bab4bc1a2`
- `git diff --stat` and the full `git diff origin/master...befb8281968fab166dfabac1897b079c62284cf4` were read. Name-status is exactly `M sdd/STATUS.md`, `A` both receipts, `M` `progress.md`, `M` `meta.md`
- `git diff --check` on that range exited 0, no output
- `git diff` of `plan.md` and `tasks.json` on that range is empty (0 bytes). `git grep` of checkbox flips found none. Head `plan.md` still has the gates above as `[ ]`. Head `tasks.json` TASK-005 is `pending`
- `git show <head>:sdd/reviews/20261130-sol-pr470-architecture.md | head -1` → `VERDICT: APPROVED`. Same for the security receipt
- `gh pr view 470 --json title,mergeCommit,headRefOid,baseRefOid,state,mergedAt` → MERGED, title `feat(media): attest PID 1 ReadyAttestation::Ready from quota and families`, head `704c1f6baf931abd0c01fbb4ffd7063251d20790`, base `943164bbb12424cee41f79d8054d671e5804abf7`, mergeCommit `67c66c7fb800906dea09e7ad6df2fcd76508e325`. `git log -1` of that merge shows parents `943164bb` and `704c1f6b`. `704c1f6b` is an ancestor of `67c66c7f`
- both receipts' evidence blocks: provider xAI, model grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium), effort medium, head `704c1f6baf931abd0c01fbb4ffd7063251d20790`, base `943164bbb12424cee41f79d8054d671e5804abf7`. Those SHAs match `gh pr view 470`
- `gh run view 46454504531 --json conclusion,headSha` → `success`, head `704c1f6baf931abd0c01fbb4ffd7063251d20790`, event `pull_request`, name Verify. A follow-up `--json jobs` shows 7 jobs, all `success`, and the job ids match the architecture receipt (`141973662837`, `141973889257`, `141973889203`, `141973889123`, `141973889361`, `141973889127`, `141973889374`)
- `gh run view 46462237827 --json conclusion,headSha,jobs` → the 7/7 identity in the evidence block
- `git grep` of `67c66c7`, `MERGED`, `489`, and `46462237827` inside the two persisted receipts found no hits. The security receipt still says PR #470 OPEN and `origin/master` `943164bb`. No external pre-persist blob was in this project store, and `list_pull_request_reviews` for #470 returned an empty page, so there is no second byte source. The texts are the pre-merge receipts, not rewritten after merge
- `git show <head>:backend/.../BrokeredMediaCapabilityFactory.kt` is unchanged by this diff and still returns `Unknown` for a null command and `Unavailable` otherwise
- `git diff --stat 67c66c7f 6538b39e` is three loyalty files only. `git merge-tree --write-tree 6538b39e befb8281` exited 0
- `gh pr view 489 --json title,body,headRefOid,baseRefOid` confirms the title, the close-out why, head `befb8281`, and `baseRefOid` `67c66c7f`

## Review

The five-file range is the close-out the body describes. STATUS replaces the 2026-11-28 `En implementación — 4C sigue abierto` banner with `Master vigente — 2026-11-30, 4C atestación Ready PR #470`. That block names merge `67c66c7fb800906dea09e7ad6df2fcd76508e325`, candidate `704c1f6baf931abd0c01fbb4ffd7063251d20790`, base `943164bbb12424cee41f79d8054d671e5804abf7`, Verify `46454504531` 7/7 including `media-broker-pid1`, both receipt paths, grok-4.7-medium-fast as the authorized substitute, and approval with no P0–P3. It says `Ready` is only the 100% `CPUQuotaPerSecUSec` plus `RestrictAddressFamilies` denial of `AF_INET` and `AF_INET6`, that a non-closed `AF_*` token stays `Unavailable`, and that `from_wire("READY")` is `Ready`. It keeps the next cut as factory `Ready`, says this cut does not close `003B-4C`, and leaves the factory `Unavailable`. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. No media HTTP. Unchecked #470 test-plan boxes stay unchecked. It does not cite a post-merge Verify.

That heading matches earlier media blocks, including `Master vigente — 2026-11-28, 4C tipos D-Bus ... PR #464`, which pins ``master <merge sha> integra PR #N`` for that cut and does not pretend the SHA is the git tip forever. Older blocks stay in place, including ones that still say `Ready` was absent at that cut. The new block sits above them and is the current media record. Loyalty blocks above it are untouched. Current master tip `6538b39e` (#488) does not edit STATUS, so the sentence remains true after that commit: `67c66c7f` is the #470 merge, not a claim that no later commit exists.

`progress.md` prepends `2026-11-30 — persist reviews PR #470, 003B-4C sigue abierto` with the same merge, candidate, base, Verify `46454504531` 7/7, receipt paths, factory `Unavailable`, open gates, and no media HTTP. The 2026-11-28 Ready entry stays as history. `meta.md` stays `implementation_in_progress` and issue #7. The handoff inserts PR #470 (`704c1f6`, `67c66c7`, Verify `46454504531` 7/7, two grok-4.7-medium-fast APPROVED) after the #464 sentence that correctly still says `ReadyAttestation` was `Unavailable` on that earlier merge. The new sentence does not close `003B-4C` or the factory. Short SHAs are prefixes of the full SHAs.

The shorthand "deny-list inet" / "niega `AF_INET` y `AF_INET6`" matches the #470 architecture receipt's own conclusion and the banner this PR replaces. The persisted security receipt keeps the allow-list nuance (an allow-list that simply omits inet is also `Ready`) and the residuals (`ProtectHome` absent, `PrivateNetwork` not attested, other families still permitted). This close-out does not promote `ReadyAttestation::Ready` into factory `Ready` or into `003B-4C`.

No code, HTTP route, secret, deploy, tag, or ADR hunk is in the diff. `plan.md` boxes and `tasks.json` statuses are outside the diff.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, TASK-006, and issue #7 stay open. `BrokeredMediaCapabilityFactory.observe` still returns `Unknown` or `Unavailable`. No media HTTP
- ADR-001 `Ready` still requires the rest of the sandbox. This attestation is 100% `CPUQuotaPerSecUSec` plus inet denial. `ProtectHome` stays absent in the historical record and in the persisted #470 receipts
- `git rev-parse origin/master` is `6538b39efcc30ef4d1be50902e31276bab4bc1a2` (#488), one loyalty commit after `67c66c7f`. It does not change these five files. `git merge-tree --write-tree` onto that tip exited 0. The STATUS block names the #470 merge SHA, which is the same form as the #464 block
- post-merge master run `46461998844` is not cited in the diff and was not used as evidence here
- no second byte copy of the #470 receipts was available outside this commit. They still describe #470 as open, which is the pre-merge text

## Conclusion

APPROVED for exact head `befb8281968fab166dfabac1897b079c62284cf4` over merge-base `67c66c7fb800906dea09e7ad6df2fcd76508e325`. Verify `46462237827` is 7/7 on that head. The range is the two `VERDICT: APPROVED` #470 receipts plus STATUS, progress, and meta: 253 insertions and 15 deletions. Claims match the merge commit, the candidate, Verify `46454504531` 7/7, the receipt paths, the open gates, factory `Unavailable`, and no HTTP. `plan.md` and `tasks.json` are unchanged. This file is not a GitHub approval and does not merge or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or #7.
