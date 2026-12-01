# Local evidence — 2026-12-01

Branch `feat/storecore-phase1-next-slice`, isolated worktree based on master `11ab60833f0afffde4566ce36a0e3665831f68cf`. No edits to catalog draft/gallery branches, backend, dependency lock, provider configuration or mutation contracts. No push/merge.

## Gap and change

`checkout-page.view.html` exposed the points entry/quote controls without showing wallet magnitudes. `CustomerLoyaltyController.wallet` already exposes the authenticated no-store GET. `walletFromWire` already validated held/recovery/expiry but discarded those fields; they are now retained without relaxing validation or changing exact decimal strings. Dedicated component-scoped CheckoutWalletStore uses the existing use case, actor/authentication/context cancellation and a generation fence. Error/refresh clear old balances. Native labelled region, status, stable keyboard refresh control and explicit informational copy avoid treating a snapshot as checkout authority. Refresh is explicit after reservations; the existing quote still obtains its own fresh wallet.

## RED before implementation

- Domain test failed at runtime: **1 failed / 22 passed**, expected held/recovery/expiry properties absent from the projection (2026-12-01 21:00 UTC).
- New browser test failed at runtime at 390px: the `Tu saldo de puntos` region did not exist. Stopped after first failure; desktop not run in RED.
- Store/browser regression tests were written before the implementation. The full suite initially found three existing direct constructor tests needing the new wallet dependency; those fixtures were updated, without weakening their checkout retry assertions.

## GREEN

- Exact-lock local runtime via node_modules junction to independently installed catalog-draft-guard runtime. Both package-lock SHA256: `838E1AFE15F48188A339190885AE81C6223BEECACA4E5A1A0F33F22A41F72721`. Angular22.2.6/Vitest4.1.12; no dependencies changed.
- Focused domain/store/checkout view: **39/39 passed**.
- Final full frontend `npm test`: **256 files / 1,850 tests passed**, run 21:05 UTC. Includes additional summary view regression, actor/context/epoch/logout and delayed-principal response isolation.
- `npm run lint`, `npm run check:architecture`: passed; architecture9/9. Targeted ESLint rerun after test-only additions passed.
- `npm run build`: passed; existing initial budget warning now **780.23 kB / 700 kB warning budget**. This slice adds eager checkout presentation bytes; not reported as a budget fix.
- Browser checkout-wallet + checkout-delivery: **7/7 passed**, Chromium. Existing delivery/payment submission regression covers390/768/1023/1024/1440; wallet covers390/1440. Final wallet rerun after malformed-policy assertion and screenshots: **2/2 passed**.
- Browser verifies exact large balances, held values, expiry, zero balance, HTTP503, HTTP200 unknown policy fail-closed, retry, keyboard/focus, no horizontal overflow, no serious/critical axe violations in the wallet region, and **zero POSTs** from summary reads/refresh.
- Screenshots inspected locally in `frontend/test-results/checkout-wallet-synthetic--51ab4-ivate-and-accessible-at-390/wallet-390.png` and `frontend/test-results/checkout-wallet-synthetic--f055a-vate-and-accessible-at-1440/wallet-1440.png` (ignored test artifacts). Readable wrapping, complete exact values and no clipping at either viewport.

## Limits and next cuts

Browser data is explicitly synthetic HTTP contract fixtures; production code uses the real existing repository, no mock fallback. No real-service wallet E2E, backend test suite, hosted CI or complete cross-route execution was performed for this frontend-only slice. Unit tests prove actor clearing; browser proves read UX and unchanged checkout delivery contracts, not a multi-account real login journey. Date is explicitly UTC to avoid misleading day shifts. Current contract permits recoveryPendingPoints only0; unsupported future wallet data remains unavailable, never a fabricated zero. Wallet history, audited ADMIN adjustments/reconciliation and settlement activation remain pending PCC-016/PCC-015 gates. Route inventory is in `route-inventory.md` and does not declare all frontend flows complete.

## Hosted CI follow-up on PR #535

Exact-head Verify run 46749805477 failed its unified-access-real-e2e job: 30 passed/1 failed. The failing pre-existing D3 logout test installed a route-wide wallet GET interceptor after `fixture(page)` and asserted HTTP 200 for every intercepted request. The new checkout wallet display adds its own authenticated GET; after logout a subsequent read returned 503, so the test callback failed before its actual late-response assertions. Test correction waits for the informational display GET to settle, then intercepts only the next quote wallet read and lets later requests continue. It preserves the 200 assertion for the held quote read and the original zero-POST/no-reservation/no-journal-after-logout assertions. This is a test-harness correction, not a product fallback or change to wallet authority. Hosted rerun and exact-head reviews remain pending; do not count the failed run as green.

The same run's productive-routes-real-e2e artifact recorded 3 failures, all `/checkout` at 390/768/1440: the disposable showcase customer had no loyalty wallet, so the newly visible informational GET returned 404. The route matrix correctly rejects unexpected HTTP errors. The isolated PostgreSQL 16 fixture now inserts a zero-balance wallet for that known fixture customer and verifies the real authenticated wallet GET returns zero available/held. This fixture does not alter productive startup, auto-create wallets for real customers, or claim earned points. The real-route rerun remains pending.
