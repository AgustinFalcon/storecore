VERDICT: APPROVED

## Evidence identity

- Provider: SpaceXSI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: security
- Branch: cursor/media-4b3a-runtime-config-a0e4
- Head SHA: `e31104bb18c01462e1ad030a309bcb7a04bab55e`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46671029635 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T15:00Z
- PR: https://github.com/AgustinFalcon/storecore/pull/525
- Reviewer: bc-ec0a5105-517b-58eb-8fa7-9388cb82058f

## Validations run

Private worktree, toolchain 1.100.0: `cargo fmt --check` exit 0; `cargo clippy --locked --all-targets -- -D warnings` exit 0; `cargo test --locked --lib config::` 20 passed, 0 failed.

## Findings

No P0-P3 findings.

`DaemonConfig::load` still passes `ROOT_OWNER` (0). The runtime is built only after the existing directory checks, and `service::prepare` turns every load failure, including `ConfigError::Runtime`, into exit 1 before bind. `listen.rs` maps `ConfigError::Runtime(_)` to `ListenError::Unavailable` and drops the inner variant, so no path or digest leaks and the error never becomes success. Paths stay absolute and reject NUL, `.` and `..`. Digests must be 64 lowercase hex bytes, decoded with `as_chunks::<2>` and a nibble match, with no index panic. The key set is closed at 17; unknown, duplicate and missing keys are `Parse`; the config read stays capped at 4096 bytes. The unchanged opener walks from `/` with `openat` and `O_NOFOLLOW` on each component, then `fstat`s the fd for regular file, `nlink == 1`, expected owner and `st_mode & 0o7777` equal to `0555` or `0444` (setuid, setgid and sticky fail); the digest is taken from that fd. `confirm()` reopens both paths and compares digest, kind, device and inode, so a same-bytes replaced jar is `IdentityDrift`. Parents must be owned by root or the expected uid, group/other write rejected unless sticky. In production the expected uid is 0, so a runner-owned leaf or parent cannot be swapped in by a non-root user. No new production `unwrap`, `expect` or `unsafe`.

Prior reviews applied: PR320, PR335, PR338 and PR513 security reviews. D3 (a) read from the #523 branch; it is not in this diff.
