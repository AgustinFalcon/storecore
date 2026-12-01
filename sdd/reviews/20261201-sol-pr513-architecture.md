VERDICT: APPROVED

## Evidence identity

- provider: the agent runtime. The communication identity is Grok 4.7 (SpaceXSI). `cursor-cloud` `run-info` returned `originalModelName: null` and no provider string
- model: Grok 4.7, from that communication identity. `run-info` did not expose a separate model id
- effort: not exposed. `run-info` has no effort field. This receipt does not invent a label
- lane: architecture
- independent of the security lane for this head. `sdd/reviews/20261201-sol-pr513-security.md` was not read. The carried #512 receipts were read only to confirm they still open `VERDICT: APPROVED` for head `d71e2abb4961e5c011aada0627a66ca3f98894d1`
- PR: #513, `TASK-005 slice C: root-owned daemon skeleton and closed dispatch`
- URL: https://github.com/AgustinFalcon/storecore/pull/513
- branch: `cursor/media-task005-slice-c-daemon-a0e4`
- head SHA: `d849f0179608f5f4add2bb085c5630333e2d98d6` (`git rev-parse HEAD` in `/workspace`, rechecked after the RED worktree was removed). Matches `gh pr view 513` `headRefOid` and Verify `head_sha`
- base SHA: `a846da7429798c70a1d6f20d6a324706266a7503` (`git rev-parse origin/master` after `git fetch origin master`). Matches the PR base
- three-dot range: `origin/master...HEAD`. Three commits: `b4e7aef5b6dd593eb36b51cc6d494a65fb363221` RED, `f1e996e616b32f388e565473be68cd411cc9b483` implementation, `d849f0179608f5f4add2bb085c5630333e2d98d6` docs plus the #512 receipts
- diff stat: 9 files changed, 1900 insertions(+), 0 deletions. `git diff --check origin/master...HEAD` exited 0. `plan.md` and `tasks.json` are absent from the name list; a path-limited diff of those names is empty
- RED check used a detached worktree at `b4e7aef5` (`/tmp/pr513-red`, `CARGO_TARGET_DIR=/tmp/pr513-red-target`), removed with `git worktree remove --force` afterward. `/workspace` stayed at `d849f017`. This file is untracked and was not staged

## PR intent and SDD why

The title and body match the assignment. Under `reviews_as_go`, the approving plan reviews are the GO for slices A, B, and C in order. Slice B is on master `a846da74` (#512, head `d71e2abb`, Verify `46591161812` 7/7). Both carried receipts still open `VERDICT: APPROVED` for that head. This PR implements slice C only: the binary `storecore-media-broker`, a root-owned config loader, a mode `0600` Unix socket, `SO_PEERCRED` against the configured backend, and dispatch of the opcodes already in `protocol.rs`.

`sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` Slice C (unchanged in this range) requires a daemon binary whose loader reads backend uid/gid, paths, and limits; a root-owned Unix socket of mode `0600`; `SO_PEERCRED` against that uid/gid; rejection of the worker uid; and dispatch only of the closed operations already defined in `protocol.rs`. Unknown operations and unknown framing fail closed before effects. The config file and each parent are opened with `O_NOFOLLOW` from an already verified directory, must be a regular file or a directory, must be owned by root, and must carry no group or other permission bit, the same mask as the journal. The socket directory meets that rule before bind. The socket is created under a restrictive umask inside that private directory and, after bind, is checked with `fstatat` without following symlinks for root ownership and mode `0600`. A later chmod or path replacement does not relax authentication: each connection is authenticated by `SO_PEERCRED` against the configuration. The client helper, the install unit, the production runtime adapter, and `Ready` are out. `plan.md` and `tasks.json` stay unchecked.

`AGENTS.md` still limits the core to the explicit WIP contract and forbids deploy, secrets, tags, and publish. The top of `sdd/STATUS.md` records this slice as in implementation, carries the #512 receipts, and leaves `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, and #7 open.

## Hosted Verify and focused validations

Hosted Verify run `46599412501` is `completed` / `success`, event `pull_request`, workflow Verify, display title of this PR, on exact head `d849f0179608f5f4add2bb085c5630333e2d98d6`. Re-checked at 2026-12-01T08:05:52Z after `backend` and `media-broker-pid1` left `in_progress`. 7/7 jobs `success` / `completed`:

- repository-hygiene `142476558476` (completed 07:34:17Z)
- backend `142476652245` (completed 07:52:18Z)
- productive-routes-real-e2e `142476652273` (completed 07:40:41Z)
- media-broker-pid1 `142476652207` (completed 08:05:51Z; the PID 1 step itself completed `success` at 08:05:48Z)
- media-broker `142476652174` (completed 07:35:39Z; format/lint/tests, licenses, SBOM, and CVE steps all `success`)
- frontend `142476652279` (completed 07:39:36Z)
- unified-access-real-e2e `142476652285` (completed 07:41:55Z)

Local checks used `cargo +1.100.0` in `backend/media-broker` (`rust-toolchain.toml` channel `1.100.0`):

- `fmt --check --all` exited 0
- `clippy --all-targets -- -D warnings` exited 0 (`CARGO_TARGET_DIR=/tmp/pr513-target`)
- `test --all-targets`: lib `187 passed; 0 failed; 46 ignored`; binary `storecore-media-broker` `0` tests; `pid1_mmap_after_seal` `1` ignored; `protocol_vectors` `5` passed; `snapshot` `6` passed; `transport` `4` passed

RED at `b4e7aef5`: `open_with_owner`, `bind_with_owner`, and `serve_connection` return `Unavailable` before a trust decision, and `run` returns `0`. `cargo +1.100.0 test --lib` reported `162 passed; 25 failed; 46 ignored`. The 25 failures are exactly the new `config::tests`, `listen::tests`, and `service::tests`. They assert `Ownership`, `Permissions`, `Symlink`, `NotRegular`, `RootIdentity`, `WorkerIsBackend`, `Parse`, `Exists`, `PeerDenied`, `RejectedFrame`, `Ok(Rejected)`, or exit code `1`, and the stubs return `Unavailable` or `0`.

## Review

The binary is `backend/media-broker/src/bin/storecore-media-broker.rs`. It calls `service::run` and exits with that code. `lib.rs` and the binary forbid unsafe code. The crate stays `linux` only. No new dependency and no workflow change.

`DaemonConfig::load` always passes `ROOT_OWNER` (`0`). `open_with_owner` is private to the module. The unprivileged job therefore cannot satisfy production `load`: `production_load_rejects_a_tree_the_runner_owns` expects `Ownership`. The same walker is what the fixture-uid tests use for mode, symlink, and identity. The walk opens `/` and then each component with `openat` and `O_NOFOLLOW`. The config file must be a regular file, `nlink == 1`, owned by the expected uid, with `st_mode & 0o077 == 0`. That is the journal directory mask (`journal.rs` rejects `st_mode & 0o077` on the journal root). The bytes are read from the held descriptor and the same device, inode, and size are required after the read. The closed key set is the thirteen identity, path, and budget keys. `BudgetLimits::create` rejects a zero limit. Backend and worker uid and gid `0` are `RootIdentity`. Naming the worker uid as the backend is `WorkerIsBackend`. Socket parent, journal path, and mount root are opened as directories on the same walker before the config is returned.

Ancestor handling of `/` and `/tmp` matches the plan. The plan's journal mask on every parent cannot be met by `/` (`0755`) or `/tmp` (`1777`). The implementation keeps that mask on the private boundary: the config file, its immediate parent, and the socket, journal, and mount directories. A one-component path treats `/` as that strict parent, so a normal root filesystem rejects it. Directories above the private directory must be owned by root or the expected uid, and group or other write is rejected unless the sticky bit is set. `a_world_writable_ancestor_without_sticky_is_rejected` covers the non-sticky case, and the private fixtures under the sticky temp directory load. That is the plan's replacement rule for ancestors that cannot be mode `0700`. It is the behavior in `config.rs`, `sdd/STATUS.md`, and `progress.md`.

`bind_for_daemon` also fixes the owner at uid `0` and rejects a runner-owned directory. The socket is bound through `/proc/self/fd/<dirfd>/<name>` under umask `0177`, which is restored before the function returns, then `fchmod` to `0600`. The sockfs-versus-directory-inode note matches the plan. The plan asks for `fstatat` without following symlinks, root ownership, and mode `0600`, and for a replacement between bind and that check to be detected. Linux `fstat` of the socket descriptor is the sockfs inode, so the code records `statat(AT_SYMLINK_NOFOLLOW)` on the held directory fd and compares that device and inode, `FileType::Socket`, `st_mode & 0o7777 == 0o600`, and uid. `confirm_bound` runs before `listen` and again after it. The chmod test and the rename-and-rebind test pass against that directory entry. A symlink at the socket name is not followed (`Exists`, target bytes unchanged). A later path chmod does not replace `SO_PEERCRED`: `serve_connection` calls `socket_peercred` before `recvmsg`.

Peer authentication matches the plan. Worker uid, any other uid, or a different gid returns `PeerDenied`, sends that result, and does not call the effect. The worker-uid test still reads the original frame from the broker side, so the denial happens before the frame is consumed. The accept loop drops that connection and continues.

Dispatch matches the closed set in `protocol.rs`: wire values `1` `SealInput`, `2` `AckOutput`, `3` `ClaimOutput`. `BrokerRequest::decode` rejects any other opcode, so an unknown opcode never reaches `Effect`. `serve_connection` still has an `Unknown` arm that rejects the frame. A short frame, a truncated or unexpected ancillary message, a `ClaimOutput` or `AckOutput` that carries a descriptor, and a `SealInput` without exactly one descriptor return `Rejected` and leave `effect.calls` at `0`. A recognized operation is dispatched once. The binary constructs `ClosedDispatcher` per connection. Its `seal`, `claim`, and `acknowledge` return `Rejected` and do not call the journal, mounts, or systemd. `reconcile_lost_ack` remains a function on the store in `output.rs`. It is not a `BrokerOperation` and `service.rs` does not call it.

`ClosedDispatcher` answering `Rejected` with no journal, mount, or systemd effect is in scope. The production runtime adapter, the client helper, the install unit, and `Ready` are explicitly out. `ready.rs`, the factory, and the capability are unchanged. The existing `BrokerDaemon` still starts transient units for the library path and is not wired into this binary.

## Findings

- P0: none
- P1: none
- P2: none
- P3: none

## Residuals

The client helper, the install unit, the production runtime adapter, and `Ready` stay out. Loaded limits and the journal and mount directories are checked at startup; the directory descriptors are then dropped, and `ClosedDispatcher` does not allocate, open the journal, or start units. The unprivileged `media-broker` job still cannot create a uid-0 inode; production `load` and `bind_for_daemon` reject that tree, and the mode, symlink, and identity tests pass the fixture uid through the same checker. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, and #7 stay open. No HTTP, secrets, deploy, or Cloudinary.

## Conclusion

Slice C on `d849f0179608f5f4add2bb085c5630333e2d98d6` matches the plan: root-owned config, private-directory mask, ancestor rule for `/` and `/tmp`, mode `0600` socket checked on the directory inode, `SO_PEERCRED` before the frame, worker uid rejected, and only `SealInput`, `ClaimOutput`, and `AckOutput` dispatched. Unknown framing has no effect. `ClosedDispatcher` is the correct fail-closed stand-in while the production adapter is out. Verify `46599412501` is 7/7 on this head. No P0–P3.
