VERDICT: APPROVED

# PR #504 — security/abuse review

## Evidence identity

- provider: OpenAI Codex subagent
- model/effort requested by the coordinator's repository review workflow: GPT-6.1 Sol / medium
- runtime-reported model/effort: not separately exposed; no executed model identity is inferred
- reviewer: `/root/e2_closeout_security_review`
- additional independent security skill reviewer: `/root/e2_closeout_security_review/security_review_504`
- PR: https://github.com/AgustinFalcon/storecore/pull/504
- reviewed head: `71b2f9175c8cc76453e82ae955c03a860a2d8f2e`
- base: `4e76979df4f064aa52aae353ad4c1ee541b91ee8`

## Scope and findings

No actionable P0-P3 findings. GitHub metadata confirms the exact head/base, title `feat(loyalty): model bound terminal domain`, and nine changed files. The PR body contains only a co-author trailer; the substantive purpose and bounded acceptance evidence were read from the E30/E31 WIP and the included E31A evidence. The complete nine-file diff was reviewed afresh, including all production and test files.

Private sealed roots and nested variants close ordinary same-package subclass/constructor bypasses. Validating factories and constructor guards preserve request, reconciliation snapshot, result and case-change invariants. UNKNOWN/malformed/duplicate facts cannot acquire an observation source. Known foreign crosslinks retain their complete immutable membership and hash, and cannot downgrade through the observation factory to APPLICATION or NO_APPLICATION. Canonical nullable framing separates null from empty, rejects malformed UTF-8, preserves existing non-null E2 framing and uses distinct request/observation namespaces. Replay identity distinguishes changed intent and E2 reuse.

STALE_CASE and unchanged observation intents preserve their original case. STALE_OBSERVATION receipts have no fabricated snapshot: initial settlement has null case projections, while recheck preserves the identical existing case. These pure objects express intent; they do not establish live financial authority or prove completeness of a caller-provided collection. The future writer must rebuild complete authority under locks and validate admission/hash before effects.

## Validation

- Independently ran `git diff --check` for the exact base/head: clean.
- Independently ran `node --test .github/scripts/repository-hygiene.test.mjs`: 11/11 passed.
- Independently ran `node .github/scripts/repository-hygiene.mjs`: PASS, 2787 tracked files.
- Inspected all seven focused Surefire XML reports from the implementation's post-rebase run, modified 2026-11-30 22:05:40 -03:00: 21 tests, zero failures/errors/skips (12 new terminal tests plus 9 E2/identity/architecture tests). The recorded command is `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionTest,PriceProfileCommandIdentityTest,ArchitectureBoundaryTest" test`. This reviewer did not rerun Maven or claim an independent full backend regression.
- The additional security skill reviewer read the complete exact diff independently and returned APPROVE with no P0-P3; it did not rerun tests.

## Limits

Approval covers the initial pure dormant E31A slice only. COMMITTED/RELEASED proof factories, strict persisted/JSON codecs, SQL parity, terminal persistence/closure, owner authorization, lock/remote-call protocols and runtime replay remain later gates. No SQL migration, invocation, provider call, grant, route, scheduler or activation is added. Published V51 is not adopted as settlement authority. E31/E32/E33/E34/E3 are not closed, and hosted CI/merge/post-merge results are not asserted by this receipt.
