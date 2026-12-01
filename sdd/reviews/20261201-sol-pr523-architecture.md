VERDICT: APPROVED

## Evidence identity

- Provider: SpaceXSI (runtime identity)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: architecture
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `88cb1de2dc970d51204d561a14399de2025fe17f`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46676026910 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T15:15Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-0652ebc9-b8b2-53f3-be5f-fef17b8eae8f

## Validations run

`git diff --check 2042fd8b...HEAD` exit 0; 21 files, all under `sdd/`; no `plan.md`, `tasks.json`, checkbox or backend change. Code facts at base checked: `RuntimeState` variants, `reconcile_non_running` consistency pairs, `BudgetUsage::with_record`/`from_records`, `JobState::allows`, `OutputPhase::Acked` (no successor), `JobRecord::restore`, journal versions 1 and 2, `finish_reconciliation` (`ReconciliationNotPending`), 13-key config set, D-Bus methods, runtime leaf modes.

## Findings

No P0-P3 findings.

The `Terminal` + durable `Acked` + runtime `Terminal` row now resumes cleanup and persists `Released` only after absence is re-proven; without `Acked` it never becomes `Released`. The restart matrix for `Terminal` and `Released` against `Retained`, `Absent`, `Active`, runtime `Terminal` and `Unknown`, with and without `Acked`, is internally consistent and matches `with_record`. Order 4B-3a, 4B-3b, 4B-3c, 4B-3c2, 4B-3d, 4B-3e1, 4B-3e2; D1, D2, D3, D6 decided (a); D4 and D5 open; no scope creep.
