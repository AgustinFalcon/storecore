VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium
- effort: medium
- lane: architecture
- re-review of head `883c35a671b233fc4b21cbb60206539a1a416bf8`. Prior architecture receipts on `a9aaae36`, `4e04806a`, and `2eb7c5f2` were not treated as evidence. The `2eb7c5f2` architecture lane was `CHANGES_REQUIRED` with three P3s (invalid phase requests both latched and did not latch; one `VERSION` covers the job record and `admission.blocked`; one request size+digest was applied to `output.bin` and `result.bin`). This pass re-read the PR, the full three-dot diff, and the broker sources those sentences name
- the persisted `sdd/reviews/20261130-sol-pr501-security-a9aaae36-superseded.md` was read because it is in the diff. It reviews `a9aaae36` and was not treated as a review of this head. No in-progress security receipt of `883c35a6` was read
- PR: #501, `docs(media): plan TASK-005 broker slices A/B/C and persist PR #499 receipts`
- URL: https://github.com/AgustinFalcon/storecore/pull/501
- branch: `cursor/media-task005-slices-plan-a0e4`
- base branch: `master`
- base SHA: `cd03d5df4ab297329233eb55d35610dacc1a0290` (`git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4`; `gh pr view 501` base SHA; merge commit of PR #499)
- head SHA: `883c35a671b233fc4b21cbb60206539a1a416bf8` (`git rev-parse origin/cursor/media-task005-slices-plan-a0e4`; `gh pr view 501` head SHA). Matches the assigned head. Not NO-GO
- exact diff range: `cd03d5df4ab297329233eb55d35610dacc1a0290...883c35a671b233fc4b21cbb60206539a1a416bf8` (`git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4`). Five commits: `a9aaae36`, `4e04806a`, `2eb7c5f2`, `d95b4148`, `883c35a6`. After fetch, `git rev-parse origin/master` is `4e76979df4f064aa52aae353ad4c1ee541b91ee8` (`Merge pull request #503`). That tip is a descendant of the merge-base and is outside the three-dot diff. `git diff --stat cd03d5df origin/master -- backend/media-broker` is empty
- diff stat: 11 files changed, 728 insertions(+), 83 deletions(-)
- name-status: `M` `sdd/STATUS.md`, both canonical #499 receipts, `plan.md`, `progress.md`, `meta.md`; `A` `task-005-slices-abc.md`, both `...-15afa581-superseded.md` receipts, and both `...-pr501-*-a9aaae36-superseded.md` receipts. No broker, factory, test, workflow, ADR, or `tasks.json` path
- `git diff --check origin/master...origin/cursor/media-task005-slices-plan-a0e4` exited 0 with no output
- hosted Verify run `46550743633` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, branch `cursor/media-task005-slices-plan-a0e4`, on exact head `883c35a671b233fc4b21cbb60206539a1a416bf8`. 7/7 jobs `success`:
  - repository-hygiene `142313131047`
  - media-broker-pid1 `142313238391`
  - media-broker `142313238417`
  - frontend `142313238460`
  - productive-routes-real-e2e `142313238501`
  - unified-access-real-e2e `142313238505`
  - backend `142313238552`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46550743633
- no checkout, branch switch, commit, or push was performed for this review. `git rev-parse` was read from refs. The worktree was already at this head. This file is untracked
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7. It does not grant the `reviews_as_go` implementation GO

## PR intent and SDD why

`gh pr view 501` title and body match the assignment. The body adds `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` for three broker slices and replaces the `CHANGES_REQUIRED` receipts of PR #499 head `15afa581` with the approving receipts of head `653c69d8`, keeping the old bytes under `...-15afa581-superseded.md`. It says `reviews_as_go` makes approval of this docs-only plan the GO to implement A, then B, then C, one PR per slice from fresh master. It says no checkbox, `tasks.json`, code, HTTP, secret, deploy, Cloudinary, or `Ready` change, and that `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. The GitHub test-plan boxes stay `[ ]`. The body does not mention the later `a9aaae36` superseded receipts; progress.md does.

`AGENTS.md` and `.cursor/rules/pr-dual-sol-review.mdc` require two independent medium-effort reviews with recorded SHAs, and they forbid treating an open gate as closed. This range is that plan plus the #499 receipt persist. It does not check a plan box and does not move the WIP to `sdd/features/`.

## Hosted Verify and focused validations

Commands run, and results:

- `git fetch origin master cursor/media-task005-slices-plan-a0e4` succeeded. `git rev-parse origin/cursor/media-task005-slices-plan-a0e4` → `883c35a671b233fc4b21cbb60206539a1a416bf8`. `git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4` → `cd03d5df4ab297329233eb55d35610dacc1a0290`. `git rev-parse origin/master` → `4e76979df4f064aa52aae353ad4c1ee541b91ee8`
- `gh pr view 501` → open, base `master` / `cd03d5df4ab297329233eb55d35610dacc1a0290`, head `cursor/media-task005-slices-plan-a0e4` / `883c35a671b233fc4b21cbb60206539a1a416bf8`, 11 files, 728 additions, 83 deletions, five commits
- `git diff --stat`, `--name-status`, and the full `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` were read
- `git diff --check` on that range exited 0 with no output
- `gh run view 46550743633 --json jobs,headSha,conclusion` → conclusion `success`, headSha `883c35a671b233fc4b21cbb60206539a1a416bf8`, status `completed`, event `pull_request`, name Verify, and the seven job ids above, each `conclusion` `success`
- `gh pr view 499` → `MERGED`, title `docs(media): persist PR #490 reviews and close out the adversarial corpus`, base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, merge `cd03d5df4ab297329233eb55d35610dacc1a0290`, `mergedAt` `2026-11-30T23:01:02Z`
- `gh run view 46526675944 --json jobs,headSha,conclusion` → conclusion `success`, headSha `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, event `pull_request`, name Verify, display title of PR #499, branch `cursor/media-pr490-closeout-a0e4`. 7/7 `success`: repository-hygiene `142229427211`, frontend `142229551380`, unified-access-real-e2e `142229551480`, backend `142229551500`, productive-routes-real-e2e `142229551516`, media-broker-pid1 `142229551627`, media-broker `142229551724`. Those ids match both approving #499 receipts in this diff
- superseded #499 blobs are identical to the canonical files on `origin/master`: architecture `796581bb080c15351c3f0620056b3ad5f3d86424`, security `9719bb2eb447eeeea750dce3e179e7201b454c7a`. Both open `VERDICT: CHANGES_REQUIRED` for head `15afa58102d15e97d45995ada06a38f060fa340d`. The canonical files on this head open `VERDICT: APPROVED` and name head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` and run `46526675944`
- `sdd/reviews/20261130-sol-pr501-architecture-a9aaae36-superseded.md` and `...-security-a9aaae36-superseded.md` are in the tree, open `VERDICT: CHANGES_REQUIRED`, and name head `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. progress.md says they do not count as approval and that the `2eb7c5f2` security approval does not count for the following head
- `tasks.json` blob `217a914bf9d1a6c97e54c87b502921ce17884273` is identical on `origin/master` and this head. TASK-005 stays `"status": "pending"`. `plan.md` changes by the single pointer line under the still-open TASK-005 paragraph. On this head, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). No added line flips a gate checkbox to `[x]`
- broker sources read on this head (identical to `origin/master` for `backend/media-broker`): `journal.rs` `VERSION`, `encode`, `decode`, `encode_gate`, `read_gate`, `DurableBlockReason`; `store.rs` `transition`, `block_durably`, `quarantine_and_latch`, `admission_reason`, `open`, `finish_reconciliation`; `state.rs` `JobState::allows`; `protocol.rs` `BrokerRequest`; `dbus.rs` `assert_accepted_normalize_artifacts` and `wait_for_worker_result`; `MediaBrokerArtifactProof.kt`; ADR-001 lines 93–225. `lib.rs` has no `main`. `Cargo.toml` has no `[[bin]]`. `ClaimOutput` / `AckOutput` appear only in `protocol.rs`. `ready.rs` `from_effective` returns `Ready` only for a 100% CPU quota and an address-family deny of `AF_INET`/`AF_INET6`
- this review did not run `cargo`, Maven, or the broker tests

## Review

Scope is docs only. The eleven paths are STATUS, six review files, the slice plan, a one-line `plan.md` pointer, progress, and meta.

The #499 receipt swap is byte-honest. Git shows `A` plus `M` rather than a rename because the canonical paths are replaced in the same commit. The superseded blobs equal the `CHANGES_REQUIRED` files on `origin/master` for head `15afa581`. The replacement files are the `VERDICT: APPROVED` receipts of `653c69d8`, and their base, head, and Verify job ids match `gh pr view 499` and `gh run view 46526675944`. The `a9aaae36` receipts are preserved under superseded names and progress says they are not approvals. progress records round three as security `APPROVED` and architecture `CHANGES_REQUIRED` on `2eb7c5f2`, then says the fix is re-gated because an approval of an earlier head does not count. It does not claim this head is already approved.

STATUS, progress, and meta leave the gates open. The new STATUS block names merge `cd03d5df`, head `653c69d8`, and Verify `46526675944` 7/7, then says approval of this plan would be the GO only for slices A, B, and C and that no slice closes `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7. No added line flips a gate checkbox to `[x]`. `tasks.json` is unchanged. Exclusions in the plan (no HTTP, secrets, deploy, tag, publish, Cloudinary, `Ready`/factory wiring, TASK-006..015, `blocked_external`) are explicit.

The audit claims match the broker. `daemon.rs` `BrokerDaemon::start` does not bind a socket. `transport.rs` compares `SO_PEERCRED` to one expected uid/gid. `JobState::allows` lets `Terminal` move only to `Quarantined` and rejects `Terminal -> Terminal`. `journal.rs` uses one `VERSION: u16 = 1` in both `encode`/`decode` and `encode_gate`/`read_gate`. `decode` rejects `bytes[7] != 0` and `bytes[92..96] != 0` as `InvalidReservedBytes`. `DurableBlockReason` wire values are 1, 2, and 3; `from_wire` maps anything else to `Unknown`, and `read_gate` turns `Unknown` into `InvalidBlockReason`. `BrokerRequest` is one 72-byte frame with one digest and one size. `assert_accepted_normalize_artifacts` requires `output.bin` owned by the worker uid. `MediaBrokerArtifactProof.create` returns null unless `ownerUid == 0` and `mode == 292` (`0444`). ADR-001 lines 151–214 keep the socket root-owned, `SO_PEERCRED` against the configured backend uid, the state set frozen, claim of attested artifacts only, and `Unavailable` for a missing or laxer attestation value.

The three P3s from `2eb7c5f2` are fixed in `task-005-slices-abc.md` and do not contradict each other:

- Every invalid client request (non-`Terminal` claim, repeat claim, claim after ACK, ACK without claim or repeated, wrong revision, boot-id, or principal) is a typed `OutputRejected` with no admission effect and no call to `BrokerStore::transition` or `block_durably`. Only an internal phase skip that the handlers should already have filtered returns `StateError::InvalidTransition` and latches, which matches the `InvalidTransition` arm in `store.rs` `transition`. `StaleRevision` in that function does not latch, and the plan does not latch a stale client revision either.
- The job record is what moves to version 2. `admission.blocked` keeps its own version 1, `AckLost` is a new reason byte inside that version, and a RED case reopens the store on a v1 gate for every existing reason. A v1 job record loads as phase `None`. That split is required: bumping the shared `VERSION` constant would make `read_gate` return `UnsupportedVersion` for a v1 gate. Writers emit record version 2; readers still accept record version 1. The RED case is what forces the split.
- The single request size and digest apply only to `output.bin`. `result.bin` is checked as a regular file with `nlink == 1`, worker owner, and mode bits, and a RED case accepts a different length and digest. That matches `BrokerRequest`'s one pair and the separate `result.bin` frame the harness reads.

Slice A names socket family with the same closed reading as `ready.rs`, and namespaces (`PrivateNetwork`, `PrivateTmp`, `PrivateDevices`). `Attested` is not `ReadyAttestation::Ready`, does not cover mount/quota or terminal state, and is not wired to `ready.rs`, the factory, or the capability. Slice C keeps root-owned config and parents opened `O_NOFOLLOW` with no group or other permission bits, socket mode `0600`, and `SO_PEERCRED` rather than path permissions. Those slices are consistent with ADR-001 lines 151–214 and with each other.

Slice B's copy rule is not.

## Findings

P0: none.

P1: none.

P2: none.

P3: Slice B cannot both remeasure the copy with kernel `fstat` and return the proof the RED test requires, in the job that must run the test. The copy is created `0444` and root-owned, then remeasured with `fstat` plus a second read of that destination descriptor. Any metadata difference withholds the proof. The proof must describe owner 0 and mode `0444`, which is what `MediaBrokerArtifactProof.create` accepts (`ROOT_UID`, `REGULAR_FILE_MODE` = 292). Mode `0444` can be set by the creating user. Owner 0 cannot. `.github/workflows/verify.yml` runs `cargo test` for `media-broker` on `ubuntu-latest` as the runner user, and slice B excludes PID 1. A kernel `fstat` of a file that user creates does not return uid 0, so the metadata rule suppresses the proof. The RED line still requires "la prueba devuelta describe una copia root `0444`". The injectable store does not remove the contradiction while the plan also says the handler `fstat`s the destination descriptor and treats any metadata difference as failure. The plan needs to say that, in this slice, owner and mode on the proof come from the fake's recorded contract (requested uid 0 and mode `0444`), size and digest come from the bytes read on the destination descriptor, and the unprivileged test does not `fchown` to root.

## Residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. `tasks.json` is unchanged. `plan.md` gains one pointer line. No media HTTP, factory change, secret, deploy, tag, or WIP archive.
- The journal does not store a worker uid. `JobRecord` stores the backend principal. `output.bin` / `result.bin` are owned by the worker uid in `assert_accepted_normalize_artifacts` and `wait_for_worker_result` (harness uid 2102, distinct from backend 2101). The plan's owner oracle is that worker uid, not root and not the client, and the reserved-byte rule forbids encoding it in the record. Slice B has to inject the same worker principal `TransientUnits::derive` already takes. It must not use `JobRecord::principal`.
- `advance_output_phase` increments the revision and a stale revision is `OutputRejected`. The proof type has no revision field. The success path still has to surface the post-CAS revision (the existing `BrokerResponse` field) so the ACK matches the record. That reading matches `store.rs` compare-and-set. The plan does not say the opposite.
- The RED item "un gate v1 (con cada razón existente) sigue cerrando admisión" passes on today's code. It is the regression guard for the version split, not a test that fails before the slice exists. The new claim/ACK cases do not compile yet.
- `EffectiveAttestation` includes `Unknown`, and the plan maps dependency `Unknown` to `Unavailable`. The result variant is unused if that mapping is followed. It must not be returned as a successful attestation.
- Slice B's RED rejection line says "output" and names setuid, not setgid or sticky. The scope line already requires the same structural checks on `result.bin` and rejects setgid and sticky. Those scope sentences remain binding; the RED list should name them when the proof sentence is corrected, so a RED-only test file cannot skip them.
- `origin/master` at review time is `4e76979d` (PR #503), past merge-base `cd03d5df`. The three-dot diff does not contain #503. This review did not run `cargo` or Maven.

## Conclusion

CHANGES_REQUIRED for exact head `883c35a671b233fc4b21cbb60206539a1a416bf8` over merge-base `cd03d5df4ab297329233eb55d35610dacc1a0290`. Verify `46550743633` is 7/7 on that head. `git diff --check` is clean. The range is docs only. The #499 approving receipts match `gh pr view 499` and Verify `46526675944`, the `15afa581` and `a9aaae36` superseded files are preserved and are not described as approvals, and STATUS, progress, meta, `plan.md`, and `tasks.json` do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7. The three earlier architecture P3s are fixed: invalid client requests are `OutputRejected` with no admission effect, the gate keeps version 1 while the job record moves to version 2, and the request size and digest apply only to `output.bin`. One new P3: the copy remeasure requires a kernel `fstat` owner of 0, and the unprivileged `media-broker` test cannot produce that uid, so the required root `0444` proof is withheld. This verdict is not the GO to implement A, B, or C.
