# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| C1 — line identity | Functional 1–3 | Same-name suffix test failed to find distinct SKUs; OLD attempt vs NEW cart fixture | Complete: focused Angular checkout view 13/13; no output emission |
| C2 — responsive presentation | Functional 4 | Long-price 320 px/200% squeeze assertion and header overflow at 768 px | Complete: Chromium 5/5 at 320/390/1024/1440 and 768 px with 200% text; full SKU/amount, no document overflow, axe serious/critical zero |
| C3 — closeout | Functional 5 | Existing checkout regression | Local `npm run verify` passed: architecture, smoke, lint, 259 suites/1858 tests, build (preexisting bundle budget warning). Independent code and UX reviews approved local slice with no P0–P3. Hosted Verify remains pending after upstream PRs settle. |

This cut remains local until earlier PRs settle their base. C3 hosted gate is open; no merge claim.
