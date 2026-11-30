VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium
- effort: medium
- lane: architecture
- PR: #501, `docs(media): plan TASK-005 broker slices A/B/C and persist PR #499 receipts`
- URL: https://github.com/AgustinFalcon/storecore/pull/501
- branch: `cursor/media-task005-slices-plan-a0e4`
- base branch: `master`
- base SHA: `cd03d5df4ab297329233eb55d35610dacc1a0290` (`git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4`; `gh pr view 501` `baseRefOid`; merge commit of PR #499)
- head SHA: `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` (`git rev-parse origin/cursor/media-task005-slices-plan-a0e4`; `gh pr view 501` `headRefOid`). Matches the assigned head. Not NO-GO
- exact diff range: `cd03d5df4ab297329233eb55d35610dacc1a0290...a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` (`git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4`). One commit: `a9aaae36`. `git rev-parse origin/master` after fetch is the same merge-base
- diff stat: 9 files changed, 410 insertions(+), 83 deletions(-)
- name-status: `M` `sdd/STATUS.md`, both canonical #499 receipts, `plan.md`, `progress.md`, `meta.md`; `A` `task-005-slices-abc.md` and both `...-15afa581-superseded.md` receipts. No broker, factory, test, workflow, or ADR path
- `git diff --check origin/master...origin/cursor/media-task005-slices-plan-a0e4` exited 0 with no output
- hosted Verify run `46532814565` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, branch `cursor/media-task005-slices-plan-a0e4`, on exact head `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. 7/7 jobs `success`: repository-hygiene `142250889440`, media-broker-pid1 `142251020496`, unified-access-real-e2e `142251020500`, media-broker `142251020548`, backend `142251020557`, frontend `142251020562`, productive-routes-real-e2e `142251020708`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46532814565
- no checkout, branch switch, commit, or push was performed for this review. Broker sources were read from the worktree already at this head; `backend/media-broker` is empty in `git diff 9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6 cd03d5df4ab297329233eb55d35610dacc1a0290`. This file is untracked
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7. It does not grant the `reviews_as_go` implementation GO

## PR intent and SDD why

`gh pr view 501` title and body match the assignment. The body adds `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` for three broker slices and replaces the `CHANGES_REQUIRED` receipts of PR #499 head `15afa581` with the approving receipts of head `653c69d8`, keeping the old bytes under `...-15afa581-superseded.md`. It says `reviews_as_go` makes approval of this docs-only plan the GO to implement A, then B, then C, one PR per slice from fresh master. It says no checkbox, `tasks.json`, code, HTTP, secret, deploy, Cloudinary, or `Ready` change, and that `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. The GitHub test-plan boxes stay `[ ]`.

`AGENTS.md` and `.cursor/rules/pr-dual-sol-review.mdc` require two independent medium-effort reviews with recorded SHAs, and they forbid treating an open gate as closed. This range is that plan plus the #499 receipt persist. It does not check a plan box and does not move the WIP to `sdd/features/`.

## Hosted Verify and focused validations

Commands run, and results:

- `git fetch origin master cursor/media-task005-slices-plan-a0e4` succeeded. `git rev-parse origin/cursor/media-task005-slices-plan-a0e4` → `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. `git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4` → `cd03d5df4ab297329233eb55d35610dacc1a0290`. `git rev-parse origin/master` → the same SHA
- `gh pr view 501` → open, base `master` / `cd03d5df4ab297329233eb55d35610dacc1a0290`, head `cursor/media-task005-slices-plan-a0e4` / `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`, 9 files, 410 additions, 83 deletions, one commit `a9aaae36`
- `git diff --stat`, `--name-status`, and the full `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` were read
- `git diff --check` on that range exited 0 with no output
- `gh run view 46532814565 --json jobs,headSha,conclusion` → conclusion `success`, headSha `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`, status `completed`, event `pull_request`, name Verify, and the seven job ids above, each `conclusion` `success`
- `gh pr view 499` → `MERGED`, title `docs(media): persist PR #490 reviews and close out the adversarial corpus`, base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, merge `cd03d5df4ab297329233eb55d35610dacc1a0290`, `mergedAt` `2026-11-30T23:01:02Z`. Merge parents are `b168fce3d72bbd58580df33d7be0e3c4d236ce79` and `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`
- `gh run view 46526675944 --json jobs,headSha,conclusion` → conclusion `success`, headSha `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, event `pull_request`, name Verify. 7/7 `success`: repository-hygiene `142229427211`, frontend `142229551380`, unified-access-real-e2e `142229551480`, backend `142229551500`, productive-routes-real-e2e `142229551516`, media-broker-pid1 `142229551627`, media-broker `142229551724`. Those ids match both approving #499 receipts in this diff
- `git rev-parse origin/master:sdd/reviews/20261130-sol-pr499-architecture.md` and `origin/cursor/media-task005-slices-plan-a0e4:sdd/reviews/20261130-sol-pr499-architecture-15afa581-superseded.md` are the same blob `796581bb080c15351c3f0620056b3ad5f3d86424`. The security pair is the same blob `9719bb2eb447eeeea750dce3e179e7201b454c7a`. Both `origin/master` files open `VERDICT: CHANGES_REQUIRED`. The canonical files on this head open `VERDICT: APPROVED` and name head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` and run `46526675944`
- `tasks.json` blob `217a914bf9d1a6c97e54c87b502921ce17884273` is identical on `origin/master` and this head. TASK-005 stays `"status": "pending"`. `plan.md` changes by the single pointer line under the still-open TASK-005 paragraph. `plan.md` on this head still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96)
- `git diff --stat 9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6 cd03d5df4ab297329233eb55d35610dacc1a0290 -- backend/media-broker` is empty
- this review did not run `cargo`, Maven, or the broker tests

## Review

Scope is docs only. The nine paths are STATUS, four #499 receipt files, the new slice plan, a one-line `plan.md` pointer, progress, and meta.

The receipt swap is byte-honest. Git shows `A` plus `M` rather than a rename because the canonical paths are replaced in the same commit. The superseded blobs equal the `CHANGES_REQUIRED` files on `origin/master` for head `15afa581`. The replacement files are the `VERDICT: APPROVED` receipts of `653c69d8`, and their base, head, merge, and Verify job ids match `gh pr view 499` and `gh run view 46526675944`. progress says the superseded receipts do not count as approval.

STATUS, progress, and meta leave the gates open. The new STATUS block names merge `cd03d5df`, head `653c69d8`, and Verify `46526675944` 7/7, then says approval of this plan would be the GO only for slices A, B, and C and that no slice closes `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7. progress and meta say the same. No added line flips a gate checkbox to `[x]`. `tasks.json` is unchanged. Exclusions in the plan (no HTTP, secrets, deploy, tag, publish, Cloudinary, `Ready`/factory wiring, TASK-006..015, `blocked_external`) are explicit, and the common gate repeats that `plan.md` / `tasks.json` stay unchecked.

The audit claims match the broker at this head. `backend/media-broker/src/lib.rs` is a library with no `main`. `Cargo.toml` has no `[[bin]]`. `src/daemon.rs` exposes `BrokerDaemon::start` and no socket bind. `src/protocol.rs` defines `BrokerOperation::AckOutput` / `ClaimOutput` and `BrokerResult::AckAccepted` / `ArtifactReady`; no handler in `daemon.rs` matches those opcodes. `src/ready.rs` `from_effective` returns `Ready` only when CPU quota is 100% and `RestrictAddressFamilies` denies `AF_INET`/`AF_INET6`. `src/transport.rs` `receive_request` checks `SO_PEERCRED` via `socket_peercred` against one expected uid/gid. UID/GID, `NoNewPrivileges`, `KillMode`, swap, `memory.max`, `memory.oom.group`, `pids.max`, and RLIMIT are asserted from `#[ignore]` PID 1 helpers in `src/dbus.rs`, including `assert_worker_cgroup_v2`, not from `ready.rs`. That matches ADR-001 lines 93-225: root-owned daemon and socket, `SO_PEERCRED` against the configured backend uid/gid, worker uid rejected, closed opcodes, claim of attested `output.bin`/`result.bin` only after terminal state, cleanup only after ACK, and effective attestation that fails closed on absence, `Unknown`, a laxer value, or an unreadable file. Slice order A (pure module), B (handlers with fakes), C (daemon skeleton) is independently reviewable, and each slice's RED list is concrete enough to fail before the corresponding implementation exists.

Two slice-B sentences are not safe to hand to an implementer under `reviews_as_go`.

## Findings

P0: none.

P1: none.

P2: Slice B tells the implementer to accept `output.bin` and `result.bin` only when the owner is root. The worker writes those files as the worker uid. `assert_accepted_normalize_artifacts` requires `output.bin` to be owned by `worker_uid` (`backend/media-broker/src/dbus.rs`, open with `O_NOFOLLOW` then `fstat`). `wait_for_worker_result` requires `result.bin` `st_uid` to equal that same worker uid. progress and meta record the harness result as Accepted uid 2102. ADR-001 lines 175-183 say the worker writes result/diag on its own `CREATE_NEW` paths and the backend later reads artifacts whose attested owner, mode, size, and digest match. Root is the owner of the broker, the socket, the config, and the runtime, not of these two files. A claim check implemented as written rejects every artifact the current worker is allowed to produce, or it invites an unspecified `chown` to root that this slice does not name and that the PID 1 harness does not do. The RED line "otro owner" has no oracle until the plan names the worker principal already stored on the job. "modo exacto" is also unnamed; the harness does not pin a mode. The plan needs the expected owner to be that worker principal, and it needs the expected mode stated, before this text is a GO.

P3: Slice B's success path has no legal `JobState` target, and its admission rule disagrees with its own RED list. `JobState::allows` (`backend/media-broker/src/state.rs`) lets `Terminal` move only to `Quarantined`. ADR-001 lines 201-208 freeze that set; there is no `Claimed` or `Acked` variant. The plan still says the slice delivers "la transición" for a successful claim and ACK. An implementer can widen `from_wire` / `to_wire` to invent one. The same paragraph says a lost or invalid ACK retains the job and closes admission, while the RED list only closes admission for a lost ACK and only rejects a duplicate, stale, or other-principal ACK. `AdmissionBlock` has no lost-ACK reason (`JournalFailure`, `BudgetViolation`, `InvalidTransition`, `ReconciliationMismatch`, `ReconciliationUnavailable`). Closing admission on every rejected ACK, or reusing `ReconciliationMismatch`, is not what ADR-001 line 189 says (dead client, lost ACK, or exhausted budget). The plan needs to say a successful claim and ACK leave the job `Terminal`, record claim and ACK beside that state, quarantine only the substituted output, and name a new admission reason used only for a lost ACK.

## Residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. `tasks.json` is unchanged. No media HTTP, factory change, secret, deploy, tag, or WIP archive.
- Slice A's `EffectiveAttestation::Attested` is a new type and the plan forbids wiring it to `ready.rs`, the factory, or the capability. It does not include namespaces, socket family, mount/quota, or terminal state from ADR-001 lines 211-214. Those stay outside this GO. The success name must not be treated as `ReadyAttestation::Ready` in a later slice; this plan already says not to wire it.
- Slice C's RED list is rejection-only (non-root config, lax mode, wrong socket owner, worker or unknown peer, unknown opcode). A positive root-owned accept path cannot run in the unprivileged `media-broker` job. The plan does not tell the implementer to relax ownership to the current euid. That split is testability, not a second owner bug, as long as the root-owned rejection stays.
- `origin/master` at review time is the merge-base `cd03d5df`. This review did not run `cargo` or Maven.

## Conclusion

CHANGES_REQUIRED for exact head `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` over merge-base `cd03d5df4ab297329233eb55d35610dacc1a0290`. Verify `46532814565` is 7/7 on that head. `git diff --check` is clean. The range is docs only. The #499 approving receipts match `gh pr view 499` and Verify `46526675944`, the superseded files are blob-identical to the `CHANGES_REQUIRED` receipts on `origin/master`, and STATUS, progress, meta, `plan.md`, and `tasks.json` do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7. Slice A and slice C match the broker and ADR-001 and stay clear of `Ready`. Slice B does not: it requires root ownership of worker-written `output.bin`/`result.bin` (P2) and leaves the success state and the admission-close trigger unspecified against `JobState::allows` and `AdmissionBlock` (P3). This verdict is not the GO to implement A, B, or C.
