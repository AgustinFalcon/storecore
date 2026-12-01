VERDICT: CHANGES_REQUIRED

Superseded: this receipt covers head `1aa57e9e` only. The P2 below was fixed RED-first in the next head; see `20261201-sol-pr529-architecture.md`.

## Evidence identity

- Provider: SpaceXSI
- Model: Grok 4.7
- Effort: not exposed by the runtime
- Branch: cursor/media-4b3c-terminate-cleanup-a0e4
- Reviewer id: bc-e7f7575a-a25f-59f5-a335-d57e81162a59
- Lane: architecture (slice 4B-3c)
- PR: https://github.com/AgustinFalcon/storecore/pull/529
- Head SHA: `1aa57e9e25064c9b5c9e2d2e86fde799bb30252f`
- Base SHA: `066c29fb70856c2015599f60c2ce330e2c7fe9e7` (`origin/master`)
- Verify run: 46702511463 (7/7 success)
- Worktree: `/tmp/pr529-arch` (detached at the head; removed after the review)
- Toolchain: rustc 1.100.0 via `backend/media-broker/rust-toolchain.toml`
- Commands (cwd `backend/media-broker`):
  - `cargo test --locked --all-targets` — exit 0; lib 259 passed, 0 failed, 51 ignored; 274 passed and 52 ignored overall.
  - `cargo clippy --locked --all-targets -- -D warnings` — exit 0.
- Privileged `pid1_*` tests are `#[ignore]` (PID 1 is tini); reviewed by reading.

## Why read

PR title/body; SDD `task-005-4b3-daemon-runtime-slices.md` (D1/D2/D3/D6, "Regla única de mount y ACK", slice 4B-3c); ADR-001; prior architecture receipts for #523, #527, #525 and #328.

## Findings

### P2 — A proved residual worker on the restart path skips quarantine

`ProductionAdapter::terminate` returns `AdapterError::Residual` when the settled inventory is still `Active` (`inventory.rs:662-665`). `BrokerDaemon::terminate` and `resume_cleanup` quarantine on `Residual`, but `terminate_verified` (`reconcile.rs:322-336`) turned every result other than `Ok(Terminal)` into `fail_closed(TerminationUnverified)`. `Starting`/`Running`/`Terminating` observed `Active` or `Retained`, and `Allocated`/`InputSealed`/`Terminal` observed `Active`, stayed put instead of moving to `Quarantined`. Admission did close and no job was marked `Terminal`, but the missing transition is the quarantine this slice assigns to a residue that survived the bounded settle.

Fix requested: branch on the adapter result in `reconcile_expected` and `reconcile_non_running`: `Ok(Terminal)` keeps the success path; `Err(Residual)` records a mismatch and quarantines at the pre-stop revision (`terminated` not incremented, `transitioned += 1`); other results stay `TerminationUnverified`; orphans stay fail-closed. Add a reconcile test that feeds `Err(Residual)`. Update the `RuntimeAdapter::terminate` docs.

## Rationale

Everything else matched the Regla única and the slice boundary: worker-only `terminate`, post-ACK `cleanup`, `Retained` restart rows, `terminated` versus `transitioned` accounting, authority and revision checks in the daemon, default fail-closed `cleanup`, no new dependency, no journal migration, no `Released`, no wiring, no plan or tasks checkbox changes.
