# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| C1 — line identity | Functional 1–3 | Same-name suffix test failed to find distinct SKUs; OLD attempt vs NEW cart fixture | Complete: focused Angular checkout view 13/13; no output emission |
| C2 — responsive presentation | Functional 4 | Long-price 320 px/200% squeeze assertion and header overflow at 768 px | Complete: Chromium 5/5 at 320/390/1024/1440 and 768 px with 200% text; full SKU/amount, no document overflow, axe serious/critical zero |
| C3 — closeout | Functional 5 | Existing checkout regression | Final local `npm run verify` passed: architecture, smoke, lint, 265 suites/1918 tests and build (bundle warning). Checkout browser 5/5 at 320/390/1024/1440 px and 768 px at 200% text. Two independent exact-head PR #573 reviews approved with no P0–P3; receipts in `sdd/reviews/`. Hosted Verify on `7cc383a6` is queued. Rebase on master, repeat local, review and hosted gates after #553 merges. |

This cut is draft PR #573 stacked on #553. C3 hosted and final-base gates are open; no merge claim.
