VERDICT: APPROVED

## Evidence identity

- provider: not exposed (`run-info` `originalModelName` is null)
- model: grok-4.7-medium-fast (launched name). Runtime identity in this session: grok-4.7
- effort: medium
- lane: security
- PR: #516, `docs(sdd): plan the remaining TASK-005 003B-4B-3 slices`
- URL: https://github.com/AgustinFalcon/storecore/pull/516
- branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (`gh pr view` `baseRefOid`; `git merge-base --is-ancestor` exited 0)
- head SHA: `149708a63b105a60fafeb8b429965eb96beb1384`. `git rev-parse HEAD`, `git rev-parse 149708a6`, and `gh pr view 516 --json headRefOid` all returned that SHA at 2026-12-01T11:55:26Z.
- diff: `git diff b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865 149708a63b105a60fafeb8b429965eb96beb1384` is one file, `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md`, 366 insertions. Read with `git show 149708a6:<path>`.
- `git diff --check` on that range exited 0.
- Secret scan `git diff b3c1de44 149708a6 | grep -n -i -E 'AKIA|BEGIN .*PRIVATE|api_key|password|token=|bearer '` returned no matches.
- Verify run `46635702267`, workflow Verify, event `pull_request`, headSha `149708a63b105a60fafeb8b429965eb96beb1384`, status `completed`, conclusion `success`. Polled from `in_progress` to completion. All 7 jobs `success`: `repository-hygiene`, `backend`, `media-broker`, `media-broker-pid1`, `frontend`, `productive-routes-real-e2e`, `unified-access-real-e2e`. URL: https://github.com/AgustinFalcon/storecore/actions/runs/46635702267
- reviewed at: 2026-12-01T11:55:26Z
- Sources at the same SHA: `dbus.rs`, `systemd.rs`, `unit.rs`, `reconcile.rs`, `store.rs`, `budget.rs`, `daemon.rs`, `config.rs`, `service.rs`, `.github/workflows/verify.yml`. ADR-001 section "Implementación aprobada para 003B-4B" and `sdd/STATUS.md` (TASK-005 slices A/B/C still open for PID 1 cleanup).
- no commit, push, GitHub review, or merge. This file is the only write.

## Findings

- P0-P3: none

## Conclusion

Docs-only plan for the remaining `003B-4B-3` slices. It does not mark `plan.md` or `tasks.json`. It authorizes no HTTP, secrets, deploy, tags, publish, Cloudinary, Kotlin, or `Ready`. `4B-3e` stays blocked on D1. The out-of-scope list repeats those exclusions. `service.rs` at this SHA is still `ClosedDispatcher`: recognized opcodes answer `Rejected` and do not touch journal, mounts, or systemd. `verify.yml` is unchanged: seven jobs, `media-broker-pid1` `timeout-minutes: 40`, tests selected by `pid1_`. `ZbusSystemd` calls only `StartTransientUnit`, `StopUnit`, and `GetUnit` plus `ActiveState`. Adding `ListUnitsByPatterns` stays a later slice and the plan requires its own security review.

D2 binds exactly two patterns, rejected before the bus otherwise: fixed `storecore-media-*.service`, and `<escape(mount_root)>-*.mount` using the same escape as `mount_unit_name` on `mount_root/<hex>`. Every listed unit is checked by exact identity (`UnitName`, `Where`, cgroup). Anything unclassifiable is `Unknown` and is not omitted. At this SHA `config.rs` `parse_path` rejects an empty value, `/` (the sole component is empty; `path_names` also rejects zero components), `.`, `..`, and empty segments. `unit.rs` `escape_unit_bytes` leaves only ASCII alphanumeric, `:`, `_`, and `.` unescaped; `*`, `?`, `[`, `]`, and `\` become `\xHH`. The only glob operator in the mount pattern is the fixed `*` after the hyphen that stands for `/`. A loaded `mount_root` therefore cannot become an empty prefix, the root unit `-.mount`, or a second glob. A shorter root's pattern is a prefix of deeper mount names (`/srv` matches units under `/srv/...`); those results still have to match the derived job identity, and a foreign or lookalike name is `Unknown`, which closes admission and keeps evidence. The pattern comes from root-owned config, not from the client. No extra config-load rejection of glob characters or prefix roots is specified, and none is required for this allowlist once that escape and the exact-identity rule are mandatory.

`Retained` is worker and worker cgroup absent, derived mount present, and only when systemd (`.mount` active) and `mountinfo` (`Where` visible) agree. Disagreement either way is `Unknown`: admission closes and evidence is kept. `Active` is only a worker or a worker cgroup that still has processes. Cleanup (`StopUnit` on the mount, then an absence check) runs only with durable `OutputPhase::Acked`. The mount becomes `Absent` only after that check. Without ACK, `Terminal` + `Retained` stays consistent, admission stays open, and neither terminate nor quarantine runs; `Running` / `Starting` / `Terminating` + `Retained` stops only the worker; `Allocated` / `InputSealed` + `Retained` quarantines and keeps the mount. The same restart rule keeps the mount for a job without ACK. The two `dbus.rs` helpers that today `StopUnit` the mount and require `NotLoaded` (`pid1_assert_expected_active_terminated`, `pid1_assert_unexpected_active_quarantined`, via `Pid1ExpectedActive::terminate`) are rewritten in the same commit as the adapter. There is no plan path that reclaims or deletes the mount, or destroys its evidence, before a durable ACK.

`BudgetUsage::with_record` still counts every durable record, including `Terminal`. D5 leaves TTL out of this plan: indefinite retention of a terminal job without ACK is the safe default, and a TTL is a separate GO. D6 is open and blocks only the budget-release part of 4B-3c and the post-ACK reopen test in 4B-3d. Until that decision, a successful post-ACK cleanup still occupies the job, mount, byte, and inode slot. That is the stated fail-closed cost. Each tmpfs stays `size=48M` / `nr_inodes=1024` inside the root-configured caps. It is not an early release and not a pre-ACK deletion. ADR-001 still requires unmount only after the consumption ACK and a proven absence of processes.
