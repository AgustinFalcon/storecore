VERDICT: APPROVED

## Evidence identity

- Provider: not exposed by the runtime (launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: architecture
- Branch: cursor/media-4b3a-runtime-config-a0e4
- Head SHA: `e31104bb18c01462e1ad030a309bcb7a04bab55e`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46671029635 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T15:00Z
- PR: https://github.com/AgustinFalcon/storecore/pull/525
- Reviewer: bc-e4f3ca0d-d61d-54db-ae9f-bbcc79c2d728

## Scope read

PR title/body, slice 4B-3a and D3 in `task-005-4b3-daemon-runtime-slices.md`, ADR-001 addendum (on #523, not in this head), prior #515/#516 reviews. Full diff `2042fd8b...e31104bb`: 2 files, +289/-4 (`backend/media-broker/src/config.rs`, `backend/media-broker/src/listen.rs`). Commits `e2e29883` (tests and stubs) and `e31104bb` (implementation).

## Validations run

In a private worktree on 1.100.0: `cargo fmt --check` exit 0; `cargo clippy --locked --all-targets -- -D warnings` exit 0; `cargo test --locked --lib config::` 20 passed, 0 failed. RED check on `e2e29883`: 10 passed, 10 failed; runtime, ownership, drift and happy-path tests fail there. Worktrees removed; no edits in `/workspace`.

## Findings

No P0-P3 findings.

`KEYS` grows from 13 to 17 (`java_path`, `java_sha256`, `jar_path`, `jar_sha256`); unknown, duplicate, empty and wrong-length lines stay `ConfigError::Parse`; digests are 64 lowercase hex; paths stay absolute with `.`/`..` rejected. `ApprovedRuntime` is built only after the identity, limits, socket, journal and mount directory walks, so existing error precedence is unchanged (`production_load_rejects_a_tree_the_runner_owns` still returns `Ownership`; the lax-directory test still returns `Permissions`). Leaves are exact `0555`/`0444`, single link, expected owner, digest-checked via `ApprovedRuntime::open`; the parent walk is `open_nofollow` + `trust_parent`. Failures map to `ConfigError::Runtime`, which `listen.rs` maps to `ListenError::Unavailable`; startup refusal is `DaemonConfig::load` in `service::prepare` (exit 1 before bind). No D-Bus, spawn, HTTP, installer or journal change; no client name, credential or `store_id`. Tests cover the whole 4B-3a RED list.

Residuals (not findings): the duplicate-key case also drops `jobs`, so `Parse` is not unique to the duplicate; `build_runtime`'s comment does not mention the sticky exception `trust_parent` implements; this head's plan text still says D3 blocks 4B-3a (the decision record is #523).
