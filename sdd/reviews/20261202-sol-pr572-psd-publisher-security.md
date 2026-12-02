VERDICT: CHANGES_REQUIRED

# PR #572 — independent PSD publisher / security review

- Date: 2026-12-02. Provider: OpenAI/Codex.
- Requested review identity: GPT-6.1 Sol / medium. Runtime model/effort identity is not independently exposed or attested by this receipt.
- Exact reviewed code HEAD: `34e2fba3308c5912bf3d2cc8fa0a72a758bcafd0`.
- Exact diff base / merge-base: `f9b165da36ad32a413f895992caad1144cd9df1c`.
- Observed origin/master: `087b495c26098bae868f8d1e44f9f62f36df9e91`; `origin/master...HEAD` uses the merge-base above.
- PR: https://github.com/AgustinFalcon/storecore/pull/572 — Add a session-safe CUSTOMER points page. GitHub currently reports pushed head `fa59e294babdb1491a44fdcaf9f1715b004e5522`; this review covers the explicitly requested local candidate, not that different remote head.

Read the PR title/body through gh, repository AGENTS/review rule, canonical PROJECT/PATTERNS/STATUS, frontend architecture guidance, wallet functional/technical specs and execution rationale. Inspected the cumulative three-dot diff, recovering source/test paths with narrower reads, and existing wallet/session-fence review receipts without inheriting their verdicts. After focused validation, inspected publisher, wallet fence/store/view, strict translator and existing authentication/revocation implementation.

## Finding

**P2 — final runner gate still rejects the complete new route census.** `frontend/scripts/run-psd-real-e2e.mjs:614` requires `evidence.routeAcceptances === 111`. The changed productive manifest has 38 route definitions, and `frontend/e2e-psd-real/route-matrix.spec.ts:66` iterates all definitions at three widths, attaching one route acceptance for each success at line 113. A completely successful current matrix therefore publishes 114 route acceptances. Once this PR's new `PublishedSurface` admits wallet, the final aggregate check still sets exitCode to 1. The narrow wallet-publication fixture and `check:psd-real` do not execute that final aggregate gate. Align the final expected identities/count with the productive manifest and test the aggregate decision, including missing and excess evidence. Hosted Verify cannot close before this is corrected.

## Independently executed validation

- `npm run check:psd-real`: PASS; security/redaction checks, 14 Node tests, TypeScript, lint and discovery of 150 browser scenarios. Discovery is not real browser/backend execution.
- Four focused Angular files (wallet state, HTTP repository, store and real auth-interceptor integration): 33/33 PASS. Initial restricted run failed because Angular compiler could not traverse workspace ancestor directories; authorized escalated rerun passed.
- `git diff --check origin/master...HEAD`: PASS.

No additional P0–P3 findings identified. Publisher translates finite surfaces once, uses fail-closed Unknown, rejects unsupported surfaces before writing census artifacts, and keeps selective redaction. Wallet authority requires the exact CUSTOMER actor/epoch, active permitted context and absence of pending revocation; publication rechecks live authority. Invalid contracts become Unknown, failures do not become false zero, refresh clears facts, and 401 clears the actor and private snapshot while offering the closed login destination. Focused tests cover stale responses and reentrant cancellation.

No source changes, commit, push, merge or deployment were performed by this lane. Browser, backend, full verify and hosted Linux were not rerun by this reviewer. Prior PR claims and earlier receipts are not independently executed evidence here. PCC-016 remains partial; movements/history, ADMIN, activation and redemption remain outside this cut. This exact-head CHANGES_REQUIRED review must be superseded after correction and fresh validation.
