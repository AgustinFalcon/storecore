VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: architecture
- independent of the security lane (no PR #499 security receipt was read)
- PR: #499, `docs(media): persist PR #490 reviews and close out the adversarial corpus`
- URL: https://github.com/AgustinFalcon/storecore/pull/499
- branch: `cursor/media-pr490-closeout-a0e4`
- base branch: `master`
- base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4`; also `gh pr view 499` `baseRefOid` and the merge commit of PR #490)
- head SHA: `15afa58102d15e97d45995ada06a38f060fa340d` (`git rev-parse origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` `headRefOid`)
- exact range: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6...15afa58102d15e97d45995ada06a38f060fa340d` (`git diff origin/master...origin/cursor/media-pr490-closeout-a0e4`). One commit: `15afa581`. After `git fetch origin master cursor/media-pr490-closeout-a0e4`, `git rev-parse origin/master` is `27317063d7909ee11e72c35c11b86a8e7a7e9c60` (`Merge pull request #497`). That tip is a descendant of the merge-base and is outside the three-dot diff.
- diff stat: 6 files changed, 290 insertions(+), 58 deletions(-). numstat: `sdd/STATUS.md` 18/12, `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` 94/0, `sdd/reviews/20261130-sol-pr490-architecture.md` 49/42, `sdd/reviews/20261130-sol-pr490-security.md` 102/0, `4-implementation/progress.md` 22/0, `meta.md` 5/4
- name-status: `M` STATUS, the canonical #490 architecture receipt, progress, and meta; `A` the superseded architecture receipt and the #490 security receipt. No `src/main`, test, broker, factory, pom, workflow, or ADR path
- `git diff --check origin/master...origin/cursor/media-pr490-closeout-a0e4` exited 0 with no output. `git diff --check 9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6 origin/cursor/media-pr490-closeout-a0e4` also exited 0
- hosted Verify run `46520006256` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, on exact head `15afa58102d15e97d45995ada06a38f060fa340d`. 7/7 jobs `success`: repository-hygiene `142205892085`, media-broker-pid1 `142206011922`, frontend `142206011956`, unified-access-real-e2e `142206012139`, productive-routes-real-e2e `142206012159`, media-broker `142206012169`, backend `142206012231`
- no checkout, commit, push, or merge was performed for this review. `git rev-parse` was read from refs. The receipt file is untracked
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 499` title and body match the assignment. The body persists the two `VERDICT: APPROVED` receipts for PR #490 (head `416e7b2a57cc8d310901017defbc01d4015ed11c`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, merge `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, Verify `46512910436` 7/7), moves the `CHANGES_REQUIRED` architecture receipt of superseded head `0c33f939` to its own filename, and records the merge in STATUS, progress, and meta. It says `plan.md` and `tasks.json` stay unchanged, `MEDIA-NORMALIZE-004` stays `[ ]`, and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. The GitHub test-plan boxes stay `[ ]`.

`AGENTS.md` and `.cursor/rules/pr-dual-sol-review.mdc` require two independent medium-effort reviews, recorded SHAs, and an honest close-out that does not archive a WIP while a gate stays open. This range is that docs close-out for #490. It does not check a plan box and does not move the WIP to `sdd/features/`.

## Hosted Verify and focused validations

Commands run, and results:

- `git fetch origin master cursor/media-pr490-closeout-a0e4` succeeded. `git rev-parse origin/cursor/media-pr490-closeout-a0e4` → `15afa58102d15e97d45995ada06a38f060fa340d`. `git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4` → `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. `git rev-parse origin/master` → `27317063d7909ee11e72c35c11b86a8e7a7e9c60`
- `gh pr view 499` → open, base `master` / `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `cursor/media-pr490-closeout-a0e4` / `15afa58102d15e97d45995ada06a38f060fa340d`, 6 files, 290 additions, 58 deletions, one commit `15afa581`
- `gh pr view 490` → merged, title `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, head `416e7b2a57cc8d310901017defbc01d4015ed11c`, merge commit `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, `mergedAt` `2026-11-30T21:44:10Z`. Merge parents are `25c8438c0314a3732766a6bc912fc6467d4ac12f` and `416e7b2a57cc8d310901017defbc01d4015ed11c`
- `git diff --stat`, `--numstat`, `--name-status`, and the full `git diff origin/master...origin/cursor/media-pr490-closeout-a0e4` were read (449 lines of diff output)
- `git diff --check` on that range exited 0, no output
- `git diff --stat` of `plan.md` and `tasks.json` on that range is empty. Blob ids are identical on `9d8c8fb2` and HEAD: `plan.md` `aceb276819fae6de78697002324060bd2327aed1`, `tasks.json` `217a914bf9d1a6c97e54c87b502921ce17884273`. On HEAD, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). `tasks.json` TASK-005 stays `"status": "pending"`. No `[x]` checkbox was added in the STATUS, progress, or meta hunks
- blob of `sdd/reviews/20261130-sol-pr490-architecture.md` at `9d8c8fb2` and at `416e7b2a` is `83011cd246ca1eed1063498ce97daa99b95ca05b`. The same blob is `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` at HEAD. HEAD's canonical architecture file is a different blob, `57e2adbd1f91b08c463aaa31b1fe48410b700ef1`, and opens `VERDICT: APPROVED`. `git cat-file -e 416e7b2a:sdd/reviews/20261130-sol-pr490-security.md` fails; that path is absent on the #490 head. HEAD adds it as blob `cfc0a4eacfef1a9fec10698052a8f497f561486a`, opening `VERDICT: APPROVED`
- `git log --oneline 3a808637..416e7b2a` is `0c33f939`, `872f3a78`, `e0a869b9`, `416e7b2a`. `git show --stat` of `872f3a78`, `e0a869b9`, and `416e7b2a` was read. The architecture receipt path was added in `872f3a78`
- `gh run view 46520006256 --json jobs` (full job objects, plus conclusion, headSha, status, event, name) → conclusion `success`, status `completed`, event `pull_request`, name Verify, headSha `15afa58102d15e97d45995ada06a38f060fa340d`, url `https://github.com/AgustinFalcon/storecore/actions/runs/46520006256`, and the seven job ids above, each `conclusion` `success`
- `gh run view 46512910436 --json jobs` → conclusion `success`, status `completed`, event `pull_request`, name Verify, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`, url `https://github.com/AgustinFalcon/storecore/actions/runs/46512910436`. 7/7 `success`: repository-hygiene `142180712963`, frontend `142180837503`, media-broker-pid1 `142180837505`, backend `142180837531`, media-broker `142180837546`, unified-access-real-e2e `142180837610`, productive-routes-real-e2e `142180837634`. Those ids match both persisted receipts
- `gh run view 46499165849 --json conclusion,headSha,status,event,name` → `success` / `completed` / `pull_request` / Verify on head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. Job ids inside that run were not re-listed in this review
- this review did not run Maven

## Review

Scope is docs only. The six paths are STATUS, two new review files, a replacement of the canonical #490 architecture receipt, progress, and meta. No engine, preflight, broker, factory, HTTP, or test source moves.

The persisted #490 receipts agree with `gh pr view 490` and with Verify `46512910436`. Both name head `416e7b2a57cc8d310901017defbc01d4015ed11c`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, and the seven job ids above, and both open `VERDICT: APPROVED` with P0–P3 none. The security file's statement that it was not on the #490 tree is true: the path is absent at `416e7b2a`. The architecture file's statement that the approving write was not committed during that review is the history of #490; this PR is the commit that persists it. Neither receipt checks off `MEDIA-NORMALIZE-004`.

The rename is byte-honest. The superseded file is blob `83011cd2`, identical to `sdd/reviews/20261130-sol-pr490-architecture.md` on the merge `9d8c8fb2` and on `416e7b2a`. It still opens `VERDICT: CHANGES_REQUIRED` for head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. Git shows `A` plus `M` rather than a rename because the canonical path is replaced in the same commit. The bytes of the old receipt are preserved. progress.md says the security `CHANGES_REQUIRED` receipt for `0c33f939` was not persisted; that path is not added here, and the new security file reviews `416e7b2a`, not `0c33f939`.

STATUS, progress, and meta leave the gates open. STATUS replaces the candidate banner with a `Master vigente` block that names merge `9d8c8fb2`, head `416e7b2a`, Verify `46512910436` 7/7, and the two approving files, then says `MEDIA-NORMALIZE-004` sigue `[ ]` because `003B-4C` is still required, and lists `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 as open. progress adds a top entry with the same open list and says neither `0c33f939` review counts as approval. meta replaces "faltan CI exact-head, dos reviews" with the landed SHAs and still says sigue `[ ]` for the Linux `003B-4C` evidence. The older progress entry "corpus adversarial en validación" stays below, still saying those reviews are pending. That matches the append-only log used for the #470 close-out directly underneath. The `Master vigente` heading matches other STATUS sections that keep that label after later work. Spanish prose, backtick SHAs, and the grok-4.7-medium-fast parenthetical match those neighbours. The receipts stay in the English section layout of the #490 architecture file they preserve.

`plan.md` and `tasks.json` are unchanged. No code path is in the diff.

The close-out sentences that name where the `0c33f939` defects were fixed do not match the commits on `3a808637..416e7b2a`:

- `872f3a78` (`test(media): pin the WebP odd-chunk padding rejection on an odd length`) is the commit that changes `MediaAdversarialCorpusTest.kt` (2 lines) and adds the `CHANGES_REQUIRED` architecture receipt. Its message describes the even-length pad bug.
- `e0a869b9` touches only `sdd/STATUS.md` and `progress.md`. It puts the count back from 79 to 78 and adds the words "padding impar WebP no nulo" to the candidate banner. It does not change the test.
- `416e7b2a` renames the truncation test and rewrites the progress sentence from "cualquier prefijo propio" to the stride-211 sample plus the last 64 lengths.

## Findings

P0: none.

P1: none.

P2: none.

P3: STATUS and progress attribute the `0c33f939` fixes to the wrong commits. STATUS says both defects "se corrigieron antes de este candidato", and the candidate it just named is `416e7b2a57cc8d310901017defbc01d4015ed11c`. The padding fixture was fixed earlier, in `872f3a78`. The truncation wording was fixed in `416e7b2a` itself, not before that SHA. progress says the same two defects "Se corrigieron en `e0a869b9` y `416e7b2a`". `416e7b2a` is the truncation edit. `e0a869b9` only restores the 78 count and the STATUS padding phrase. The odd-length fixture change is `872f3a78`, which the paragraph does not name. The approving receipts in this same diff already name `872f3a78`, `e0a869b9`, and `416e7b2a` separately. The close-out paragraphs should use that split.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are unchanged. No media HTTP, factory change, secret, deploy, or tag.
- `origin/master` at review time is `27317063` (PR #497), past merge-base `9d8c8fb2`. The three-dot diff does not contain #497. The new STATUS block names `9d8c8fb2` explicitly. `origin/master:sdd/STATUS.md` still has the candidate banner this PR replaces.
- The validation entry left under the new progress heading still says exact-head CI and the two reviews are pending. The new heading is the later record. Same append-only shape as the #470 entry below it.
- The approving architecture receipt still says the approving write was not committed. That describes the #490 review. This PR is what commits it.
- This review did not re-run `mvn` and did not re-list job ids for Verify `46499165849`.

## Conclusion

CHANGES_REQUIRED for exact head `15afa58102d15e97d45995ada06a38f060fa340d` over merge-base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. Verify `46520006256` is 7/7 on that head. `git diff --check` is clean. The range is docs only: the two APPROVED #490 receipts match `gh pr view 490` and Verify `46512910436`, the superseded architecture file is blob-identical to the `CHANGES_REQUIRED` receipt on merge `9d8c8fb2`, and STATUS, progress, and meta do not close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, or #7. `plan.md` and `tasks.json` are unchanged. One P3: the new STATUS and progress sentences name `e0a869b9` and "antes de este candidato" for fixes that landed in `872f3a78` and in `416e7b2a` itself. No P0–P2.
