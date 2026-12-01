VERDICT: CHANGES_REQUIRED

## Evidence identity

- Provider: SpaceXSI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: architecture
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `d84ef9c7b790696b926ff296cab8239d57c86da2`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46674043480 (in_progress when reviewed)
- UTC: 2026-12-01T15:15Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-aa9f6f3c-2947-5670-972c-9b86f05fc95e
- Status: SUPERSEDED by the fix commit `25f8004a`.

## Finding (only one, P2)

`task-005-4b3-daemon-runtime-slices.md` never said what `reconcile` does for `Terminal` + durable `Acked` + runtime `Terminal` (units still loaded but inactive, mount not `Retained`). `reconcile.rs:222-230` treats that pair as consistent, and the 4B-3c RED only resumes cleanup for `Retained`. Such a journal would keep its charge with loaded units and never reach `Released`. Required: one rule and matching REDs in 4B-3c2 and 4B-3d (re-enter cleanup, re-prove absence, persist `Released`; no `Acked` means never `Released`). No P0, P1 or P3.
