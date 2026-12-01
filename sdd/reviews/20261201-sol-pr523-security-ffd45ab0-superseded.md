VERDICT: CHANGES_REQUIRED

Superseded: this verdict is for head `ffd45ab0`. The finding was fixed in a later head; the current receipt is `20261201-sol-pr523-security.md`.

## Evidence identity

- Provider: not exposed by the runtime (launched as grok-4.7-medium-fast; runtime identity SpaceXSI)
- Model: Grok 4.7 (as reported by the runtime)
- Effort: not exposed by the runtime
- Branch: cursor/media-4b3-decisions-record-a0e4
- Head SHA: `ffd45ab061ca4ba6dc642fac6e0bc4c36af6bb8a`
- Base SHA: `2042fd8b4f819d327fca214e96e9d89c58938239`
- Verify run: 46669038387 (in_progress when reviewed)
- UTC: 2026-12-01T14:39:30Z
- PR: https://github.com/AgustinFalcon/storecore/pull/523
- Reviewer: bc-26af6ab4-aaff-5ab2-98de-723e5d1fa3dd

## Findings (summary, as returned)

- P2 plan `task-005-4b3-daemon-runtime-slices.md:223-224`: the 4B-3a RED said a runtime path with group or other bits fails. `ApprovedRuntime::approve` (`runtime.rs:170-176`) accepts only Java `0o555` and jar `0o444`, both of which carry group and other bits so the worker can execute Java without writing it (ADR-001). The "no group/other bits" mask belongs to the config file and its private directories. The RED had to keep the config on the root-owned `O_NOFOLLOW` walk and keep the runtime leaves on exact `0555` and `0444`, root owner, one link, digest and `IdentityDrift`.

## Validations recorded

Docs-only diff, 13 files under `sdd/`, no code, workflow, Cargo or config change; no `plan.md` or `tasks.json` change; `git diff --check` clean; secret scan found only prose in carried receipts. Cited master facts matched (`dbus.rs` allowlist, `reconcile` Unknown handling, `BudgetUsage::from_records`, journal versions 1 and 2, `config.rs` 13 keys, `SO_PEERCRED` before `Effect`, `ClosedDispatcher`). D1, D2 and D6 did not weaken any checked property.
