VERDICT: APPROVED

# PR #553 — provisional media-base security review

- Review date: 2026-12-03 UTC (2026-12-02 America/Buenos_Aires).
- Provider: OpenAI/Codex; independent security lane.
- Requested model: GPT-6.1 Sol; requested effort: medium. Runtime model/effort identity is not independently exposed or attested.
- Exact reviewed local code HEAD: `d4832b7fd1e6166dfeeedcacf9d850f0738b45e6`.
- Exact origin/master and diff merge-base: `fdc1c50ce2225790776816749893741d47ad1344`.
- PR: https://github.com/AgustinFalcon/storecore/pull/553 — Preserve buyer selection across recovery request return. Remote metadata still reported `4d45d59c132f48acae0049657c4c33438015ded3`; this receipt covers only the explicitly requested local candidate.
- **Provisional approval:** #570 remains open. This is not the final-base review or permission to merge; a later rebase needs renewed exact-head gates.

Read PR title/body via gh, AGENTS/dual-review rule, canonical PROJECT/PATTERNS/STATUS and frontend architecture guidance, recovery functional/technical intent, plan and local evidence. Read the cumulative origin/master...HEAD source/test/doc changes in file groups and recovered omitted sections with targeted reads. Existing review receipts supplied historical context only; prior verdicts were not adopted. Executed focused validation before the final assessment and verified HEAD/base again afterward.

No actionable P0–P3 findings. Only an existing coordinator-validated opaque reference is carried from login into recovery. Recovery reloads and validates the current tab record at input and again at return activation; replaced, malformed, expired, terminal or unreadable intents fail closed. The strict translator rejects extra authority/commercial fields, future kind/version, invalid quantity and invalid timestamps. The original 15-minute interval is preserved; navigation does not capture/revise/save the selection or restart its TTL. Closed RecoveryRealm/ReturnDestination instances admit continuation only for CUSTOMER with Home/Catalog. USER/Unknown and incompatible destinations receive no resume. Middle/modified activation retains a native closed destination without attaching the reference.

Login independently revalidates the flow and accepted CUSTOMER context. The reference and recovery realm never establish session authority. Existing PDP confirmation retains actor/revision checks, waits for fresh product/cart facts and requires explicit SET confirmation; no new cart mutation or relaxed fence is introduced. Public recovery HTTP remains separate from session-CSRF refresh/logout/replay behavior. Recovery payload translation retains operation-specific closed outcomes and Unknown fallback. Reset token fragments are removed before inspection and are not copied into continuation query/storage; reset credentials remain transient and reset-email correlation stays R3 NO-GO.

Independently executed on this exact local candidate:

- Nine Angular security suites: purchase-intent type, coordinator, continuation policy, recovery-return step, login store, recovery store, auth interceptor, recovery HTTP repository and intent-storage adapter — **105/105 PASS**. Authorized escalation addressed the known Angular compiler ancestor-directory restriction.
- Serial Chromium `e2e/recovery.spec.ts`, managed port 4362, zero retries — **20/20 PASS**, 31.3 seconds. Includes nondefault variant B, requested 3 versus existing 7, fresh price/stock before confirmation, no premature cart PUT and one exact SET; original TTL before/after expiry; replacement/malformed/USER suppression; native middle-click closed destination; reset-fragment, unknown realm/outcome, delayed response, dual-session reset and keyboard/axe regressions at 320/1440.
- Cumulative `git diff --check origin/master...HEAD`: PASS. Exact HEAD/base rechecked. No listener remained on port 4362; own temporary browser output removed only after resolving and verifying its absolute path inside this worktree.

Findings were exchanged with the architecture lane after independent assessment. Only this receipt was written; no product edit, commit, push, merge, deploy or secret use. Controlled browser HTTP proves frontend behavior, not real provider delivery or backend homologation. Full verify, hosted CI and postmerge verification were not independently rerun by this lane. #570 integration, final-master base/review and exact final pushed-SHA hosted gates remain pending. R3 emailed-reset/cross-device continuity remains documented_deferred/NO-GO; this WIP must not be archived as fully completed.
