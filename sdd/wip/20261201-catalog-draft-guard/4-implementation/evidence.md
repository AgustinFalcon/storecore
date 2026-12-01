# Local evidence — 2026-12-01

Base `534b2eefa5fca6a743d5bbcfc3b33a4620787256`, branch `feat/storecore-catalog-draft-guard`. No backend changes, push, PR, merge, provider activation or deployment in this task.

## RED and dependency provenance

SDD and regression were written before implementation. `npm test -- --include=src/app/features/admin/catalog-draft-guard.spec.ts` failed with TS2339: missing `AdminCatalogStore.productDirty` at five lifecycle assertions. Initial sandbox execution also had filesystem resolution failures; rerunning with approved elevated execution isolated the intended TS failure. This RED is compilation-level, not a claim of a previously executed runtime assertion failure.

An initial shared node_modules junction had matching lockfiles but stale installed packages; its provisional passes are not the final gate. Removed only that temporary junction and ran `npm ci --ignore-scripts` into this worktree. Final installed Angular is 22.2.6 and Vitest 4.1.12. No lockfile changes. npm reported one critical audit finding; dependency remediation is outside this slice.

## Final local gates

- `npm test`: 254 files, **1,844 tests passed**, final run 2026-12-01 19:22 UTC, exit 0.
- `npm run build`: exit 0. Initial bundle 775.43 kB exceeds the 700 kB warning budget; no build error.
- `npm run lint`: exit 0.
- `npm run check:architecture`: nine checks passed and architecture scan passed.
- `STORECORE_A11Y_PORT=4387 npx playwright test e2e/catalog-draft-guard.spec.ts --workers=1`: **2/2 passed**, Chromium at 390px and 1440px. Tests use explicit HTTP fixtures, not a live backend.
- `git diff --check`: passed.

Browser journey verifies initial Continue focus, Escape cancellation, focus restoration, changing product after explicit discard, HTTP 500 retaining edits, document-origin refresh cancellation, route departure cancellation and explicit discard. Axe reports no serious/critical violations while the modal is open. A preliminary refresh probe using the driver's `page.reload()` lost the page after navigation handling; the final test triggers `window.location.reload()` from the document and dismisses the actual native beforeunload warning. Both final viewport journeys pass with retained input.

Unit/component regressions additionally cover actor invalidation closing an outstanding modal, cancellation on destruction, duplicate intention rejection, fresh navigation after authority change, failed save retention, successful save clearing, and closed Unknown decisions denying discard.

## Limits

The edit marker is conservative: once a user edits a product, manually restoring text to its earlier value still prompts until save or explicit replacement. Reload after accepting the browser warning deliberately loses the draft; there is no local/session persistence or cross-principal restore. Independent option-schema editor drafts retain their existing contract and are not expanded by this slice. This is not whole-product E2E or frontend completion. Independent reviews and hosted CI remain pending with the coordinator.
