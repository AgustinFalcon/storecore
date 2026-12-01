VERDICT: APPROVED

Superseded: this receipt covers head `1aa57e9e` only. The head changed after the architecture review requested a fix; see `20261201-sol-pr529-security.md` for the current head.

## Evidence identity

- Provider: SpaceXSI
- Model: Grok 4.7
- Effort: not exposed by the runtime
- Branch: `cursor/media-4b3c-terminate-cleanup-a0e4`
- Reviewer id: `bc-8fe62d52-be14-5ffc-b1b9-b3037845e01c`
- Lane: security (slice 4B-3c)
- PR: https://github.com/AgustinFalcon/storecore/pull/529
- Head SHA: `1aa57e9e25064c9b5c9e2d2e86fde799bb30252f`
- Base SHA: `066c29fb70856c2015599f60c2ce330e2c7fe9e7` (`origin/master`)
- Verify run: 46702511463 (7/7 success)
- Worktree: `/tmp/pr529-sec` (detached at the head; removed after review)
- Toolchain: rustc/cargo 1.100.0
- Commands: `cargo test --locked --all-targets` exit 0 (lib 259 passed, 0 failed, 51 ignored; 274 passed, 52 ignored overall); `cargo clippy --locked --all-targets -- -D warnings` exit 0.
- Privileged `pid1_*` tests reviewed by reading (PID 1 is tini).

## Why read

PR title/body; SDD `task-005-4b3-daemon-runtime-slices.md` (D1/D2/D3/D6, binding rule, slice 4B-3c RED); ADR-001; prior security receipts for #527, #525, #522, #328 and #523.

## Findings

No P0-P3 findings.

## Rationale

`StopUnit` keeps mode `fail`; both stop targets are derived from the job id and the approved runtime and never from listed names. `terminate` stops only the worker and maps `Active` to `Residual`, `Unknown` to `Unavailable`. `cleanup` pre-checks the inventory (`Active` is `Residual`, `Unknown` is `Unavailable`, `Absent` is a no-op), stops only the mount, and accepts only `Absent` or loaded-inactive `Terminal` as proof. `BrokerDaemon::cleanup_after_ack` refuses without durable `Acked` and never calls the adapter then; a residual mount quarantines and keeps the budget. Authority and revision are checked before any adapter call. The settle loop is bounded (10 x 50 ms). Restart matrix cannot stop or clean an orphan mount. No new dependency, secret, HTTP route or deploy change.
