VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: architecture
- independent of the security lane (this review did not read a PR #490 security receipt; the carried #489 security receipt was read because it is in this diff)
- PR: #490, `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`
- URL: https://github.com/AgustinFalcon/storecore/pull/490
- branch: `cursor/media-normalize-004-adversarial-corpus-a0e4`
- base branch: `master`
- base SHA: `3a808637983ee21df30c3d727bcc2a7c7e81a67e` (`gh pr view 490` `baseRefOid`; `git merge-base origin/master HEAD`)
- head SHA: `416e7b2a57cc8d310901017defbc01d4015ed11c` (`git rev-parse HEAD`; `gh pr view 490` `headRefOid`)
- exact range: `3a808637983ee21df30c3d727bcc2a7c7e81a67e...416e7b2a57cc8d310901017defbc01d4015ed11c` (`git diff 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD`). Four commits on the PR: `0c33f939`, `872f3a78`, `e0a869b9`, `416e7b2a`. Parent of HEAD is `e0a869b986f96f60a61390de8b35fb3a4c05aad8`. `git rev-parse origin/master` on this worktree is `25c8438c0314a3732766a6bc912fc6467d4ac12f` (`Merge pull request #496`), a descendant of the merge-base and outside the patch. Symmetric `git log origin/master...HEAD` also lists later master commits; the three-dot diff does not.
- diff stat: 7 files changed, 710 insertions(+), 0 deletions(-). numstat: `MediaAdversarialCorpusTest.kt` 407/0, `sdd/STATUS.md` 13/0, `sdd/reviews/20261130-sol-pr489-architecture.md` 85/0, `sdd/reviews/20261130-sol-pr489-security.md` 83/0, `sdd/reviews/20261130-sol-pr490-architecture.md` 94/0 (the superseded `0c33f939` receipt, replaced in the worktree by this file), `4-implementation/progress.md` 23/0, `meta.md` 5/0
- name-status: `A` the corpus test, `A` both #489 receipts, `A` the superseded #490 architecture receipt, `M` STATUS, progress, and meta. No `src/main`, ADR, broker, factory, pom, or workflow path
- `git diff --check 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD` exited 0 with no output
- hosted Verify run `46512910436` is `success` / `completed`, event `pull_request`, workflow Verify, on exact head `416e7b2a57cc8d310901017defbc01d4015ed11c`. 7/7 jobs `success`: repository-hygiene `142180712963`, frontend `142180837503`, media-broker-pid1 `142180837505`, backend `142180837531`, media-broker `142180837546`, unified-access-real-e2e `142180837610`, productive-routes-real-e2e `142180837634`
- no checkout, commit, push, or merge was performed. The worktree stayed on `cursor/media-normalize-004-adversarial-corpus-a0e4`. This file overwrites the superseded receipt in the worktree and is not committed
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 490 --json title,body,baseRefOid,headRefOid` matches the assignment. Title: `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`. The body adds a test-only adversarial corpus so hostile PNG, JPEG, and WebP inputs, foreign formats, polyglots, active-content metadata, a sampled truncation sweep, and seeded mutations pin closed `MediaNormalizationRejectReason` values. It says the slice does not change the engine, preflight, broker, Spring factory, HTTP, secrets, deploy, tag, or ADR, and does not close `MEDIA-NORMALIZE-004`, `003B-4C`, or TASK-005. The GitHub test-plan boxes for hosted Verify and the two reviews stay `[ ]`.

`AGENTS.md` keeps the single-tenant baseline and the dual-review close-out rule. On this head, `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/plan.md` still has `[ ]` for TASK-005 (line 19) and for `MEDIA-NORMALIZE-004` (line 96). `tasks.json` TASK-005 stays `"status": "pending"`. AC-1 is `Corrupt, polyglot, animated and oversized inputs are rejected`. The plan still says TASK-005 closes only after the four normalize sub-cuts, and that none of them enable HTTP. Blob ids of `plan.md` (`aceb276819fae6de78697002324060bd2327aed1`) and `tasks.json` (`217a914bf9d1a6c97e54c87b502921ce17884273`) are identical on `3a808637` and HEAD. `git diff` of those paths on the range is empty. A scan of the range for checkbox flips found none.

WIP `progress.md` and `meta.md` record `MediaAdversarialCorpusTest` as a candidate only and say `MEDIA-NORMALIZE-004` stays `[ ]` until exact-head CI, two independent reviews, and the real-Linux `003B-4C` harness. STATUS adds an `En implementación` candidate banner with the same open gates and says there is no media HTTP. Those three edits do not check a box.

The engine (`MediaNormalizationEngine.normalize`) rejects a size or SHA-256 mismatch as `CORRUPT_CONTAINER` before `MediaContainerPreflight.inspect`, then returns that preflight reason unchanged. The class this corpus compiles is the worker-local copy at `backend/media-worker/src/main/kotlin/com/storecore/catalog/infrastructure/media/MediaContainerPreflight.kt`. The odd-chunk check is line 148: `(length and 1) != 0L && bytes.u8(dataEnd.toInt()) != 0` returns `corrupt()` before the `VP8L` arm.

## Hosted Verify and focused validations

Commands run, and results:

- `git rev-parse HEAD` → `416e7b2a57cc8d310901017defbc01d4015ed11c` on `cursor/media-normalize-004-adversarial-corpus-a0e4`
- `git rev-parse origin/master` → `25c8438c0314a3732766a6bc912fc6467d4ac12f`
- `git merge-base origin/master HEAD` → `3a808637983ee21df30c3d727bcc2a7c7e81a67e`
- `git rev-parse HEAD^` → `e0a869b986f96f60a61390de8b35fb3a4c05aad8`
- `gh pr view 490 --json title,body,baseRefOid,headRefOid,baseRefName,headRefName` → title as assigned, head `416e7b2a57cc8d310901017defbc01d4015ed11c`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`
- `git diff --stat`, `--numstat`, `--name-status`, and the full `git diff 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD` were read (STATUS, progress, and meta hunks; both #489 receipts in full; the superseded 94-line #490 architecture receipt; `MediaAdversarialCorpusTest.kt`, 407 lines). `git show` of `872f3a78`, `e0a869b9`, and `416e7b2a` was read
- `git diff --check 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD` exited 0, no output
- `git diff --stat` of `plan.md` and `tasks.json` on that range is empty. HEAD still shows `[ ] TASK-005`, `[ ] MEDIA-NORMALIZE-004`, and TASK-005 `"status": "pending"`
- #489 receipt blobs are identical at `0c33f939` and `416e7b2a`: architecture `3cbfce39fbbaaf3943ed44f4598718efb0699c39`, security `4adaf36f3b4219bec068d8c7d600187a9a2e5be2`. `git log` of those paths on the range is only `0c33f939`. `git cat-file -e origin/master:sdd/reviews/20261130-sol-pr489-architecture.md` fails (path not in `origin/master`). Both files open with `VERDICT: APPROVED` and name head `befb8281968fab166dfabac1897b079c62284cf4`. They do not mention PR #490 or this corpus
- `git diff --stat 0c33f939 416e7b2a`: test `4 +-`, STATUS `3 +-`, progress `5 +-`, and the superseded architecture receipt `94` insertions. `meta.md` and both #489 receipts are unchanged after `0c33f939`. Test blob `2775fdcd` at `0c33f939` versus `5d30cc7e` at HEAD
- `/tmp/apache-maven-3.9.9/bin/mvn -B test -Dtest=MediaAdversarialCorpusTest` in `/workspace/backend/media-worker` → BUILD SUCCESS. `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0`, elapsed 3.444 s, total Maven time 16.913 s, finished 2026-11-30T21:41:55Z. This review did not run `mvn verify` and does not adopt the progress claim of 114 tests plus the packaged IT
- `gh run view 46512910436 --json conclusion,headSha,status,event,name,url,jobs` → conclusion `success`, status `completed`, event `pull_request`, name Verify, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`, url `https://github.com/AgustinFalcon/storecore/actions/runs/46512910436`, and the seven job ids above, each `conclusion` `success`

## Review

Scope is test-only plus candidate docs, the two carried #489 receipts, and the superseded architecture receipt for `0c33f939` that this file replaces. Production engine, both preflight copies, broker, factory, HTTP, and ADR are outside the diff.

The two defects from the `0c33f939` review are fixed in the code.

Padding. `872f3a78` changes the case from `Webp.chunk("VP8L", Webp.vp8lHeader(320, 320) + byteArrayOf(0), padding = 0x41)` to `Webp.chunk("VP8L", Webp.vp8lHeader(320, 320), padding = 0x41)`. `vp8lHeader` returns `ByteArray(5)`. `chunk` writes `payload.size` (5) as the chunk length and, because `5 % 2 == 1`, appends `padding.toByte()` (`0x41`) after the payload. Worker preflight line 148 sees an odd length and a non-zero byte at `dataEnd` and returns `corrupt()` before the `VP8L` arm. The case still expects `CORRUPT_CONTAINER`. `e0a869b9` puts the count back to 78 after `872f3a78` had briefly said 79. Surefire on this head is 78.

Truncation. `416e7b2a` renames the test to `` `sampled proper prefixes of a legal container are rejected` ``. The body is unchanged: `(1 until full.size step 211)` plus `(maxOf(0, full.size - 64) until full.size)` for each golden PNG, JPEG, and WebP. `progress.md` now says a sample of proper prefixes (step 211 plus the last 64 lengths) is rejected. The PR body says the same sample. STATUS says `barrido de truncado` and does not claim every length.

Nothing else in the corpus moved between `0c33f939` and HEAD. The case list still matches the worker preflight and the engine:

- Corrupt framing and headers stay `CORRUPT_CONTAINER`: bad PNG CRC, missing IEND, truncated chunk, IHDR size/order/duplicates, unknown critical and non-alphabetic types, IDAT resumed after another chunk, illegal bit depth and interlace, grayscale PLTE, garbage IDAT framing, JPEG SOI-only, missing EOI, segment length under 2 and overrunning the file, 12-bit and non-baseline SOF, duplicate SOF, restart and second SOI, marker outside the length table, WebP RIFF size too large or `2^32-1`, bad VP8L signature, short VP8L header, RIFF header only, unknown chunk, reserved VP8X flag, canvas mismatch, ICC declared but absent, two image chunks.
- Polyglots stay `TRAILING_DATA`: PNG+ZIP, two concatenated PNGs, JPEG+ZIP, JPEG+HTML, WebP+ZIP, and a short RIFF size.
- Animated markers stay `ANIMATED_MEDIA`: PNG `acTL` / `fcTL` / `fdAT`, JPEG APP2 `MPF\u0000`, WebP VP8X flag `0x02`, `ANIM`, and `ANMF`. GIF89a is `UNSUPPORTED_FORMAT`.
- Oversized inputs stay on the closed reasons: IHDR `2^32-1` and `Int.MAX_VALUE`, JPEG SOF 65535 and 0, and WebP VP8L 16383 are `INVALID_DIMENSIONS`. 5000×5000 PNG, JPEG, and WebP are `PIXEL_LIMIT_EXCEEDED`. PNG tEXt and JPEG APP segments over 1 MiB, and 1100 extra ancillary chunks or COM segments, are `METADATA_LIMIT_EXCEEDED`.
- Foreign GIF, BMP, TIFF, SVG, HTML, PDF, ZIP, ELF, and RIFF/WAVE are `UNSUPPORTED_FORMAT`. A cut PNG signature is `UNSUPPORTED_FORMAT`. JPEG SOI plus `0x00` is `CORRUPT_CONTAINER`.
- Active content: `<script>alert(1)</script>` in PNG `tEXt` and JPEG COM (`0xFE`) must normalize and must be absent from the ISO-8859-1 output. That test is in the 78 that passed.
- Seeded mutations: `java.util.Random(0x5eed_0004L)`, 120 rounds per golden, 360 total, one to four byte flips, two `normalize` calls, Accepted output re-checked with `MediaContainerPreflight.inspect`. Unchanged since `0c33f939`.
- A zero-byte `MediaByteSize.fromWire(0L)` makes `MediaWorkerRequest.create` return null. Unchanged.

The carried #489 receipts are unmodified additions. They still review `befb8281968fab166dfabac1897b079c62284cf4`, both start with `VERDICT: APPROVED`, and later commits on this branch do not edit them.

STATUS, progress, and meta leave `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 open. They do not check `plan.md` or `tasks.json`. STATUS still says hosted exact-head evidence and the two reviews are pending. Verify `46512910436` is already 7/7 on this head. That sentence is stale in the conservative direction. It does not claim the gate is closed.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are unchanged. No media HTTP, factory change, secret, deploy, or tag.
- The backend preflight at `backend/src/main/kotlin/com/storecore/catalog/infrastructure/media/MediaContainerPreflight.kt` is a longer sibling and is outside this diff. One known drift, not introduced here: a WebP segment-count overflow returns `METADATA_LIMIT_EXCEEDED` in the backend copy (line 214) and `CORRUPT_CONTAINER` in the worker copy (line 144). This corpus has no WebP segment flood. Both copies reject a non-zero odd pad (backend line 223, worker line 148).
- Commit `872f3a78`'s message says a zero-pad counterpart is accepted by the preflight. No such assertion was added. The same 5-byte VP8L header with a zero pad is `structurallyValidUndecodableWebp` (pad byte left 0), which passes the pad check and is then a decode failure. `engine.normalize` of that twin is also `CORRUPT_CONTAINER`, so this case's reason code alone does not separate the pad check from a later decode failure. On this head the non-zero fixture does take the line-148 path, because that check runs before the `VP8L` arm.
- PNG+HTML and WebP+HTML are not separate cases. PNG trailing is pinned with ZIP and a second PNG. WebP trailing is pinned with ZIP and a short RIFF size. JPEG trailing is pinned with ZIP and HTML.
- Truncation is a stride-211 sample plus the last 64 lengths. The display name, `progress.md`, and the PR body say that.
- The same-size digest mismatch shares `CORRUPT_CONTAINER` with a CRC failure. The different-size case is the one that would have been `TRAILING_DATA` if parse ran first. The engine source checks digest and size before `inspect`.
- Accepted-output re-preflight uses `MediaNormalizationLimits.standard()`. The engine's output check uses `forOutputPreflight()`. These goldens are small.
- STATUS and the PR test plan still say hosted Verify and the two reviews are pending. This receipt records Verify `46512910436` as 7/7 and does not close the gate.
- HEAD commit `872f3a78` added the previous architecture receipt (`VERDICT: CHANGES_REQUIRED` for `0c33f939`) at this path. This write replaces that worktree file and was not committed.
- This review did not re-run `mvn -B verify`.

## Conclusion

APPROVED for exact head `416e7b2a57cc8d310901017defbc01d4015ed11c` over merge-base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`. Verify `46512910436` is 7/7 on that head. `mvn -B test -Dtest=MediaAdversarialCorpusTest` is 78/78. The range is test-only plus candidate STATUS, progress, and meta, plus the two #489 receipts as unmodified additions. `plan.md` and `tasks.json` stay unchecked and `pending`. The odd-chunk case now passes the 5-byte VP8L header to `Webp.chunk(..., padding = 0x41)`, so the worker odd-pad check runs. The truncation display name and `progress.md` describe the stride-211 sample plus the last 64 lengths. No P0–P3.
