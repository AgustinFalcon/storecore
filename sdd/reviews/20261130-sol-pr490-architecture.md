VERDICT: CHANGES_REQUIRED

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
- head SHA: `0c33f939227cf9e4151a27da53e0f0e7c627ae21` (`git rev-parse HEAD`; `gh pr view 490` `headRefOid`)
- exact range: `3a808637983ee21df30c3d727bcc2a7c7e81a67e...0c33f939227cf9e4151a27da53e0f0e7c627ae21` (`git diff origin/master...HEAD`). One commit on the PR: `0c33f939`. Parent of HEAD is `3a808637`. `git rev-parse origin/master` on this worktree is `966da1270298443851b49da48adba72ef8b94cde` (`docs(sdd): close dormant loyalty E2 projection (#494)`), which is a descendant of the merge-base and is not in the patch. Three-dot `git log origin/master...HEAD` also lists `966da127` because that log is symmetric; the diff does not.
- diff stat: 6 files changed, 614 insertions(+), 0 deletions(-). numstat: `MediaAdversarialCorpusTest.kt` 407/0, `sdd/STATUS.md` 12/0, `sdd/reviews/20261130-sol-pr489-architecture.md` 85/0, `sdd/reviews/20261130-sol-pr489-security.md` 83/0, `4-implementation/progress.md` 22/0, `meta.md` 5/0
- name-status: `A` the corpus test, `A` both #489 receipts, `M` STATUS, progress, and meta. No `src/main`, ADR, broker, factory, pom, or workflow path
- `git diff --check origin/master...HEAD` exited 0 with no output
- hosted Verify run `46499165849` is `success` / `completed`, event `pull_request`, workflow Verify, on exact head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`. 7/7 jobs `success`: repository-hygiene `142132105216`, backend `142132235069`, media-broker-pid1 `142132235071`, frontend `142132235103`, productive-routes-real-e2e `142132235106`, unified-access-real-e2e `142132235119`, media-broker `142132235287`
- no checkout, commit, push, or merge was performed. The worktree stayed on `cursor/media-normalize-004-adversarial-corpus-a0e4`
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 490 --json title,body` matches the assignment. Title: `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`. The body adds a test-only adversarial corpus so hostile PNG, JPEG, and WebP inputs, foreign formats, polyglots, active-content metadata, truncation, and seeded mutations pin closed `MediaNormalizationRejectReason` values. It says the slice does not change the engine, preflight, broker, Spring factory, HTTP, secrets, deploy, tag, or ADR, and does not close `MEDIA-NORMALIZE-004`, `003B-4C`, or TASK-005. The GitHub test-plan box for hosted Verify and the box for the two reviews stay `[ ]`.

`AGENTS.md` keeps the single-tenant baseline and the dual-review close-out rule. On this head, `plan.md` still has `[ ]` for TASK-005 (line 19) and for `MEDIA-NORMALIZE-004` (line 96). `tasks.json` TASK-005 stays `"status": "pending"`. AC-1 is `Corrupt, polyglot, animated and oversized inputs are rejected`. The plan still says TASK-005 closes only after the four normalize sub-cuts, and that none of them enable HTTP. `git diff origin/master...HEAD` of `plan.md` and `tasks.json` is empty.

WIP `progress.md` and `meta.md` record `MediaAdversarialCorpusTest` as a candidate only and say `MEDIA-NORMALIZE-004` stays `[ ]` until exact-head CI, two independent reviews, and the real-Linux `003B-4C` harness. STATUS adds an `En implementación` candidate banner with the same open gates and says there is no media HTTP. Those three edits do not check a box.

The engine (`MediaNormalizationEngine.normalize`) rejects a size or SHA-256 mismatch as `CORRUPT_CONTAINER` before `MediaContainerPreflight.inspect`, then returns that preflight reason unchanged. The class the media-worker module compiles is the worker-local copy at `backend/media-worker/src/main/kotlin/com/storecore/catalog/infrastructure/media/MediaContainerPreflight.kt` (the file Maven warned on during this run), not only the backend copy the assignment named. The worker copy is what this corpus calls. Limits used by `MediaNormalizationLimits.standard()` in that module are min side 320, max side 6000, max pixels 16_000_000, max metadata 1 MiB, max container segments 1024.

## Hosted Verify and focused validations

Commands run, and results:

- `git rev-parse HEAD` → `0c33f939227cf9e4151a27da53e0f0e7c627ae21` on `cursor/media-normalize-004-adversarial-corpus-a0e4`
- `git rev-parse origin/master` → `966da1270298443851b49da48adba72ef8b94cde`
- `git merge-base origin/master HEAD` → `3a808637983ee21df30c3d727bcc2a7c7e81a67e`
- `git rev-parse HEAD^` → `3a808637983ee21df30c3d727bcc2a7c7e81a67e`
- `gh pr view 490 --json title,body,headRefOid,baseRefOid,changedFiles,additions,deletions` → title as assigned, head `0c33f939227cf9e4151a27da53e0f0e7c627ae21`, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, 6 files, 614 additions, 0 deletions. The body contains `MEDIA-NORMALIZE-004` and an unchecked hosted-Verify box
- `git diff --stat`, `--numstat`, `--name-status`, and the full `git diff origin/master...HEAD` were read (docs hunks plus `MediaAdversarialCorpusTest.kt`, 407 lines). The #489 architecture receipt is 85 lines and the security receipt is 83 lines; both were read in full on this worktree
- `git diff --check origin/master...HEAD` exited 0, no output
- `git diff --stat` of `plan.md` and `tasks.json` on that range is empty. `git grep` on HEAD still shows `[ ] TASK-005`, `[ ] MEDIA-NORMALIZE-004`, and TASK-005 `"status": "pending"`
- `git rev-parse befb8281968fab166dfabac1897b079c62284cf4` resolves. `git cat-file -e befb8281:sdd/reviews/20261130-sol-pr489-architecture.md` fails: the path is not in that tree. Same for the base `3a808637` and for `origin/master`. `git log --all` for that path shows only `0c33f939`. Blob ids on HEAD: architecture `3cbfce39fbbaaf3943ed44f4598718efb0699c39`, security `4adaf36f3b4219bec068d8c7d600187a9a2e5be2`. There is no second in-repo blob to diff. The files are pure additions in this one commit. Both still open with `VERDICT: APPROVED`, name head `befb8281968fab166dfabac1897b079c62284cf4`, and do not mention PR #490 or this corpus
- `/tmp/apache-maven-3.9.9/bin/mvn -B test -Dtest=MediaAdversarialCorpusTest` in `/workspace/backend/media-worker` → BUILD SUCCESS. `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0`, elapsed 3.599 s, total Maven time 18.327 s, finished 2026-11-30T20:26:24Z. This review did not run `mvn verify` and does not adopt the progress claim of 114 tests plus the packaged IT
- `gh run view 46499165849 --json conclusion,headSha,status,event,name,url,jobs` → conclusion `success`, status `completed`, event `pull_request`, name Verify, headSha `0c33f939227cf9e4151a27da53e0f0e7c627ae21`, and the seven job ids above, each `conclusion` `success`

## Review

Scope is test-only plus candidate docs and the two carried #489 receipts. Production engine, both preflight copies, broker, factory, HTTP, and ADR are outside the diff.

AC-1 categories are present and, except the padding case below, the expected reasons match the worker-local preflight and the engine:

- Corrupt: bad PNG CRC, missing IEND, truncated chunk, IHDR size/order/duplicates, unknown critical and non-alphabetic types, IDAT resumed after another chunk, illegal bit depth and interlace, grayscale PLTE, garbage IDAT framing, JPEG SOI-only, missing EOI, segment length under 2 and overrunning the file, 12-bit and non-baseline SOF, duplicate SOF, restart and second SOI, marker outside the length table, WebP RIFF size too large or `2^32-1`, bad VP8L signature, short VP8L header, RIFF header only, unknown chunk, reserved VP8X flag, canvas mismatch, ICC declared but absent, two image chunks. These are `CORRUPT_CONTAINER` on the worker copy.
- Polyglot: PNG+ZIP, two concatenated PNGs, JPEG+ZIP, JPEG+HTML, WebP+ZIP, and a short RIFF size are `TRAILING_DATA`, which is the worker return when bytes remain after IEND, after JPEG EOI, or when `riffSize + 8` is less than the file.
- Animated: PNG `acTL` / `fcTL` / `fdAT`, JPEG APP2 `MPF\u0000`, WebP VP8X flag `0x02`, `ANIM`, and `ANMF` are `ANIMATED_MEDIA`. GIF89a is rejected as `UNSUPPORTED_FORMAT` before any animation parse, which still rejects the input.
- Oversized: IHDR `2^32-1` and `Int.MAX_VALUE`, JPEG SOF 65535 and 0, and WebP VP8L 16383 are `INVALID_DIMENSIONS` (sides outside 320..6000, or a PNG dimension above `Int.MAX_VALUE`). 5000×5000 PNG, JPEG, and WebP are inside the side cap and over 16_000_000 pixels, so `PIXEL_LIMIT_EXCEEDED`. PNG tEXt and JPEG APP segments over 1 MiB, and 1100 extra ancillary chunks or COM segments past the 1024 segment cap, are `METADATA_LIMIT_EXCEEDED` on the PNG and JPEG paths.
- Foreign GIF, BMP, TIFF, SVG, HTML, PDF, ZIP, ELF, and RIFF/WAVE are `UNSUPPORTED_FORMAT`. A cut PNG signature is `UNSUPPORTED_FORMAT` because it does not match the 8-byte signature. JPEG SOI plus `0x00` is `CORRUPT_CONTAINER`.
- Active content: `<script>alert(1)</script>` in PNG `tEXt` and JPEG COM (`0xFE`) must normalize and must be absent from the ISO-8859-1 output. That test passed in the 78.
- Truncation: stride 211 plus the last 64 proper prefixes of the three goldens must reject. The test does not pin the reason. The PR body describes that sample. `progress.md` says any proper prefix is rejected, which is stronger than the sample.
- Seeded mutations: `java.util.Random(0x5eed_0004L)`, 120 rounds per golden, 360 total, one to four byte flips. Two `normalize` calls on the same bytes must describe the same result. Rejected stays rejected. Accepted must be within `maxOutputBytes` and must re-pass `MediaContainerPreflight.inspect` with the same format and dimensions. `Unknown` and `Unavailable` fail the test. That pins in-process determinism for this seed. The size-mismatch case is the one that distinguishes an early `CORRUPT_CONTAINER` from a later `TRAILING_DATA`. A same-size digest flip of a valid PNG is `CORRUPT_CONTAINER` either before parse or as a CRC failure, so that assertion does not by itself prove the digest check runs first. The engine source does check digest and size before `inspect`.
- A zero-byte `MediaByteSize.fromWire(0L)` is null (`strictPositiveLong`), so `MediaWorkerRequest.create` returns null. The test pins that.

The carried #489 receipts are not edited inside this range. They are the first git blobs of those paths, they still review `befb8281968fab166dfabac1897b079c62284cf4`, and this commit does not rewrite their verdicts. There is no earlier commit of those paths to compare, including on `befb828` itself.

STATUS, progress, and meta leave `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 open. They do not check `plan.md` or `tasks.json`. STATUS still says hosted exact-head evidence and the two reviews are pending. Verify `46499165849` is already 7/7 on this head. That sentence is stale in the conservative direction. It does not claim the gate is closed.

## Findings

P0: none.

P1: none.

P2: none.

P3: The case named `odd chunk with non-zero padding` does not build an odd WebP chunk with a non-zero pad, so it does not pin the worker preflight check it names. `Webp.vp8lHeader` is 5 bytes. The case passes `vp8lHeader(320, 320) + byteArrayOf(0)` into `Webp.chunk(..., padding = 0x41)`. `chunk` appends `padding` only when `payload.size % 2 == 1` and writes `payload.size` as the chunk length (`MediaAdversarialCorpusTest.kt` `chunk`, and the case in `webpCorpus`). Length 6 is even, the `0x41` byte is not in the file, and the worker check `(length and 1) != 0L && pad byte != 0` (`backend/media-worker/.../MediaContainerPreflight.kt` line 148) does not run. The engine still returns `CORRUPT_CONTAINER` because that VP8L payload is only a header, which is why Surefire reports 78/78. `progress.md` says this corpus pins non-zero WebP padding. Pass the 5-byte header alone with `padding = 0x41` and keep `CORRUPT_CONTAINER`.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are unchanged. No media HTTP, factory change, secret, deploy, or tag.
- The backend preflight at `backend/src/main/kotlin/.../MediaContainerPreflight.kt` is a longer sibling. This corpus compiles the worker-local copy. One known drift, not introduced here: a WebP segment-count overflow returns `METADATA_LIMIT_EXCEEDED` in the backend copy and `CORRUPT_CONTAINER` in the worker copy (worker line 144). This corpus has no WebP segment flood.
- PNG+HTML and WebP+HTML are not separate cases. PNG trailing is pinned with ZIP and a second PNG. WebP trailing is pinned with ZIP and a short RIFF size. JPEG trailing is pinned with ZIP and HTML.
- Truncation is a stride-211 sample plus the last 64 lengths, not every proper prefix. The PR body says that. `progress.md` says any proper prefix is rejected.
- The same-size digest mismatch shares `CORRUPT_CONTAINER` with a CRC failure. The different-size case is the one that would have been `TRAILING_DATA` if parse ran first.
- Accepted-output re-preflight uses `MediaNormalizationLimits.standard()` (10 MiB input cap). The engine's output check uses `forOutputPreflight()` (input cap replaced by the 20 MiB output cap). These goldens are small.
- STATUS and the PR test plan still say hosted Verify and the two reviews are pending. This receipt records Verify `46499165849` as 7/7 and does not close the gate.
- The #489 receipts have no second blob in this repo. They are unchanged across the single commit of this range. This file is not a GitHub approval.
- This review did not re-run `mvn -B verify`.

## Conclusion

CHANGES_REQUIRED for exact head `0c33f939227cf9e4151a27da53e0f0e7c627ae21` over merge-base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`. Verify `46499165849` is 7/7 on that head. `mvn -B test -Dtest=MediaAdversarialCorpusTest` is 78/78. The range is test-only plus candidate STATUS, progress, and meta, plus the two #489 receipts as pure additions. `plan.md` and `tasks.json` stay unchecked and `pending`. The corpus pins corrupt, polyglot, animated, and oversized inputs to the worker engine's closed reasons, with one P3: the non-zero WebP padding case never creates an odd chunk, so that named check is not pinned. No P0–P2.
