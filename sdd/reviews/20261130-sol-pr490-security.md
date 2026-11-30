VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: security
- independent of the architecture lane for this head. The committed `sdd/reviews/20261130-sol-pr490-architecture.md` was read only because it is inside the three-dot diff. It reviews superseded head `0c33f939227cf9e4151a27da53e0f0e7c627ae21` and was not treated as a review of `416e7b2a`. No parallel in-progress receipt was read.
- PR: #490, `test(media): add MEDIA-NORMALIZE-004 adversarial corpus for the worker engine`
- URL: https://github.com/AgustinFalcon/storecore/pull/490
- branch: `cursor/media-normalize-004-adversarial-corpus-a0e4`
- base branch: `master`
- base SHA: `3a808637983ee21df30c3d727bcc2a7c7e81a67e` (`gh pr view 490` `baseRefOid`; `git merge-base origin/master HEAD`)
- head SHA: `416e7b2a57cc8d310901017defbc01d4015ed11c` (`git rev-parse HEAD`; `gh pr view 490` `headRefOid`)
- exact range: `3a808637983ee21df30c3d727bcc2a7c7e81a67e...416e7b2a57cc8d310901017defbc01d4015ed11c`
- `git rev-parse origin/master` is `25c8438c0314a3732766a6bc912fc6467d4ac12f`, past the PR base. The merge-base of that tip and HEAD is still `3a808637983ee21df30c3d727bcc2a7c7e81a67e`. The review range is the three-dot diff against the PR base, not against the moved tip.
- commits on the range: `0c33f939` (corpus), `872f3a78` (odd-length WebP pad), `e0a869b9` (keep the count at 78), `416e7b2a` (sampled truncation wording)
- diff stat: 7 files changed, 710 insertions(+), 0 deletions(-)
- numstat: `MediaAdversarialCorpusTest.kt` 407/0, `sdd/STATUS.md` 13/0, `sdd/reviews/20261130-sol-pr489-architecture.md` 85/0, `sdd/reviews/20261130-sol-pr489-security.md` 83/0, `sdd/reviews/20261130-sol-pr490-architecture.md` 94/0, `4-implementation/progress.md` 23/0, `meta.md` 5/0
- name-status: `A` the corpus test, `A` both #489 receipts, `A` the #490 architecture receipt for `0c33f939`, `M` STATUS, progress, and meta. No `src/main`, broker, factory, HTTP, ADR, pom, workflow, or secret path
- `git diff --check 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD` exited 0 with no output
- hosted Verify run `46512910436` is `success` / `completed`, event `pull_request`, workflow Verify, on exact head `416e7b2a57cc8d310901017defbc01d4015ed11c`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142180712963`
  - frontend `142180837503`
  - media-broker-pid1 `142180837505`
  - backend `142180837531`
  - media-broker `142180837546`
  - unified-access-real-e2e `142180837610`
  - productive-routes-real-e2e `142180837634`
- no checkout, commit, push, or merge was performed. The worktree stayed on `cursor/media-normalize-004-adversarial-corpus-a0e4`
- this review is not a GitHub approval and does not merge, retarget, or close `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, or issue #7

## PR intent and SDD why

`gh pr view 490 --json title,body,baseRefOid,headRefOid` matches the assignment. The body adds a test-only adversarial corpus so hostile PNG, JPEG, and WebP inputs, foreign formats, polyglots, active-content metadata, a sampled truncation sweep, and seeded mutations pin closed `MediaNormalizationRejectReason` values. It says the slice does not change the engine, preflight, broker, Spring factory, HTTP, secrets, deploy, tag, or ADR, and does not close `MEDIA-NORMALIZE-004`, `003B-4C`, or TASK-005. The GitHub test-plan boxes for hosted Verify and the two reviews stay `[ ]`. The body says this PR will conflict textually with the #489 closeout in `progress.md` / `meta.md`.

`AGENTS.md` keeps the single-tenant baseline and the dual-review close-out rule. On this head, `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/plan.md` still has `[ ]` for TASK-005 (line 19), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). `3-tasks/tasks.json` still has TASK-005 `"status": "pending"`. `git diff` of `plan.md` and `tasks.json` on this range is empty. The plan still says TASK-005 closes only after the four normalize sub-cuts, and that none of them enable HTTP.

The range also adds the two PR #489 receipts (`VERDICT: APPROVED`) reviewing head `befb8281968fab166dfabac1897b079c62284cf4`. They are pure additions. They do not mention this corpus, and they do not check off `003B-4C` or TASK-005.

## Hosted Verify and focused validations

Commands actually run, and their results:

- `git rev-parse HEAD` → `416e7b2a57cc8d310901017defbc01d4015ed11c` on `cursor/media-normalize-004-adversarial-corpus-a0e4`. `git status --short` was empty before this receipt.
- `gh pr view 490 --json title,body,baseRefOid,headRefOid,baseRefName,headRefName` → title as assigned, base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`, head `416e7b2a57cc8d310901017defbc01d4015ed11c`
- `git merge-base origin/master HEAD` → `3a808637983ee21df30c3d727bcc2a7c7e81a67e`. `git rev-parse origin/master` → `25c8438c0314a3732766a6bc912fc6467d4ac12f`
- `git diff --stat`, `--numstat`, `--name-status`, and the full `git diff 3a808637983ee21df30c3d727bcc2a7c7e81a67e...HEAD` were read (710 insertions, the corpus plus the docs and the three receipts)
- `git diff --check` on that range exited 0, no output
- `git diff --stat` of `plan.md` and `tasks.json` on that range is empty. `git log --oneline` of the range is the four commits above
- `/tmp/apache-maven-3.9.9/bin/mvn -B test -Dtest=MediaAdversarialCorpusTest` in `/workspace/backend/media-worker` → BUILD SUCCESS. `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0`, elapsed 3.552 s, total Maven time 16.797 s, finished 2026-11-30T21:40:15Z. This review did not run `mvn verify` and does not adopt the progress claim of 114 tests plus the packaged IT
- `gh run view 46512910436 --json conclusion,headSha,status,event,name,jobs` → conclusion `success`, status `completed`, event `pull_request`, name Verify, headSha `416e7b2a57cc8d310901017defbc01d4015ed11c`, seven jobs all `success` / `completed`. `gh run view 46512910436 --json jobs --jq '.jobs[] | {databaseId,name,conclusion,status}'` returned the seven database ids listed above

## Review

Scope is test-only plus candidate docs, the two carried #489 receipts, and the prior #490 architecture receipt for head `0c33f939`. Production engine, both preflight copies, broker, factory, HTTP, workflow, and ADR are outside the diff. Nothing in the diff can accept a container the engine currently rejects, and nothing activates a provider, a secret, or a route.

### Prior P2, odd WebP padding

Fixed. `Webp.vp8lHeader` returns a 5-byte array (`0x2f` plus a little-endian 32-bit dimension word). The case `odd chunk with non-zero padding` passes that array alone to `Webp.chunk("VP8L", ..., padding = 0x41)`. `chunk` appends the pad only when `payload.size % 2 == 1`, and it writes `payload.size` (5) as the chunk length. The produced chunk is therefore length 5, odd, with a following pad byte `0x41`. `Webp.riff` sets the RIFF size to `4 + chunks.size`, which matches the file, so the RIFF-size check does not fire.

The worker preflight that this module compiles (`backend/media-worker/src/main/kotlin/com/storecore/catalog/infrastructure/media/MediaContainerPreflight.kt`, `webp`, the line `if (end > bytes.size || ((length and 1) != 0L && bytes.u8(dataEnd.toInt()) != 0)) return corrupt()`) is what rejects it. `length` is a `Long` from `u32le`. For this chunk, `end` equals the file size and the pad byte at `dataEnd` is `0x41`, so the function returns `CORRUPT_CONTAINER` before the `VP8L` branch. `MediaNormalizationEngine.normalize` returns that preflight reason before decode. A zero pad on this same 5-byte header would pass that line: the header checks (`size >= 5`, signature `0x2f`, `bits ushr 29 == 0`) accept 320×320, which is inside `MediaNormalizationLimits.standard()`. The non-zero pad is the rejecting condition. Surefire 78/78 includes this case as `CORRUPT_CONTAINER`.

### Prior P3, truncation wording

Fixed in the places that describe this head. The test is named `` `sampled proper prefixes of a legal container are rejected` `` and builds `(1 until full.size step 211)` plus `(maxOf(0, full.size - 64) until full.size)`. It asserts `Rejected` and does not pin the reason. The PR body says "Every proper prefix (sampled stride plus the last 64 lengths)". `progress.md` says a sample of proper prefixes, step 211 plus the last 64 lengths. STATUS says "barrido de truncado" and does not say every prefix. `meta.md` does not mention prefixes. No added line in STATUS, progress, meta, the test, or the PR body claims an exhaustive proper-prefix sweep.

The carried architecture receipt still says `progress.md` claims any proper prefix. Its evidence identity pins head `0c33f939`, which is the wording that commit `416e7b2a` replaced. It is not a claim about this head.

### Rest of the corpus

Hostile cases assert an exact closed reason. Corrupt framing, impossible IHDR/SOF, APNG `acTL`/`fcTL`/`fdAT`, JPEG APP2 `MPF\u0000`, WebP `VP8X` flag `0x02` / `ANIM` / `ANMF`, dimension and pixel bombs, PNG/JPEG metadata and segment floods, and RIFF size lies are pinned to `CORRUPT_CONTAINER`, `ANIMATED_MEDIA`, `INVALID_DIMENSIONS`, `PIXEL_LIMIT_EXCEEDED`, `METADATA_LIMIT_EXCEEDED`, or `TRAILING_DATA` as named. Foreign GIF, BMP, TIFF, SVG, HTML, PDF, ZIP, ELF, and RIFF/WAVE are `UNSUPPORTED_FORMAT`. Active `<script>alert(1)</script>` in PNG `tEXt` and JPEG COM must be absent from the ISO-8859-1 normalized bytes. Mutations use `java.util.Random(0x5eed_0004L)`, 120 rounds per golden (360), compare two `normalize` calls, and require any `Accepted` output to re-pass `MediaContainerPreflight.inspect` with the same format and dimensions. `Unknown` and any other result fail the test. A zero-byte `MediaByteSize.fromWire(0L)` makes `MediaWorkerRequest.create` return null. The different-size request is `CORRUPT_CONTAINER`; a parsed PNG with one extra byte would have been `TRAILING_DATA`, so that assertion pins the size check before parse.

`plan.md` and `tasks.json` are unchanged. STATUS, progress, and meta leave `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 open. No checkbox in the diff flips to `[x]`.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `MEDIA-NORMALIZE-004`, `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, and #7 stay open. `plan.md` and `tasks.json` are unchanged. No media HTTP, factory change, secret, deploy, tag, or workflow edit.
- STATUS, progress, and the PR test plan still say hosted exact-head CI and the two reviews are pending. Verify `46512910436` is already 7/7 on this head. That sentence is stale in the conservative direction. It does not claim the gate is closed. `003B-4C` is still required before `MEDIA-NORMALIZE-004` can close.
- The truncation sample asserts rejection only, not the closed reason. Length 0 is covered by the separate zero-byte request test, not by the stride.
- The same-size digest flip shares `CORRUPT_CONTAINER` with a later CRC or framing failure. The different-size case is the one that distinguishes the early check from `TRAILING_DATA`. The engine source, unchanged here, checks digest and size before `inspect`.
- PNG+HTML and WebP+HTML are not separate cases. PNG trailing is pinned with ZIP and a second PNG. WebP trailing is pinned with ZIP and a short RIFF size. JPEG trailing is pinned with ZIP and HTML. The PR body's "followed by ZIP or HTML" is the union of those cases, not six format×trailer pairs. The trailing decision does not depend on the trailer payload.
- There is no WebP segment or metadata flood. PNG and JPEG carry those. One known worker/backend drift, not introduced here: a WebP segment-count overflow returns `METADATA_LIMIT_EXCEEDED` in the backend preflight and `CORRUPT_CONTAINER` in the worker copy (worker line 144).
- Accepted-output re-preflight uses `MediaNormalizationLimits.standard()`. The engine's output check uses `forOutputPreflight()`. These goldens are small.
- `zipBytes()` uses `ZipOutputStream`, whose entry time is the clock. The polyglot assertions depend on the `PK` signature and on bytes after a finished container, not on that timestamp. The mutation loop is the seeded `Random`.
- The #489 receipts and the #490 architecture receipt for `0c33f939` are historical blobs in this range. This file is not a GitHub approval.
- This review did not re-run `mvn -B verify`.

## Conclusion

APPROVED for exact head `416e7b2a57cc8d310901017defbc01d4015ed11c` over merge-base `3a808637983ee21df30c3d727bcc2a7c7e81a67e`. Verify `46512910436` is 7/7 on that head. `mvn -B test -Dtest=MediaAdversarialCorpusTest` is 78/78. `git diff --check` is clean. The prior padding case now builds an odd VP8L chunk whose pad byte is `0x41`, and the worker preflight odd-pad check is what returns `CORRUPT_CONTAINER` before decode. The truncation display name, PR body, progress, and STATUS describe that stride-211 plus last-64 sample. The range does not change the engine, preflight, broker, factory, HTTP, or ADR, and it does not check off `MEDIA-NORMALIZE-004`, `003B-4C`, or TASK-005. No P0–P3.
