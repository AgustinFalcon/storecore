VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast
- effort: medium
- lane: security
- independent of the architecture lane for this head. No in-progress architecture receipt for `83c5a1a9` was read. The superseded security receipt in this diff (`sdd/reviews/20261130-sol-pr501-security-a9aaae36-superseded.md`) was read as history of head `a9aaae36`; it opens `VERDICT: CHANGES_REQUIRED` and is not a review of this head
- PR: #501, `docs(media): plan TASK-005 broker slices A/B/C and persist PR #499 receipts`
- URL: https://github.com/AgustinFalcon/storecore/pull/501
- branch: `cursor/media-task005-slices-plan-a0e4`
- base branch: `master`
- base SHA: `cd03d5df4ab297329233eb55d35610dacc1a0290`. After `git fetch origin master cursor/media-task005-slices-plan-a0e4`, `git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4` is that SHA. `git rev-parse origin/master` is `fbc39e7d848ad2fb910c4af73f4f0049cdeae9b9` (master moved after the PR base). GitHub records the same PR base SHA. The three-dot diff is from the merge-base, not from the moved tip
- head SHA: `83c5a1a9f10f45af51162940480b8f5e5a0783c1` (`git rev-parse origin/cursor/media-task005-slices-plan-a0e4`; GitHub `head.sha`). Matches the assigned head
- exact diff range: `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` = `cd03d5df4ab297329233eb55d35610dacc1a0290...83c5a1a9f10f45af51162940480b8f5e5a0783c1`. Six commits: `a9aaae36`, `4e04806a`, `2eb7c5f2`, `d95b4148`, `883c35a6`, `83c5a1a9`
- diff stat: 11 files changed, 748 insertions(+), 83 deletions(-)
- name-status: `M` `sdd/STATUS.md`, both canonical #499 receipts, `plan.md`, `progress.md`, `meta.md`; `A` `task-005-slices-abc.md`, both `...-15afa581-superseded.md` receipts, and both `...-a9aaae36-superseded.md` receipts. Every path is under `sdd/`. No `src`, test, broker, factory, pom, workflow, ADR, or `tasks.json` path
- `git diff --check origin/master...origin/cursor/media-task005-slices-plan-a0e4` exited 0 with no output
- hosted Verify run `46556357337` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, branch `cursor/media-task005-slices-plan-a0e4`, on exact head `83c5a1a9f10f45af51162940480b8f5e5a0783c1`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142332319070`
  - productive-routes-real-e2e `142332427085`
  - media-broker-pid1 `142332427165`
  - frontend `142332427180`
  - backend `142332427201`
  - unified-access-real-e2e `142332427251`
  - media-broker `142332427295`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46556357337
- no checkout, commit, push, or merge was performed for this review. Refs were read with `git rev-parse` / `git show` / `git diff`. This file is untracked and was not staged
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7

## PR intent and SDD why

GitHub PR #501 title and body match the assignment. The body adds `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` for three broker slices and persists the approving #499 receipts of head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, keeping the `CHANGES_REQUIRED` receipts of `15afa581` as `...-15afa581-superseded.md`. It says those old receipts do not count as approval. Under `reviews_as_go`, approval of this docs-only plan (hosted Verify 7/7 and two real reviews `APPROVED` with no P0–P3 on the exact head) counts as the GO to implement A, then B, then C, one PR per slice from fresh master. The body says no checkbox, `tasks.json`, code, HTTP, secret, deploy, tag, publish, Cloudinary, or `Ready` wiring, and that `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. The GitHub test-plan boxes stay `[ ]`.

`AGENTS.md` forbids deploy, secrets, tags, and publish. `.cursor/rules/pr-dual-sol-review.mdc` requires two independent reviews, recorded SHAs, and forbids calling CI green when jobs did not run. `sdd/STATUS.md` and `meta.md` on this head say the plan is documentation, that approval is a GO only for the three slices, and that there is still no live GO for Cloudinary, credentials, HTTP upload, deploy, or external homologation. The WIP does not move to `sdd/features/`.

ADR-001 lines 150–225 (`sdd/wip/20261116-catalog-media-upload-and-variant-gallery/2-technical/adr/ADR-001-isolated-image-normalizer.md`, unchanged in this range) are the security contract: root-owned socket that is not world-accessible, `SO_PEERCRED` against the backend UID/GID in a root-owned config, reject the worker UID, durable principal plus boot-id plus monotonic revision with compare-and-set, no client commands/paths/unit names/properties, unknown opcode/state before effects, claim only of terminal artifacts whose owner/mode/size/digest were attested, lost ACK closes admission, and absence/unknown/laxer/unreadable attestation values produce `Unavailable`.

## Hosted Verify and focused validations

Commands and results:

- `git fetch origin cursor/media-task005-slices-plan-a0e4` then `git fetch origin master`. `git rev-parse origin/cursor/media-task005-slices-plan-a0e4` → `83c5a1a9f10f45af51162940480b8f5e5a0783c1`. `git merge-base` → `cd03d5df4ab297329233eb55d35610dacc1a0290`. `git rev-parse origin/master` → `fbc39e7d848ad2fb910c4af73f4f0049cdeae9b9`
- GitHub pull `501` is open, base `master` / `cd03d5df4ab297329233eb55d35610dacc1a0290`, head `cursor/media-task005-slices-plan-a0e4` / `83c5a1a9f10f45af51162940480b8f5e5a0783c1`, 11 files, 748 additions, 83 deletions
- the full `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` was read, including `task-005-slices-abc.md` via `git show` of that blob (238 lines)
- `git diff --check` on that range exited 0
- `tasks.json` is not in the name-status. `git rev-parse` of `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/tasks.json` on `origin/master` and on the PR head is the same blob `217a914bf9d1a6c97e54c87b502921ce17884273`. On the head, TASK-005 is `"status": "pending"`. `plan.md`'s only hunk is the pointer line `Plan de slices A/B/C del broker: task-005-slices-abc.md`. On the head, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). No added line flips a gate checkbox to `[x]`
- superseded #499 blobs are identical to the canonical files on `origin/master`:
  - architecture `796581bb080c15351c3f0620056b3ad5f3d86424`
  - security `9719bb2eb447eeeea750dce3e179e7201b454c7a`
  - both open `VERDICT: CHANGES_REQUIRED` and name head `15afa58102d15e97d45995ada06a38f060fa340d`
- the approving #499 receipts on this head open `VERDICT: APPROVED` and name head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` and Verify `46526675944`. The `a9aaae36` receipts open `VERDICT: CHANGES_REQUIRED` and name that older head. progress says they do not count as approval
- added lines were scanned for token, password, secret, api key, and credential material. Matches are the words "secret" / "secretos" / "Cloudinary" in prose that says those stay closed, plus public `https://github.com/AgustinFalcon/storecore/...` URLs inside persisted receipts. No credential, token, or deployment hostname was added
- code read on this head, outside the diff: `backend/media-broker/src/protocol.rs`, `transport.rs`, `ready.rs`, `journal.rs`, `state.rs`, `store.rs`, `lib.rs`, `Cargo.toml`; `backend/src/main/kotlin/com/storecore/catalog/infrastructure/media/worker/MediaBrokerArtifactProof.kt`, `BrokeredMediaByteNormalizer.kt`, `ProcessMediaBrokerClient.kt`; `.github/workflows/verify.yml` `media-broker` and `media-broker-pid1` jobs; ADR-001 lines 150–225. `Cargo.toml` has no `[[bin]]`. `lib.rs` exposes the broker as a library. `protocol.rs` is a fixed 72-byte request (operation, job id, revision, digest, size) with no path or command field. `BrokerOperation::from_wire` maps unknown opcodes to `Unknown` and `decode` rejects them. `transport.rs` `receive_request` compares `SO_PEERCRED` UID and GID to `ExpectedPeer` before reading the frame. `ready.rs` `from_effective` returns `Ready` only for a 100% CPU quota and a `RestrictAddressFamilies` deny of `AF_INET`/`AF_INET6`; other cases return `Unavailable`. `state.rs` `JobState::allows` rejects `Terminal -> Terminal` and any same-state edge. `store.rs` `transition` rejects a principal or boot-id mismatch and latches admission on `Quarantined` and on `InvalidTransition`. `journal.rs` job records are version 1, `bytes[7] == 0` and `bytes[92..96]` zero or `InvalidReservedBytes`, and the gate `admission.blocked` uses that same `VERSION` constant with reason bytes 1–3. `MediaBrokerArtifactProof` `REGULAR_FILE_MODE` is `292` (`0444`); `create` returns null unless `ownerUid == 0` and `mode == 292`, and also rejects `UNKNOWN`/`WEBP` and missing dimensions

`.github/workflows/verify.yml` runs `cargo +1.100.0 test --locked --all-targets` in the `media-broker` job with no `sudo`. Ignored tests are skipped. The `media-broker-pid1` job is the one that uses `sudo` and `--ignored` with the `pid1_` filter. The job log for `142332427295` uses `/home/runner/work/storecore`, so that `cargo test` is the runner user, not a root PID 1 harness. `dbus.rs` marks the PID 1 tests `#[ignore = "requires root, systemd PID 1, ..."]`.

This review did not run Maven or `cargo`.

## Review

The range is documentation only. It does not change the engine, broker, factory, HTTP surface, workflows, or ADR. STATUS, progress, and meta name the #499 merge and the plan, and they say the slices do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7, and do not enable HTTP, secrets, deploy, Cloudinary, or `Ready`. The `reviews_as_go` sentence is conditional on Verify 7/7 and two approving reviews of this plan. The PR test-plan boxes are still unchecked.

What the plan pins, against the code and ADR-001:

- Slice A is a closed `EffectiveAttestation` (`Attested | Unavailable | Unknown`). The matrix includes UID/GID, `NoNewPrivileges`, namespaces (`PrivateNetwork`, `PrivateTmp`, `PrivateDevices`), `RestrictAddressFamilies` with the same closed reading as `ready.rs`, `KillMode`, swap, `memory.max`, `memory.oom.group`, `pids.max`, CPU, RLIMIT, and the runtime digest. Absence, an unknown dependency value, a laxer value, an ambiguous parse, and an unreadable file produce `Unavailable`. RED covers a missing property and missing or laxer socket-family and namespace cases. The plan says `Attested` does not cover mount/quota or terminal state, is not `ReadyAttestation::Ready`, and is not wired: `ready.rs`, the factory, and the capability stay unchanged. That keeps today's `from_effective` rule intact and does not let this type stand in for `Ready`.
- Slice B does not add a `JobState`. `Terminal -> Terminal` stays illegal in `allows`. Claim/ACK durability is a new `OutputPhase` on the journal byte that `decode` currently requires to be zero, with job records moving to version 2 while `admission.blocked` stays version 1 and `read_gate` still accepts it. `AckLost` is a new reason byte inside that gate version, not `ReconciliationMismatch`. A v1 record loads as `None`. An unknown phase or a leftover reserved byte latches as `InvalidReservedBytes`. Phases advance only through `advance_output_phase`, which keeps `Terminal`, the principal, and the boot-id and increments the revision, using the existing fsync/rename/dir-fsync pattern and no side file. Client errors (`OutputRejected`: not `Terminal`, replay, claim after ACK, ACK without claim, wrong revision, boot-id, or principal) do not call `transition` or `block_durably`. An internal CAS skip or a record with a bad phase returns `InvalidTransition` and closes admission the way `store.rs` already does. A distinct boot-id is rejected the same way as a stale revision.
- Slice B binds the bytes to one descriptor. Paths come from the job, not the client, and are opened with `openat` from a directory the broker already holds. One `O_NOFOLLOW` open per file, then `fstat` and the digest of that fd. Symlink, directory, device, fifo, socket, any non-regular file, and `nlink != 1` are rejected on `output.bin` and `result.bin`. The request's single size/digest pair applies only to `output.bin`. `result.bin` is checked as a regular `nlink == 1` file with the worker owner and mode bits, and is not compared to that pair and is not the delivered artifact. The expected owner of those worker files is the worker UID already bound to the job, not root and not a client-supplied UID. The worker mode check is "no group/other write and no setuid/setgid/sticky", which matches a file the worker created; the slice does not pretend that file is `0444`. RED includes another inode, symlink, hardlink, non-regular, other owner, group/other write, setuid, truncation, a different digest, quarantine plus a durable admission latch that survives reopen, and a directory-entry swap after the first `fstat` and before the read (the digest must be the pre-swap bytes). A swap of the source after the digest and before the copy, and a swap of the destination path before the remeasure, are also RED.
- The copy is a separate inode: bytes from the verified source fd, destination `O_CREAT|O_EXCL|O_NOFOLLOW` via `openat`, mode `0444`, then `fstat` and a second read of that destination fd, not a new path lookup. Size and digest must match the source fd. A short copy or a metadata change returns no proof. Order is verify, copy, remeasure, persist `Claimed`, then return the proof. A persist failure returns no proof, latches `JournalFailure`, and keeps the copy. Any discrepancy calls `quarantine_and_latch`. A lost ACK retains the job and latches `DurableBlockReason::AckLost`, restored by `open` plus `finish_reconciliation`. No path deletes evidence without an ACK. Cleanup, unmount, PID 1, real D-Bus, TTL, and Kotlin wiring are out of the slice.
- Slice C requires the config file and every parent to be opened `O_NOFOLLOW` / `openat`, regular or directory, root-owned, and with no group or other permission bit, the same family as `Journal::open` (`st_mode & 0o077`). The socket directory meets that rule before bind. The socket is created under a restrictive umask and checked after bind with `fstatat` that does not follow symlinks: socket, root owner, mode `0600`, or the daemon does not start. A later `chmod` or path replacement does not relax authentication: every connection uses `SO_PEERCRED` against the config, which is what `receive_request` already does before reading the frame. The worker UID is rejected, including when the config names it as the backend. An unknown opcode or frame has no effects. The client helper, the install unit, the production runtime adapter, and `Ready` are out of the slice.
- The shared gate keeps `plan.md` / `tasks.json` unchecked and keeps `Ready`, the Spring factory, and the capability closed. HTTP, Cloudinary, secrets, deploy, tag, publish, TASK-006 through TASK-015, and the open gates stay outside the plan.

Round-4 copy contract, checked against the unprivileged `media-broker` job and `MediaBrokerArtifactProof`:

The plan's port returns `StoredCopy { owner, mode, size, digest }`. The privileged adapter, named as 4B-4/4C, fills that struct with `fstat` of the destination fd, and the handler requires owner 0 and mode `0444`. The slice B `cargo test` fake is specified separately: it creates a real mode-`0444` file, must not `fchown`, and reports owner 0 as the contract value. The handler still compares mode, size, digest, and regularity to a real measurement of the destination fd. The plan says the owner in that test proof comes from the fake contract and not from that `fstat`, and that a fake reporting another owner, mode, size, or digest is rejected and quarantines the job. Real owner `fstat` is explicitly outside slice B.

That does not treat an unverified owner as proven in production. The runner user cannot create a uid-0 inode, so requiring the slice B test to `fstat` owner 0 would either fail closed on every honest run or push the test into `fchown`/sudo, which the `media-broker` job does not have. The plan does not paper over that by calling the fake's owner an `fstat` result. The production filler is the privileged adapter, and the consumers that would trust a root owner are closed in this GO: slice B excludes Kotlin wiring, slice C excludes the production runtime adapter, and the common gate leaves the factory, the capability, and `Ready` closed. `BrokeredMediaByteNormalizer` accepts `ARTIFACT_READY` only after `MediaBrokerArtifactProof.decode`, which rejects a non-zero owner, a mode other than `0444`, and a proof without JPEG/PNG dimensions. Those extra proof fields and the final copy location are deferred to 4B-4. A slice B/C implementation that returned the fake's owner 0 on a daemon claim path would be outside this plan, not allowed by it.

The earlier P3s on head `a9aaae36` (socket family and namespaces missing from slice A, path-based claim verification, boot-id and admission latch missing from slice B) are closed in this text. Later rounds' constraints (durable phase without a new `JobState`, gate version kept at 1, `OutputRejected` distinct from a latching error, size/digest scoped to `output.bin`, descriptor-bound copy, no group permission bits on the config) are present in the same plan.

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. `tasks.json` is byte-identical to `origin/master`. `plan.md` gains one pointer line and no checkbox change. No media HTTP, factory change, `Ready` wiring, Cloudinary GO, secret, deploy, tag, or publish.
- Slice B's unprivileged proof reports owner 0 from the fake contract. The kernel owner of that test file is the runner uid. The plan defers the privileged `fstat` of the copy owner to 4B-4/4C and does not wire the proof to `MediaBrokerArtifactProof`. That split is the residual, and it is named in the plan. It is not a production attestation.
- Mount/quota and terminal-state attestation stay outside slice A. `Attested` is not `ReadyAttestation::Ready` and is not wired. `003B-4C` stays open.
- `journal.rs` still has one `VERSION` constant shared by job records and `admission.blocked`. The plan requires the job record to become version 2 and the gate to stay version 1, with a RED case that every existing gate reason still closes admission. Implementers have to split that constant. Old readers that see `AckLost` fail closed (`InvalidBlockReason`), which does not reopen admission.
- Claim increments the revision through `advance_output_phase`. `BrokeredMediaByteNormalizer.identityMatches` compares the response revision to the request revision and fails closed on a mismatch. Kotlin is out of these slices, so that client is not updated here.
- The approving #499 receipts describe the #499 head `653c69d8`, not `83c5a1a9`. The `a9aaae36` receipts are `CHANGES_REQUIRED` and are preserved as superseded files.
- This review did not run `mvn` or `cargo`. Verify `46556357337` was read from the Actions job list, not re-executed locally. `origin/master` has moved to `fbc39e7d`; this PR's merge-base remains `cd03d5df`.

## Conclusion

APPROVED for exact head `83c5a1a9f10f45af51162940480b8f5e5a0783c1` over merge-base `cd03d5df4ab297329233eb55d35610dacc1a0290`. Verify `46556357337` is 7/7 on that head. `git diff --check` is clean. The range is eleven documentation files. No secret, token, or hostname was added. No gate is closed, `tasks.json` is untouched, and `plan.md` only gains a pointer. The plan keeps `Attested` distinct from `Ready`, binds claim and copy to one descriptor, latches admission on integrity failure and on `AckLost`, and authenticates the daemon with root-owned config plus `SO_PEERCRED`. The round-4 copy port does not treat the unprivileged fake's owner 0 as a production `fstat`. No P0–P3. This review does not by itself close any media gate and does not authorize HTTP, secrets, deploy, or `Ready`.
