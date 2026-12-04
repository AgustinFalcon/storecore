# Local preparation of draft PR #559 — 2026-12-04

## Exact scope and lineage

Remote inspected read-only: PR #559 OPEN/draft, base `feat/storecore-price-presentation`, published head `1ae1b82b3b7780f1a514a96c27845c4202db9883`. Historical Verify `46997483793` is 7/7 success on that head only.

Backed up local branch as `backup/storecore-buyer-order-history-pre-227fdd67-20261204` at that published head. Rebased only the five commits after old #545 `4f1d58e27ecdc4f8a646f3c90e9b2bdfd086d8ea` onto supplied current #545 `227fdd678d769d5fe71a02af920f4b15b3f9d738`. Prepared code head: `f0a030695c8e04bec335503d547856d03f79279f`.

Only conflict: adjacent Added entries in CHANGELOG; preserved checkout SKU and buyer-history entries. `git range-diff` shows the first commit differs only in changelog context and the remaining four commits unchanged. No runtime source correction was necessary. `git diff --check` passed. No write in the #545 worktree, NVDA fixture or PR; no push or merge.

## Local checks on prepared code head

- `npm run check:ua-real`: PASS, provider contract test 1/1, TypeScript and discovery of 40 real scenarios. Discovery does not count as real backend execution.
- `npm run verify`: architecture 9/9, service smoke 3/3 and lint passed. Initial sandbox run failed in esbuild resolving workspace/Angular paths with ancestor access denied. Escalated retry compiled, then Vitest remained at RUN without suite progress; stopped. A retry using a temporary two-worker runner configuration also compiled and stalled at RUN; stopped. Full unit and production build are not claimed green; verify did not reach production build.
- Broad Chromium attempt (two workers, post-sale and CUSTOMER session fence): partial passes and page.goto/load timeouts; interrupted, not a passing suite. The intended productive-routes filename did not match the actual coverage filename, so no productive-route coverage claim is made. Concurrent broad unit/browser resource contention is a possible environmental factor, not a proven root cause.
- One bounded serial rerun after stopping the broad tests: `playwright test e2e/order-post-sale.spec.ts --grep 'missing public number|public identity and historical|customer order paging.*320' --workers=1 --max-failures=1 --timeout=60000`, private port 4399: PASS **2/2** in 14.1s. Covers 320px customer paging/list-detail navigation, safe facts and accessibility, plus missing public number list-detail-back behavior. This is the only complete browser execution claimed for this rebase.

Raw local logs and temporary runner config were moved out of the repository to sibling workspace folder `work/buyer-559-local-checks-20261204/` for diagnosis. No committed test configuration change.

## Pending gates — remains draft / NO-GO to publish or merge

1. #545 must close audible reader F6 with actual evidence, hosted/final-base gates and merge. Its current F6 NO-GO is unchanged.
2. After #545 lands, rebase #559 onto the exact final master and repeat full local, productive routes, CUSTOMER fence, real backend and hosted Verify as required by the WIP.
3. Renew both independent exact-head reviews. Historical review receipts apply to old code `2320581e` / receipts head `1ae1b82b`, not this rebase.
4. Hosted Verify 7/7 on the eventual published exact #559 head, and postmerge Verify 7/7. Historical 7/7 does not transfer to the prepared local head.

No readiness, homologation, deployment or SDD completion is asserted.
