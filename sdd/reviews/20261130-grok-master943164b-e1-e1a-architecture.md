VERDICT: CHANGES_REQUIRED

## Evidence identity

- provider: Cursor
- model requested: grok-4.7-medium
- model reported by the runner: Grok 4.7 (self-reported; the runner did not state a more specific identifier)
- effort: medium
- lane: architecture/domain/SDD
- scope: cumulative PCC-015E0 contract, PCC-015E1 (PR #480) and PCC-015E1A (PR #486) as merged on master
- head SHA reviewed: `943164bbb12424cee41f79d8054d671e5804abf7`
- base SHA: `4e0eaf0951628c9f0350a048d97f11b8a936cb5c`
- subagent: `bc-21224057-f222-52c2-af94-cd193f024219`
- checkout: isolated detached worktree at the exact head (`git rev-parse HEAD` confirmed), removed afterwards

This is a real, non-manual run. It does not review a PR head. PRs #480, #485 and #486 were merged earlier; this run reviews the state they left on master. Provenance of each PR is in `20261130-pr480-review-provenance.md`, `20261130-pr485-review-provenance.md` and `20261130-pr486-review-provenance.md`.

## Findings

1. P2. `evidence/pcc-015e1-domain-schema-20261128.md:37` and `evidence/pcc-015e0-accreditation-contract-20261128.md:32`. The E1 evidence still says E3 owns the payment-attempt fence and that E1 waits for its PR to merge. The E0 contract evidence still says E1/E1A stay open until a forward migration adds the dormant fence. At this SHA V49 already creates `loyalty_unpaid_retry_fences`, the `SYSTEM/TERMINAL_SETTLE/ORDER` arm and the dormant `loyalty_terminal_settle`, and #480 and #486 are merged. The spec at lines 256 and 270 already splits table creation from the E3 insert. Fix: state that #486/V49 added the dormant objects, that E1 and E1A remain `in_progress` only for the missing gates, and that E3 owns the fence insert plus the `accredit` / `terminateUnpaid` guards.
2. P3. `sdd/STATUS.md:5`. The canonical status says the E1A merge is still missing. This commit is that merge (PR #486). `in_progress` is still right because hosted gates and post-merge CI were not in the tree. Fix: record the merge at `943164b` and keep the task open only for the gates that are actually absent.
3. P3. `backend/src/main/kotlin/com/storecore/loyalty/domain/LoyaltyTerminalAuthority.kt:23` and `:56`. `LoyaltyTerminalAuthorityReason` publishes `CORRUPT_EVIDENCE`, `CORRELATION_MISMATCH`, `MONEY_MISMATCH`, `FUTURE_APPLICATION`, `DUPLICATE_ACCREDITATION`, `COMPETING_ATTEMPT`, `FUNDED_REVERSAL`, `UNRESOLVED_INCIDENT` and `CONTRADICTORY_PAYMENT`, but `assess` never returns them. `Pending` has a public constructor while `Accredited` and `VerifiedUnpaid` are internal, so any module can forge `Pending(FUNDED_REVERSAL)`. The policy only emits `Pending(NO_APPLICATION)` or `Unknown`. Fix: make `Pending` constructible only from the policy and do not expose reason cases the policy cannot produce.

Disposition: findings 1 and 2 are corrected by the docs closeout PR that records this receipt. Finding 3 is code and is delivered by its own PR (PCC-015E1B), with no waiver.

## Validations actually run

- Isolated worktree, `git rev-parse HEAD` = `943164bbb12424cee41f79d8054d671e5804abf7`.
- `mvn -q "-Dtest=LoyaltyTerminalAuthorityTranslatorTest,LoyaltyTerminalPlanningTest,LoyaltyPersistenceDomainTest,ArchitectureBoundaryTest" test` in that worktree's `backend`: exit 0. Planning 24, Translator 12, PersistenceDomain 13, ArchitectureBoundary 2. Total 51 run, 0 failures, 0 errors, 0 skipped.
- `mvn -q "-Dtest=LoyaltyTerminalSettlementMigrationTest,LoyaltyAccreditationEvidenceMigrationTest" test` (Testcontainers PostgreSQL 16, Docker 29.1.2): exit 0. Settlement migration 2, accreditation migration 1. Total 3 run, 0 failures, 0 errors, 0 skipped. The settlement test asserts LOYALTY `DISABLED`, runtime `42501` on `loyalty_terminal_settle`, and migrator `0A000` for null and non-null arguments.
- Not run: the evidence's 38-suite / 270-test combined regression, the rest of the backend suite, and hosted Verify. No CI claim is made by this run.

## What was read

`AGENTS.md`, `sdd/STATUS.md` (loyalty sections), `sdd/PROJECT.md`, `sdd/PATTERNS.md`, spec amendment lines 247-276, `tasks.json` PCC-015E through E4, the evidence files `pcc-015e0-accreditation-contract-20261128.md`, `pcc-015e0-hosted-closeout-20261128.md`, `pcc-015e1-domain-schema-20261128.md` and `pcc-015e1a-alignment-implementation-20261129.md`, the full diff stat `4e0eaf0..943164b` and the SDD diff, `LoyaltyTerminalAuthority.kt`, `LoyaltyEarningOutcome.kt`, `LoyaltyTerminalSettlement.kt`, `LoyaltyTerminalAuthorityTranslation.kt`, `LoyaltyCommandIdentity.kt`, `LoyaltyCheckoutEvidence.kt`, `LoyaltyPolicy.kt`, `LoyaltyValues.kt`, V44 snapshot CHECKs, V46 loyalty admission, V47 command constraints, V48, V49, the translator, planning and settlement migration tests, `ArchitectureBoundaryTest.kt`, and the prior reviews listed below.

## Residual risks and gaps

- Accredited plus any unpaid application, and `fundedReversal=true`, become `Unknown`, then `LoyaltyTerminalSettlement.Rejected(UNKNOWN_AUTHORITY)` (`LoyaltyTerminalAuthority.kt:76` and `:95`, `LoyaltyTerminalSettlement.kt:80`). That withholds credit and keeps holds, which matches "UNKNOWN is not actionable". The spec also says a reversal opens or retains reconciliation and that a later credit against a fence or unpaid row is `BLOCKED_CONFLICT`. `LoyaltyReconciliationState.BLOCKED_CONFLICT` is unused by this planner. E3 still has to define that case; this cut does not persist one.
- `loyalty_validate_unpaid_retry_fence` does not reject a fence when the same order already has `PAYMENT_ACCREDITED`. `LoyaltyTerminalSettlementMigrationTest.kt:138` inserts that accredited application and `:147` fences the cancelled zero-amount application successfully. V48's witness trigger likewise correlates only the selected application. No runtime INSERT or EXECUTE grant makes that live. The reversal input is still one boolean named `fundedReversal`, not the four `review_status` values.
- E2 projection, E3 worker guards, receipt persistence and any EXECUTE grant are absent, as required. The claimed 270-test local regression was not re-run.

## Existing tech reviews applied

`sdd/reviews/20261128-sol-pr477-architecture.md` (CHANGES_REQUIRED on `4e0eaf0`; the unavailable-authority and APPROVED-only defects are what the amended contract removes); `sdd/reviews/20261128-sol-pr481-architecture.md` and `20261128-sol-pr481-security.md` (contract head `a2860ad` only; security approved that text, not this implementation); `ArchitectureBoundaryTest` (new domain files have no Spring, Jakarta, JPA or Mercado Pago imports); `sdd/PATTERNS.md` (domain/application split, pinned `search_path`, no runtime write grant); the closed-domain and hexagonal backend standard (sealed authority, one persisted-input translator, Unknown fallback).
