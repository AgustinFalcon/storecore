VERDICT: APPROVED

## Evidence identity

- Provider: SpaceXSI
- Model: Grok 4.7
- Effort: not exposed by the runtime
- Branch: cursor/media-4b3b-runtime-inventory-a0e4
- Reviewer id: bc-223d384c-7be1-5932-9337-58694b034ae2
- Lane: security (D2 allowlist, slice 4B-3b)
- PR: https://github.com/AgustinFalcon/storecore/pull/527
- Head SHA: `04c399411b6677fc2743ef45e6a9506ee285a60d`
- Base SHA: `a37d90a8925394fd166e46a95b55d456dfe13a99` (`origin/master`)
- Worktree: `/tmp/pr527-sec` (detached at the head; removed after review)
- Toolchain: rustc/cargo 1.100.0 via `backend/media-broker/rust-toolchain.toml` (cwd `/tmp/pr527-sec/backend/media-broker`)
- Commands:
  - `cargo test --locked --all-targets` — exit 0. Lib 230 passed, 0 failed, 48 ignored; bin 0; `protocol_vectors` 5 passed; `snapshot` 6 passed; `transport` 4 passed; `pid1_mmap_after_seal` 1 ignored. 245 passed, 49 ignored, 0 failed.
  - `cargo clippy --locked --all-targets -- -D warnings` — exit 0
- `pid1_inventory_*` (`dbus.rs` 3394–3460) were not executed. PID 1 on this VM is `tini`, and both tests are `#[ignore]`. Reviewed by reading.

## Why read

PR title/body: production `RuntimeAdapter::enumerate` for slice 4B-3b under D2. Two patterns only (`storecore-media-*.service` and `<escape(mount_root)>-*.mount`). `ListUnitsRequest` is the only bus input. `DbusMethod` wire values stay unchanged. Mountinfo and cgroups must agree. `Retained` is fail-closed in `reconcile` until 4B-3c. `terminate` stays `Unavailable`. No HTTP, secrets, deploy, or new dependencies.

SDD (`task-005-4b3-daemon-runtime-slices.md` D2 lines 90–98, slice 4B-3b lines 199–236, ADR binding “Regla única” lines 123–148): add `ListUnitsByPatterns` with exactly those two patterns, verify every row by exact derived identity, and treat a systemd/`mountinfo` disagreement as `Unknown`, never `Retained`. ADR-001 (lines 167–208): per-job `tmpfs` is `nosuid,nodev,noexec` with a 48 MiB cap; the broker unmounts only after ACK and proven absence of processes; restart enumeration is by exact identity; discrepancy keeps evidence and closes admission.

Prior reviews applied: `sdd/reviews/20261201-sol-pr525-security.md` (runtime loader stays closed; no D-Bus in that cut), `sdd/reviews/20261201-sol-pr522-security.md` (listen umask, no bus change), `sdd/reviews/20261121-sol-pr328-security.md` (`StartTransientUnit` / `StopUnit` mode `fail`; `DbusMethod::from_wire` not on the call path).

Diff is 9 files, +1793/−3: `inventory.rs`, `inventory/tests.rs`, `dbus.rs` (list method + two ignored PID 1 tests), `reconcile.rs` (`Retained` boundary), `lib.rs` (module), and the carried #522/#525 receipts. `Cargo.toml` / `Cargo.lock` unchanged. `#![forbid(unsafe_code)]` remains.

## Findings

No P0-P3 findings.

## Rationale

The method name is a string literal in `ZbusSystemd::list_units_by_patterns` (`dbus.rs:225-228`). The other bus calls remain `StartTransientUnit`, `StopUnit`, and `GetUnit`. `DbusMethod` (`systemd.rs:14-30`) is still only those three plus `Unknown`; wire values 4, 5, 6, and 255 stay `Unknown`, and `from_wire` is not on a production call path. A client byte cannot select `ListUnitsByPatterns`.

`ListUnitsRequest` fields are private. `new` (`inventory.rs:104-109`) accepts a request only when it is exactly `UnitPatterns::as_array()`, and `derive` (`inventory.rs:112-116`) copies that same pair. The bus sends `request.patterns()` and an empty state vector (`dbus.rs:221-228`). Empty `states` is “no state filter” in systemd 255 `unit_passes_filter` (`strv_isempty` skips the overlap check), so inactive, failed, activating, and deactivating units are not dropped. No caller, config string, or unit name is concatenated into the pattern. `mount_root` affects only the second pattern, and only after `UnitPatterns::derive`.

`derive` (`inventory.rs:64-83`) takes the stem of `mount_unit_name` and requires every byte to be ASCII alphanumeric or `_`, `-`, `.`, `:`. systemd path escape (`unit.rs:178-200`) leaves only those characters unescaped; `/` becomes `-`; every other byte, including `*`, `?`, `[`, `\`, space, and non-ASCII, becomes `\xHH`. Those stems return `InvalidMountRoot` before any bus call (`inventory.rs:70-76`, tested for `/srv/media-jobs`, a space, non-ASCII, `/`, a relative path, and `..`). The only `*` in either pattern is the one the formatter inserts. systemd matches with `FNM_NOESCAPE` (backslash is literal). Rejecting `\x` stems is therefore stricter than the bus: those roots are not inventoried, and a backslash never reaches fnmatch where it could be misread. Checked against the installed interface `/usr/share/dbus-1/interfaces/org.freedesktop.systemd1.Manager.xml` (states, then patterns) and systemd’s `method_list_units_by_patterns`, which reads in that order. The call tuple matches.

A glob such as `srv-media-jobs-*.mount` also matches a longer escaped name (`/srv/media/jobs-extra/...`). `classify_units` (`inventory.rs:336-374`) keeps a row only when the remainder is exactly 32 lowercase hex. Anything else, including a similar name, uppercase hex, or a duplicate row, is `Unclassifiable`, and `enumerate` maps that to `AdapterError::Unavailable` (`inventory.rs:590-591`). It is not attributed and not omitted as `Absent`. The escape is per-byte and injective, so `{stem}-{32 hex}.mount` is only `mount_root/<hex>`. `Path::strip_prefix` is component-wise, so `/srv/media/jobs` does not claim `/srv/media-jobs` or `/srv/media/jobsx` (`inventory.rs:266-268`, test at `inventory/tests.rs:276-286`).

Reply rows are the documented `(ssssssouso)` tuple. A shape mismatch is a zbus error and becomes `Unavailable`. The object path must be longer than `/org/freedesktop/systemd1/unit/` (`dbus.rs:231-241`); the path is not used for a further call. Name, load state, and active state are taken from fields 0, 2, and 3, which matches the Manager tuple (name, description, load, active, sub, following, path, job id, job type, job path). systemd lists only `k == u->id`, so alias hashmap keys are not extra rows. Non-`loaded` (`masked`, `not-found`) and unknown active states (`reloading`, `maintenance`, empty) become `UnitState::Unknown` (`unit.rs:62-70`, `inventory.rs:342-347`). `decide` (`inventory.rs:456-494`) returns `Unknown` for that worker, for an activating/deactivating/unknown mount, for `UnknownChildren`, and for a cgroup with no worker unit. `Active` is only an active, activating, or deactivating worker, or a cgroup with a non-whitespace `cgroup.procs`. `Retained` requires mount unit `active`, an exact visible mount, and no running worker. Disagreement (unit without mount, or mount without an active unit) is `Unknown`.

Mountinfo (`inventory.rs:175-242`) fails the whole buffer on a missing trailing newline, an empty field, a non-decimal id, a bad `major:minor`, a missing `-` separator, a field count other than separator+4, bad UTF-8, or a bad octal escape (not three octal digits, or a first digit above `3`, so the decoded byte stays in `0..=255` and the shift does not overflow). Optional fields sit before the first `-` at index ≥ 6, which is the kernel layout. The mount point and source are unescaped; a raw newline splits the line and fails the parse. `..` under the root is `Unclassifiable`. Nested, stacked, and oddly escaped mounts for a real job id are `Anomalous`, and any anomaly overwrites `Exact` (`inventory.rs:281-289`). `expected_mount` (`inventory.rs:294-314`) requires `fstype`/`source` `tmpfs`, VFS flags `nosuid`, `nodev`, and `noexec`, and superblock tokens `mode=3770`, `size=49152k` (`MOUNT_BYTES / 1024`), `nr_inodes=1024`, and `gid=<worker gid>`. A present `uid=` must be `uid=0`. Kernel shmem omits `uid=0`, so a missing uid is the root-owned form; a non-zero uid is rejected. A mismatched flag, size, mode, owner, or type is `Anomalous` and therefore `Unknown`, not `Retained`.

Cgroup reads (`inventory.rs:391-428`) use the production root `/sys/fs/cgroup` only from `ProductionAdapter::system` (`inventory.rs:535-543`). A missing slice, unreadable directory, or missing `cgroup.procs` is `Unavailable`. A name with the worker prefix that is not exactly `storecore-media-<hex>.service`, or a non-directory, is `Unclassifiable`. Child directories are `UnknownChildren`. `with_sources` is the fixture seam; the daemon is not wired to it in this diff. Worker units set `ProtectControlGroups=true` (`dbus.rs:372`), so the worker cannot mkdir a child cgroup to hide processes from `cgroup.procs`. A cgroup that exists without a worker unit is `Unknown`. Snapshot order is units, then mountinfo, then cgroups; a source that appears in only one of them becomes `Unknown` or fails the read, not `Absent`/`Terminal`/`Retained`.

`reconcile` (`reconcile.rs:132-141`) treats `Retained` like `Unknown` and returns `UnknownObservation` with admission `ReconciliationUnavailable` before any terminate. `ProductionAdapter::terminate` (`inventory.rs:594-596`) always returns `Unavailable`. No new dependency, secret, HTTP route, or deploy change.
