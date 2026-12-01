VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7
- effort: high
- lane: security
- independent of the architecture lane for this head. No architecture receipt for #512 was read. `sdd/reviews/20261201-sol-pr507-security.md` was read only as the required format example; it is an APPROVED receipt for #507 head `33100e836591facda31a271d6eec89564a615d1f`, not for this head
- PR: #512, `TASK-005 slice B: ClaimOutput/AckOutput handlers and durable output phase`
- URL: https://github.com/AgustinFalcon/storecore/pull/512
- branch: `cursor/media-task005-slice-b-claim-ack-a0e4`
- base branch: `master`
- base SHA: `2bb81ebd55476582b68c334e62a0dfa8011fcbd5`. After `git fetch origin master`, `git rev-parse origin/master` and `git merge-base origin/master HEAD` are that SHA. GitHub records the same PR base SHA
- head SHA: `d032485bee89156a2d3458e9e3245eaa2ca6564c` (`git rev-parse HEAD` in `/workspace`). Matches the assigned head and GitHub `head.sha`
- exact diff range: `git diff origin/master...HEAD` = `2bb81ebd55476582b68c334e62a0dfa8011fcbd5...d032485bee89156a2d3458e9e3245eaa2ca6564c`. Three commits: `66c7a5b73ea167dfbded9387868c4bbd6978d8d6` (RED tests; `claim`/`ack`/`reconcile_lost_ack` are stubs), `3d7368c21eb373319c384bc8956662d495b8d619` (handlers, phase CAS, journal v2), `d032485bee89156a2d3458e9e3245eaa2ca6564c` (STATUS, progress, #507 receipts)
- diff stat: 10 files changed, 2662 insertions(+), 8 deletions(-)
- name-status: `M` `backend/media-broker/src/budget.rs`, `journal.rs`, `lib.rs`, `state.rs`, `store.rs`, `sdd/STATUS.md`, `progress.md`; `A` `backend/media-broker/src/output.rs` and the two #507 receipts. No `plan.md`, `tasks.json`, `ready.rs`, factory, capability, or workflow path
- `git diff --check origin/master...HEAD` exited 0
- hosted Verify run `46586240599` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, on exact head `d032485bee89156a2d3458e9e3245eaa2ca6564c`. 7/7 jobs `success` / `completed` (re-checked after `media-broker-pid1` and `backend` left `in_progress`):
  - repository-hygiene `142432719048`
  - media-broker-pid1 `142432799162`
  - backend `142432799208`
  - media-broker `142432799234`
  - productive-routes-real-e2e `142432799239`
  - frontend `142432799278`
  - unified-access-real-e2e `142432799326`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46586240599
- no commit, push, or merge was performed for this review. This file is the only write. It was not staged
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7

## PR intent and SDD why

GitHub PR #512 title and body match the assignment. The body implements TASK-005 slice B on slice A (#507, now on master `2bb81ebd`). It adds a closed `OutputPhase { None, Claimed, Acked }` and `JobRecord::advance_output_phase` (Terminal only, exact successor, revision +1, principal and boot-id preserved). Journal job records become version 2 with the phase in the former reserved byte; v1 loads as `None`; an unknown phase or any other non-zero reserved byte is `InvalidReservedBytes`; the `admission.blocked` gate stays version 1 and gains `AckLost`. `OutputBroker::{claim, ack}` and `reconcile_lost_ack` verify `output.bin` on one `NOFOLLOW` descriptor, copy it through an injectable `CopyStore`, remeasure, persist `Claimed`, and only then return an `ArtifactProof`. Client refusals are `OutputRejected` with no admission effect. Discrepancies quarantine and latch. There is no daemon, socket, PID 1, D-Bus, TTL, or Kotlin wiring. The body states the unprivileged fake does not `fchown`, and real root-owner `fstat` of the copy is deferred to 4B-4/4C. No `plan.md` / `tasks.json` checkbox changes. The diff also carries the approving #507 receipts.

`AGENTS.md` limits the core to the explicit WIP contract and forbids deploy, secrets, tags, and publish. Slice B in `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` (unchanged in this range) is the contract: monotonic phase, authority-bound single-use claim/ACK, `openat` from an already-open directory fd, one `O_NOFOLLOW` open then `fstat` and digest on that fd, reject symlink/directory/device/fifo/socket/non-regular/`nlink != 1`, worker UID as owner (never root and never a client value), mode limited to forbidding group/other write and setuid/setgid/sticky, size and digest applied only to `output.bin` and capped, copy created `O_CREAT|O_EXCL|O_NOFOLLOW` mode `0444` owner root via a port whose API takes directory fds and names rather than full paths, remeasure on the destination fd, `Claimed` persisted before the proof, persist failure returns no proof and closes admission while retaining the copy, every discrepancy quarantines and latches, lost ACK latches durable `AckLost`, and no path deletes evidence without an ACK.

## Hosted Verify and focused validations

Commands ran from `/workspace/backend/media-broker` at head `d032485bee89156a2d3458e9e3245eaa2ca6564c`:

- `cargo +1.100.0 fmt --all -- --check` exited 0
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings` exited 0. That invocation was an incremental no-op (`Finished` in 0.05s). A second run, `cargo +1.100.0 clippy --locked --all-targets --offline -- -D warnings -W clippy::pedantic`, printed `Checking storecore-media-broker` and exited 0. The required gate is `-D warnings`; pedantic was only the re-check
- `cargo +1.100.0 test --locked --all-targets --offline` exited 0. Lib: 160 passed, 0 failed, 46 ignored. Integration: `protocol_vectors` 5 passed, `snapshot` 6 passed, `transport` 4 passed, `pid1_mmap_after_seal` 1 ignored. The 46 lib ignores and the mmap ignore remain the PID 1 harness. Hosted `media-broker-pid1` on this head later completed `success`
- RED commit `66c7a5b7` was inspected, not re-executed. `claim_observed` and `ack` return `OutputRejected(WrongOperation)` before any copy; `reconcile_lost_ack` returns `UnknownJob`. `verify_and_copy` is already present in that commit but those stubs never call it. The success-path tests therefore cannot pass on that commit. This review does not independently confirm the body's "31 of 160" count. The handler wiring, the phase CAS latch, and journal v2 phase decode land in the next commit, `3d7368c2`
- `tasks.json` blob `217a914bf9d1a6c97e54c87b502921ce17884273` and `plan.md` blob `6c350c8cc5127f4b83005f1069e29db339595e52` are identical on `origin/master` and this head
- added lines were scanned for password, secret, api key, private key, `AKIA`, and token. Hits are the words "secret" / "secretos" inside the persisted #507 receipts, in prose that says those stay closed. No credential was added
- `rg` found no `unsafe` in the slice B production diff. Existing `unsafe` in `tests/snapshot.rs` and `tests/pid1_mmap_after_seal.rs` is outside this range

## Review

`claim` rejects a non-`ClaimOutput` frame before touching the store. `admit` then requires open admission, a known job, the same principal and boot-id as the record, and `JobState::Terminal`. A phase other than `None`, or a revision other than the record's, returns `OutputRejected` with no `transition`, no `block_durably`, and no copy. `ack` is the same gate with phase `Claimed` required. A second claim, a claim after ACK, an ACK without a claim, a repeated ACK, a stale revision, and a wrong principal or boot-id stay off the latch. `advance_output_phase` checks authority again; `StaleRevision` does not latch; `InvalidTransition`, `InvalidTimestamp`, and `RevisionExhausted` latch `DurableBlockReason::InvalidTransition`. The state machine allows only `None → Claimed → Acked` on `Terminal`, increments the revision by one, and preserves principal and boot-id via struct update. `restore` rejects a non-`None` phase unless the state is `Terminal` or `Quarantined`. `Terminal → Terminal` stays illegal. Quarantine keeps the phase already stored; artifact faults quarantine from `None`, so the latched job stays phase `None`.

The worker path is broker-derived. `encode_job_hex` is 32 hex digits, one component, passed to rustix as `&[u8]` and copied into a `CString` (no over-read). `open_job_directory` opens `mount_root` with `RDONLY|DIRECTORY|NOFOLLOW|CLOEXEC`, then `openat`s the hex name with the same flags. `output.bin` and `result.bin` are fixed names, `openat` from that directory fd with `RDONLY|NOFOLLOW|NONBLOCK|CLOEXEC`. `fstat` on that fd must be a regular file, `nlink == 1`, `st_uid` equal to the bound worker uid (not the request), and `st_mode & 0o7022 == 0` (setuid, setgid, sticky, group write, other write). Symlinks fail the `NOFOLLOW` open (`SourceUnavailable`) and quarantine. Directories, and any other non-regular type that `open` returns, fail `NotRegular` before a read. A fifo open is `NONBLOCK`, so it does not block; it is then not a regular file. Size and digest apply only to `output.bin`. `BrokerRequest::create` rejects `size == 0` or `size > MAX_INPUT_BYTES` (10 MiB); fields are private. The handler compares `fstat` size to `request.size()`, then hashes at most `size + 1` bytes through an 8 KiB buffer. A growth past the declared size fails the length check instead of being hashed as a prefix. `result.bin` is type/nlink/owner/mode only and is not copied. Directory-entry replacement after `fstat` or after the digest is invisible to the held fd; the tests require the proof to be the pre-replacement bytes. An in-place rewrite of the same inode fails `SourceChanged` because the second read's digest or the post-copy `fstat` identity (`dev`, `ino`, size, uid, full mode) no longer matches. No handler path unlinks worker files or the copy. `remove_file` appears only in tests.

Client wire mapping is closed: `StaleRevision` and `AuthorityDenied` (`PeerDenied`) keep distinct `BrokerResult`s; every other `OutputError`, including quarantine, `CopyUnavailable`, and `Store`, is `Rejected`. `BrokerResponse` carries result, job id, and revision only. The fault enum is not a frame. `Claimed` is persisted in `advance_output_phase` before `Ok(ClaimOutcome)`. A journal error after that point returns `Store`, blocks admission in-process with `JournalFailure`, and does not return the proof. The injected post-rename failure still leaves the v2 record durable, so reopen shows `Claimed` and a second claim is `AlreadyClaimed`. `reconcile_lost_ack` requires phase `Claimed`, writes gate version 1 reason byte 4, and does not delete the job or the copy. `read_gate` rejects reason 0 and any unknown reason as `InvalidBlockReason`. Decode rejects version other than 1 or 2, a v1 record with a non-zero phase byte, phase bytes other than 0/1/2, and bytes 92..96 non-zero, and the checksum covers the phase byte. A phase on a non-terminal record fails `restore`. `BrokerStore::open` fails closed on `InvalidReservedBytes`.

The proof digest, size, and mode are the handler's remeasure of the destination fd (`mode == 0o444`, regular file, size and SHA-256 equal to the source fd). `stored.owner` must be 0, and `stored.mode` / size / digest must match that remeasure. A port that attests another owner, mode, size, or digest quarantines and does not return a proof. That owner 0 is the port contract, not `fstat` `st_uid`, which is the deferral the plan allows.

What the contract also required, and this head does not enforce, is in Findings.

## Findings

- P0: none
- P1: none
- P2: none
- P3: `CopyStore::create` (`backend/media-broker/src/output.rs:99-114`, call at `output.rs:339-344`) takes only a `JobId`. The slice contract says the port API receives an already-open directory fd and a name, not a full path, and that the destination is created with `O_CREAT|O_EXCL|O_NOFOLLOW` and mode `0444`. Those flags exist only in the `#[cfg(test)]` impl `FakeCopies::create` (`output.rs:1860-1864`). There is no other `impl CopyStore`. The handler writes to whatever fd `create` returns, then checks type, mode `0444`, size, and digest. It does not require `nlink == 1` or size 0 on that fd before the write, and it never holds the copy directory fd so it cannot `fsync` the directory entry before `Claimed`. A 4B-4 adapter written to this trait can open a path, follow a symlink, or hand back an existing fd. Remeasurement still refuses a longer or different-digest fd as a proof, so this is not a current worker bypass of `output.bin`. It is the control the privileged adapter will be written against. Fix: open the broker copy directory once with `O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC` and keep that fd; change `create` to take `BorrowedFd` plus a single-component name; before any write, `fstat` the returned fd and reject unless it is a regular file, `nlink == 1`, mode `0444`, and size 0; after `sync_all`, `fsync` that directory fd before `advance_output_phase`.

## Residuals

- Copy owner 0 is whatever `inspect` attests. The handler checks `stored.owner == 0` and `fstat` mode `0444`, not `st_uid == 0`. The plan defers real root `fstat` to 4B-4/4C and forbids `fchown` in this unprivileged test. A fake that reports a non-zero owner quarantines.
- `destination_path_replaced_before_remeasure_leaves_the_proof_on_the_measured_descriptor` returns a proof of the held inode after the path is unlinked and replaced. The fd is dropped on return. A later open of the copy name can read bytes the proof does not describe. 4B-4 must hand off that inode (or re-check `dev`/`ino` through the held directory fd). It must not treat a fresh path lookup as the proof.
- `identity` after the copy compares `dev`, `ino`, size, uid, and full `st_mode`, not `nlink`. `nlink == 1` is enforced on the source at the first `fstat`. A link added later does not by itself fail the claim; a content change of that inode still fails the second hash or the size/mode identity.
- `JournalFailure` from `persist_or_block` is in-process. The post-rename injection test reopens admission and shows phase `Claimed`, with the proof withheld and a second claim `AlreadyClaimed`. There is no re-issue API. The copy is retained.
- `reconcile_lost_ack` is a public library function with no principal, boot-id, or TTL check. It is not dispatched by `daemon.rs`. Slice C must not expose it as a peer opcode.
- `OutputBroker::new` does not reject worker uid 0. The expected owner is the bound worker uid, not a request field. A root-bound worker would accept root-owned artifacts. Slice A refuses to attest uid 0; this slice does not call it.
- `open(mount_root)` applies `O_NOFOLLOW` to the final component only. The job directory and both artifacts are `openat` from the resulting fd. Intermediate symlinks in a broker-supplied `mount_root` are outside the worker tmpfs threat described for this slice.
- Opening a device node still executes `open` before the type check. The flags include `O_NONBLOCK`, and non-regular files are rejected before `read`. Creating a device node needs `CAP_MKNOD`, which the worker uid does not have.
- `result.bin` content is not interpreted here. Size and digest of the request do not apply to it. 4B-4 owns that frame.
- `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. HTTP, Cloudinary, secrets, deploy, tag, and publish stay out.

## Conclusion

CHANGES_REQUIRED for exact head `d032485bee89156a2d3458e9e3245eaa2ca6564c` over base `2bb81ebd55476582b68c334e62a0dfa8011fcbd5`. Verify `46586240599` is 7/7 `success` on that head, including `media-broker` and `media-broker-pid1`. Format, clippy `-D warnings`, and `cargo test --locked --all-targets` passed (160 lib tests, 46 PID 1 ignores). Worker `output.bin` / `result.bin` handling is fail-closed on the held descriptor: `openat` + `O_NOFOLLOW` + `O_NONBLOCK`, regular file, `nlink == 1`, worker uid, forbidden mode bits, size and digest capped at the request and applied only to `output.bin`, phase monotonic and single-use, client refusals do not latch, discrepancies quarantine and latch, `Claimed` is stored before a proof is returned, v1 cannot smuggle a phase, and no handler path deletes evidence. One P3: exclusive `NOFOLLOW` create is not part of the production port contract, only of the test double. No P0–P2. This review does not close any media gate and does not authorize HTTP, secrets, deploy, or `Ready`.
