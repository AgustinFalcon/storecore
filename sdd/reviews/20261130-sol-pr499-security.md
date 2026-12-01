VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: security
- independent of the architecture lane for this head. The committed `sdd/reviews/20261130-sol-pr499-architecture.md` was read because it is inside the three-dot diff. It opens `VERDICT: CHANGES_REQUIRED` for superseded head `15afa581` and was not treated as a review of `653c69d8`. No parallel in-progress receipt was read.
- PR: #499, `docs(media): persist PR #490 reviews and close out the adversarial corpus`
- URL: https://github.com/AgustinFalcon/storecore/pull/499
- branch: `cursor/media-pr490-closeout-a0e4`
- base branch: `master`
- base SHA: `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` (`git merge-base origin/master origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` base SHA). This is the merge commit of PR #490. It is not the current `master` tip.
- `git rev-parse origin/master` after `git fetch origin master cursor/media-pr490-closeout-a0e4`: `b168fce3d72bbd58580df33d7be0e3c4d236ce79` (`Merge pull request #500`). `git merge-base --is-ancestor 9d8c8fb2 origin/master` exited 0. That tip is outside the three-dot patch.
- head SHA: `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` (`git rev-parse origin/cursor/media-pr490-closeout-a0e4`; `gh pr view 499` head SHA). Matches the assigned head. Two commits: `15afa581`, `653c69d8`.
- exact diff range: `git diff origin/master...origin/cursor/media-pr490-closeout-a0e4` = `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6...653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`
- diff stat: 8 files changed, 467 insertions(+), 58 deletions(-)
- numstat: `sdd/STATUS.md` 19/12; `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` 94/0; `sdd/reviews/20261130-sol-pr490-architecture.md` 49/42; `sdd/reviews/20261130-sol-pr490-security.md` 102/0; `sdd/reviews/20261130-sol-pr499-architecture.md` 85/0; `sdd/reviews/20261130-sol-pr499-security.md` 89/0; progress.md 24/0; meta.md 5/4
- name-status: those eight documentation paths only. No `src/main`, test, pom, ADR, workflow, or secret path.
- `git diff --check origin/master...origin/cursor/media-pr490-closeout-a0e4` exited 0 with no output
- hosted Verify run `46526675944` is `success` / `completed`, event `pull_request`, workflow Verify, branch `cursor/media-pr490-closeout-a0e4`, on exact head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142229427211`
  - frontend `142229551380`
  - unified-access-real-e2e `142229551480`
  - backend `142229551500`
  - productive-routes-real-e2e `142229551516`
  - media-broker-pid1 `142229551627`
  - media-broker `142229551724`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46526675944
- no checkout, commit, push, or merge was performed for this review. This write replaces the worktree copy of this path and was not committed. At `653c69d8` the committed blob is the prior `CHANGES_REQUIRED` receipt of `15afa581`.
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 499` title is `docs(media): persist PR #490 reviews and close out the adversarial corpus`. The body says PR #490 merged as `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` and that the exact-head receipts are persisted afterwards so the reviewed SHA stays exact. It persists two `VERDICT: APPROVED` receipts (grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium) for head `416e7b2a57cc8d310901017defbc01d4015ed11c` / base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, with hosted Verify `46512910436` 7/7 on that head. It moves the superseded architecture `CHANGES_REQUIRED` receipt of head `0c33f939` to a distinct filename and says the security `CHANGES_REQUIRED` receipt for that head was never persisted. It says `MEDIA-NORMALIZE-004` stays `[ ]`, TASK-005 stays `pending`, and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, and #7 stay open. It says there is no code, HTTP, secrets, deploy, tag, or ADR change. The GitHub test-plan boxes for hosted Verify, two reviews, and open gates stay `[ ]`.

`AGENTS.md` keeps the single-tenant baseline and forbids deploy, secrets, tags, and publish. `.cursor/rules/pr-dual-sol-review.mdc` requires two independent medium-effort reviews, recorded SHAs, and forbids calling CI green when jobs did not run. This closeout does not check `plan.md` or `tasks.json`.

## Hosted Verify and focused validations

- `git rev-parse origin/cursor/media-pr490-closeout-a0e4` is `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`. Review continued.
- `git show --stat` and the relevant hunks:
  - `872f3a78561161e7722b6cae9b40f24f112d8c68` changes `MediaAdversarialCorpusTest.kt`: the odd-chunk case drops the extra `byteArrayOf(0)` on the 5-byte VP8L header and keeps `padding = 0x41`. Progress in that commit moves the count from 78 to 79. It does not edit the truncation display name.
  - `416e7b2a57cc8d310901017defbc01d4015ed11c` renames the test to `` `sampled proper prefixes of a legal container are rejected` `` and changes progress from “cualquier prefijo propio” to a sample (step 211 plus the last 64 lengths). It does not touch the padding fixture.
  - `e0a869b986f96f60a61390de8b35fb3a4c05aad8` touches only `sdd/STATUS.md` and `progress.md`. Progress goes from 79 back to 78. STATUS adds the clause “con padding impar WebP no nulo”. The test file is absent from that commit.
- `gh pr view 490` → `MERGED`, merge `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, head `416e7b2a57cc8d310901017defbc01d4015ed11c`, title `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`, `mergedAt` `2026-11-30T21:44:10Z`.
- `gh run view` equivalent (`get_workflow_run` / `list_workflow_run_jobs`) for `46512910436` → `success` / `completed`, event `pull_request`, name Verify, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`, branch `cursor/media-normalize-004-adversarial-corpus-a0e4`. 7/7 `success`: repository-hygiene `142180712963`, frontend `142180837503`, media-broker-pid1 `142180837505`, backend `142180837531`, media-broker `142180837546`, unified-access-real-e2e `142180837610`, productive-routes-real-e2e `142180837634`. Those ids match the persisted APPROVED architecture and security receipts.
- Same API for `46499165849` → `success` / `completed` on head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. 7/7 `success`, and the job ids match the superseded architecture receipt: repository-hygiene `142132105216`, backend `142132235069`, media-broker-pid1 `142132235071`, frontend `142132235103`, productive-routes-real-e2e `142132235106`, unified-access-real-e2e `142132235119`, media-broker `142132235287`.
- Same API for `46520006256` → `success` / `completed` on head `15afa58102d15e97d45995ada06a38f060fa340d`. 7/7 `success`: repository-hygiene `142205892085`, media-broker-pid1 `142206011922`, frontend `142206011956`, unified-access-real-e2e `142206012139`, productive-routes-real-e2e `142206012159`, media-broker `142206012169`, backend `142206012231`. That matches the `CHANGES_REQUIRED` receipt committed at this path for `15afa581`. It is not evidence for `653c69d8`.
- `git rev-parse` of `origin/master:sdd/reviews/20261130-sol-pr490-architecture.md` and `origin/cursor/media-pr490-closeout-a0e4:sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md` are the same blob `83011cd246ca1eed1063498ce97daa99b95ca05b`. On `origin/master` that file opens `VERDICT: CHANGES_REQUIRED` for head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. `git cat-file -e origin/master:sdd/reviews/20261130-sol-pr490-security.md` fails. `git log origin/master -- sdd/reviews/20261130-sol-pr490-security.md` is empty. The only commit that adds that path is `15afa581`, which is not on `origin/master`. No `sdd/reviews/*security*` file on `origin/master` names `0c33f939`. The claim that the security `CHANGES_REQUIRED` receipt was not persisted is true.
- `git diff` of `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/plan.md` and `3-tasks/tasks.json` on the three-dot range is empty. On the head, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). `tasks.json` TASK-005 stays `"status": "pending"`.
- Added lines were scanned for key, token, password, credential, private-key, and cloud URL material. Matches are the word “secret” in prose that says secrets are unchanged, plus the literal `<script>alert(1)</script>` inside the persisted #490 security receipt describing a test fixture. The only URLs added are public `https://github.com/AgustinFalcon/storecore/...` pull and Actions URLs. No hostname, token, or credential was added.
- `mvn` was not re-run in this review. The 78/78 sentence inside the persisted #490 receipts is their claim, not a command this review executed.

## Review

The range is documentation only. It does not change the engine, preflight, broker, factory, HTTP, media routes, workflows, Cloudinary, deploy, tag, or publish posture. `meta.md` still says there is no live GO for Cloudinary, credentials, HTTP upload, deploy, or external homologation. The new STATUS block says the corpus does not change the engine, preflight, broker, or factory, and that there is no media HTTP. Older STATUS sections that say `003B-4C` still has no `Ready` are outside this hunk and remain. `MEDIA-NORMALIZE-004` stays `[ ]`. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open in STATUS, progress, and meta. No added line flips a gate checkbox to `[x]`.

`653c69d8` corrects the attribution the prior security review marked P3. STATUS and progress now say the odd-length padding fixture was fixed in `872f3a78`, the truncation wording in `416e7b2a`, and that `e0a869b9` restored the count of 78. Those three sentences match `git show` of the commits. The fixture change is the removal of the even-length zero byte in `872f3a78`. `e0a869b9` does not touch the test.

The canonical architecture path on this head opens `VERDICT: APPROVED` for `416e7b2a57cc8d310901017defbc01d4015ed11c`. The previous bytes of that path are preserved unchanged as `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md`. That preserved receipt is `CHANGES_REQUIRED` for `0c33f939` and is not an approval. The new security file opens `VERDICT: APPROVED` for the same `416e7b2a` head. Its recorded base, head, and Verify job ids match `gh pr view 490` and run `46512910436`. Progress says the superseded `0c33f939` reviews do not count as approval.

Cited CI matches GitHub. PR #490's recorded head, base, and merge commit match `gh pr view 490`. Run `46512910436` is 7/7 on `416e7b2a`. Run `46499165849` is 7/7 on `0c33f939`. Run `46526675944` is 7/7 on this PR's head `653c69d8`. The PR body does not claim that this head's two reviews have already passed; those boxes remain unchecked.

The non-persistence claim is true on `origin/master` history of `sdd/reviews/`. What progress summarizes as that missing receipt's severities (a padding finding and a truncation finding) is not a file this review could re-read. The closeout does not pretend that file is in the tree.

Commit `653c69d8` also adds `sdd/reviews/20261130-sol-pr499-architecture.md` and the previous text of this path. Both open `VERDICT: CHANGES_REQUIRED` and name head `15afa581`, not `653c69d8`. They do not claim to approve this head. Their Verify id `46520006256` is 7/7 on `15afa581`, which was re-checked above. This write replaces the security worktree file with the review of `653c69d8`.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are byte-identical to `origin/master` on the three-dot range. No media HTTP, factory change, Ready attestation, Cloudinary GO, secret, deploy, tag, publish, or workflow edit.
- `e0a869b9` restores the progress count from 79 to 78 and also adds the STATUS clause “con padding impar WebP no nulo”. It does not change the fixture. The closeout sentence “sólo restituyó el conteo de 78” describes the count correction; the STATUS clause is the same docs commit and does not reassign the fixture fix.
- The security `CHANGES_REQUIRED` text for `0c33f939` is absent from `origin/master` history. Progress is explicit that it was not persisted. Its severity labels are not independently attested beyond that summary and the later APPROVED security receipt's “Prior P2” / “Prior P3” headings.
- At commit `653c69d8` the canonical `sdd/reviews/20261130-sol-pr499-security.md` and `sdd/reviews/20261130-sol-pr499-architecture.md` blobs are the `CHANGES_REQUIRED` reviews of `15afa581`. They name that SHA. This file replaces the security worktree copy and was not committed. Merging `653c69d8` without replacing those two blobs would leave `CHANGES_REQUIRED` of a superseded SHA at the canonical names.
- The persisted APPROVED #490 receipts still say, as contemporaneous notes, that STATUS on `416e7b2a` called CI and reviews pending. Those sentences describe `416e7b2a`. This head's STATUS records the merge and the two APPROVED receipts and still leaves the gate `[ ]`.
- `origin/master` has moved to `b168fce3` (PR #500). That commit is outside this three-dot diff. This review does not approve it.

## Conclusion

APPROVED for exact head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` over merge-base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`. Verify `46526675944` is 7/7 on that head. `git diff --check` is clean. The range is eight documentation files. Receipts, SHAs, and runs `46512910436` and `46499165849` match `gh pr view 490` and the Actions job lists. The padding fixture change is in `872f3a78`, the sampled-truncation wording is in `416e7b2a`, and `e0a869b9` restores the count of 78 without editing the test. The superseded architecture blob is preserved byte-for-byte, and the security `CHANGES_REQUIRED` receipt for `0c33f939` is absent from `origin/master` history. Gates, factory, HTTP, Ready, Cloudinary, deploy, tag, and publish stay closed. No P0–P3.
