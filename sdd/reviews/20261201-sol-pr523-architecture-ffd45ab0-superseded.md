VERDICT: CHANGES_REQUIRED

Superseded: this verdict is for head `ffd45ab0`. Findings were fixed in a later head; the current receipt is `20261201-sol-pr523-architecture.md`.

## Evidence identity

- Provider: not exposed by the runtime (launched as grok-4.7-medium-fast)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `ffd45ab061ca4ba6dc642fac6e0bc4c36af6bb8a`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46669038387 (in_progress when reviewed)
- UTC: 2026-12-01T14:38:53Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-b8daf01f-7a70-5c3b-8443-5241a9802b52

## Findings (summary, as returned)

- P1 plan `task-005-4b3-daemon-runtime-slices.md:362`: the 4B-3d RED still said reopening after ACK cleanup does not restore budget, inverting D6 (a).
- P2 plan `:181` and `:322`: `Released` had no consistent `Absent` reconcile rule; the transition RED did not require proven absence; a `Released` job with units still present left `BudgetUsage` without the `Quarantined` that ADR-001 requires.
- P2 `progress.md:5`: attributed the slice plan to #515; #515 is the A/B/C closeout and the plan reached master in #516.
- P3 plan `:117` and `:127`: D2 and D3 still said "Bloquea 4B-3b/4B-3a" in present tense although decided.

## Validations recorded

Code facts cited by the plan matched `2042fd8b` (`RuntimeState`, `BudgetUsage::from_records`, 13 config keys, D-Bus allowlist, opcodes, state successors). No `plan.md` or `tasks.json` change. #515 merge `37aa4740` and #516 merge `af23344d` with their head SHAs and Verify runs 46604885445 and 46635702267 (7/7) were confirmed.
