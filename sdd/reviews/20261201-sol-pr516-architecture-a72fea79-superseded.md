VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: not exposed. `cursor-cloud` `run-info` returned no provider field, and `originalModelName` was null. No provider name is invented here.
- model: grok-4.7-medium-fast as launched; runtime may report grok-4.7
- effort: not exposed
- lane: architecture
- PR: #516, `docs(sdd): plan the remaining TASK-005 003B-4B-3 slices`
- URL: https://github.com/AgustinFalcon/storecore/pull/516
- branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- head SHA: `a72fea795d9e49f92c50ab7ce52c775b50e18e75` (`git rev-parse HEAD` in `/workspace`, rechecked after Verify completed). Matches `gh pr view 516` `headRefOid` and the Verify `headSha`
- base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (`git rev-parse origin/master` and `git merge-base HEAD origin/master`). Matches the PR `baseRefOid`
- three-dot range: `origin/master...HEAD` (1 commit). 1 file, +250/−0. `git diff --check origin/master...HEAD` exited 0
- Verify run ID: `46605255265`, event `pull_request`, workflow Verify, conclusion `success`, status `completed`, `updatedAt` `2026-12-01T08:49:02Z`, head `a72fea795d9e49f92c50ab7ce52c775b50e18e75`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46605255265
- per-job results, all `success` / `completed`:
  - repository-hygiene `142496294466`
  - backend `142496395241`
  - media-broker `142496395352`
  - media-broker-pid1 `142496395397` (step `Start derived tmpfs and worker units through PID 1` `success`)
  - frontend `142496395429`
  - productive-routes-real-e2e `142496395448`
  - unified-access-real-e2e `142496395449`
- UTC of this receipt: `2026-12-01T08:51:36Z`
- this file was not staged, committed, or pushed. No GitHub review, comment, or merge was posted

## PR intent

Title and body match the diff. The PR adds only `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md`. It plans the remainder of open `003B-4B-3` as slices 4B-3a through 4B-3e, records what master already has, and lists decisions D1–D5 as not taken by this document. It says it does not check `plan.md` or `tasks.json`, does not edit `STATUS.md` or `progress.md`, and does not authorize HTTP, secrets, deploy, Cloudinary, Kotlin, or `Ready`. It says the slices do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, or #7.

`AGENTS.md` still limits the core to the explicit WIP contract and forbids deploy, secrets, tags, and publish. ADR-001, section "Implementación aprobada para 003B-4B", defines `003B-4B-3` as the hardened daemon, the approved runtime, and transient `.mount` and worker units owned by PID 1. It requires unmount and delete only after the consumption ACK and after proving that no process remains. It requires a root-configured TTL for terminal work without ACK, and it forbids eviction when termination or unmount is not proven. On restart it requires an exact-identity inventory, killing what is still active, and cleaning only when no PID, cgroup, or mount remains. `Ready` stays closed until `4A+4B+4C`. `task-005-slices-abc.md` "Qué sigue fuera de todo el plan" still leaves HTTP, Cloudinary, secrets, deploy, TASK-006–015, and the close of `003B-4B-3` and the later sub-cuts out of the A/B/C plan. Slice B's own "Fuera" lists PID 1, real D-Bus, cleanup/unmount after ACK, TTL, unit enumeration, and Kotlin wiring.

## Validations

Commands and results on this checkout at `a72fea795d9e49f92c50ab7ce52c775b50e18e75`:

- `git rev-parse HEAD` → `a72fea795d9e49f92c50ab7ce52c775b50e18e75`
- `git merge-base HEAD origin/master` and `git rev-parse origin/master` → `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`
- `git diff --name-only origin/master...HEAD` → only `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md`
- `git diff --stat origin/master...HEAD` → 1 file, 250 insertions
- `gh pr view 516 --repo AgustinFalcon/storecore --json title,body,headRefOid` → title as above, `headRefOid` `a72fea795d9e49f92c50ab7ce52c775b50e18e75`, one added file, +250/−0
- `gh run list --repo AgustinFalcon/storecore --branch cursor/media-4b3-daemon-runtime-plan-a0e4 --json databaseId,headSha,status,conclusion` found one run, `46605255265`, `in_progress` on this head at the start of the review. Polled with `gh run view 46605255265` until `completed` / `success` at `2026-12-01T08:49:02Z`. Seven jobs, all `success`, listed above
- `gh pr view` for #501, #507, #512, and #513: all `MERGED` (plan A/B/C, slice A, slice B, slice C). That base claim matches GitHub

Code checks under `backend/media-broker` (read, not re-executed as a local test suite; hosted `media-broker` and `media-broker-pid1` are the executed gates):

- `systemd.rs`: `MOUNT_BYTES = 48 * 1024 * 1024`, `MOUNT_INODES = 1024`. `TransientUnits::derive(job_id, mount_root, worker, runtime)` builds names and `Where` from the job id and `mount_root`. `SystemdControl` is `start_transient`, `stop`, and `attest`. `FakeSystemd` implements that trait for unprivileged tests. `tmpfs_options` is `nosuid,nodev,noexec,size=48M,nr_inodes=1024,mode=03770,uid=0,gid={worker.gid()}`
- `dbus.rs`: `ZbusSystemd` uses `zbus::blocking`. The only `Proxy::call` sites are `StartTransientUnit`, `StopUnit`, and `GetUnit`. After `GetUnit` it reads the unit property `ActiveState`. `Cargo.toml` has `zbus = { version = "=5.19.0", default-features = false, features = ["async-io", "blocking-api"] }`. Inside `#[cfg(test)]` there are 46 `#[ignore]` functions whose names start with `pid1_` (helpers `pid1_assert_*`, `pid1_require_root`, `pid1_budget_limits`, and `pid1_single_job_store` are not tests). Names cover tmpfs and worker start/stop, per-job isolation, OOM, `RuntimeMax`, RLIMIT (`NOFILE`, `NPROC`, `CORE`, `FSIZE`, `CPU`, `AS`, `DATA`, `STACK`), and restart with absent or active units. `pid1_global_job_budget_rejects_second_allocation` and `pid1_terminal_without_ack_retains_the_mount_and_job_budget` exist. One more ignored test lives in `backend/media-broker/tests/pid1_mmap_after_seal.rs`. `Pid1AbsentUnits` and `Pid1ExpectedActive` are test-only `RuntimeAdapter`s. `Pid1ExpectedActive::terminate` stops the worker and then the mount and returns `Terminal` only when both are `Inactive` or `Failed`
- `runtime.rs`: `ApprovedRuntime::open` requires absolute paths, `NOFOLLOW` on every component, expected uid, mode `0555` (Java) or `0444` (jar), `nlink == 1`, and the expected digest. `confirm` reopens both files and returns `IdentityDrift` when the reopened identity differs. `BrokerDaemon::start` calls `confirm` before deriving units
- `daemon.rs`: `BrokerDaemon::start` requires `InputSealed`, moves to `Starting`, accepts only an `Active` start plus an active attest, then moves to `Running`. `rollback_units` stops worker and mount; if both clear and admission is open it transitions to `Terminal`, otherwise `quarantine_and_latch`. There is no `BrokerDaemon::terminate` and no post-ACK cleanup. The `fn terminate` at the test `EmptyAdapter` is `RuntimeAdapter::terminate` and returns `Unavailable`. Daemon tests use `FakeSystemd`
- `reconcile.rs`: `RuntimeAdapter` is `enumerate` and `terminate`. `reconcile` calls `finish_reconciliation`. Production has no impl. Test impls are `FakeAdapter`, `PanicAdapter`, `CrashOnTerminateAdapter`, and `FailIfTerminatedAdapter` in this file, plus `EmptyAdapter` in `daemon.rs` and the two PID 1 adapters in `dbus.rs`, all under `#[cfg(test)]`. `terminate_verified` accepts only `Ok(RuntimeState::Terminal)`; any other result latches `ReconciliationUnavailable`. An `Active` job that `expects_runtime` is terminated and then transitioned to `Terminal`
- `config.rs`: `KEYS` has length 13: `backend_uid`, `backend_gid`, `worker_uid`, `worker_gid`, `socket_path`, `journal_path`, `mount_root`, `jobs`, `mounts`, `bytes`, `inodes`, `quarantine_bytes`, `quarantine_inodes`. No Java, jar, or digest key. `production_load_rejects_a_tree_the_runner_owns` expects `ConfigError::Ownership` from `DaemonConfig::load` on a runner-owned tree
- `service.rs`: `ClosedDispatcher` returns `Rejected` from `seal`, `claim`, and `acknowledge`. `prepare` loads config and binds the socket. `serve_forever` constructs `ClosedDispatcher` per connection. `bin/storecore-media-broker.rs` only calls `service::run`. No `BrokerDaemon`, `ApprovedRuntime`, or `BrokerStore` in the binary path
- `protocol.rs`: `BrokerOperation` wire values are `SealInput` 1, `AckOutput` 2, `ClaimOutput` 3, and `Unknown` for every other byte. `OutputPhase` is `None`, `Claimed`, `Acked`
- `store.rs` / `journal.rs` / `budget.rs` / `state.rs`: `allocate`, `transition`, `quarantine_and_latch`, and `finish_reconciliation` exist
- `.github/workflows/verify.yml`: seven jobs (`repository-hygiene`, `backend`, `media-broker`, `media-broker-pid1`, `frontend`, `productive-routes-real-e2e`, `unified-access-real-e2e`). `media-broker-pid1` is `ubuntu-latest`, `timeout-minutes: 40`, Temurin `21.0.13+9.0.LTS` plus the pin step `Pin Temurin 21.0.13+9`, groups and users `2101` / `2102`, runtime `/usr/lib/storecore-media-runtime`, and `cargo +1.100.0 test --locked --all-targets -- --ignored --test-threads=1 pid1_` under `sudo`
- `plan.md` on this head still has `[ ]` for TASK-005, `003B-4B-3`, `003B-4B-4`, `003B-4C`, and MEDIA-NORMALIZE-004. The diff does not touch `plan.md` or `tasks.json`. The new plan file contains no checkbox

## Review

The document is a plan only. The diff does not mark a checkbox, does not close `003B-4B-3`, and does not authorize HTTP, secrets, deploy, Cloudinary, Kotlin, or `Ready`. The "Fuera de este plan" list names those items plus the helper, the installer unit, the TTL, and the close of the later sub-cuts. D1, D2, D4, and D5 are written as questions. 4B-3e has no RED list and is blocked on D1. 4B-3a, 4B-3b, and 4B-3d have concrete failing cases. The common gate matches the A/B/C gate: hosted Verify 7/7, two independent `APPROVED` reviews with no P0–P3, RED before implementation, and no checkbox. Slices 4B-3a, 4B-3b, and 4B-3d are each one concern. The factual inventory of the three D-Bus methods, the 13 config keys, `ClosedDispatcher`, the three opcodes, the PID 1 job filter, and the absence of a production `RuntimeAdapter` matches the code, with the mismatches below.

The 4B-3c scope does not. It says `BrokerDaemon::terminate` stops the worker and then the mount, checks that no PID, cgroup, or mount remains, and only then enters `Terminal`. The next sentences say mount cleanup runs only when `OutputPhase::Acked` is already durable, and that without an ACK the mount and the budget stay. A job cannot be `Terminal` with the mount both required absent and required retained. ADR-001 lines 181–183 say the broker unmounts and deletes only after the consumption ACK and after proving that no process remains, and that after `Terminal` the backend still reads attested artifacts. Those artifacts live on the job tmpfs. Stopping that mount before `Terminal`, or before ACK, removes them. The RED list repeats both sides: cleanup without ACK must not run even if the job is `Terminal`, while terminate must see the mount gone before `Terminal`.

That split also misses the restart path already on master. `reconcile` treats an `Active` runtime as something to `terminate` and then move to `Terminal`, and `pid1_assert_expected_active_terminated` expects both units `NotLoaded` with no ACK check. `pid1_terminal_without_ack_retains_the_mount_and_job_budget` expects the opposite once the job is already `Terminal`. 4B-3d tells the next PR to run `pid1_allocated_job_survives_restart_with_absent_units` and the similar restart tests against the production adapter rather than `Pid1AbsentUnits`. One of those tests is the active-unit restart, which stops the mount. 4B-3b says the production adapter's `terminate` returns `Unavailable` and terminates nothing. 4B-3c adds `BrokerDaemon::terminate` and does not say it implements `RuntimeAdapter::terminate`. `terminate_verified` fail-closes unless the adapter returns `RuntimeState::Terminal`. The recommended order therefore reaches 4B-3d with an adapter that cannot satisfy the active-unit test the slice tells the implementer to rerun.

4B-3a is blocked on D3, and D3 says neither new keys in `config.rs` nor a separate root-owned file is chosen. The slice scope and its RED list already choose the first option: extend the existing loader, fail `Parse` when the runtime keys are missing, duplicated, or the wrong length, and reject a runtime inside the runner tree with `Ownership`. A separate file cannot meet that RED list. D2 is in the same shape at one step removed. 4B-3b is blocked on D2, but its RED list rejects a `ListUnitsByPatterns` call that is not allowlisted or whose pattern is not `storecore-media-*`. That list matches the author's recommendation and does not describe the journal-plus-`GetUnit` alternative that D2 still leaves open. D1, D4, and D5 stay open. D5 correctly leaves the TTL unimplemented and treats indefinite retention as the current safe behavior.

`TransientUnits::derive` is not fed only by `JobId` and the closed config. The arguments are `JobId`, `mount_root`, `Principal`, and `ApprovedRuntime`. Worker `ExecStart` is the approved Java path, `-jar`, and the approved jar path (`dbus.rs` `worker_properties`). The quoted tmpfs options omit `mode=03770,uid=0,gid=<worker gid>`. Those three fields are what make the mount root-owned and group-traversable by the worker. The plan's shorter string is the prefix of the real `Options=` value, not the value.

## Findings

- P0: none
- P1: 4B-3c requires the mount to be stopped and proven absent before `Terminal`, and also requires that same mount to remain until `OutputPhase::Acked`. Those two rules cannot be implemented together, and the first one drops the tmpfs artifacts ADR-001 says the backend reads after `Terminal` and unmounts only after ACK. The slice needs one order: worker stop versus mount retention, what "no mount" is allowed to mean before ACK, and how that differs from the existing active-unit restart test that already unmounts without an ACK
- P2: 4B-3d's privileged acceptance line reruns the active-unit restart against the 4B-3b adapter. That adapter is specified to return `Unavailable` from `terminate`, and 4B-3c never assigns `RuntimeAdapter::terminate`. `reconcile` will latch admission closed instead of returning the `Terminal` plus `NotLoaded` result that `pid1_running_job_with_active_units_is_terminated_after_restart` asserts. The plan has to name which slice implements adapter `terminate`, and which restart cases stay on `Pid1AbsentUnits` until that exists
- P2: D3 is declared not taken, while 4B-3a's scope and RED list implement "new keys in the existing loader". Either move that choice into an explicit decision the slice waits for, or state that 4B-3a is specified only for that option and that the separate-file option needs its own RED list
- P3: the "qué ya existe" tmpfs quote drops `mode=03770,uid=0,gid={worker gid}`. The inventory should quote `tmpfs_options` in full so a later slice does not treat the prefix as the contract
- P3: `derive` also takes `Principal` and `ApprovedRuntime`. `ExecStart` comes from the approved Java and jar, which `config.rs` does not store yet. The sentence "sólo desde el `JobId` y la configuración" overstates what the function uses
- P3: the 4B-3b RED list is concrete only for the recommended `ListUnitsByPatterns` outcome. D2's other option, journal plus `GetUnit` by derived name, has no RED list. Write that list after D2, the same way 4B-3e waits for D1

## Residuals

- `BrokerOperation` also has `Unknown`. It is the closed fallback for every byte other than 1, 2, and 3, not a fourth client opcode. The plan's "sólo `SealInput`, `ClaimOutput` y `AckOutput`" matches the three accepted operations
- `ZbusSystemd` also calls `Properties.Get` for `ActiveState` after `GetUnit`. The three Manager methods named in the plan are the only `.call` methods
- `zbus` also enables `async-io`. `blocking-api` and `=5.19.0` are present as stated
- `dbus.rs` has 46 ignored `pid1_` tests, which is "más de cuarenta". The cargo filter also selects `tests/pid1_mmap_after_seal.rs`
- The PID 1 command in the plan omits `+1.100.0`, `--locked`, and `--all-targets`. The filter `--ignored --test-threads=1 pid1_` matches the workflow
- Failed `start` already stops units in `rollback_units`. If admission is already closed, a successful clear returns without writing `Terminal`. That is failed-start rollback, not post-ACK cleanup, so the "no terminate / no post-ACK cleanup" claim still holds
- Slice B's "Fuera" says "wiring Kotlin", not the bare word "cableado". The A/B/C plan does leave PID 1, real D-Bus, post-ACK cleanup, TTL, and unit enumeration out. This plan's "cableado" is that wiring plus slice C's closed effect
- D2's "única forma" is a design claim about systemd. This checkout only shows that `ListUnitsByPatterns` is absent from the allowlist. `GetUnit` by a derived name is the alternative the plan already names
- 4B-3e correctly has no RED list until D1. D4 and D5 are outside this plan. Nothing here checks a box or says `003B-4B-3` closes
- Hosted Verify 7/7 on this head is necessary for the plan's own gate and is not a review of the future slices. Local `cargo test` was not run; the hosted `media-broker` and `media-broker-pid1` jobs are the executed results

## Conclusion

The PR is the docs-only plan it claims to be, the diff adds that one file, and Verify `46605255265` is `success` on `a72fea795d9e49f92c50ab7ce52c775b50e18e75` with all seven jobs `success`. The plan should not be the GO for 4B-3c or 4B-3d until the mount/ACK order is one rule, the production adapter's `terminate` has an owner, and D3 is not already answered inside 4B-3a's scope. Those are documentation fixes. They do not authorize implementation, HTTP, secrets, deploy, or `Ready`.
