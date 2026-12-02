# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| D1 — monetary display | Functional 1–3 | Seven RED failures exposed zero-decimal rounding | Complete: 15/15 targeted component tests after GREEN, including known zero, `Unavailable`/`Unknown`, three periods and read counts |
| D2 — responsive display | Functional 4–5 | Browser at 390 found the large amount escaped its KPI card | Complete: adjusted dashboard metric grid; 3/3 Chromium at 390/1024/1440 with glyph containment, no label/detail overlap, no page overflow, axe serious/critical zero and no writes; independent UX review additionally measured 769/800/900/1100 px without overflow |
| D3 — closeout | All | Existing dashboard regression | Local `npm run verify` passed architecture, smoke, lint, 259 suites/1864 tests and build before the final test-only strengthening; final focused 15/15, browser 3/3 and lint passed. The stacked #553→#556→#557 candidate also passed 265 suites/1927 tests, build and 32/32 browser journeys before the added 1024 px checks. Two independent code/UX reviews approved the earlier local slice with no P0–P3; exact PR-head reviews and hosted Verify remain pending on the final base. |

This is a separate slice from checkout line identity. D3 hosted gate remains open; no merge claim.
