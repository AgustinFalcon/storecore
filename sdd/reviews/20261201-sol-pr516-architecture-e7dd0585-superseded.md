VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: not exposed. `cursor-cloud` `run-info` returned no provider field, and `originalModelName` was null. No provider name is invented here.
- model: grok-4.7-medium-fast as launched; runtime may report grok-4.7. `originalModelName` was null.
- effort: medium, from the launched model name `grok-4.7-medium-fast`. The runtime did not return a separate effort field.
- lane: architecture
- PR: #516, `docs(sdd): plan the remaining TASK-005 003B-4B-3 slices`
- URL: https://github.com/AgustinFalcon/storecore/pull/516
- branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- head SHA: `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9` (`git rev-parse HEAD` in `/workspace`). Matches `gh pr view 516` `headRefOid` and the Verify `headSha`.
- base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (`git rev-parse origin/master` and `git merge-base HEAD origin/master`). Matches the PR `baseRefOid`.
- range: `git diff b3c1de44 e7dd0585`. 1 file, +290/−0. `git diff --check b3c1de44 e7dd0585` exited 0.
- Verify run ID: `46611111973`, event `pull_request`, workflow Verify, conclusion `success`, status `completed`, `updatedAt` `2026-12-01T09:26:31Z`, head `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46611111973
- per-job results, all `success` / `completed`:
  - repository-hygiene `142516293000`
  - backend `142516404273`
  - media-broker `142516404362`
  - media-broker-pid1 `142516404441`
  - frontend `142516404565`
  - productive-routes-real-e2e `142516404189`
  - unified-access-real-e2e `142516404297`
- UTC of this receipt: `2026-12-01T09:27:34Z`
- this file was not staged, committed, or pushed. No GitHub review, comment, or merge was posted.

## Findings

- P0: none
- P1: none
- P2: 4B-3c rewrites `pid1_running_job_with_active_units_is_terminated_after_restart` and `pid1_assert_expected_active_terminated` so a mount without ACK stays. That helper is only called from the running-job test (`dbus.rs` around line 4056) and it constructs `Pid1ExpectedActive`. `Pid1ExpectedActive::terminate` stops the worker and then the mount, and returns `RuntimeState::Terminal` only when both are `Inactive` or `Failed` (`dbus.rs` around lines 4844–4862). 4B-3d says the active-unit tests stay on `Pid1ExpectedActive` and `Pid1AbsentUnits` until after 4B-3c has implemented production `terminate`, and only then move to the production adapter. The running test is not on `Pid1AbsentUnits`. Leaving the rewritten assertion on `Pid1ExpectedActive` keeps 4B-3c red, because that adapter still unmounts and the new production `terminate` is not what the test calls. Changing `Pid1ExpectedActive::terminate` so the mount stays turns `pid1_assert_unexpected_active_quarantined` red: it shares that `terminate` and still expects the mount `NotLoaded` (`dbus.rs` around lines 4786–4822), and `pid1_allocated_job_with_active_units_is_quarantined_after_restart` calls it. The plan has to put, in the same slice as the assertion change, either the retarget onto production `terminate` or the test-adapter change plus a rewrite of the unexpected-active helper.
- P3: 4B-3d says the binary runs the 4B-3b inventory and then calls `reconcile` and `finish_reconciliation`. `reconcile` already calls `adapter.enumerate` and `store.finish_reconciliation` (`reconcile.rs` around lines 119 and 208–209). `finish_reconciliation` returns `StoreError::ReconciliationNotPending` unless admission is still `RecoveryPending` (`store.rs` around lines 316–317). A second call after `reconcile` fails closed. The scope should name one call: `reconcile`, which enumerates and finishes.

## Conclusion

Verify `46611111973` is `success` on `e7dd05859229c1cc6b46da953d28e0f7f9fea8d9` with all seven jobs `success`. The diff is the one plan file. It marks no checkbox, does not edit `plan.md` or `tasks.json`, and contains no implementation code. The Fuera list still excludes HTTP, Cloudinary, secrets, deploy, the Kotlin normalizer, the 4C harness, the close of `003B-4B-3` and the later cuts, the client helper (D4), the installer unit, the TTL (D5), and `Ready`.

The findings from head `a72fea79` are resolved on this head. The single mount/ACK rule and the 4B-3c RED list now agree with ADR-001 lines 181–183: `Terminal` requires the worker stopped and no worker PID or cgroup; the mount and its budget stay until `OutputPhase::Acked`, so attested tmpfs artifacts remain readable after `Terminal`; unmount, absence check, and budget release run only in the post-ACK cleanup. 4B-3c owns production `RuntimeAdapter::terminate` and `BrokerDaemon::terminate`. 4B-3b still returns `Unavailable` from `terminate`. D3 states that 4B-3a assumes new keys in `config.rs` and that a separate file needs its own RED list before implementation. D2 says the journal-plus-`GetUnit` alternative gets a new RED list before implementation. The tmpfs quote includes `mode=03770,uid=0,gid=<gid del worker>`, matching `tmpfs_options`. `derive` is described with `Principal` and `ApprovedRuntime`.

The inventory against `e7dd0585` matches the plan: three allowlisted manager calls (`StartTransientUnit`, `StopUnit`, `GetUnit`) plus `ActiveState`; 46 ignored `pid1_` tests in `dbus.rs`; 13 config keys and no runtime keys; `ClosedDispatcher` returns `Rejected`; opcodes are `SealInput`, `ClaimOutput`, and `AckOutput`, with `Unknown` as the closed fallback; `zbus` `=5.19.0` with `blocking-api`; `verify.yml` has the seven jobs and `media-broker-pid1` runs `cargo +1.100.0 test --locked --all-targets -- --ignored --test-threads=1 pid1_` with `timeout-minutes: 40`. There is no `BrokerDaemon::terminate` on master. Local `cargo` was not run; the hosted jobs are the executed result.

This head is not the GO for 4B-3c or 4B-3d until the restart tests name one slice that both changes the mount assertion and changes the adapter those tests call, including the unexpected-active helper that shares `Pid1ExpectedActive`, and until 4B-3d calls `reconcile` once. Those are documentation fixes. They do not authorize implementation, HTTP, secrets, deploy, or `Ready`.
