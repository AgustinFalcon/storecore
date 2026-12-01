VERDICT: CHANGES_REQUIRED

## Evidence identity

- Provider: SpaceXSI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: architecture
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `f75fb9f74bf457464a7876a375e0168b5d61f989`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46674043480 (in_progress when reviewed)
- UTC: 2026-12-01T15:05Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-b1f3a76d-f20b-5b49-b30b-85eafbb25c11
- Status: SUPERSEDED by the fix commit that follows f75fb9f7.

## Finding (only one, P2)

Plan lines 184-185, 326-336 and 340-347 against `reconcile.rs:222-230`. The binding restart rule ended `Terminal` + `Retained` + durable `Acked` at runtime `Absent` without naming a transition to `Released`; `reconcile_non_running` already treats `(Terminal, Absent)` as consistent for every output phase. A `Terminal` + `Acked` journal whose units are already absent (the durable result of 4B-3c cleanup, a crash after absence is proven and before `Released` is persisted, or a journal written before `Released` existed) would stay charged forever, and every 4B-3c2 RED started from an already-`Released` job. Required: one rule that `Terminal` + durable `Acked` + absence re-proven by systemd and `mountinfo` persists `Released` and frees jobs, mounts, bytes and inodes, including journals produced by 4B-3c cleanup, plus matching REDs in 4B-3c2 and 4B-3d. The previous b48cfb0a findings were verified fixed; no P0/P1/P3.
