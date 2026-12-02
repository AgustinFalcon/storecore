# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| C1 — line identity | Functional 1–3 | Same-name suffix test failed to find distinct SKUs; OLD attempt vs NEW cart fixture | Complete: focused Angular checkout view 13/13; no output emission |
| C2 — responsive presentation | Functional 4 | Long-price 320 px/200% squeeze assertion and header overflow at 768 px | Hosted Verify `46992840416` exposed 320 px page overflow on Linux (231/232 frontend browser cases passed). Scoped checkout page/layout/summary grids now use zero-minimum tracks so long SKU/ARS content cannot set the page's intrinsic width. Local Chromium 5/5 at 320/390/1024/1440 and 768 px with 200% text; Linux rerun pending. |
| C3 — closeout | Functional 5 | Existing checkout regression | After scoped CSS correction, local `npm run verify` passed architecture, smoke, lint, 265 suites/1918 tests and build (bundle warning); checkout Chromium 5/5. Two independent reviews approved prior `7cc383a6` and receipts-only `245e3e14` without P0–P3. Hosted frontend on `245e3e14` failed 320 px overflow. Two independent exact-code-head reviews now approve correction `7be1baf8` without P0–P3; supplemental receipts in `sdd/reviews/`. Hosted Linux rerun and final-master gates after #553 remain pending. |

This cut is draft PR #573 stacked on #553. C3 hosted and final-base gates are open; no merge claim.
