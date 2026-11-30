VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: architecture
- re-review of head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`. The prior architecture receipt on `15afa58102d15e97d45995ada06a38f060fa340d` was `VERDICT: CHANGES_REQUIRED` with one P3 (STATUS and progress attributed the #490 fixes to the wrong commits). This pass re-read the PR, the full three-dot diff, and the cited commits; it did not treat that earlier verdict as evidence
- independent of the security lane for this head. No in-progress security receipt of `653c69d8` was read. The committed `sdd/reviews/20261130-sol-pr499-security.md` was read because it is in the diff; it reviews superseded head `15afa581` and was not treated as a review of `653c69d8`
- PR: #499, `docs(media): persist PR #490 reviews and close out the adversarial corpus`
- URL: https://github.com/AgustinFalcon/storecore/pull/499
- branch: `cursor/media-pr490-closeout-a0e4`
- base branch: `master`
- base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` `baseRefOid`; merge commit of PR #490)
- head SHA: `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` (`git rev-parse origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` `headRefOid`). Matches the assigned head. Not NO-GO
- exact range: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6...653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` (`git diff origin/master...origin/cursor/media-pr490-closeout-a0e4`). Two commits: `15afa581`, `653c69d8`. After `git fetch origin master cursor/media-pr490-closeout-a0e4`, `git rev-parse origin/master` is `b168fce3d72bbd58580df33d7be0e3c4d236ce79`. That tip is a descendant of the merge-base and is outside the three-dot diff
- diff stat: 8 files changed, 467 insertions(+), 58 deletions(-)
- name-status: `M` `sdd/STATUS.md`, canonical `sdd/reviews/20261130-sol-pr490-architecture.md`, progress, and meta; `A` the superseded #490 architecture receipt, the #490 security receipt, and both #499 receipts of head `15afa581`. No `src/main`, test, broker, factory, pom, workflow, or ADR path
- `git diff --check origin/master...origin/cursor/media-pr490-closeout-a0e4` exited 0 with no output
- hosted Verify run `46526675944` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, on exact head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`. 7/7 jobs `success`: repository-hygiene `142229427211`, frontend `142229551380`, unified-access-real-e2e `142229551480`, backend `142229551500`, productive-routes-real-e2e `142229551516`, media-broker-pid1 `142229551627`, media-broker `142229551724`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46526675944
- no checkout, commit, push, or merge was performed for this review. `git rev-parse` was read from refs. This file overwrites the worktree copy and is not committed
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 499` title and body match the assignment. The body persists the two `VERDICT: APPROVED` receipts for PR #490 (head `416e7b2a57cc8d310901017defbc01d4015ed11c`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, merge `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, Verify `46512910436` 7/7), moves the `CHANGES_REQUIRED` architecture receipt of superseded head `0c33f939` to its own filename, and records the merge in STATUS, progress, and meta. It says `plan.md` and `tasks.json` stay unchanged, `MEDIA-NORMALIZE-004` stays `[ ]`, and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. The GitHub test-plan boxes stay `[ ]`. The body does not mention the two #499 receipts that `653c69d8` adds.

`AGENTS.md` and `.cursor/rules/pr-dual-sol-review.mdc` require two independent medium-effort reviews, recorded SHAs, and an honest close-out that does not archive a WIP while a gate stays open. This range is that docs close-out for #490. It does not check a plan box and does not move the WIP to `sdd/features/`.

## Hosted Verify and focused validations

Commands run, and results:

- `git fetch origin master cursor/media-pr490-closeout-a0e4` succeeded. `git rev-parse origin/cursor/media-pr490-closeout-a0e4` → `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`. `git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4` → `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. `git rev-parse origin/master` → `b168fce3d72bbd58580df33d7be0e3c4d236ce79`
- `gh pr view 499` → open, base `master` / `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `cursor/media-pr490-closeout-a0e4` / `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, 8 files, 467 additions, 58 deletions, commits `15afa581` and `653c69d8`
- `git diff --stat`, `--name-status`, and the full `git diff origin/master...origin/cursor/media-pr490-closeout-a0e4` of STATUS, progress, and meta were read. The persisted #490 architecture and security receipts were read in full. The superseded receipt's opening and the #499 receipt openings were read. `git diff --check` on that range exited 0 with no output
- `git diff --name-only` of `plan.md` and `tasks.json` on that range is empty. Blobs are identical on `9d8c8fb2` and HEAD: `plan.md` `aceb276819fae6de78697002324060bd2327aed1`, `tasks.json` `217a914bf9d1a6c97e54c87b502921ce17884273`. On HEAD, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). `tasks.json` TASK-005 stays `"status": "pending"`. No path outside `sdd/` is in the diff
- `git show --stat` and the non-receipt patches of `872f3a78561161e7722b6cae9b40f24f112d8c68`, `e0a869b986f96f60a61390de8b35fb3a4c05aad8`, and `416e7b2a57cc8d310901017defbc01d4015ed11c` were read. `git show --stat` of `15afa581` and `653c69d8` was read
- `gh pr view 490` → `MERGED`, title `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, head `416e7b2a57cc8d310901017defbc01d4015ed11c`, merge `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, `mergedAt` `2026-11-30T21:44:10Z`. Merge parents are `25c8438c0314a3732766a6bc912fc6467d4ac12f` and `416e7b2a57cc8d310901017defbc01d4015ed11c`
- blob of `sdd/reviews/20261130-sol-pr490-architecture.md` on `origin/master` and of `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` on this head are the same `83011cd246ca1eed1063498ce97daa99b95ca05b`. HEAD's canonical architecture file is `57e2adbd1f91b08c463aaa31b1fe48410b700ef1` and opens `VERDICT: APPROVED`. The security file is `cfc0a4eacfef1a9fec10698052a8f497f561486a` and opens `VERDICT: APPROVED`. `git cat-file -e 416e7b2a:sdd/reviews/20261130-sol-pr490-security.md` is not how this pass checked absence; the security receipt itself says the path was absent on the #490 head, and this pass did not re-run that `cat-file`
- `gh run view 46512910436 --json jobs` → conclusion `success`, status `completed`, event `pull_request`, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`. 7/7 `success`: repository-hygiene `142180712963`, frontend `142180837503`, media-broker-pid1 `142180837505`, backend `142180837531`, media-broker `142180837546`, unified-access-real-e2e `142180837610`, productive-routes-real-e2e `142180837634`. Those ids match both persisted #490 receipts
- `gh run view 46526675944 --json jobs,headSha,conclusion` → conclusion `success`, headSha `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, seven jobs all `success`, database ids listed above
- this review did not run Maven

## Review

Scope is docs only. Production engine, preflight, broker, factory, HTTP, and ADR are outside the diff.

The persisted #490 receipts agree with `gh pr view 490` and with Verify `46512910436`. Both name head `416e7b2a57cc8d310901017defbc01d4015ed11c`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, and the seven job ids above, and both open `VERDICT: APPROVED` with P0–P3 none. Neither receipt checks off `MEDIA-NORMALIZE-004`.

The rename is byte-honest. The superseded file is blob `83011cd2`, identical to `sdd/reviews/20261130-sol-pr490-architecture.md` on `origin/master`. It still opens `VERDICT: CHANGES_REQUIRED` for head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. Git shows `A` plus `M` rather than a rename because the canonical path is replaced in the same commit. The bytes of the old receipt are preserved. progress.md says the security `CHANGES_REQUIRED` receipt for `0c33f939` was not persisted, and the new security file reviews `416e7b2a`, not `0c33f939`.

STATUS, progress, and meta leave the gates open. STATUS replaces the candidate banner with a `Master vigente` block that names merge `9d8c8fb2`, head `416e7b2a`, Verify `46512910436` 7/7, and the two approving files, then says `MEDIA-NORMALIZE-004` sigue `[ ]` because `003B-4C` is still required, and lists `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 as open. progress adds a top entry with the same open list and says neither `0c33f939` review counts as approval. meta replaces "faltan CI exact-head, dos reviews" with the landed SHAs and still says sigue `[ ]` for the Linux `003B-4C` evidence. The older progress entry "corpus adversarial en validación" stays below. No added line flips a gate checkbox to `[x]`.

The prior P3 is fixed. `git show` of the three commits:

- `872f3a78` changes `MediaAdversarialCorpusTest.kt` from `Webp.vp8lHeader(320, 320) + byteArrayOf(0)` to `Webp.vp8lHeader(320, 320)` inside `Webp.chunk(..., padding = 0x41)`, and moves the progress count from 78 to 79. That is the odd-length padding fixture. It also adds the `CHANGES_REQUIRED` architecture receipt.
- `416e7b2a` renames the test from `` `every proper prefix of a legal container is rejected` `` to `` `sampled proper prefixes of a legal container are rejected` `` and rewrites progress from "cualquier prefijo propio" to the stride-211 sample plus the last 64 lengths. That is the truncation wording.
- `e0a869b9` does not touch the test. It puts the progress count back from 79 to 78 and adds "con padding impar WebP no nulo" to the STATUS candidate banner.

STATUS and progress now say the odd-length fixture was corrected in `872f3a78` and the truncation wording in `416e7b2a`, and that `e0a869b9` restored the count of 78. That split matches the patches. The word "sólo" is narrower than the STATUS clause in `e0a869b9`; it does not put either defect on the wrong commit.

`653c69d8` also adds `sdd/reviews/20261130-sol-pr499-architecture.md` and `sdd/reviews/20261130-sol-pr499-security.md`. Both open `VERDICT: CHANGES_REQUIRED` and pin head `15afa58102d15e97d45995ada06a38f060fa340d`. They are the prior reviews of that head, not reviews of `653c69d8`. STATUS, progress, and meta do not cite them as approvals.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are unchanged. No media HTTP, factory change, secret, deploy, tag, or WIP archive.
- `e0a869b9` restores the count 78 in progress and also inserts "con padding impar WebP no nulo" into the STATUS candidate banner. The new sentences say it only restored the count. The fixture change remains `872f3a78` and the truncation wording remains `416e7b2a`.
- The two #499 files committed in `653c69d8` are the `CHANGES_REQUIRED` receipts of `15afa581` at the canonical names. They are not the review of this head. This write replaces the worktree architecture file and is not committed. A later persist of the approving receipts has to replace those blobs or give them a superseded-head suffix, the same way this PR renames the `0c33f939` receipt.
- The approving #490 receipts still say, as contemporaneous notes, that the approving architecture file was not committed at review time and that STATUS on `416e7b2a` still called CI and reviews pending. Those sentences describe `416e7b2a`, not this head.
- `origin/master` is `b168fce3`, past merge-base `9d8c8fb2`. The three-dot diff does not include that tip.
- This review did not run `mvn`.

## Conclusion

APPROVED for exact head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` over merge-base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. Verify `46526675944` is 7/7 on that head. `git diff --check` is clean. The range is docs only. The persisted #490 receipts match `gh pr view 490` and Verify `46512910436`, the superseded architecture file is blob-identical to the `CHANGES_REQUIRED` receipt on `origin/master`, and STATUS, progress, and meta do not close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, or #7. `plan.md` and `tasks.json` are unchanged. The prior P3 is fixed: `git show` puts the odd-length WebP padding fixture in `872f3a78`, the truncation wording in `416e7b2a`, and the 78-count restore in `e0a869b9`. No P0–P3.
