VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast, authorized substitute for gpt-5.6-sol-medium
- effort: medium
- lane: security
- independent of the architecture lane. `sdd/reviews/20261130-sol-pr501-architecture.md` was not read
- PR: #501, `docs(media): plan TASK-005 broker slices A/B/C and persist PR #499 receipts`
- URL: https://github.com/AgustinFalcon/storecore/pull/501
- branch: `cursor/media-task005-slices-plan-a0e4`
- base branch: `master`
- base SHA: `cd03d5df4ab297329233eb55d35610dacc1a0290` (`git merge-base origin/master origin/cursor/media-task005-slices-plan-a0e4`). After `git fetch origin master cursor/media-task005-slices-plan-a0e4`, `git rev-parse origin/master` is the same SHA (`Merge pull request #499`)
- head SHA: `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` (`git rev-parse origin/cursor/media-task005-slices-plan-a0e4`; `gh pr view 501` `headRefOid`). Matches the assigned head. Not NO-GO
- exact diff range: `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` = `cd03d5df4ab297329233eb55d35610dacc1a0290...a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. One commit: `a9aaae36`
- diff stat: 9 files changed, 410 insertions(+), 83 deletions(-)
- name-status: `M` `sdd/STATUS.md`, both canonical #499 receipts, `plan.md`, `progress.md`, `meta.md`; `A` `task-005-slices-abc.md` and both `...-15afa581-superseded.md` receipts. No `src/main`, test, broker, factory, pom, workflow, ADR, or `tasks.json` path
- `git diff --check origin/master...origin/cursor/media-task005-slices-plan-a0e4` exited 0 with no output
- hosted Verify run `46532814565` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, branch `cursor/media-task005-slices-plan-a0e4`, on exact head `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142250889440`
  - media-broker-pid1 `142251020496`
  - unified-access-real-e2e `142251020500`
  - media-broker `142251020548`
  - backend `142251020557`
  - frontend `142251020562`
  - productive-routes-real-e2e `142251020708`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46532814565
- no checkout, commit, push, or merge was performed for this review. Refs were read with `git rev-parse` / `git diff`. This file is untracked and was not staged
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7. It does not grant the `reviews_as_go` implementation GO

## PR intent and SDD why

`gh pr view 501` title and body match the assignment. The body adds `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` for three broker slices and persists the approving #499 receipts of head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, keeping the `CHANGES_REQUIRED` receipts of `15afa581` as `...-15afa581-superseded.md`. It says those old receipts do not count as approval. Under the user decision `reviews_as_go`, approval of this docs-only plan (hosted Verify 7/7 and two real reviews `APPROVED` with no P0–P3 on the exact head) would count as the GO to implement A, then B, then C, one PR per slice from fresh master. The body says no checkbox, `tasks.json`, code, HTTP, secret, deploy, tag, publish, Cloudinary, or `Ready` wiring, and that `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. The GitHub test-plan boxes stay `[ ]`.

`AGENTS.md` forbids deploy, secrets, tags, and publish. `.cursor/rules/pr-dual-sol-review.mdc` requires two independent medium-effort reviews, recorded SHAs, and forbids calling CI green when jobs did not run. This range is the plan those later slice PRs would implement. It does not check a plan box and does not move the WIP to `sdd/features/`.

ADR-001 lines 150–225 (`sdd/wip/20261116-catalog-media-upload-and-variant-gallery/2-technical/adr/ADR-001-isolated-image-normalizer.md`, unchanged in this range) are the security contract: root-owned socket that is not world-accessible, `SO_PEERCRED` against the backend UID/GID in a root-owned config, reject the worker UID, durable principal plus boot-id plus monotonic revision with compare-and-set, no client commands/paths/unit names/properties, unknown opcode/state before effects, claim only of terminal artifacts whose owner/mode/size/digest were attested, lost ACK closes admission, and absence/unknown/laxer/unreadable attestation values produce `Unavailable`.

## Hosted Verify and focused validations

Commands run, and results:

- `git fetch origin master cursor/media-task005-slices-plan-a0e4` succeeded. `git rev-parse origin/cursor/media-task005-slices-plan-a0e4` → `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`. `git merge-base` and `git rev-parse origin/master` → `cd03d5df4ab297329233eb55d35610dacc1a0290`
- `gh pr view 501` → open, base `master`, head `cursor/media-task005-slices-plan-a0e4` / `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a`, 9 files, 410 additions, 83 deletions, one commit `a9aaae36`
- the full `git diff origin/master...origin/cursor/media-task005-slices-plan-a0e4` was read (9 files, 410 insertions, 83 deletions)
- `git diff --check` on that range exited 0 with no output
- `git diff --name-status` does not include `tasks.json`. `git rev-parse` of `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/tasks.json` on `origin/master` and on the PR head is the same blob `217a914bf9d1a6c97e54c87b502921ce17884273`. On the head, TASK-005 stays `"status": "pending"`. `plan.md`'s only hunk is the pointer line `Plan de slices A/B/C del broker: task-005-slices-abc.md`. On the head, `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `003B-4B-4` (line 90), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). No added line flips a gate checkbox to `[x]`
- superseded blobs are identical to the canonical files on `origin/master`:
  - `origin/master:sdd/reviews/20261130-sol-pr499-architecture.md` and `origin/cursor/media-task005-slices-plan-a0e4:sdd/reviews/20261130-sol-pr499-architecture-15afa581-superseded.md` are both `796581bb080c15351c3f0620056b3ad5f3d86424`
  - `origin/master:sdd/reviews/20261130-sol-pr499-security.md` and `origin/cursor/media-task005-slices-plan-a0e4:sdd/reviews/20261130-sol-pr499-security-15afa581-superseded.md` are both `9719bb2eb447eeeea750dce3e179e7201b454c7a`
  - both superseded files open `VERDICT: CHANGES_REQUIRED` and name head `15afa58102d15e97d45995ada06a38f060fa340d`
- the approving receipts on the PR head open `VERDICT: APPROVED` and name head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, and Verify `46526675944` with job ids repository-hygiene `142229427211`, frontend `142229551380`, unified-access-real-e2e `142229551480`, backend `142229551500`, productive-routes-real-e2e `142229551516`, media-broker-pid1 `142229551627`, media-broker `142229551724`. Their blobs are `32648edb6ef087607cdc25efdc313be953d8b4a3` (architecture) and `c22218f9f14c1dc715da974dd407102aae044084` (security)
- `gh pr view 499` → `MERGED`, title `docs(media): persist PR #490 reviews and close out the adversarial corpus`, base `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6`, head `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, merge `cd03d5df4ab297329233eb55d35610dacc1a0290`, `mergedAt` `2026-11-30T23:01:02Z`. Those SHAs match STATUS, progress, and both approving receipts
- `gh run view 46526675944` → `success` / `completed`, event `pull_request`, name Verify, display title of PR #499, head branch `cursor/media-pr490-closeout-a0e4`, headSha `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40`, URL `https://github.com/AgustinFalcon/storecore/actions/runs/46526675944`. The seven job ids and names match both approving receipts. This review did not re-run the commands those receipts narrate beyond this identity check
- `gh run view 46532814565` → the 7/7 result listed above, on this PR's head
- added lines were scanned for token, password, secret, api key, credential, and cloud-host material. Matches are the words "secret" / "secretos" / "Cloudinary" in prose that says those stay closed, plus public `https://github.com/AgustinFalcon/storecore/...` pull and Actions URLs inside the persisted #499 receipts. No credential, token, or deployment hostname was added
- ADR-001 lines 150–225 were read. For the plan's citations, `backend/media-broker/src/protocol.rs`, `transport.rs`, `ready.rs`, and the `transition` / `quarantine_and_latch` paths in `store.rs` were read on this head (those sources are not in the diff). `protocol.rs` is a fixed 72-byte request (operation, job id, revision, digest, size) with no path or command field. `BrokerOperation::from_wire` maps unknown opcodes to `Unknown` and `decode` rejects them. `transport.rs` `receive_request` compares `SO_PEERCRED` UID and GID to `ExpectedPeer` before reading the frame. `ready.rs` `from_effective` returns `Ready` only for 100% `CPUQuotaPerSecUSec` and a `RestrictAddressFamilies` deny of `AF_INET`/`AF_INET6`; other cases return `Unavailable`. `store.rs` `transition` rejects a principal or boot-id mismatch and latches admission on `Quarantined`

This review did not run Maven, `cargo`, or the broker tests.

## Review

The range is documentation only. It does not change the engine, broker, factory, HTTP surface, workflows, or ADR. STATUS, progress, and meta name the #499 merge and the new plan, and they say the slices do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or #7, and do not enable HTTP, secrets, deploy, Cloudinary, or `Ready`. `meta.md` still says there is no live GO for Cloudinary, credentials, HTTP upload, deploy, or external homologation. The `reviews_as_go` sentence is conditional on Verify 7/7 and two approving reviews of this plan. It does not claim those reviews already exist, and the PR test-plan boxes are still unchecked. That does not overstate the current security posture of the broker.

The #499 evidence in this PR matches GitHub. The approving receipts record head `653c69d8`, not this PR's head, and they record run `46526675944`, which is 7/7 on that head with the job ids they list. The superseded files are byte-identical to the `CHANGES_REQUIRED` blobs still named at the canonical paths on `origin/master`. STATUS's merge SHA `cd03d5df` matches `gh pr view 499`. Nothing in the new prose claims a Verify run or a review that was not checked above. The approving receipts still say, as notes from the #499 review, that the write was not committed at that time. This PR is what commits them. They do not pretend to review `a9aaae36`.

What the plan already pins, against ADR-001 lines 150–225:

- Slice A maps absence, an unknown dependency value, a laxer value, an ambiguous parse, and an unreadable file to `Unavailable`, and its RED test says a missing property cannot be `Attested`.
- Slice B allows claim only for `Terminal`, names `output.bin` and `result.bin` rather than a client path, requires `NOFOLLOW` plus root owner, exact mode, size, and digest, rejects another inode, another owner, another mode, truncation, and a different digest, and rejects a duplicate ACK, a stale revision, and another principal. A lost or invalid ACK keeps the job and closes admission. No path deletes evidence without an ACK. Cleanup, unmount, PID 1, and real D-Bus are out of the slice.
- Slice C requires a root-owned config, rejects a config file or directory that is not root-owned or is writable by others, binds a Unix socket mode `0600` and root-owned, checks `SO_PEERCRED` against the configured UID and GID, rejects the worker UID and an unknown UID with `PeerDenied`, and fails closed on an unknown opcode before effects. The client helper, the systemd unit, the production runtime adapter, and `Ready` are out of the slice.
- The shared gate keeps `plan.md` / `tasks.json` unchecked and keeps `Ready`, the Spring factory, and the capability closed. HTTP, Cloudinary, secrets, deploy, tag, publish, TASK-006 through TASK-015, and the open gates stay outside the plan.

Those statements are fail-closed where they are specific. Under `reviews_as_go` they become the implementation contract, and three holes in that contract would still let a slice PR match the written RED tests while missing an ADR control.

## Findings

P0: none.

P1: none.

P2: none.

P3:

1. Slice A's success value can be `Attested` without the network-family control ADR-001 lines 211–215 require, and without the control production `ready.rs` already applies. The matrix is UID/GID, `NoNewPrivileges`, `KillMode`, swap, `memory.max`, `memory.oom.group`, `pids.max`, CPU, RLIMIT, and runtime digest. It does not name socket family / `RestrictAddressFamilies` or namespaces. The same plan's audit says production attestation evaluates `CPUQuotaPerSecUSec` and `RestrictAddressFamilies`. The RED rule "no absent property yields `Attested`" applies only to properties the matrix lists, so a missing or laxer address-family policy still fits `Attested`. "Fuera: no se cablea `ready.rs`" keeps today's check only until a later change treats this type as the effective result. The plan needs the socket-family and namespace checks in the slice A matrix, with absence, unknown, laxer, and unreadable mapped to `Unavailable`, and an explicit sentence that `Attested` does not cover mount/quota or terminal state, is not `ReadyAttestation::Ready`, and is not wired in this slice.

2. Slice B does not bind the attested bytes to the descriptor that was checked, so the `NOFOLLOW` owner/mode/size/digest rule can be implemented with a TOCTOU the RED tests do not catch. "fstat por `NOFOLLOW`" is not `open(O_NOFOLLOW)` plus `fstat` of that fd plus a digest of that same fd. A path `fstatat` followed by a second open passes "otro inode / owner / modo / truncado / digest" when the substitute is already in place before the call, and it misses a symlink or hardlink swap between the two lookups. Mode "exacto" is not defined to require a regular file, so a permission-bit compare can accept a non-regular node. The plan should require broker-derived paths only, one `O_NOFOLLOW` open, `fstat` and read of that fd, reject symlink, directory, device, fifo, and any non-regular file, and a RED case that replaces the directory entry after the first stat and before the read.

3. Slice B's authority check and its integrity-failure path are narrower than ADR-001 lines 154–156 and 206–208. CAS is specified as revision, and the ACK as the same principal and revision. Boot-id is not in the scope or the RED list. A handler can accept the same revision and principal after a different boot, and the listed tests still pass. `store.rs` `transition` already rejects boot-id mismatch; the plan does not require the new handlers to keep that check. Separately, a substituted or truncated output "deja el job en cuarentena", while only a lost or invalid ACK "cierra admisión". A job-state quarantine that does not latch admission leaves new admissions open after a failed claim. ADR-001 keeps the global gate closed on any discrepancy, and `quarantine_and_latch` already does. The RED list should reject a different boot-id the same way it rejects a stale revision, and should require admission closed after a rejected claim, not only after a lost ACK.

## Residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. `tasks.json` is byte-identical to `origin/master`. `plan.md` gains one pointer line and no checkbox change. No media HTTP, factory change, `Ready` wiring, Cloudinary GO, secret, deploy, tag, or publish.
- Slice C already requires root ownership, rejects a config that is writable by others, pins socket mode `0600`, and takes peer identity from `SO_PEERCRED` rather than the frame. It does not say the config open is `O_NOFOLLOW`, does not say group-writable (`g+w`) is rejected, and does not say the socket directory is root-owned and not group/other-writable. `protocol.rs` has no path or command field; the plan does not restate that slice B/C must not add one. Those should be explicit when the P3 text is tightened. They are the same fail-closed family as findings 2 and 3, called out here so the plan edit covers them in the same pass: config and every parent opened `NOFOLLOW`, root-owned, and not group- or other-writable; socket directory held to that rule; no new client path, command, unit name, or systemd property.
- Mount/quota and terminal-state attestation stay outside slice A. That is consistent with not closing `003B-4C` only if finding 1's sentence lands: `Attested` is not the ADR attestation and is not `Ready`.
- The approving #499 receipts still contain their contemporaneous "this write was not committed" sentences. That describes the #499 review. This PR is the commit that persists them. They are not reviews of `a9aaae36`.
- This review did not run `mvn` or `cargo`. Verify `46532814565` was read with `gh run view`, not re-executed locally.

## Conclusion

CHANGES_REQUIRED for exact head `a9aaae36ee9c37cf29b58a156f39ceeaa7cc6f9a` over merge-base `cd03d5df4ab297329233eb55d35610dacc1a0290`. Verify `46532814565` is 7/7 on that head. `git diff --check` is clean. The range is nine documentation files. The #499 approving receipts match `gh pr view 499` and Verify `46526675944` on head `653c69d8`, and the superseded `15afa581` receipts are byte-identical to the canonical blobs on `origin/master`. No secret, token, or hostname was added. No gate is closed, `tasks.json` is untouched, and `plan.md` only gains a pointer. The plan is not yet a fail-closed GO: slice A can call `Attested` without socket family or namespaces, slice B can hash a second path lookup after `fstat`, and slice B can ignore boot-id and leave admission open after a rejected claim. No P0–P2. Three P3s. This review does not authorize implementation of A, B, or C.
