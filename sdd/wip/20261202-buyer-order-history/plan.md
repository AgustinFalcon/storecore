# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| B1 — public order identity | Functional 1, 5 | Distinct id/number fixture exposes technical ID in link/H1 | Focused component and productive route probes |
| B2 — historical instants and copy | Functional 2–3 | UTC rollover, offset, date-only/zone-less/invalid/null, shared USER facts and buyer copy | Mapper and focused component suites; persistent detail H1 |
| B3 — empty states and responsive flow | Functional 4, 6 | Closed `CustomerOrderEmptyState` cases, Unknown and precedence; browser long values | Type tests, 320/390/768/1440, keyboard, axe, no writes/overflow |
| B4 — closeout | All | Existing post-sale regressions | Rebased own commit onto #545 HEAD `4f1d58e2`, preserving CUSTOMER authority/phase. Dual review found P1 stale detail H1 and P2 old session-fence selectors; both corrected. Second security review found real showcase still expecting old headings; test now derives title from strict authenticated order mapping and public presenter before navigation. `npm run check:ua-real` passed provider 1/1, TS and discovery of 40 tests. Local `npm run verify` after runtime corrections passed architecture, smoke, lint, 271 suites/1936 tests and build; Chromium post-sale/productive routes 102/102 and session fence 6/6. Two independent exact-code-head reviewers approved `2320581e` with no P0–P3; receipts in `sdd/reviews/`. Hosted real execution, final-base and postmerge Verify remain pending. |

Two independent initial spec reviews approved the WIP. The rebase integration of the later CUSTOMER session fence requires renewed exact-head review. This cut remains draft PR #559 stacked on #545 until its base lands; no merge claim.
`2026-12-04`: local-only rebase onto #545 `227fdd67` prepared; exact lineage, partial local results and pending gates are recorded in `local-preparation-20261204.md`. Historical B4 results above remain historical; no current-head full-suite or review approval claim.
