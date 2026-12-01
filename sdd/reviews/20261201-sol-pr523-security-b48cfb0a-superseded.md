VERDICT: CHANGES_REQUIRED

## Evidence identity

- Provider: SpaceXSI (runtime identity; launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: security
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `b48cfb0a4372e966fa5bf37152f6fa139d06924c`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46670179870 (in_progress when reviewed)
- UTC: 2026-12-01T14:43:20Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-460b51a7-88ff-5d98-8942-eaef234d7672
- Status: SUPERSEDED by the fix commit that follows b48cfb0a; kept so no stale verdict stays in place.

## Finding (only one, P2)

Plan lines 190-194 and 347-350: `Released` was consistent only with `Absent`, and the discrepancy list was `Active`, `Retained`, `Unknown`. `RuntimeState::Terminal` is still a variant (what `Pid1ExpectedActive::terminate` returns for inactive/failed units that remain loaded). The matrix never said `Released` + `Terminal` is a discrepancy, so an implementer could keep a job `Released` with open admission and a freed budget while a unit is still loaded. Required: add `Terminal` to the discrepancy list and the RED. The ffd45ab0 security P2 (runtime leaf modes) was verified fixed; no P0/P1.
