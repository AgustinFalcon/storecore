VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast
- effort: medium
- lane: security
- independent of the architecture lane for this head. The untracked file `sdd/reviews/20261201-sol-pr507-architecture.md` was not read. Persisted PR #501 receipts were read only to check that the canonical pair is `APPROVED` for `83c5a1a9` and that the `-superseded` files still name their own earlier heads
- PR: #507, `feat(media-broker): TASK-005 slice A — closed effective worker attestation`
- URL: https://github.com/AgustinFalcon/storecore/pull/507
- branch: `cursor/media-task005-slice-a-attestation-a0e4`
- base branch: `master`
- base SHA: `1651228ade2f02b4290e2f411ef0f61f9516e3b6`. After `git fetch origin cursor/media-task005-slice-a-attestation-a0e4 master`, `git rev-parse origin/master` and `git merge-base origin/master origin/cursor/media-task005-slice-a-attestation-a0e4` are that SHA. GitHub records the same PR base SHA
- head SHA: `33100e836591facda31a271d6eec89564a615d1f` (`git rev-parse origin/cursor/media-task005-slice-a-attestation-a0e4`; GitHub `head.sha`). Matches the assigned head. Review commands ran in `git worktree add /tmp/pr507-sec` at that commit; the RED check used a second detached worktree at `b8558f10`. Neither worktree remains
- exact diff range: `git diff origin/master...origin/cursor/media-task005-slice-a-attestation-a0e4` = `1651228ade2f02b4290e2f411ef0f61f9516e3b6...33100e836591facda31a271d6eec89564a615d1f`. Three commits: `b8558f103123eda4ecac9eee13a1ad2619e8844d` (RED tests), `728bdad7527b1e4b344e4fa37f1c87257dcb24f6` (matrix), `33100e836591facda31a271d6eec89564a615d1f` (receipts and SDD)
- diff stat: 13 files changed, 1795 insertions(+), 10 deletions(-)
- name-status: `A` `backend/media-broker/src/attestation.rs`; `M` `backend/media-broker/src/dbus.rs`, `backend/media-broker/src/lib.rs`, `sdd/STATUS.md`, `progress.md`; `A` the canonical #501 architecture and security receipts and the six `-superseded` receipts for `4e04806a`, `2eb7c5f2`, and `883c35a6`. No `ready.rs`, factory, capability, workflow, `plan.md`, or `tasks.json` path
- `git diff --check origin/master...origin/cursor/media-task005-slice-a-attestation-a0e4` exited 0
- hosted Verify run `46562030745` is `success` / `completed`, event `pull_request`, workflow Verify, display title of this PR, branch `cursor/media-task005-slice-a-attestation-a0e4`, on exact head `33100e836591facda31a271d6eec89564a615d1f`. 7/7 jobs `success` / `completed`:
  - repository-hygiene `142351640592`
  - media-broker `142351732925`
  - unified-access-real-e2e `142351732965`
  - media-broker-pid1 `142351732968`
  - productive-routes-real-e2e `142351732991`
  - backend `142351732997`
  - frontend `142351733050`
  - URL: https://github.com/AgustinFalcon/storecore/actions/runs/46562030745
- no commit, push, or merge was performed for this review. This file is untracked and was not staged
- this review is not a GitHub approval and does not merge, retarget, or close `003B-4B-3`, `003B-4B-4`, `003B-4C`, aggregate `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, or issue #7

## PR intent and SDD why

GitHub PR #507 title and body match the assignment. The body implements TASK-005 slice A under the `reviews_as_go` GO from PR #501 (head `83c5a1a9`, Verify `46556357337` 7/7, two grok-4.7-medium-fast reviews `APPROVED` with no P0–P3). It adds `backend/media-broker/src/attestation.rs` with closed `EffectiveAttestation` (`Attested | Unavailable | Unknown`). `evaluate` takes D-Bus property readings (`Value | Unknown | Unreadable`), an injectable cgroup v2 root, a runtime digest `Result`, and an `ApprovedWorker`. `Attested` requires each matrix property once, at the broker-derived value: non-root `User`/`Group`, `DynamicUser=no`, `NoNewPrivileges`, `PrivateNetwork`/`PrivateTmp`/`PrivateDevices`, `RestrictAddressFamilies` with the closed `ready.rs` reading, `KillMode=control-group`, `MemoryMax`, `MemorySwapMax=0`, `TasksMax`, `CPUQuotaPerSecUSec` at 100%, the eight `Limit*` values, the five cgroup files under a `ControlGroup` path that is absolute, plain components, and ends in the approved unit, opened `NOFOLLOW`, regular, single-line, strict decimals, and the runtime digests. Absence, duplicates, `Unknown`, a laxer or different value, an ambiguous parse, symlinks, non-regular files, and unreadable files are `Unavailable`. `Unknown` comes only from `from_wire`. The body says `dbus.rs` constants become `pub(crate)` with the same values, `Attested` is not `Ready` and is not wired, and `ready.rs`, the factory, the capability, and `media-broker-pid1` stay unchanged. It persists the approving #501 receipts and keeps earlier rounds as unedited `...-<sha>-superseded.md`. No `plan.md` or `tasks.json` checkbox changes. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open.

`AGENTS.md` forbids deploy, secrets, tags, and publish, and limits the core to the explicit WIP contract. `sdd/STATUS.md` on this head adds an "En implementación" block that names master `1651228`, #501 head `83c5a1a9`, and the same matrix, and says the slice does not wire `Ready` and does not close those gates. `meta.md` still withholds live GO for Cloudinary, credentials, HTTP upload, deploy, and external homologation. Slice A in `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-slices-abc.md` (unchanged in this range; the plan file is not in the diff) is the contract: the closed type, the property and cgroup matrix, `Unavailable` for absence / `Unknown` / laxer / ambiguous / unreadable, an injectable cgroup root, RED first, and no weakening of the PID 1 job. The shared gate requires hosted Verify 7/7 including `media-broker` and `media-broker-pid1`, two real `APPROVED` reviews with no P0–P3, RED-first tests, and no `plan.md` / `tasks.json` checkbox, with `Ready`, the Spring factory, and the capability still closed.

## Hosted Verify and focused validations

Commands ran from `/tmp/pr507-sec/backend/media-broker` at head `33100e836591facda31a271d6eec89564a615d1f` unless noted:

- `cargo +1.100.0 fmt --all -- --check` exited 0
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings` exited 0
- `cargo +1.100.0 test --locked --all-targets` exited 0. Lib: 122 passed, 0 failed, 46 ignored. Integration: `protocol_vectors` 5 passed, `snapshot` 6 passed, `transport` 4 passed, `pid1_mmap_after_seal` 1 ignored. The 46 lib ignores and the mmap ignore remain the PID 1 harness
- RED first, detached worktree at `b8558f103123eda4ecac9eee13a1ad2619e8844d`: `evaluate` returns `Unknown` unconditionally. `cargo +1.100.0 test --locked --lib attestation` exited 101 with 2 passed (`from_wire_is_closed`, `attested_is_not_ready`) and 23 failed, each expecting `Attested` or `Unavailable` and observing `Unknown`. The implementation commit is the next commit, `728bdad7`
- `git diff --check` on the three-dot range exited 0
- `tasks.json` blob `217a914bf9d1a6c97e54c87b502921ce17884273` and `plan.md` blob `6c350c8cc5127f4b83005f1069e29db339595e52` are identical on `origin/master` and this head. The three-dot diff of those paths is empty
- `ready.rs` and `.github/workflows/verify.yml` are not in the diff. `git diff` of `dbus.rs` is only `pub(crate)` on `WORKER_MEMORY_MAX_BYTES`, `WORKER_TASKS_MAX`, `WORKER_LIMIT_NOFILE`, `WORKER_LIMIT_NPROC`, `WORKER_LIMIT_CORE`, `WORKER_LIMIT_FSIZE`, `WORKER_LIMIT_CPU`, `WORKER_LIMIT_AS`, `WORKER_LIMIT_DATA`, and `WORKER_LIMIT_STACK`. Stripping `pub(crate)` makes each added line identical to the removed line. `WORKER_CPU_QUOTA_PER_SEC_USEC` stays private at `1_000_000`. No `#[ignore]` line changes in `dbus.rs`
- added lines were scanned for password, secret, api key, private key, `AKIA`, token, hostname, and deploy. Hits are the words "secret" / "secretos" and "deploy" in prose that says those stay closed, plus public `https://github.com/AgustinFalcon/storecore/...` URLs inside persisted receipts. No credential, token, or deployment hostname was added
- canonical `sdd/reviews/20261130-sol-pr501-architecture.md` and `sdd/reviews/20261130-sol-pr501-security.md` both open `VERDICT: APPROVED` and name head `83c5a1a9f10f45af51162940480b8f5e5a0783c1` and Verify `46556357337`. The six new `-superseded` files are added only in `33100e83` and are not edited by a later commit in the range. Each still names its own head: architecture `4e04806a`, `2eb7c5f2`, and `883c35a6` open `VERDICT: CHANGES_REQUIRED`; security `4e04806a` opens `VERDICT: CHANGES_REQUIRED`; security `2eb7c5f2` and `883c35a6` open `VERDICT: APPROVED` for those heads, not for `83c5a1a9`. `progress.md` says those two security approvals did not count because architecture on the same head asked for changes. The pre-existing `a9aaae36` superseded pair is not in this diff

## Review

`evaluate` returns `Attested` only when `properties_hold`, `cgroup_holds`, and `runtime_holds` are all true. Otherwise it returns `Unavailable`. It never returns `Unknown`. `from_wire` maps `ATTESTED` / `UNAVAILABLE` and sends every other string, including `READY` and `ATTESTED ` with a space, to `Unknown`. Nothing in the crate calls `from_wire` to decide the matrix. `ReadyAttestation::from_wire("ATTESTED")` stays `Unknown` (`ready.rs` is unchanged; the test asserts it). There is no conversion from `EffectiveAttestation` to `ReadyAttestation`. `pub mod attestation` in `lib.rs` exports the module. `rg` over `backend/**/*.rs` and `backend/**/*.kt` shows no other use of `EffectiveAttestation`. The Spring factory and capability are not in the diff.

The matrix is 21 named rules plus `ControlGroup` and the runtime digests. `single_value` returns the string only when that key appears once and the reading is `Value`. Absent, a second entry (even with the same text), `Unknown`, and `Unreadable` all yield `None`, and `properties_hold` then fails. Extra keys that are not in the matrix do not satisfy a missing required key. `User` and `Group` must be the strict decimal of the approved uid and gid. If either approved id is 0, `properties_hold` returns false before the property compare, so a root `ApprovedWorker` cannot be `Attested` even when the property text matches. A non-root approved id with property `0`, `root`, a name, or a different number fails the decimal compare. `DynamicUser` must be the literal `no`. The four booleans must be the literal `yes` (`no`, `true`, `1`, `YES`, trailing space, and empty fail). `KillMode` must be `control-group`.

`strict_decimal` accepts only a non-empty ASCII digit string with no leading zero (except the single character `0`) that `u64::parse` accepts. `+`, `-`, whitespace, `max`, `infinity`, letters, an embedded newline, a leading zero on a longer string, and `18446744073709551616` are `None`. The same parser is used for the D-Bus decimal properties, `memory.max`, `memory.swap.max`, `memory.oom.group` (must be 1; 0 fails), `pids.max`, and both `cpu.max` fields. Expected memory, tasks, and the eight `Limit*` values are the `dbus.rs` constants, so a larger ceiling (the laxer direction) and any other integer fail. `MemorySwapMax` and `memory.swap.max` must be 0, so `max` fails.

CPU and address families call `ReadyAttestation::from_effective` and do not reimplement it. `Rule::CpuQuota` calls `from_effective(raw, "~AF_INET AF_INET6")`. `Rule::DenyInet` calls `from_effective("1000000", raw)`. In `ready.rs`, `from_effective` is the conjunction of `cpu_quota_is_100_percent` and `families_deny_inet`. The reference family string is a deny-list of both `AF_INET` and `AF_INET6`, and the reference quota is one of the five 100% spellings (`1000000`, `1s`, `1 s`, `1000000us`, `1,000,000`, after trim). Each call therefore reduces to the half under test, and both halves must pass. That is the same predicate as one `from_effective(cpu, families)` call. It does not accept `2s`, `1000001`, `infinity`, `100%`, an empty family list, `~`, a deny-list of only one inet family, an allow-list that contains `AF_INET` or `AF_INET6`, or an unknown token. `AF_UNIX AF_NETLINK` is `Attested` because `ready.rs` already treats an allow-list with no inet family as denying inet; the slice test locks that existing reading. `ready.rs` was not edited.

`open_worker_cgroup` requires a leading `/`, a non-empty remainder, and a final component equal to `unit.as_str()`. Empty components, `.`, `..`, and any part whose first `Path` component is not `Normal` return before `openat`. The root is `open`ed with `RDONLY | DIRECTORY | NOFOLLOW | CLOEXEC` (a symlink root fails; tested). Each component is `openat` from that directory fd with the same flags, so a symlink component cannot redirect the walk (tested for an intermediate slice link and for the unit directory itself). Interface files are `openat` with `RDONLY | NOFOLLOW | NONBLOCK | CLOEXEC`, then `fstat`; anything other than a regular file is rejected (symlink and directory are tested). The read is capped at 65 bytes and rejected above 64, so a longer file cannot be treated as its prefix. One trailing newline is stripped; an interior newline fails. `cpu.max` must be exactly two strict decimals separated by one space, with a non-zero period equal to the quota (`max`, a second CPU, a half CPU, `0 0`, a missing field, a double space, and a third field fail). Missing files fail.

`runtime_holds` requires `Ok` and both 32-byte digests equal to the approved pair. Every `RuntimeError` variant in the test, a one-sided mismatch, and a swapped java/jar pair are `Unavailable`.

`worker_properties` in `dbus.rs` still sets the same numeric constants, `NoNewPrivileges`, the three `Private*` flags, `KillMode=control-group`, `CPUQuotaPerSecUSec` from the unchanged `1_000_000` constant, and `RestrictAddressFamilies` as `(false, AF_INET, AF_INET6)`. Making those ten constants `pub(crate)` does not change the values the unit is started with. The PID 1 tests stay `#[ignore]` and the workflow file is untouched. Hosted `media-broker-pid1` on this head completed successfully.

## Findings

- P0: none
- P1: none
- P2: none
- P3: none

## Residuals

- `evaluate` trusts the caller-supplied property strings and `RuntimeReading`. This slice does not read the system bus or hash the runtime files. The production adapter and live property reads are out of scope, and nothing calls `evaluate` yet. `from_wire("ATTESTED")` is the closed label parse, not a proof; `evaluate` does not use it.
- The matrix does not re-check every key `worker_properties` sets (`ProtectSystem`, `KillSignal`, `ExecStart`, `RestrictRealtime`, and the other `Protect*` / `Restrict*` booleans). Those keys are outside the Slice A list. `Attested` still does not cover mount, quota, or terminal state.
- `cpu_quota_is_100_percent` trims and accepts the five existing 100% spellings, and an allow-list with no inet family is `Ready` in `ready.rs`. This slice inherits that reading through `from_effective`. It does not add a laxer quota or an inet-capable family list.
- A `ControlGroup` under any plain parent is accepted when the final component is the approved unit and the files there match. The fixture case `/other.slice/<unit>` is `Unavailable` because that directory is not created, not because the parent name is fixed. That matches the stated rule (absolute, plain components, ends in the unit). `..` and symlinks still cannot escape the opened root.
- `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, `MEDIA-NORMALIZE-004`, and #7 stay open. HTTP, Cloudinary, secrets, deploy, tag, and publish stay out. The security `APPROVED` receipts for #501 heads `2eb7c5f2` and `883c35a6` are historical and are not this slice's GO.

## Conclusion

APPROVED for exact head `33100e836591facda31a271d6eec89564a615d1f` over base `1651228ade2f02b4290e2f411ef0f61f9516e3b6`. Verify `46562030745` is 7/7 on that head, including `media-broker` and `media-broker-pid1`. Format, clippy `-D warnings`, and `cargo test --locked --all-targets` passed in the worktree (122 lib tests, 46 PID 1 ignores). The RED commit fails 23 of 25 attestation tests because `evaluate` returns `Unknown`. No input combination reviewed here makes `evaluate` return `Attested` when a matrix property is absent, duplicated, `Unknown`, unreadable, laxer, or ambiguously parsed, when the cgroup path escapes or is a symlink, when a cgroup file is missing, non-regular, or not a strict decimal, when the approved uid or gid is root, or when a runtime digest differs. `Attested` is not `Ready` and is not wired. `dbus.rs` constant values and the PID 1 job are unchanged. The canonical #501 receipts are `APPROVED` for `83c5a1a9`; the superseded files keep their earlier verdicts and heads. `plan.md` and `tasks.json` are byte-identical to master. No P0–P3. This review does not close any media gate and does not authorize HTTP, secrets, deploy, or `Ready`.
