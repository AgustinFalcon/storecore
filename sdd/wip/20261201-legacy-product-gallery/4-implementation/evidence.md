# Evidence — 2026-12-01

Base `534b2eefa5fca6a743d5bbcfc3b33a4620787256`, isolated branch `feat/storecore-product-gallery`. No changes to the separate draft-guard worktree. No backend behavior, API, migration, upload, provider, push or merge. Review correction adds a Kotlin contract test only.

## Audited gap and bounded implementation

Current ProductDetail already exposes `media: {id,url,sortOrder,primary}[]`, but PDP used only `images[]`, initial index zero and a raw activeImage string. That ignored the authoritative cover and did not recover broken images or remove a stale active selection on same-SKU reread. Admin had only a newline-separated textarea.

The new pure general-gallery model honors existing metadata, orders deterministically, retains valid ID+URL selection only for the same owner, drops failed references without loops and exposes closed states. The visual component supplies alt/position, selected thumbnails, keyboard-operable previous/next and explicit retry/empty states. It never alters variant, stock, quantity or purchase intent.

Admin edits immutable arrays of existing references, with labels, preview, ordering and removal. Preview resets to the newly composed cover after reordering. Invalid/blank inputs remain visible with field guidance and block submission instead of being silently discarded by the legacy backend writer. Supported `/assets/` paths and HTTPS without embedded credentials remain usable. Backend security/validation is still authoritative.

## RED

Three test-first compilations failed before their implementation files existed: product-gallery model, legacy-photo-editor component and legacy-photo-reference boundary. Each reported TS2307/Could not resolve the intended missing implementation. These are compilation-level RED gates, not runtime assertion-failure claims.

Initial browser run caught an actual preview behavior error: after changing order, admin preview retained the previously selected image instead of showing the draft cover. Corrected preview identity to include the composed array. Also marked child ngModel standalone to remove Angular NG01354. Final browser run passes both viewports.

## Final local verification

- Exact lockfile SHA256 `838E1AFE15F48188A339190885AE81C6223BEECACA4E5A1A0F33F22A41F72721`; node_modules junction points to the prior independently installed exact-lock runtime, Angular 22.2.6 / Vitest 4.1.12. No dependency or lockfile edits.
- `npm test`: **255 files / 1,844 tests passed**, final run started 2026-12-01 20:04 UTC; exit 0.
- `npm run build`: exit 0; initial bundle warning 775.39 kB against 700 kB warning budget.
- `npm run lint`: exit 0.
- `npm run check:architecture`: 9 tests and architecture scan passed.
- `STORECORE_A11Y_PORT=4389 npx playwright test e2e/product-gallery.spec.ts --workers=1`: **2/2 passed**, Chromium 390px and 1440px. Tests use explicit HTTP fixtures and synthetic SVG image responses. They verify authoritative cover, keyboard selection, image failure/absence of dead next controls, retry, editable order, focus after move, preview, removal, invalid-URL no-write, and existing save payload order. No viewport overflow; PDP axe has no serious/critical violations.
- `git diff --check`: passed.

## Pending and limits

No real upload/Cloudinary/object-storage E2E was executed. This is product-general legacy media; no association to a selected variant exists in the current frontend contract. Managed upload, private staging, per-variant galleries, persisted alt text and managed image deletion remain in the original media WIP TASK-005–011. Existing URLs containing embedded credentials must be corrected before resaving through this UI. Test images are fixtures, not a claim of production photo data. Independent reviews, hosted CI and promotion are still pending.

## Architecture review correction — Java URI persistence boundary

P2 reproduced before implementation: focused `legacy-photo-reference.spec.ts` failed at runtime (1 failed / 1 passed), because `https://images.test/photo[1].jpg` produced a valid value instead of Unknown. WHATWG parsing alone also accepted malformed percent escapes and normalized Unicode hostnames while the repository submitted the original input; Java URI would silently omit these images.

The boundary now requires the conservative URI subset documented in the technical spec before using URL for additional host validation. Regression vectors include raw brackets, malformed escapes, Unicode/underscore hosts, invalid IPv4 and duplicate fragment delimiters. Encoded brackets, punycode and a signed CDN URL retain their exact values. No backend behavior changed.

Verification: full frontend suite 255 files / 1,845 tests passed; lint, architecture and production build passed (existing 775.39 kB initial warning). Chromium 390px/1440px tests both passed and now assert zero writes and retained editable text for each review example plus HTTP. After adding the duplicate-fragment vector, focused translator tests passed 2/2 and targeted ESLint passed. Browser coverage uses fixture responses, not live backend uploads.

Final correction checks: `mvn -q -Dtest=CatalogImageReferenceTest test` exited 0, **3 tests / 0 failures / 0 errors / 0 skipped**, including mirrored rejection and signed-CDN acceptance vectors against the actual Kotlin domain parser. Browser 2/2 and production build were rerun after the duplicate-fragment adjustment and passed. `git diff --check` passed. Full backend integration suite was not run for this frontend boundary fix.
