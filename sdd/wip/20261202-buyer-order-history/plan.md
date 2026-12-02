# Tasks

| Task | Acceptance | RED | Gate |
| --- | --- | --- | --- |
| B1 — public order identity | Functional 1, 5 | Distinct id/number fixture exposes technical ID in link/H1 | Focused component and productive route probes |
| B2 — historical instants and copy | Functional 2–3 | UTC rollover, offset, date-only/zone-less/invalid/null, shared USER facts and buyer copy | Mapper and focused component suites; persistent detail H1 |
| B3 — empty states and responsive flow | Functional 4, 6 | Closed `CustomerOrderEmptyState` cases, Unknown and precedence; browser long values | Type tests, 320/390/768/1440, keyboard, axe, no writes/overflow |
| B4 — closeout | All | Existing post-sale regressions | `npm run verify`, independent reviews, hosted Verify after #545, postmerge Verify |

No implementation GO until two independent spec reviews approve. This cut is stacked on #545 and remains local until its base lands.
