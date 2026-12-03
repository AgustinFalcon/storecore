# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| C1 — line identity | Functional 1–3 | Same-name suffix test failed to find distinct SKUs; OLD attempt vs NEW cart fixture | Complete: focused Angular checkout view 13/13; no output emission |
| C2 — responsive presentation | Functional 4 | Long-price 320 px/200% squeeze assertion and header overflow at 768 px | Hosted Verify `46992840416` exposed 320 px page overflow on Linux (231/232 frontend browser cases passed). Scoped checkout page/layout/summary grids now use zero-minimum tracks so long SKU/ARS content cannot set the page's intrinsic width. Local Chromium 5/5 at 320/390/1024/1440 and 768 px with 200% text; Linux rerun pending. |
| C3 — closeout | Functional 5 | Existing checkout regression | After scoped CSS correction, local `npm run verify` passed architecture, smoke, lint, 265 suites/1918 tests and build (bundle warning); checkout Chromium 5/5. Two independent reviews approved prior `7cc383a6` and receipts-only `245e3e14` without P0–P3. Hosted frontend on `245e3e14` failed 320 px overflow. Two independent exact-code-head reviews now approve correction `7be1baf8` without P0–P3; supplemental receipts in `sdd/reviews/`. Hosted Linux rerun and final-master gates after #553 remain pending. |

This cut is draft PR #573 stacked on #553. C3 hosted and final-base gates are open; no merge claim.

## Final master-base preparation · 3 December 2026

#553 merged into `master` as `c2dd830277b7001bbf43bedcfe9918136678bd0d`. Its merge commit and reviewed PR head `a0a0f85d93a6d90a85e7e4c388291d60bff67e33` have identical tree `77dec5840dd62d2b4538632380f816fad761afd0`. The six own #573 patches rebased without conflicts onto that merge commit and remained identical under `git range-diff`; local pre-review HEAD `d78de29db8f191b8a42d1a10bd0957351f223918`.

On this actual base, `npm run verify` passed architecture, service smoke, lint, 265/265 suites, 1,918/1,918 tests and production build. Initial bundle remains a warning at 788.15 kB versus 700 kB. Chromium `e2e/checkout-line-identity.spec.ts` passed 5/5 serial, zero retries, covering 320/390/1024/1440 and 768 px with 200% text. Port 4389 stopped. These are local results, not the hosted #573 gate. Two independent final-base reviews, publication, current-base Verify 7/7 and postmerge Verify remain pending. #553 postmerge Verify is still running at this point.
