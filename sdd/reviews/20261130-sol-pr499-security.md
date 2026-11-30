VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: security
- independent of the architecture lane for PR #499. No parallel in-progress receipt was read.
- PR: #499, `docs(media): persist PR #490 reviews and close out the adversarial corpus`
- URL: https://github.com/AgustinFalcon/storecore/pull/499
- branch: `cursor/media-pr490-closeout-a0e4`
- base branch: `master`
- base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` `baseRefOid`). This is the merge commit of PR #490. It is not the current `master` tip.
- `git rev-parse origin/master` after `git ls-remote origin refs/heads/master`: `27317063d7909ee11e72c35c11b86a8e7a7e9c60` (`Merge pull request #497`). That tip is a descendant of the merge-base (`git merge-base --is-ancestor` exit 0) and is outside the three-dot patch (`27317063`, `b64c6927`).
- head SHA: `15afa58102d15e97d45995ada06a38f060fa340d` (`git rev-parse origin/cursor/media-pr490-closeout-a0e4`; `git ls-remote`; `gh pr view 499` `headRefOid`). One commit: `15afa581`.
- exact diff range: `git diff origin/master...origin/cursor/media-pr490-closeout-a0e4` = `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6...15afa58102d15e97d45995ada06a38f060fa340d`
- diff stat: 6 files changed, 290 insertions(+), 58 deletions(-)
- name-status: `M` `sdd/STATUS.md`; `A` `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md`; `M` `sdd/reviews/20261130-sol-pr490-architecture.md`; `A` `sdd/reviews/20261130-sol-pr490-security.md`; `M` progress.md; `M` meta.md. No `src/main`, test, pom, ADR, workflow, or secret path.
- `git diff --check origin/master...origin/cursor/media-pr490-closeout-a0e4` exited 0 with no output
- hosted Verify run `46520006256` is `success` / `completed`, event `pull_request`, workflow Verify, branch `cursor/media-pr490-closeout-a0e4`, display title of this PR, on exact head `15afa58102d15e97d45995ada06a38f060fa340d`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142205892085`
  - media-broker-pid1 `142206011922`
  - frontend `142206011956`
  - unified-access-real-e2e `142206012139`
  - productive-routes-real-e2e `142206012159`
  - media-broker `142206012169`
  - backend `142206012231`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46520006256
- no checkout, commit, push, or merge was performed for this review. This file is untracked and was not committed.
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 499` title is `docs(media): persist PR #490 reviews and close out the adversarial corpus`. The body says PR #490 merged as `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` and that the exact-head receipts are persisted afterwards so the reviewed SHA stays exact. It persists two `VERDICT: APPROVED` receipts (grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium) for head `416e7b2a57cc8d310901017defbc01d4015ed11c` / base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, with hosted Verify `46512910436` 7/7 on that head. It moves the superseded architecture `CHANGES_REQUIRED` receipt of head `0c33f939` to a distinct filename and says the security `CHANGES_REQUIRED` receipt for that head was never persisted. It says `MEDIA-NORMALIZE-004` stays `[ ]`, TASK-005 stays `pending`, and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, and #7 stay open. It says there is no code, HTTP, secrets, deploy, tag, or ADR change. The GitHub test-plan boxes for hosted Verify, two reviews, and open gates stay `[ ]`.

`AGENTS.md` keeps the single-tenant baseline and forbids deploy, secrets, tags, and publish. `.cursor/rules/pr-dual-sol-review.mdc` requires two independent medium-effort reviews, recorded SHAs, and forbids calling CI green when jobs did not run. This closeout does not check `plan.md` or `tasks.json`.

## Hosted Verify and focused validations

Commands actually run, and their results:

- `git fetch origin master cursor/media-pr490-closeout-a0e4`, then `git rev-parse origin/cursor/media-pr490-closeout-a0e4` → `15afa58102d15e97d45995ada06a38f060fa340d`. `git ls-remote origin refs/heads/master refs/heads/cursor/media-pr490-closeout-a0e4` returns the same head and master tip `27317063d7909ee11e72c35c11b86a8e7a7e9c60`.
- `git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4` → `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. `git log -1` of that SHA is `Merge pull request #490`.
- `gh pr view 499 --json baseRefOid,headRefOid,files` → base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `15afa58102d15e97d45995ada06a38f060fa340d`, the same six documentation paths.
- `gh pr view 490 --json state,mergedAt,mergeCommit,baseRefOid,headRefOid,title` → `MERGED`, merge `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, head `416e7b2a57cc8d310901017defbc01d4015ed11c`, title `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`.
- The full `git diff origin/master...origin/cursor/media-pr490-closeout-a0e4` was read (290 insertions, 58 deletions).
- `git diff --check` on that range exited 0, no output.
- `git diff --stat` of `plan.md` and `tasks.json` on that range is empty. Blob ids are identical on `origin/master` and the PR head: `plan.md` `aceb276819fae6de78697002324060bd2327aed1`, `tasks.json` `217a914bf9d1a6c97e54c87b502921ce17884273`. On the PR head, `plan.md` still has `[ ]` for TASK-005, `003B-4B-3`, `003B-4B-4`, `MEDIA-NORMALIZE-003B-4C`, aggregate `003B-4`, and `MEDIA-NORMALIZE-004`. `tasks.json` TASK-005 is `"status": "pending"`.
- `git rev-parse` of `origin/cursor/media-pr490-closeout-a0e4:sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` and `origin/master:sdd/reviews/20261130-sol-pr490-architecture.md` are the same blob `83011cd246ca1eed1063498ce97daa99b95ca05b`. On `origin/master` that file opens `VERDICT: CHANGES_REQUIRED` for head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. `git cat-file -e origin/master:sdd/reviews/20261130-sol-pr490-security.md` fails. `git log --all -- sdd/reviews/20261130-sol-pr490-security.md` is only `15afa581`, which adds the `VERDICT: APPROVED` receipt for `416e7b2a`. No other `sdd/reviews/*pr490*security*` path exists in history. `gh` list of PR #490 reviews returned an empty page. The claim that the security `CHANGES_REQUIRED` receipt was not persisted is true.
- `git log --oneline 3a808637983ee21df30c3d727bcc2a7c7e81a67e..416e7b2a57cc8d310901017defbc01d4015ed11c` is `416e7b2a`, `e0a869b9`, `872f3a78`, `0c33f939`. `git show --stat` of those three fix commits: `872f3a78` changes `MediaAdversarialCorpusTest.kt` (the odd-length pad) and adds the architecture `CHANGES_REQUIRED` receipt; `e0a869b9` changes only `sdd/STATUS.md` and `progress.md` (the count 78); `416e7b2a` changes the test display name and `progress.md` (sampled truncation).
- `gh run view 46520006256 --json conclusion,headSha,status,event,name,jobs` → the 7/7 result above, headSha `15afa58102d15e97d45995ada06a38f060fa340d`.
- `gh run view 46512910436` → `success` / `completed`, event `pull_request`, name Verify, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`, head branch `cursor/media-normalize-004-adversarial-corpus-a0e4`. 7/7 `success`: repository-hygiene `142180712963`, frontend `142180837503`, media-broker-pid1 `142180837505`, backend `142180837531`, media-broker `142180837546`, unified-access-real-e2e `142180837610`, productive-routes-real-e2e `142180837634`. Those ids match the persisted APPROVED architecture and security receipts.
- `gh run view 46499165849` → `success` / `completed`, event `pull_request`, name Verify, headSha `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. 7/7 job ids match the superseded architecture receipt: repository-hygiene `142132105216`, backend `142132235069`, media-broker-pid1 `142132235071`, frontend `142132235103`, productive-routes-real-e2e `142132235106`, unified-access-real-e2e `142132235119`, media-broker `142132235287`.
- Added lines were scanned for key, token, password, credential, private-key, and cloud URL material. Matches are the word "secret" in prose that says secrets are unchanged. The only URLs added are `https://github.com/AgustinFalcon/storecore/pull/490` and the public Actions URL for run `46512910436`.

This review did not run Maven, did not re-execute `MediaAdversarialCorpusTest`, and did not run `mvn verify`.

## Review

The range is documentation only. It does not change the engine, preflight, broker, factory, HTTP, media routes, workflows, Cloudinary, deploy, tag, or publish posture. `meta.md` still says there is no live GO for Cloudinary, credentials, HTTP upload, deploy, or external homologation. STATUS still says the corpus does not change the engine, preflight, broker, or factory, and that there is no media HTTP. `MEDIA-NORMALIZE-004` stays `[ ]`. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open in STATUS, progress, and meta. No added line flips a gate checkbox to `[x]`.

The canonical architecture path on this head opens `VERDICT: APPROVED` for `416e7b2a57cc8d310901017defbc01d4015ed11c`. The previous bytes of that path are preserved unchanged as `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` (blob equal to `origin/master`). That preserved receipt is `CHANGES_REQUIRED` for `0c33f939`, with P3 only for the odd WebP pad and with truncation wording in residuals, not as a numbered finding. The new security file opens `VERDICT: APPROVED` for the same `416e7b2a` head. Neither file is treated as an approval of `0c33f939`. Progress says the superseded receipts do not count as approval.

Cited CI matches GitHub. PR #490's recorded head, base, and merge commit match `gh pr view 490`. Run `46512910436` is 7/7 on `416e7b2a`. Run `46499165849` is 7/7 on `0c33f939`. Run `46520006256` is 7/7 on this PR's head `15afa581`. The PR body does not claim that this head's Verify or its two reviews have already passed; those boxes remain unchecked. This receipt records Verify `46520006256` and does not close a gate.

The non-persistence claim is true: before `15afa581`, git history has no `sdd/reviews/20261130-sol-pr490-security.md` and no other PR #490 security receipt. What progress summarizes as that missing receipt's severities (a padding P2 and a truncation P3) is not in the only persisted `0c33f939` receipt. This review cannot re-read a file that was never committed, and GitHub has no review object on PR #490. The closeout does not pretend that file is in the tree.

## Findings

P0: none.

P1: none.

P2: none.

P3: `progress.md` says the `0c33f939` corrections landed in `e0a869b9` and `416e7b2a`. The odd-length WebP pad change is only in `872f3a78` (`MediaAdversarialCorpusTest.kt`, message `pin the WebP odd-chunk padding rejection on an odd length`). `e0a869b9` does not touch the test; it only restores the count 78 in STATUS and progress. `416e7b2a` is the sampled-truncation wording. The summary of the unpersisted security findings therefore names the wrong commit for the padding fix and omits the commit that changed the fixture. The APPROVED architecture receipt in this same diff names `872f3a78`, `e0a869b9`, and `416e7b2a` correctly; the new progress paragraph does not.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are byte-identical to `origin/master`. No media HTTP, factory change, Ready attestation, Cloudinary GO, secret, deploy, tag, publish, or workflow edit.
- `origin/master` tip `27317063` (PR #497) is later than merge-base `9d8c8fb`. STATUS names `9d8c8fb` as the commit that integrates PR #490, which is true, and does not claim that SHA is the tip.
- The security `CHANGES_REQUIRED` text for `0c33f939` is absent from every git revision and from the GitHub review list for PR #490. Progress is explicit that it was not persisted. Its P2/P3 labels are not independently attested beyond that summary and the later APPROVED security receipt's "Prior P2" / "Prior P3" headings.
- The persisted APPROVED receipts still say, as contemporaneous notes, that the approving architecture file was not committed at review time and that STATUS on `416e7b2a` still called CI and reviews pending. Those sentences describe `416e7b2a`, not this head.
- This review did not re-run the adversarial corpus or `mvn verify`.

## Conclusion

CHANGES_REQUIRED for exact head `15afa58102d15e97d45995ada06a38f060fa340d` over merge-base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. Verify `46520006256` is 7/7 on that head. `git diff --check` is clean. The range is six documentation files. Receipts, SHAs, and run `46512910436` / `46499165849` match `gh pr view 490` and `gh run view`. The superseded architecture blob is preserved byte-for-byte, and the security `CHANGES_REQUIRED` receipt is absent from `origin/master` history. Gates, factory, HTTP, Cloudinary, deploy, tag, and publish stay closed. One P3: progress attributes the padding correction to `e0a869b9` instead of `872f3a78`.
