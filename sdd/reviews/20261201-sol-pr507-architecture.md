VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast
- effort: medium
- lane: architecture
- independent of the security lane. No in-progress security receipt for this head was read
- PR: #507, `feat(media-broker): TASK-005 slice A — closed effective worker attestation`
- URL: https://github.com/AgustinFalcon/storecore/pull/507
- branch: `cursor/media-task005-slice-a-attestation-a0e4`
- head SHA: `33100e836591facda31a271d6eec89564a615d1f` (`git rev-parse origin/cursor/media-task005-slice-a-attestation-a0e4` after `git fetch origin cursor/media-task005-slice-a-attestation-a0e4 master`). Matches `gh pr view 507` `head.sha` and Verify `headSha`
- base SHA: `1651228ade2f02b4290e2f411ef0f61f9516e3b6` (`git rev-parse origin/master`). Matches the PR base. `git merge-base --is-ancestor 83c5a1a9f10f45af51162940480b8f5e5a0783c1 origin/master` is true; that tip is `Merge pull request #501`
- three-dot range: `origin/master...origin/cursor/media-task005-slice-a-attestation-a0e4` (3 commits: `b8558f10` RED, `728bdad7` implementation, `33100e83` receipts). 13 files, +1795/−10
- commands ran in scratch worktree `/tmp/pr507-arch` (detached at the head, restored there after the RED checkout). The worktree was removed with `git worktree remove --force /tmp/pr507-arch`. This file is untracked and was not staged

## PR intent and SDD why

PR title and body match the assignment. Under `reviews_as_go`, the approving #501 reviews (head `83c5a1a9`, Verify `46556357337` 7/7) are the GO for slice A only. The body adds `backend/media-broker/src/attestation.rs` (`EffectiveAttestation::{Attested, Unavailable, Unknown}`), makes the `dbus.rs` worker limit constants `pub(crate)` without value changes, and does not wire `Attested` to `Ready`, the factory, or the capability. It persists the #501 approving receipts and keeps earlier rounds as `...-<sha>-superseded.md`. It says no `plan.md` / `tasks.json` checkbox changes, and that `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, and #7 stay open.

`AGENTS.md` still limits the core to explicit WIP contracts and forbids deploy, secrets, tags, and publish. `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` Slice A (on this head, unchanged as a plan) requires a pure Rust closed type and a parser of D-Bus unit properties plus cgroup v2 file contents covering UID/GID, `NoNewPrivileges`, `PrivateNetwork` / `PrivateTmp` / `PrivateDevices`, `RestrictAddressFamilies` with the same closed reading as `ready.rs`, `KillMode`, swap, `memory.max`, `memory.oom.group`, `pids.max`, CPU, RLIMIT, and the runtime digest, each against the approved value. Absence, `Unknown`, a laxer value, an ambiguous parse, or an unreadable file is `Unavailable`. The cgroup root is injectable. `Attested` is not `ReadyAttestation::Ready` and this slice does not change `ready.rs`, the factory, or the capability. `assert_worker_cgroup_v2` may be reused only if `media-broker-pid1` coverage is not weakened. The common gate requires hosted Verify 7/7 including `media-broker` and `media-broker-pid1`, RED-first tests, and no checkbox or `Ready` wiring.

ADR-001 (unchanged in this range) still requires the live unit and the real cgroup v2 files for that same property set, plus mount/quota and terminal state, before `Ready`. The plan explicitly leaves mount/quota and terminal state out of slice A.

## Hosted Verify and focused validations

- Hosted Verify run `46562030745` is `success` / `completed`, event `pull_request`, workflow Verify, branch `cursor/media-task005-slice-a-attestation-a0e4`, display title of this PR, on exact head `33100e836591facda31a271d6eec89564a615d1f`. 7/7 jobs `success`: repository-hygiene `142351640592`, media-broker `142351732925`, unified-access-real-e2e `142351732965`, media-broker-pid1 `142351732968`, productive-routes-real-e2e `142351732991`, backend `142351732997`, frontend `142351733050`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46562030745
- `git diff --check origin/master...HEAD` exited 0
- `git diff` of `ready.rs`, `plan.md`, `tasks.json`, and `.github/workflows/verify.yml` on that range is empty. `plan.md` still has `[ ]` for TASK-005 (line 19), `003B-4B-3` (line 87), `MEDIA-NORMALIZE-003B-4C` (line 92), and `MEDIA-NORMALIZE-004` (line 96). `tasks.json` still has TASK-005 `"status": "pending"` and TASK-006 through TASK-015 `pending`
- In `/tmp/pr507-arch/backend/media-broker` on `33100e83`, uid 1000: `cargo +1.100.0 fmt --all -- --check` exited 0; `cargo +1.100.0 clippy --locked --all-targets -- -D warnings` exited 0; `cargo +1.100.0 test --locked --all-targets` exited 0. Lib binary: 122 passed, 0 failed, 46 ignored. Integration binaries: `protocol_vectors` 5 passed, `snapshot` 6 passed, `transport` 4 passed, `pid1_mmap_after_seal` 1 ignored
- RED-first: detached the worktree at `b8558f10` (`test(media-broker): RED matrix for the effective worker attestation (slice A)`). `cargo +1.100.0 test --locked --lib attestation` exited 101: 25 tests, 2 passed (`from_wire_is_closed`, `attested_is_not_ready`), 23 failed with `left: Unknown` against `Attested` or `Unavailable`. Head was restored to `33100e83` before the worktree was removed
- `git grep EffectiveAttestation` / `attestation::` outside `attestation.rs` has no matches. `pub mod attestation` is the only lib.rs change

## Review

`evaluate` returns `Attested` only when three checks all hold, and `Unavailable` otherwise. It never returns `Unknown`. `Unknown` is only `from_wire` for a token other than `ATTESTED` or `UNAVAILABLE`. That matches the plan (a dependency `Unknown` becomes `Unavailable`) and the module docs.

The property matrix is a fixed 21-name list plus `ControlGroup`, each required exactly once via `single_value` (a second entry, `Unknown`, or `Unreadable` drops the name). Rules:

- `User` / `Group` are strict `u64` decimals of the approved non-zero uid/gid. `uid == 0` or `gid == 0` fails before the rules. `worker_properties` sets those keys from `spec.worker().worker().uid()/gid().to_string()`
- `NoNewPrivileges`, `PrivateNetwork`, `PrivateTmp`, `PrivateDevices` must be the string `yes`, the same primary `systemctl` text the PID 1 helpers assert
- `RestrictAddressFamilies` and `CPUQuotaPerSecUSec` call `ReadyAttestation::from_effective` unchanged (`ready.rs` is not in the diff), holding the other argument at the reference (`1000000` or `~AF_INET AF_INET6`). The closed reading therefore accepts the same 100% spellings (`1000000`, `1s`, `1 s`, `1000000us`, `1,000,000`) and the same inet deny-list, including a non-inet allow-list such as `AF_UNIX AF_NETLINK`. An allow-list that still names `AF_INET` or `AF_INET6`, a one-sided deny-list, `~`, or an unknown token is `Unavailable`. The test locks that
- `KillMode` is `control-group`, `DynamicUser` is `no`, `MemoryMax` / `TasksMax` / the eight `Limit*` constants are the same `dbus.rs` values (`192 MiB`, `64`, `1024`, `64`, `0`, `MOUNT_BYTES`, `12`, `32 * MemoryMax`, that same value, `8 MiB`). `MemorySwapMax` is `0`. `strict_decimal` rejects empty, non-digits, a sign, whitespace, a newline, leading zeros, and `u64` overflow. A larger decimal is the laxer case the tests use; any other decimal, including a tighter ceiling, also fails equality
- cgroup files are read from an injectable root. `ControlGroup` must be absolute, non-empty, plain components (`Component::Normal` only, so `.`, `..`, and empty segments fail), and its last component must be the approved unit name. The root and each component open with `O_DIRECTORY|O_NOFOLLOW`. Each of `memory.max`, `memory.swap.max`, `memory.oom.group`, `pids.max`, and `cpu.max` opens with `O_NOFOLLOW|O_NONBLOCK`, must be a regular file, at most 64 bytes, one line, optional single trailing newline. Decimals must equal `WORKER_MEMORY_MAX_BYTES`, `0`, `1`, and `WORKER_TASKS_MAX`. `cpu.max` must be `<quota> <period>` with `period > 0` and `quota == period` (100%). `max`, a 200% quota, a 50% quota, a double space, or a third field fail. Symlinked root, symlinked path component, symlinked or directory interface file, missing file, and mode `000` (this run was uid 1000, so the early-return for root did not skip the assertion) are `Unavailable`
- runtime `Err(RuntimeError)` or a java/jar digest other than the approved pair is `Unavailable`

Those are the same numbers `assert_worker_cgroup_v2` asserts for `memory.max`, `memory.swap.max`, and `pids.max`. The helper does not read `memory.oom.group` or `cpu.max`; this module adds those reads in the pure parser and does not edit the helper or the ignored PID 1 tests. `memory.oom.group == 1` matches `oom_worker_cgroup`, which writes that byte because `MemoryOOMGroup` stays out of `worker_properties` (`PropertyReadOnly`). Requiring the file to be `1` is fail-closed and is the value the plan names; it does not pretend `StartTransientUnit` sets the property.

`Attested` is not turned into `Ready`. `from_wire("ATTESTED")` on `ReadyAttestation` stays `Unknown`. Factory and capability sources are outside the diff. Constants changed visibility only (`const` → `pub(crate) const`); the numeric expressions are the same. Idiom matches the crate: `#![forbid(unsafe_code)`, `rustix` `open` / `openat` / `fstat` / `NOFOLLOW` as in `runtime.rs`, closed enums, and string readings shaped like `ready.rs`.

The 25-test matrix covers the plan's RED list: full valid fixture, absent property (every name, including `ControlGroup`), absent cgroup file, `max` / non-numeric / overflow / leading zero / whitespace, laxer decimal, dependency `Unknown` and `Unreadable`, duplicated names, root uid/gid, namespaces and `NoNewPrivileges` other than `yes`, socket families absent or laxer, `KillMode`, CPU quota, `cpu.max`, oom group `0`, symlink and non-regular files, unreadable file, bad cgroup path, and runtime error or digest swap. The positive allow-list `AF_UNIX AF_NETLINK` is asserted `Attested`, which is the `ready.rs` closed reading rather than a second, stricter parser.

Receipts: `sdd/reviews/20261130-sol-pr501-architecture.md` and `sdd/reviews/20261130-sol-pr501-security.md` both open `VERDICT: APPROVED` and name head `83c5a1a9f10f45af51162940480b8f5e5a0783c1`. The three-dot diff adds the `4e04806a`, `2eb7c5f2`, and `883c35a6` superseded pairs and does not touch the `a9aaae36` pair already on master. Those files still open with the verdict of that round: architecture `CHANGES_REQUIRED` for all three heads; security `CHANGES_REQUIRED` for `4e04806a` and `APPROVED` for `2eb7c5f2` and `883c35a6`, each naming its own head SHA. `progress.md` says those two security approvals did not count because the architecture lane of the same head asked for changes. That matches the files. `STATUS.md` records master `1651228` as the #501 merge, names the same head and Verify `46556357337`, describes this module's matrix, and states it does not wire `Ready` and does not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, or #7. `progress.md` matches the RED counts (23 of 25) and the lib result (122 passed, 46 ignored).

## Findings

- P0: none
- P1: none
- P2: none
- P3: none

## Residuals

- Slice A is unwired. `ReadyAttestation::Ready`, the factory, and the capability are unchanged. Mount/quota and terminal state stay out, so ADR-001's full attestation paragraph is not satisfied and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, and #7 stay open. Live D-Bus property reads and the production runtime adapter are not in this diff.
- `worker_properties` still has no `MemoryOOMGroup` (PID 1 rejects it as `PropertyReadOnly`). `Attested` requires the cgroup file `memory.oom.group` to be `1`. A later wiring against an unmodified unit cgroup stays `Unavailable` until that file is `1`.
- The matrix does not re-check every other `worker_properties` key (`ProtectSystem`, `ReadWritePaths`, `KillSignal`, `RestrictRealtime`, `LockPersonality`, `ProtectKernel*`, `ProtectControlGroups`, `ProtectHostname`, `RestrictSUIDSGID`, `ProtectClock`). The slice plan does not list them. `DynamicUser=no` is an additional closed reading; the start vector does not set that key, and a missing reading is `Unavailable`.
- Boolean and rlimit strings are exact (`yes`, a single decimal). Some ignored PID 1 helpers also accept `true` or a `soft:hard` `systemctl` spelling (`1024:…`). Those spellings are `Unavailable` here. That is fail-closed and matches a D-Bus decimal / `yes` reading; the live adapter that would normalize `systemctl` text is out of scope.
- `from_wire("ATTESTED")` yields `Attested` without `evaluate`, the same shape as `ReadyAttestation::from_wire`. Nothing in the crate feeds that token into `Ready` or the capability.
- `meta.md`'s gate paragraph still describes the A/B/C plan as documentation and does not narrate this module. `STATUS.md` and `progress.md` do. `meta.md` is outside the diff.
- The unreadable-cgroup test returns immediately when euid is 0. This run was uid 1000, so the `000` mode assertion executed.

## Conclusion

APPROVED for exact head `33100e836591facda31a271d6eec89564a615d1f` over base `1651228ade2f02b4290e2f411ef0f61f9516e3b6`. Verify `46562030745` is 7/7 on that head, including `media-broker` and `media-broker-pid1`. `git diff --check` is clean. fmt, clippy `-D warnings`, and `cargo test --locked --all-targets` passed in the worktree (122 lib tests, 46 ignored). The RED commit fails 23 of 25 attestation tests. The matrix covers every property the slice A plan names, reuses `ready.rs` for CPU and address families, reads cgroup files from an injectable root with `NOFOLLOW`, and fails closed. `ready.rs`, `plan.md`, and `tasks.json` are unchanged. The canonical #501 receipts are `APPROVED` for `83c5a1a9`; the superseded files still carry their earlier verdicts. This verdict is not a GitHub approval and does not close TASK-005 or `003B-4`.
