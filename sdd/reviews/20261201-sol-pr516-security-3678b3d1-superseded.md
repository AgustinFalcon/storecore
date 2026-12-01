VERDICT: APPROVED

## Evidence identity

- provider: not exposed. `cursor-cloud` `run-info` returned `originalModelName: null` and no provider field
- model: grok-4.7-medium-fast as launched; runtime may report grok-4.7
- effort: medium (launch slug `grok-4.7-medium-fast`). `run-info` returned no effort field
- lane: security
- PR: #516, `docs(sdd): plan the remaining TASK-005 003B-4B-3 slices`
- URL: https://github.com/AgustinFalcon/storecore/pull/516
- branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- head SHA: `3678b3d1caa0919446bb6abc382d3524a4ecaf68`. `git rev-parse HEAD` and `git rev-parse 3678b3d1caa0919446bb6abc382d3524a4ecaf68` both returned this SHA. `gh pr view 516 --repo AgustinFalcon/storecore --json headRefOid` matched
- base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`. `gh pr view 516` `baseRefOid` matched. `git merge-base --is-ancestor` confirmed it is an ancestor of the head
- reviewed range: `git diff b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865 3678b3d1caa0919446bb6abc382d3524a4ecaf68`. One file, 309 insertions: `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md`. File body read from that diff and with `git show 3678b3d1:<path>`. Source checks used `git show 3678b3d1:backend/media-broker/src/<file>` and `git show 3678b3d1:.github/workflows/verify.yml`. Working tree was not used as the review text
- hosted Verify run `46618791911`, workflow Verify, event `pull_request`, head SHA `3678b3d1caa0919446bb6abc382d3524a4ecaf68`. Selected from `gh run list --repo AgustinFalcon/storecore --branch cursor/media-4b3-daemon-runtime-plan-a0e4 --json databaseId,headSha,status,conclusion`. Polled with `gh run view 46618791911 --repo AgustinFalcon/storecore --json status,conclusion,headSha,jobs` until `status: completed`, `conclusion: success`. 7/7 jobs `success`:
  - repository-hygiene `142542755006` (completed 2026-12-01T09:40:25Z)
  - media-broker `142542903200` (completed 2026-12-01T09:41:39Z)
  - frontend `142542903095` (completed 2026-12-01T09:45:43Z)
  - productive-routes-real-e2e `142542903049` (completed 2026-12-01T09:47:15Z)
  - unified-access-real-e2e `142542903059` (completed 2026-12-01T09:47:48Z)
  - backend `142542902933` (completed 2026-12-01T10:01:26Z)
  - media-broker-pid1 `142542903035` (completed 2026-12-01T10:12:17Z)
- `git diff --check b3c1de44 3678b3d1` exited 0
- secret scan `git diff b3c1de44 3678b3d1 | grep -n -i -E 'AKIA|BEGIN .*PRIVATE|api_key|password|token=|bearer '` printed no matches
- receipt clock: 2026-12-01T10:14:09Z
- no commit, stage, push, GitHub review, or merge was performed. This file is the only write

## Findings

- P0-P3: none

## Conclusion

APPROVED for head `3678b3d1caa0919446bb6abc382d3524a4ecaf68` over base `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`. Verify `46618791911` is 7/7 `success` on that head. The diff is the one plan file. It marks no checkbox and does not edit `plan.md`, `tasks.json`, `STATUS.md`, or `progress.md`.

The two P2s on predecessor `e7dd0585` are closed on this head. D2 now recommends exactly two patterns, `storecore-media-*.service` and `run-storecore_media-jobs-*.mount`, and the 4B-3b RED rule rejects any other pattern before the bus. On this head `DerivedUnits::derive` names the worker `storecore-media-<32 hex>.service` (`unit.rs` `name_with_suffix`, asserted in `worker_service_is_derived_only_from_the_job_identity`). `mount_unit_name` escapes `Where`. `systemd.rs` `transient_units_ignore_any_client_path_argument` and `unit.rs` `mount_unit_name_is_the_escaped_where_path` both assert `run-storecore_media-jobs-<32 hex>.mount` for `/run/storecore_media/jobs/<hex>`, which the second glob matches. Each listed unit is checked against exact identity (`UnitName`, `Where`, cgroup). A similar-but-different name is distinguished, not accepted. An unclassifiable item is `Unknown` and is not omitted. A `.mount` of that shape that systemd reports while it is absent from the broker namespace is returned. `Unknown` closes admission in 4B-3d. `ZbusSystemd` today calls only `StartTransientUnit`, `StopUnit`, and `GetUnit` (then `ActiveState`) on the system bus. The plan states that adding `ListUnitsByPatterns` needs its own security review in that PR, not only the general gate. D2 still blocks 4B-3b until that decision.

`config.rs` `parse_path` accepts any absolute `mount_root`, so a non-default root escapes to a different `.mount` name. That does not reopen the predecessor finding. A filesystem that is actually mounted is still read from `/proc/self/mountinfo` and classified by exact `Where`. The D-Bus globs are not client-supplied, and this plan does not authorize the method.

The binding mount/ACK rule now covers every restart path. A job without `OutputPhase::Acked`, including `Allocated` and `Running`, stops only the worker. The mount and its budget stay. Cleanup (mount stop, absence check, budget release) runs only after a durable ACK. Both helpers that share `Pid1ExpectedActive::terminate` are named: `pid1_assert_expected_active_terminated` (Running, `pid1_running_job_with_active_units_is_terminated_after_restart`) and `pid1_assert_unexpected_active_quarantined` (Allocated, `pid1_allocated_job_with_active_units_is_quarantined_after_restart`). On this head that `terminate` still stops `UnitKind::Mount` after the worker, and both helpers still expect `NotLoaded` for the mount. The plan puts the adapter change and both helper rewrites in the same 4B-3c commit, RED first, and says the mount without ACK stays and the test adapter no longer stops it. Those are the only two `pid1_*` tests with active units. `expects_runtime` is `Starting | Running | Terminating`; the same production `terminate` is what `reconcile` calls for an active observation. No separate helper still requires the mount to disappear before ACK.

Retention residuals stay inside existing bounds. D5 does not implement a TTL and calls indefinite retention the safe default; the ADR TTL is a separate GO. `budget.rs` `terminal_without_ack_retains_the_full_reservation` keeps the reservation. `pid1_budget_limits` is one job and one mount, and the plan keeps `pid1_terminal_without_ack_retains_the_mount_and_job_budget` green. Each tmpfs is `size=48M` (`MOUNT_BYTES`). Exhaustion closes new admission. `tmpfs_options` is `nosuid,nodev,noexec,size=48M,nr_inodes=1024,mode=03770,uid=0,gid=<worker gid>`. A worker gid can write that directory if it can traverse to it. Production `mount_root` is opened with the private-directory mask (no group or other bits). ADR-001 already requires the backend to read only bytes whose owner, mode, size, and digest were attested. The plan does not widen the mode or skip that check.

`media-broker-pid1` in `verify.yml` is the existing job: `timeout-minutes: 40`, `sudo`, `/etc/group` lines and `useradd` for uids 2101 and 2102, runtime `/usr/lib/storecore-media-runtime`, Temurin `21.0.13+9`, and `cargo +1.100.0 test --locked --all-targets -- --ignored --test-threads=1 pid1_`. The plan adds no runner, no dependency, and no privileged test that creates users, edits `/etc/group`, or installs a runtime outside that job. New privileged tests must be named `pid1_*` or they do not run. Raising the test count enough to hit the timeout is a workflow change and needs an explicit GO. `dbus.rs` has 46 `#[ignore]` tests. No `useradd` or `/etc/group` string appears under `backend/media-broker` at this head. `Cargo.toml` pins `zbus` `=5.19.0` with `blocking-api`.

The header and "Fuera de este plan" exclude HTTP, multipart, Cloudinary, secrets, credential rotation, deploy, tag, publish, the Kotlin normalizer, the 4C harness, the client helper (D4), the installer unit, the TTL (D5), and any change to `Ready`, the factory, or the media capability. `service.rs` `ClosedDispatcher` still answers `Rejected` and does not touch the journal, mounts, or systemd. `config.rs` `KEYS` has 13 entries and no runtime paths. `BrokerDaemon` has `start` and no `terminate`. Slices do not close `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004, or #7. 4B-3e stays blocked on D1.

This review does not approve on GitHub and does not merge.
