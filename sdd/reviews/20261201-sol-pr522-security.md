VERDICT: APPROVED

## Evidence identity

- Provider: SpaceXSI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: medium (not exposed by the runtime; requested medium-fast)
- Branch: cursor/media-fix-umask-test-race-a0e4
- Head SHA: `bd808c9ea0f954ea9e120f471e3c6a2cdd282656`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46668538912 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T14:36:37Z
- PR: https://github.com/AgustinFalcon/storecore/pull/522
- Reviewer: bc-891f2cec-54b7-5bee-8fa9-b38eaf14e31b

## Scope read

PR #522 is test-only. It isolates the five `listen` bind tests so `umask(0o177)` cannot race other tests in the same process. Slice C in `task-005-slices-abc.md` still requires a socket created under a restrictive umask in a private directory, `fchmod 0600`, `fstatat` without following symlinks, root ownership, and `SO_PEERCRED` on each connection. The diff is one file: `backend/media-broker/src/listen.rs` (+46/-5). No `Cargo.toml`, `Cargo.lock`, workflow, SDD checkbox, HTTP, secret, deploy, Cloudinary, Ready, 4C, or TASK-006..015 change.

## Validations run

Worktree `/tmp/rev522s` at `bd808c9e` (toolchain 1.100.0), then removed. Runner uid 1000.

| Command | Result |
|---|---|
| `cargo fmt --check` | exit 0 |
| `cargo clippy --locked --all-targets -- -D warnings` | exit 0 |
| `cargo test --locked --all-targets` | exit 0. Lib: 187 passed, 0 failed, 46 ignored |
| `cargo test --locked --lib listen::` | exit 0. 7 passed |
| `cargo rustc --release --locked --lib -- --print cfg` | exit 0. cfg has no `test` |
| `cargo build --release --locked` | exit 0. rlib and binary contain none of `STORECORE_MEDIA_BROKER_LISTEN_ISOLATED`, `umask is process-wide`, `isolated_test` |

## Findings

none

## Rationale

Production bind behavior is unchanged. The only edit inside `with_umask` is a `#[cfg(test)]` assert at `listen.rs:182-186`, before the lock and before `umask`. `mod tests` is `#[cfg(test)]`, the only place `in_isolated_process` exists. The release rlib and binary do not contain that code.

The bind contract is unchanged: `BIND_UMASK` `0o177`, `SOCKET_MODE` `0o600`, `bind_for_daemon` passes `ROOT_OWNER`, `confirm_bound` runs before and after `listen`, `statat(AT_SYMLINK_NOFOLLOW)` plus mode and owner checks, `fchmod` to `0600` after bind, symlink/`EEXIST` maps to `Exists`. `SO_PEERCRED` stays in `service.rs` and is outside this diff.

The five bind tests still run all their checks in the child (mode 0600 and owner; permissive mode `Permissions` and owner `Ownership`; replacement `Replaced`; symlink `Exists` with target bytes unchanged; chmod 0666 `Permissions`). The parent requires success status and `1 passed` in stdout, so a failed child or a filter that matches nothing fails the parent. Spawn is `current_exe()` plus fixed argv and one env var: no shell, no network, no secret.
