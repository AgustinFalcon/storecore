VERDICT: APPROVED

## Evidence identity

- Provider: not exposed by the runtime (communication identity: Grok 4.7, SpaceXSI)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime (requested medium-fast)
- Lane: security
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `88cb1de2dc970d51204d561a14399de2025fe17f` (includes `25f8004a8967e0189d3c023758d9912c82dbc443`)
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46676026910 (in_progress when reviewed; final result recorded by the PR author in the hand-off)
- UTC: 2026-12-01T15:15Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-f053f098-9c2d-5bb4-ab5d-cffd78c46093

## Validations run

`git diff --check 2042fd8b...HEAD` exit 0; secret scan of the diff clean (only prose naming the patterns inside carried receipts); `plan.md` and `tasks.json` untouched; `backend/` identical to base.

## Findings

No P0-P3 findings.

The restart release for `Terminal` + durable `Acked` + runtime `Terminal` is not absence: cleanup resumes, stops what remains, re-checks systemd and `mountinfo`, and persists `Released` only after the proof; any loaded unit, failed proof or failed persist keeps the job `Terminal` with budget and admission held. Without `Acked` it never becomes `Released`. The proof is rebuilt by the broker cleanup and is not replayable from a journal flag, client frame or worker-written tmpfs file. `Unknown`, truncated `mountinfo` and systemd/mountinfo disagreement do not free budget. No client or tmpfs-writing worker can drive the release. D1, D2, D3 and D6 keep their (a) decisions with the fail-closed constraints; no customer, domain, credential, SKU or price is hardcoded.
