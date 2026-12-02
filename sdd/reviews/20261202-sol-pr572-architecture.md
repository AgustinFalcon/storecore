VERDICT: APPROVED

# PR #572 — independent architecture and bug regression review

- Provider: OpenAI / Codex.
- Requested model: GPT-6.1 Sol.
- Requested effort: medium.
- Runtime identity caveat: the requested model and effort are not independently exposed or verifiable by this reviewer; they are recorded as requested identity, not an attestation of the actual runtime model or effort.
- Reviewer: independent architecture subagent.
- Date: 2026-12-02.
- Exact reviewed HEAD: `2e6d05a3b116f692d61174610979d826b0e68bcf`.
- Exact base / origin/master: `f9b165da36ad32a413f895992caad1144cd9df1c`.
- PR: https://github.com/AgustinFalcon/storecore/pull/572 — Add a session-safe CUSTOMER points page.

## Ordered evidence

1. Read the live PR title/body through the connected GitHub metadata tool. Read the narrow SDD motivation and functional/technical contracts in `sdd/wip/20261202-customer-wallet-page/`: CUSTOMER wallet read only, AC1–AC5, PCC-016 partial; movements, history/ledger, ADMIN, redemption and activation remain outside this cut. The PR description and preliminary approvals were treated as claims, without inheriting their verdicts.
2. Read the complete 27-file `origin/master...HEAD` diff. Reread grouped patches, including the full session-fence/store tests and account navigation addition, to recover output omitted by the first truncated tool response. Confirmed both exact SHAs locally before and after validation.
3. Independently ran focused validations below before the implementation assessment. Read repository AGENTS.md, PROJECT/PATTERNS/current STATUS context and the existing PR #561 architecture guidance as standards, without transferring its approval.
4. Reviewed implementation and existing collaborators: closed authority/phase types, strict wallet boundary, HTTP repository/use case, component-scoped store, fence, route/return destination, navigation manifest and view; inspected CustomerSession, AccessCoordinator, AccessMutationFence and real authInterceptor behavior.

## Validation executed by this lane

- `npm run check:architecture` in frontend: 9/9 tests passed; architecture scan passed.
- `npm test -- --include='**/customer-wallet*.spec.ts' --include='**/customer-loyalty.spec.ts' --include='**/app.route-coverage.spec.ts' --include='**/surface-identity.spec.ts'`: 7 files, 67/67 tests passed, exit 0. Includes the actual interceptor/repository/use-case/store/container/view 401 integration, wallet boundary, closed states, route census and session/reentrancy regressions.
- The first Angular test attempt inside the sandbox failed during compilation because ancestor-directory traversal was denied. The authorized escalated rerun above passed; no test pass is attributed to the blocked attempt.
- With `STORECORE_A11Y_PORT=4348`, `npx playwright test e2e/customer-wallet-page.spec.ts --workers=2 --retries=0`: 6/6 passed, exit 0, 12.5 seconds. Covers 390/1440 layouts, Int64 tokens, UTC expiry, focus, axe, loading/error/unknown/zero, denied guards, retained logout and late GET, durable signed-out reload/protected navigation, and real-interceptor 401 with actionable sign-in. No listener remained on port 4348 afterward.
- `git diff --check origin/master...HEAD`: passed.

## Findings and architectural assessment

No actionable P0–P3 findings.

The domain remains framework/HTTP/UI independent. Finite authority and phase sets use private constructors, static cases and fromWire fallback to Unknown. The view consumes their labels and rules directly. The existing walletFromWire remains the single JSON translator, enforcing exact fields, supported policy, bounded decimal strings, consistent expiry and zero recovery. Invalid translation becomes a typed error and Unknown phase; raw payload/error text never becomes a displayed state or balance.

The production path remains container → view → ComponentStore → existing use case → HTTP repository. The new read path introduces neither backend endpoints nor wallet mutations/storage. Guard and closed return destination preserve CUSTOMER scope, including anonymous/OPERATOR denial without wallet transport. The lazy component and productive surface census agree.

The session fence checks active CUSTOMER authority, actor, authentication epoch, pending revocation and request revision before dispatch and publication. Authority changes clear the coherent store snapshot before cancellation teardown; subjects rotate first so reentrant current reads retain ownership. Refresh removes the prior snapshot immediately. Old successes/errors cannot overwrite a replacement actor or epoch. Destroy terminates subscriptions. The real interceptor may cancel a read before its error reaches the store; losing the actor under previously admitted CUSTOMER access resolves to SignIn/Denied, removes private facts, and renders the typed login return action. The integration tests exercise both wallet 401 and an unrelated CUSTOMER read 401 while a wallet is visible.

## Scope and remaining gates

Approval applies only to the exact code HEAD/base above and the narrow read-only CUSTOMER slice. Browser fixtures control HTTP responses: they prove frontend behavior, not a live backend journey, financial authorization or provider homologation. This lane did not rerun full verify, a real backend or hosted CI and does not claim those passed. Hosted verification and the independent second review remain coordinator gates. PCC-016 stays partial; movements/history, ADMIN adjustment/RECHECK, earning/settlement activation, redemption and deployment remain NO-GO under this receipt.

This receipt is a documentation-only addition after reviewing the stated code head. It is not a GitHub approval click, merge, deployment or SDD completion declaration.
