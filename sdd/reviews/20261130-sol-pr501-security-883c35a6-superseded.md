VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium
- effort: medium
- lane: security
- PR: #501 (https://github.com/AgustinFalcon/storecore/pull/501)
- branch: `cursor/media-task005-slices-plan-a0e4`
- base SHA: `cd03d5df4ab297329233eb55d35610dacc1a0290` (`git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4`; also the PR base SHA from `gh pr view 501`)
- head SHA: `883c35a671b233fc4b21cbb60206539a1a416bf8` (`git rev-parse origin/cursor/media-task005-slices-plan-a0e4`; matches the assigned head and `gh pr view 501` head)
- exact diff range: `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` = `cd03d5df4ab297329233eb55d35610dacc1a0290...883c35a671b233fc4b21cbb60206539a1a416bf8`
- diff stat: 11 files changed, 728 insertions(+), 83 deletions(-)
- hosted Verify run `46550743633`: `success` / `completed`, event `pull_request`, workflow Verify, branch `cursor/media-task005-slices-plan-a0e4`, `head_sha` `883c35a671b233fc4b21cbb60206539a1a416bf8`. 7/7 jobs `success`:
  - repository-hygiene `142313131047`
  - media-broker-pid1 `142313238391`
  - media-broker `142313238417`
  - frontend `142313238460`
  - productive-routes-real-e2e `142313238501`
  - unified-access-real-e2e `142313238505`
  - backend `142313238552`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46550743633
- `git diff --check origin/master...origin/cursor/media-task005-slices-plan-a0e4`: clean, exit 0
- no checkout, branch switch, stage, commit, or push was performed for this review. `origin/master` had moved to `4e76979df4f064aa52aae353ad4c1ee541b91ee8`; the three-dot base used here is the merge-base above, which is still the PR base.

## PR intent and SDD why

`gh pr view 501` title is `docs(media): plan TASK-005 broker slices A/B/C and persist PR #499 receipts`. The body says a read-only audit left `003B-4B-3`, `003B-4B-4`, and `003B-4C` open because the Rust broker has no `main`, socket, root-owned config, or client helper; production attestation only evaluates CPU quota and address families; and `ClaimOutput`/`AckOutput` exist only in `protocol.rs`. It adds `task-005-slices-abc.md` and persists the approving #499 receipts. Under `reviews_as_go`, approval of this docs-only plan is the GO to implement A, then B, then C, one PR per slice from fresh master. It says no checkbox changes, no `tasks.json` change, no code, and that those gates plus TASK-005, MEDIA-NORMALIZE-004, and #7 stay open. The GitHub test-plan boxes stay `[ ]`.

`AGENTS.md` keeps the single-tenant baseline and forbids deploy, secrets, tags, and publish. `.cursor/rules/pr-dual-sol-review.mdc` requires two independent reviews with recorded SHAs and forbids calling CI green when jobs did not run. This plan does not check a `plan.md` task box. `tasks.json` is absent from the diff.

Commits on the range: `a9aaae36`, `4e04806a`, `2eb7c5f2`, `d95b4148`, `883c35a6`. `d95b4148` is the slice B rewrite under review (typed `OutputRejected` with no admission effect, internal `advance_output_phase`, gate version kept at 1, `AckLost` as a new reason byte, size/digest only for `output.bin`). `883c35a6` records that round in `progress.md`. A prior APPROVED on `2eb7c5f2` does not apply to this head.

## Hosted Verify and focused validations

- `git fetch origin master cursor/media-task005-slices-plan-a0e4` completed. Head matches the assigned SHA, so this is not a NO-GO.
- `gh run view 46550743633` and the Actions run object agree: conclusion `success`, 7/7, `head_sha` `883c35a671b233fc4b21cbb60206539a1a416bf8`. Artifact names use merge commit `71fd9f04da684e88bafeeb24203efa9779c0cfe1` (the PR `merge_commit_sha`). The run object `head_sha` is the commit under review.
- `git diff --check` on the three-dot range: exit 0.
- Name-status is eleven documentation paths only. No `src/`, test, pom, ADR, workflow, or `tasks.json` path. `plan.md` adds one pointer line and does not flip a checkbox.
- `gh pr view 499`: merged, head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, merge commit `cd03d5df4ab297329233eb55d35610dacc1a0290`. `gh run view 46526675944 --json headSha`: `success` on that same head. The seven job ids in the earlier text view are repository-hygiene `142229427211`, frontend `142229551380`, unified-access-real-e2e `142229551480`, backend `142229551500`, productive-routes-real-e2e `142229551516`, media-broker-pid1 `142229551627`, media-broker `142229551724`. On this head, `sdd/reviews/20261130-sol-pr499-architecture.md` and `sdd/reviews/20261130-sol-pr499-security.md` open `VERDICT: APPROVED` and name `653c69d8` and run `46526675944`. The `...-15afa581-superseded.md` pair opens `VERDICT: CHANGES_REQUIRED`. `progress.md` says those superseded files do not count as approval.
- Progress claims for earlier #501 rounds match `gh run view --json`: `46532814565` success on `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` (7 jobs); `46538919309` success on `4e04806a02b57444225135d86f796bd8c0421b4e` (7 jobs); `46544947839` success on `2eb7c5f2d852a6a51dac9d720039a379942c1756` (7 jobs). The `a9aaae36` pair is preserved as `sdd/reviews/20261130-sol-pr501-{architecture,security}-a9aaae36-superseded.md`, both `VERDICT: CHANGES_REQUIRED`. Progress does not claim that `883c35a6` is already approved. It says the new head is re-gated. This review did not re-open the `2eb7c5f2` review files; they are not in this diff.
- Added lines were scanned for key, token, password, credential, and private-key material. Hits are the word "secret" in prose that says secrets stay out of scope, plus historical receipt text. No new hostname, token, or credential.

Code checked by read and search on the worktree, which this docs range does not modify, against `backend/media-broker/src/journal.rs`, `store.rs`, `state.rs`, `protocol.rs`, and `MediaBrokerArtifactProof.kt`, plus ADR-001 lines 150–225. `dbus.rs` was searched for `output.bin` / `result.bin` ownership in the PID 1 harness.

## Review

The range is a plan plus review receipts. Approval would authorize the implementation, so the slice B/C rules were checked against the current broker, not treated as prose.

`OutputRejected` is limited to invalid client requests: non-`Terminal` claim, repeat claim, claim after ACK, ACK without claim or repeated ACK, and revision, boot-id, or principal mismatch. It must not call `BrokerStore::transition` or `block_durably`. That matches the store today for the non-latching errors: `MissingJob` and `AuthorityDenied` return without `block_durably` (`store.rs` `transition`, the final `Err(error)` arm). `StaleRevision` is also outside the latching `StateError` set. A hostile peer can repeat those requests. The repetition does not move `OutputPhase`, does not return a proof, and does not delete evidence. Slice C admits only the configured backend UID/GID via `SO_PEERCRED` and rejects the worker UID, so the peer is the backend the ADR already allows to send a job UUID and digest. A digest, size, owner, mode, link-count, or file-type mismatch is not on this path: the plan quarantines the job and latches admission (`quarantine_and_latch`), including across reopen. Content probing is one shot and fail-closed. The non-latching path is not an unbounded artifact oracle.

`protocol.rs` `BrokerRequest` carries one digest and one size (`MAX_INPUT_BYTES` = 10 MiB). Applying that pair only to `output.bin` matches the frame. `result.bin` is checked as a regular file with `nlink == 1`, worker owner, and no group/other write, setuid, setgid, or sticky. Its bytes are not hashed and are not copied. The claim returns a root `0444` copy of `output.bin` only, remeasured on the destination descriptor. `MediaBrokerArtifactProof.create` rejects anything other than UID 0 and mode `0444` (292) and recomputes the digest from the bytes. Format and dimensions stay out of this slice, which is required: `create` returns null without them, and the plan does not let the client fill them. ADR-001 lines 181–183 still require owner, mode, size, and digest before the backend reads an artifact. This slice does not deliver `result.bin` and does not close `003B-4B-4`. Leaving the bytes to 4B-4 is consistent with that boundary. It is not a substitution gap for the proof this slice returns. A later path open of `result.bin` remains unbound until 4B-4 attests it.

The job record and the gate share `VERSION` in `journal.rs` today. The plan splits them: job records become version 2; `admission.blocked` stays version 1 and `read_gate` keeps accepting it. `AckLost` is a new reason byte, not a version bump and not `ReconciliationMismatch`. An older `read_gate` accepts version 1, then `DurableBlockReason::from_wire` maps any byte other than 1, 2, or 3 to `Unknown`, and `read_gate` returns `InvalidBlockReason` (`journal.rs` 372–385). `BrokerStore::open` fails with `StoreOpenError` and its contract is that the caller must not admit work (`store.rs` 58–65). A v1 gate with an existing reason still loads. A v1 gate that contains `AckLost` does not open admission on the current reader. Unknown job-record phase bytes stay `InvalidReservedBytes`, which also fails `load`. A v1 job record has byte 7 required to be zero, so loading it as `OutputPhase::None` matches the bytes that already decode.

`advance_output_phase` keeps `JobState::Terminal`, bumps the revision, and preserves principal and boot-id. `JobState::allows` rejects `Terminal -> Terminal` (`state.rs` 143–146), so the phase change must not go through `transition`. A CAS skip or rollback returns `StateError::InvalidTransition`, which `transition` already persists as `DurableBlockReason::InvalidTransition`. Client errors never reach that arm. The proof is returned only after the `Claimed` persist. A failed persist returns no proof, latches `JournalFailure`, and retains the copy. No path deletes evidence without an ACK, and this slice's ACK does not unmount.

The earlier list is covered by the same text. Paths are broker-derived and opened once with `O_NOFOLLOW` from a held directory fd; `fstat` and the digest use that descriptor. Symlink, non-regular, and `nlink != 1` fail closed on both files. Hardlink addition after a passed `fstat` is the same inode the digest already binds. Replay of claim or ACK fails the phase or revision check and does not latch. Stale boot-id and revision are `OutputRejected`. Config and socket parents are root-owned, `O_NOFOLLOW`, and free of group/other permission bits, matching `Journal::open` (`st_mode & 0o077`). The socket is checked with `fstatat` for root `0600` after bind; later path replacement does not replace `SO_PEERCRED`. A config that names the worker UID as the backend is rejected. Proof owner and mode are the measured copy, not client fields.

STATUS, progress, and meta keep `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, and #7 open. Ready, the factory, HTTP, Cloudinary, deploy, tag, and publish stay closed.

## Findings

None. No P0–P3.

## Residuals

- Repeated `OutputRejected` calls are intentionally non-latching. They stay safe only if the implementation checks phase, revision, boot-id, and principal before opening `output.bin`, and sends every size, digest, owner, mode, and file-type mismatch through `quarantine_and_latch`.
- `result.bin` bytes are not attested here. ADR-001 lines 181–183 still forbid the backend from reading them until owner, mode, size, and digest are attested. That remains `003B-4B-4`.
- `AckLost` must be a new wire byte other than 0, 1, 2, or 3, and `read_gate` must keep rejecting unknown reason bytes. The current reader then fails closed without a gate version bump.
- `finish_reconciliation` restores a persisted `AckLost` gate. It does not invent one for a `Claimed` job. Lost-ACK admission closure happens when the explicit reconciliation function runs. There is no TTL in this slice.
- The worker UID is not a `JobRecord` field. The expected owner has to come from the broker's bound worker identity, not from the file's own `st_uid` and not from the client.
- Production copy-directory ownership and the proof's format and dimensions stay in `003B-4B-4`. This slice's fake copy API takes directory descriptors and names.

## Conclusion

APPROVED for exact head `883c35a671b233fc4b21cbb60206539a1a416bf8` over merge-base `cd03d5df4ab297329233eb55d35610dacc1a0290`. Verify `46550743633` is 7/7 on that head. `git diff --check` is clean. The range is eleven documentation files. #499 receipt SHAs and run `46526675944` match `gh pr view 499` and `gh run view`. Progress run ids `46532814565`, `46538919309`, and `46544947839` match the heads they name. `OutputRejected` does not open a content probe; `result.bin` is outside the returned proof; a v1 `AckLost` gate fails closed on the current reader; internal CAS failures still latch. No gate is closed. No P0–P3.
