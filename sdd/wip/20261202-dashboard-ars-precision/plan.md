# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| D1 — monetary display | Functional 1–3 | Seven RED failures exposed zero-decimal rounding | Complete: 15/15 targeted component tests after GREEN, including known zero, `Unavailable`/`Unknown`, three periods and read counts |
| D2 — responsive display | Functional 4–5 | Browser at 390 found the large amount escaped its KPI card | Complete: adjusted dashboard metric grid; 3/3 Chromium at 390/1024/1440 with glyph containment, no label/detail overlap, no page overflow, axe serious/critical zero and no writes; independent UX review additionally measured 769/800/900/1100 px without overflow |
| D3 — closeout | All | Existing dashboard regression | Final local `npm run verify` passed architecture, smoke, lint, 265 suites/1927 tests and build; dashboard Chromium 3/3 at 390/1024/1440. Two independent exact-code-head PR #574 reviews approved `05fa3f6c` with no P0–P3; receipts in `sdd/reviews/`. Hosted Verify and final-base review after #553/#573 remain pending. |

This separate slice is draft PR #574 stacked on #573. D3 hosted/final-base gates remain open; no merge claim.

## Base update · 2 December 2026

Rebased the five own commits from #573 code `7cc383a6` onto its corrected head `91c4af82`, including the Linux checkout grid fix. Conflict-free. `npm run verify` passed locally on the combined tree. A first parallel eight-worker Chromium run timed out at `page.goto` for all eight cases under local contention; the controlled serial rerun passed 8/8 with zero retries: checkout at 320/390/1024/1440 plus 768 at 200% text, dashboard at 390/1024/1440. Hosted #573 frontend passed; #574 still requires dual re-review and its own hosted Verify on this base.
