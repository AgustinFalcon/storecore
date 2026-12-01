VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: not exposed. `cursor-cloud` `run-info` returned `originalModelName: null` and no provider field
- model: grok-4.7-medium-fast as launched; runtime may report grok-4.7
- effort: medium (launch slug `grok-4.7-medium-fast`). `run-info` returned no effort field
- lane: security
- PR: #516, `docs(sdd): plan the remaining TASK-005 003B-4B-3 slices`
- URL: https://github.com/AgustinFalcon/storecore/pull/516
- branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- head SHA: `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9`. `git rev-parse HEAD` and `git rev-parse e7dd05859229c1cc6b46da953d28e0f7f9fea8d9` both returned this SHA. `gh pr view 516 --repo AgustinFalcon/storecore --json headRefOid` matched
- base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`. `gh pr view 516` `baseRefOid` matched. It is an ancestor of the head
- reviewed range: `git diff b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865 e7dd05859229c1cc6b46da953d28e0f7f9fea8d9`. One file, 290 insertions: `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md`. File body read with `git show e7dd0585:<path>`. Source checks used `git show e7dd0585:backend/media-broker/src/<file>` and `git show e7dd0585:.github/workflows/verify.yml`
- hosted Verify run `46611111973`, workflow Verify, event `pull_request`, head SHA `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9`. Polled with `gh run view 46611111973 --repo AgustinFalcon/storecore --json status,conclusion,headSha,jobs` until `status: completed`, `conclusion: success`. 7/7 jobs `success`:
  - repository-hygiene `142516293000` (completed 2026-12-01T08:53:38Z)
  - media-broker `142516404362` (completed 2026-12-01T08:54:54Z)
  - frontend `142516404565` (completed 2026-12-01T08:59:25Z)
  - unified-access-real-e2e `142516404297` (completed 2026-12-01T09:00:41Z)
  - productive-routes-real-e2e `142516404189` (completed 2026-12-01T09:02:02Z)
  - backend `142516404273` (completed 2026-12-01T09:14:39Z)
  - media-broker-pid1 `142516404441` (completed 2026-12-01T09:26:30Z)
- `git diff --check b3c1de44 e7dd0585` exited 0
- secret scan `git diff b3c1de44 e7dd0585 | grep -n -i -E 'AKIA|BEGIN .*PRIVATE|api_key|password|token=|bearer '` printed no matches
- receipt clock: 2026-12-01T09:33:33Z
- no commit, stage, push, GitHub review, or merge was performed. This file is the only write

## Findings

- P2: D2 recommends `ListUnitsByPatterns` limited to the pattern `storecore-media-*`, and the 4B-3b RED rule rejects any other pattern before the bus. On this head, `DerivedUnits::derive` names the worker `storecore-media-<32 hex>.service` and names the mount from the escaped `Where` path. `systemd.rs` asserts that mount name as `run-storecore_media-jobs-07070707070707070707070707070707.mount`. `unit.rs` `mount_unit_name_is_the_escaped_where_path` asserts the same shape. That name does not match `storecore-media-*`. An inventory that follows this plan never receives `.mount` units from D-Bus, so an orphan mount unit is omitted rather than returned as `Unknown`. Slice 4B-3d opens admission when that inventory is called complete. `/proc/self/mountinfo` still shows a filesystem that is mounted in the broker's namespace. It does not list a systemd mount unit that is not mounted, which is the orphan-unit case D2 gives as the reason to leave journal-plus-`GetUnit`. `ZbusSystemd` today calls only `StartTransientUnit`, `StopUnit`, and `GetUnit` (then `ActiveState`). The plan does require a dedicated security review in the PR that adds the method. That later review cannot add the mount-unit pattern without breaking the RED rule written here.
- P2: The binding mount/ACK rule says `terminate` stops the worker and leaves the mount in place until `OutputPhase::Acked`. The rewrite list names only `pid1_running_job_with_active_units_is_terminated_after_restart` and `pid1_assert_expected_active_terminated`. `Pid1ExpectedActive::terminate` in `dbus.rs` stops `UnitKind::Mount` after the worker, and `pid1_assert_unexpected_active_quarantined` (called by `pid1_allocated_job_with_active_units_is_quarantined_after_restart`) still requires that mount to be `NotLoaded`. An `Allocated` job has no ACK. That assertion is a restart path that destroys the tmpfs before ACK. ADR-001 says a discrepancy retains evidence and that the broker unmounts only after the consumption ACK and proof that no process remains. The plan's "cambio de expectativa" sentence covers the `Running` helper only, so 4B-3c can keep the mount stop on the shared adapter and still match the written RED list.

## Conclusion

CHANGES_REQUIRED for head `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9` over base `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865`. Verify `46611111973` is 7/7 `success` on that head. The diff is the one plan file. It does not authorize HTTP, secrets, deploy, tags, publish, or Cloudinary: the header and "Fuera de este plan" say so, and `service.rs` `ClosedDispatcher` still returns `Rejected`. `config.rs` `KEYS` has 13 entries and no runtime paths. `BrokerDaemon` has `start` and no `terminate`. `Cargo.toml` pins `zbus` `=5.19.0` with `blocking-api`. `dbus.rs` has 46 ignored `pid1_*` tests and 7 `pid1_*` helpers. `media-broker-pid1` is the existing job: `timeout-minutes: 40`, `sudo`, group lines and `useradd` for uids 2101 and 2102, runtime `/usr/lib/storecore-media-runtime`, and `cargo ... --ignored --test-threads=1 pid1_`. No `useradd`, `groupadd`, or `/etc/group` string appears under `backend/media-broker` at this head. The plan's sentence that privileged tests do not create users or edit `/etc/group` matches that tree. The job, not the tests, creates the users.

D5 leaves wall-clock retention unbounded and correctly defers the ADR's root-configured TTL. It does not leave journaled tmpfs memory unbounded. `pid1_terminal_without_ack_retains_the_mount_and_job_budget` keeps the mount `Active`, holds one job in `usage()`, and the next `allocate` returns `BudgetError::JobLimit` under a one-job budget. Each tmpfs is `size=48M` (`MOUNT_BYTES = 48 * 1024 * 1024`). The `stop` at the end of that test is harness cleanup. The plan says that test stays green. A worker gid can still write a retained host mount (`mode=03770,gid=<worker>`) after the unit stops; ADR-001 already requires the backend to read only bytes whose owner, mode, size, and digest were attested. That residual sits inside the budget. The two P2s are the unbounded case: mount units the D2 pattern cannot see, and the `Allocated` restart assertion that still removes the mount with no ACK.

This review does not approve on GitHub and does not merge.
