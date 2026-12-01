VERDICT: APPROVED

## Evidence identity

- Provider: Cursor cloud agent (provider id not exposed by the runtime)
- Model: Grok 4.7
- Effort: not exposed by the runtime
- Branch: cursor/media-4b3b-runtime-inventory-a0e4
- Reviewer id: bc-ac8ba7ab-51bc-5710-b3d4-8bcda9e5ba28
- Lane: architecture
- PR: https://github.com/AgustinFalcon/storecore/pull/527
- Head SHA: `04c399411b6677fc2743ef45e6a9506ee285a60d`
- Base SHA: `a37d90a8925394fd166e46a95b55d456dfe13a99` (`origin/master`; merge-base matches)
- Worktree: `/tmp/pr527-arch` (detached at the head; removed after the review)
- Toolchain: rustc 1.100.0 (0ef1bc386 2026-11-09)
- Commands:
  - `cargo test --locked --all-targets` — pass (lib 230 passed, 0 failed, 48 ignored; bin 0; integration 15 passed, 1 ignored; 0 failed overall). `pid1_inventory_matches_systemd_for_a_derived_mount_and_an_absent_job` and `pid1_inventory_reads_the_active_worker_then_the_retained_mount` ignored (no systemd PID 1); reviewed by reading `backend/media-broker/src/dbus.rs`.
  - `cargo fmt --check` — pass
  - `cargo clippy --locked --all-targets -- -D warnings` — pass
- Diff read: `origin/master...HEAD` (9 files, +1793/−3). Runtime code is `inventory.rs`, `inventory/tests.rs`, `dbus.rs`, `reconcile.rs`, `lib.rs`. Carried receipts: `sdd/reviews/20261201-sol-pr522-*.md`, `sdd/reviews/20261201-sol-pr525-*.md`.
- SDD read: `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/3-tasks/task-005-4b3-daemon-runtime-slices.md` (D2, Regla única de mount y ACK, 4B-3b RED) and ADR-001 in the same WIP.

## Findings

No P0-P3 findings.

## RED coverage

Every 4B-3b RED bullet is implemented and has a test with an assertion that would fail on the wrong state:

- Other owner, other type/options, other `Where`, nested, stacked, or oddly escaped mounts become `MountView::Anomalous` and then `RuntimeState::Unknown` (`classify_mounts` / `decide`). A mount under `mount_root` with no exact job id is `Unclassifiable`, and `enumerate` maps that to `AdapterError::Unavailable` for the whole inventory.
- One illegible line, a bad octal escape, or a missing final newline fails `parse_mountinfo` entirely.
- A derived cgroup with a child directory is `CgroupView::UnknownChildren` and the job is `Unknown`.
- `ListUnitsRequest` can only be built from `storecore-media-*.service` plus `<escape(mount_root)>-*.mount`. `UnitPatterns` fields are private; a stem that needs `\x` (hyphen, space, non-ASCII) is `InvalidMountRoot` before any bus call. `DbusMethod` wire values are unchanged, so the method is not client-selectable.
- `/srv/media/jobs` derives `srv-media-jobs-*.mount`, not the default `run-storecore_media-jobs-*.mount`.
- Active `.mount` with no matching mountinfo entry is `Unknown`, never `Retained`. Visible derived `Where` with no active unit is `Unknown`.
- A derived active unit plus a similar-but-not-exact name fails the whole classify (`Unclassifiable`), so the two are not conflated.
- `pid1_inventory_*` (read, not executed): one real derived mount is `Retained` while a second job stays absent; after stop the job disappears. The worker test expects `Active`, then `Retained` after stopping only the worker, then absent after stopping the mount. Both are `#[ignore]` and the existing `media-broker-pid1` job already filters `pid1_`.

`terminate` returns `AdapterError::Unavailable` (`inventory.rs` `RuntimeAdapter` impl). Nothing in `daemon` constructs `ProductionAdapter`. No HTTP, secrets, deploy, or new dependencies. Unit prefix `storecore-media-` is the D2 constant, not a tenant, domain, or credential. `mount_root` and the worker gid come from the caller.

## Checked risks (not findings)

- **States.** `Absent` means the job is in none of the three maps. `Active` is a worker unit in `active`/`activating`/`deactivating` or a cgroup with non-whitespace `cgroup.procs`. `Retained` is an active mount unit plus an exact mountinfo entry, with the worker not in those three states and without process bytes. `Unknown` is any mount/unit disagreement, an anomalous mount, an unknown worker state, unknown cgroup children, or a cgroup with no worker unit. Loaded inactive/failed units with no visible mount stay `Terminal`, which matches “both sides say the mount is down” and is not `Retained`. `Type=exec` plus `RemainAfterExit=true` stays `active` after the process exits, so an empty cgroup must not demote that job to `Retained`.
- **Reconcile boundary.** `reconcile` rejects `Unknown` and `Retained` before any terminate or transition and latches `ReconciliationUnavailable`. The new test covers a retained orphan. The 4B-3c matrix is not implemented in this slice.
- **Mountinfo.** Field layout matches proc(5): mount point is field 5, separator `-` is the first later field, fstype/source/super-options follow. Escapes are exactly three octal digits with value ≤ 255; a short or non-octal escape fails the file. `strip_prefix` is component-wise, so `mount_root` is not a string prefix of a sibling path.
- **mount_root.** Relative paths, `..`, `/`, and any escape that is not an fnmatch literal are rejected. Allowed stem bytes (`alnum`, `_`, `-`, `.`, `:`) are not glob metacharacters, and `-` appears only as the image of `/`.
- **Cgroups.** Only `system.slice` children with the exact worker name are attributed; other names are ignored; a prefixed-but-not-exact name fails the inventory. This is the same `/sys/fs/cgroup` + `ControlGroup` layout the existing PID 1 tests already require.
- **Races.** The three reads are sequential. A mount that is active on one side only becomes `Unknown`. A worker that is `activating` or `deactivating` stays `Active`, so a stop in progress is not reported as `Retained`.
