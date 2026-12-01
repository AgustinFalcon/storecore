VERDICT: APPROVED

## Evidence identity

- Provider: SpaceXAI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: medium (not exposed by the runtime; requested medium-fast)
- Branch: cursor/media-fix-umask-test-race-a0e4
- Head SHA: `bd808c9ea0f954ea9e120f471e3c6a2cdd282656`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46668538912 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T14:38:30Z
- PR: https://github.com/AgustinFalcon/storecore/pull/522
- Reviewer: bc-32d7212f-6b35-538e-b66a-61de03b69dd3

## Scope read

PR #522 is tests-only. The diff is `backend/media-broker/src/listen.rs` (+46/-5). Production bind still uses umask `0o177`, `fchmod` `0600` and `confirm_bound`, as Slice C in `task-005-slices-abc.md` requires. No checkboxes, HTTP, secrets, deploy, Cloudinary, Ready, 4C or TASK-006..015.

The diagnosis holds. `World::new` (`output.rs:1686-1689`) does `create_dir(base)` and then `create_dir(base/name)` before `set_permissions`. `with_umask` sets process-wide umask `0177` for the bind window, and its mutex only serializes other `with_umask` callers. A directory created in that window is mode `0600` (no execute), and a nested `create_dir` then fails with `EACCES`. Reproduced outside the suite: `umask(0o177)` plus `mkdir` gave mode `0600` and the child `mkdir` failed with errno 13.

## Validations run

Toolchain 1.100.0 in worktree `/tmp/rev522a` (removed afterwards).

- `cargo fmt --all -- --check`: exit 0
- `cargo clippy --locked --all-targets -- -D warnings`: exit 0
- `cargo test --locked --all-targets`: exit 0; lib 187 passed, 46 ignored; repeated 5 more times, same counts
- `--test-threads=8 listen:: a_copy_directory_that_cannot_create_the_copy_changes_nothing`, 15 times: each 8 passed
- `cargo test --locked --lib listen::`, 3 times: each 7 passed
- Harness check: `--list` names are `listen::tests::<name>`; `--exact` on a missing name exits 0 with `0 passed` and no `1 passed`, so the parent assertion catches it
- Release rlib and binary: isolation string absent; test binary: present

## Findings

none

## Rationale

Every path that reaches `with_umask` is one of the five `isolated_test!` bodies: `bind_with_owner`, `create_bound`, `create_bound_permissive`. The child is `current_exe` with `--exact listen::tests::<name>` and `--test-threads=1`, and the marker env is set only on that `Command`. The parent requires success and `1 passed`, so a rename or zero-match fails the parent. The macro and `stringify!` keep the filter aligned with the function name.

The two listen tests left in-process return from `open_trusted_directory` before `create_bound`. `service::tests::the_binary_entry_rejects_missing_args_and_a_runner_owned_config` fails the root-owned trust walk before `bind_for_daemon`. No other crate path calls `with_umask`, and there is no other `umask`, `set_current_dir` or `set_var` in `backend/media-broker`.

The `media-broker-pid1` job filter (`pid1_`) does not select the listen tests, and integration binaries are separate processes that do not bind. The assert sits before `umask` changes, so a future in-process bind panics without leaving `0177` set.
