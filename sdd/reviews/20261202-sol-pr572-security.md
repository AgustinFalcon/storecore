VERDICT: APPROVED

# PR #572 — independent security and privacy review

- Provider: OpenAI / Codex independent subagent.
- Requested model: GPT-6.1 Sol; requested effort: medium.
- Runtime identity caveat: exact runtime model and effort are not independently exposed or attested; these are the requested identity fields, not a claim of verified execution identity.
- Date: 2026-12-02.
- PR: https://github.com/AgustinFalcon/storecore/pull/572 — Add a session-safe CUSTOMER points page.
- Exact code HEAD: `2e6d05a3b116f692d61174610979d826b0e68bcf`.
- Exact base / origin/master: `f9b165da36ad32a413f895992caad1144cd9df1c`.

## Ordered evidence

Fresh review under `.cursor/rules/pr-dual-sol-review.mdc`; no preliminary approval was inherited.

1. Read live GitHub PR title/body and verified its head/base. Read narrow functional/technical rationale, plan and meta: this is the CUSTOMER read-only PCC-016 subcut, not completion of PCC-016. Repository AGENTS.md, PROJECT/PATTERNS and current STATUS boundaries apply.
2. Read the complete `origin/master...HEAD` diff across all 27 files, with smaller per-path reads to recover tool-output truncation. Changes include tests, closed types, guard/destination/navigation integration, presentation, adapter error classification and SDD records.
3. Executed focused validation, then completed implementation review. Initial sandbox attempts were blocked by Angular/esbuild ancestor-directory access; the approved escalated reruns passed:
   - `npm test -- --include=src/app/domain/loyalty/customer-wallet-state.spec.ts --include=src/app/data/loyalty/customer-wallet-http.repository.spec.ts --include=src/app/features/loyalty/customer-wallet.store.spec.ts --include=src/app/features/loyalty/customer-wallet-auth-integration.spec.ts`: **4 files, 33/33 tests passed**, 1.68 seconds test runtime.
   - `STORECORE_A11Y_PORT=4342 npx playwright test e2e/customer-wallet-page.spec.ts --retries=0 --workers=1 --output=test-results-sol-security-pr572`: **6/6 passed**, 14.3 seconds. Port 4342 was reserved for this run; the configuration managed its server. Generated screenshots were inspected at 390/1440 and temporary run artifacts removed afterward.
   - `git diff --check 'origin/master...HEAD'`: passed. Exact refs were checked again after validation.
4. Reviewed fence/store/domain/presentation and existing CustomerSession, AccessCoordinator logout, AccessMutationFence, real authInterceptor, customerGuard and strict wallet translator. Existing checkout-wallet and PR #561 security receipts were consulted for established privacy expectations, without transferring their verdicts.

## Findings and assessment

No new P0–P3 findings. No additional implementation gaps identified for this bounded cut.

Admission and publication require the current CUSTOMER actor, authentication epoch, active permitted CUSTOMER context, no pending revocation and the latest local request revision. Live checks close the interval before auth notifications publish. Identity/authority changes rotate cancellation, clear the snapshot, then cancel the old read; reentrant teardown cannot revive the previous actor or erase a newer read. Tests cover actor replacement, same-actor new epoch, USER context selection, pending/failed logout, late success/error, and reentrant admission/cancellation. Equivalent CUSTOMER notifications, CSRF rotation and USER-only events preserve an otherwise valid snapshot.

The real interceptor integration covers both wallet 401 and another CUSTOMER read returning 401 with a wallet already mounted. Both clear actor/private facts, publish SignIn/Denied and expose the closed CUSTOMER_LOYALTY login destination; further refresh cannot dispatch without authority. Browser logout holds the POST, rejects a late GET, then changes the synthetic customer probe to anonymous before releasing logout. Reload and renewed protected navigation remain signed out with no additional wallet GET. Anonymous and USER/OPERATOR navigation cannot mount or read the wallet.

Only a strictly admitted wallet displays facts; malformed/unsupported policy or recovery data becomes Unknown. HTTP failures and loss of authority do not become a false zero. Legitimate zero is separate from nonzero held points. Int64 amounts remain decimal strings through translation and presentation; browser layout assertions and inspected screenshots show full readable amounts on one line at both widths. Refresh retains focus, loading prevents duplicate UI dispatch, and axe reports no serious/critical violations for the wallet region. Copy describes an informational balance and explicitly conditions use on checkout quotation and applicable terms.

Closed authority/phase types own labels and behavior with Unknown fallback. The view gates private facts by authority and phase; it prints neither raw errors nor wallet identifiers/revision/recovery. This change adds no wallet storage, mutation, authentication installation, backend endpoint or USER capability. It follows the existing container/view/store/use-case/HTTP repository boundary.

## Scope and remaining gates

Approval applies to the exact code HEAD/base above. This receipt is review metadata added afterward. No commit, push, merge or deployment was performed by this lane. Full verify, backend execution and hosted CI were not rerun by this reviewer; PR claims were not treated as independently executed evidence. Browser transport is controlled synthetic HTTP over product frontend code, not a live backend authentication or loyalty homologation.

The other independent PR lane, exact-head hosted CI and coordinated base gate remain separate requirements. PCC-016 remains partial; movements/history/ledger, ADMIN adjustment/RECHECK, earning activation and redemption remain outside this approval and NO-GO for this cut. No SDD archive or broader completion is authorized by this receipt.
