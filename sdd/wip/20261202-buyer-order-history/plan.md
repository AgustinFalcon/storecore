# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| B1 — public order identity | Functional 1, 5 | Distinct id/number fixture exposes technical ID in link/H1 | Focused component and productive route probes |
| B2 — historical instants and copy | Functional 2–3 | UTC rollover, offset, date-only/zone-less/invalid/null, shared USER facts and buyer copy | Mapper and focused component suites; persistent detail H1 |
| B3 — empty states and responsive flow | Functional 4, 6 | Closed `CustomerOrderEmptyState` cases, Unknown and precedence; browser long values | Type tests, 320/390/768/1440, keyboard, axe, no writes/overflow |
| B4 — closeout | All | Existing post-sale regressions | Rebased own commit onto #545 HEAD `4f1d58e2`, preserving the later CUSTOMER authority/phase fence; local `npm run verify` passed architecture, smoke, lint, 271 suites/1936 tests and build. Chromium order post-sale + productive routes passed 102/102. Two independent exact-head reviews, hosted Verify after final base and postmerge Verify remain pending. |

Two independent initial spec reviews approved the WIP. The rebase integration of the later CUSTOMER session fence requires renewed exact-head review. This cut remains draft PR #559 stacked on #545 until its base lands; no merge claim.
