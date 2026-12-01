VERDICT: APPROVED

## Evidence identity

- Provider: not exposed
- Model: grok-4.7-medium-fast (as launched; run-info `originalModelName` was null; runtime may report grok-4.7)
- Effort: medium
- Branch: `cursor/media-4b3-daemon-runtime-plan-a0e4`
- Head SHA: `149708a63b105a60fafeb8b429965eb96beb1384` (`git rev-parse` and `gh pr view 516` `headRefOid` match)
- Base SHA: `b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (ancestor of the head; PR `baseRefOid`)
- Verify: run `46635702267`, conclusion `success`, `headSha` `149708a63b105a60fafeb8b429965eb96beb1384`. All 7 jobs `success`: `repository-hygiene`, `backend`, `media-broker-pid1`, `unified-access-real-e2e`, `productive-routes-real-e2e`, `frontend`, `media-broker`.
- UTC timestamp: 2026-12-01T11:58:31Z
- Scope check: `git diff --check b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865 149708a63b105a60fafeb8b429965eb96beb1384` exit 0. One file added, docs-only: `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md` (366 lines). Read from `git show 149708a6`, not the working tree.

## Findings

- P0-P3: none

## Conclusion

Docs-only plan for the remainder of `003B-4B-3` after slices A/B/C. It does not mark `plan.md` or `tasks.json`, does not close TASK-005, and keeps `Ready`, HTTP, and the Kotlin adapter out. D1–D6 stay explicit open decisions. An open D6 is not a finding.

Prior P2a on `829ea8b6` is closed. `RuntimeState` today is `Absent | Active | Terminal | Unknown` (`reconcile.rs`). The plan adds `Retained` only when the worker and its cgroup are absent and the derived mount is present in both places: systemd reports the `.mount` active and `mountinfo` shows that `Where`. Either disagreement is `Unknown`, which `reconcile` already rejects at the boundary (`UnknownObservation` → durable admission close) and which ADR-001 treats as a discrepancy that keeps evidence and closes admission. The 4B-3b RED list matches that definition: a derived `.mount` systemd reports but the broker namespace does not mount is `Unknown`, never `Retained`, and is not omitted; a `mountinfo` `Where` with no systemd unit is `Unknown`; a foreign owner or odd escape is `Unknown`. 4B-3d repeats the same disagreement as an admission-closing restart case.

Prior P2b is closed and the code claim is accurate. `BudgetUsage::from_records` adds every durable record (`with_record`: jobs and mounts always; bytes and inodes to the active pool, or the quarantine pool when `Quarantined`). `JobState::allows` gives `Terminal` no successor except `Quarantined`. `OutputPhase::successor` is `None` for `Acked`. The journal has `persist` and no delete, so a post-ACK cleanup cannot drop the reservation on reopen. The plan states that as the reason release is not persistable, recommends a new durable `Released` state reachable from `Terminal` only after ACK and proven absence, with a journal migration that does not alter published migrations, and does not treat release as already true. It blocks the release part of 4B-3c and the post-ACK reopen budget test of 4B-3d, and lists D6 under Fuera.

The rest of 4B-3c stays consistent with the single mount/ACK rule and ADR-001. `terminate` stops the worker, proves no PID or worker cgroup, and moves the job to `Terminal` while the mount stays. The mount is stopped only in a separate cleanup that requires durable `OutputPhase::Acked`, then absence is checked; a residual mount or cgroup quarantines and closes admission. Without ACK the mount and the budget stay, including across restart (`Terminal` + `Retained` is consistent and claimable; reading that mount as `Active` would quarantine it and break the post-`Terminal` read). `finish_reconciliation` / `require_recovery_pending` still fail a second call with `ReconciliationNotPending`. Named inventory (`TransientUnits::derive`, tmpfs options, three D-Bus methods, 46 ignored `pid1_` tests, 13 config keys, `ClosedDispatcher`, `service::prepare`, Verify `media-broker-pid1` timeout 40 and the `pid1_` filter) matches `149708a6`.
