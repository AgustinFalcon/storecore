ARCHIVE ONLY (non-gating for this stuck-marker plan PR): grok-4.7-medium APPROVED receipt for PR #524 head 2b90d07f before that restore was reverted and #524 merged at 4f5b5590.

VERDICT: APPROVED

# PR #524 — E32/E33 SDD security review

- Provider: xAI
- Model: grok-4.7
- Effort: medium
- Head SHA: `2b90d07f35cdaa9902d16771c3656d5ea4514e58`
- Base SHA: `534b2eefa5fca6a743d5bbcfc3b33a4620787256` (`origin/master`)
- Worktree: `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-e32-plan`
- PR: https://github.com/AgustinFalcon/storecore/pull/524
- Scope: documentation-only E32/E33 plan. No operational SQL, runtime grant, or activation approval.

`git rev-parse HEAD` equals `2b90d07f35cdaa9902d16771c3656d5ea4514e58`. `git rev-parse origin/master` equals `534b2eefa5fca6a743d5bbcfc3b33a4620787256`. GitHub head and base match those SHAs. Title: `docs(sdd): plan E32/E33 operational settle body, release and recheck`. The live PR body (cursor body block) states the merge gate is two independent `grok-4.7-medium` reviews on this exact head, and that Sol receipts are superseded archive.

## Diff identity

Three-dot `origin/master...HEAD` is five documentation files, +288/−6:

- `sdd/reviews/20261201-sol-pr524-architecture.md` (added)
- `sdd/reviews/20261201-sol-pr524-security.md` (added)
- `sdd/wip/20261122-phase1-commercial-coordination/2-technical/spec.md`
- `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md`
- `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/tasks.json`

`git diff --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` is empty. No `backend/src/main/kotlin` path and no `.kt` / `.sql` / `.java` file is in the diff. `git diff --check origin/master...HEAD` is clean. `tasks.json` adds only pending `PCC-015E33L`.

## Security checks

- V56 stays dormant and ungranted. The plan reserves `V56` for a later implementation PR. This cut adds no migration. The planned body of `public.loyalty_terminal_settle_v1(JSONB)` stays migrator-owned, `SECURITY DEFINER`, fixed `search_path`, schema-qualified, and ungranted. V49 remains the unused `0A000` stub. Neither function receives runtime `EXECUTE` in this plan.
- Least-privilege RED is present: `LoyaltyTerminalSettleLeastPrivilegeTest` requires real and inherited `SET ROLE storecore_runtime` to have no `EXECUTE` on the V49, V52, and V56 functions and no DML on protected relations, including the V56 operational relations. Owner-only helpers and `search_path` resistance to `pg_temp` / `public` shadowing are required.
- No runtime `EXECUTE` grant is introduced. Fuera forbids any Spring registration, bean, scheduler, or runtime grant that would activate settlement, and forbids deploy, tag, secrets, and publish.
- E2 stays unactivated. Baseline evidence and Fuera keep `loyalty_project_unbound_earning` and `JdbcLoyaltyEarningProjection` out of this cut, with zero runtime `EXECUTE`, bean, route, scheduler, or worker caller.
- Owner-only E30 relations. V56 is specified to add five new relations (`loyalty_terminal_settlement_receipts_e30`, `loyalty_terminal_settlement_audit_e30`, `loyalty_terminal_settlement_cases_e30`, `loyalty_terminal_settlement_case_events_e30`, `loyalty_terminal_effect_claims_e30`) with `REVOKE ALL` from `PUBLIC` and `storecore_runtime`, no runtime grant, closed CHECKs, and append-only triggers. Published V41–V55 columns, CHECKs, FKs, owners, grants, rows, and function signatures stay unchanged.
- Sol receipts are out of the live gate. Both `sdd/reviews/20261201-sol-pr524-architecture.md` and `sdd/reviews/20261201-sol-pr524-security.md` open with `SUPERSEDED: not in the #524 merge-gate path` and name grok-4.7-medium as the live gate. The E32/E33 Gates section says those files are superseded archive and do not gate this merge.
- Live E32/E33 merge gate is grok-4.7-medium. Plan lines under **Gates** require two independent `grok-4.7-medium` architecture and security reviews with `VERDICT: APPROVED` and no P0–P3, SHA-pinned merge, and an empty migration diff. The reviewer-model sentence overrides the GPT-6.1 Sol wording in the later E3 exit gate for E32/E33. The E3 exit gate still names GPT-6.1 Sol for E3 completion before E2 activation or E4; that sentence is not the live E32/E33 merge gate.
- E30 audit closure remains. `loyalty_terminal_settlement_audit_e30` requires exactly one immutable owner-only audit row per admitted `command_id`, for both APPLIED and REJECTED, with deferred COMMIT rejection of a receipt without matching audit, an orphan audit, a mismatch, or a duplicate. `LoyaltyTerminalSettleAuditClosureTest` covers that refusal and rollback to zero E30 rows.
- Lock target is the E30 case, not the V51 scaffold. Canonical lock step 6 is `loyalty_terminal_settlement_cases_e30 FOR UPDATE`. The plan states the V51 scaffold `loyalty_reconciliation_cases` is not this lock. V51 receipt and case relations stay under `contract_generation = 'V51_SCAFFOLD'` and are not written, adopted, or altered.
- Late-conflict reasons stay refused in V56. The writer and a forward deferred constraint reject `LATE_CREDIT_AFTER_RELEASE` and `LATE_UNPAID_AFTER_COMMIT` on any new v1 receipt, case, or event, including direct owner DML, at actual COMMIT. `LoyaltyTerminalSettleLateReasonForgeryTest` and `LoyaltyTerminalSettleTerminalProbeTest` require refusal before receipt, case, or effect, and rollback of forged owner bundles. Positive terminal late conflict remains the separate E33-L blocker, not a v1 fallback. Worker quarantine is not treated as immutable directional authority.

## Findings

- P0: none
- P1: none
- P2: none
- P3: none

This approval is documentary. It does not approve V56 SQL, E32/E33 implementation, E33-L, E3/E35 closeout, E2 activation, or any runtime grant.
