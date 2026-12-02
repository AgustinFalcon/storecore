# Implementation plan

| Task | Acceptance | First failing evidence | Gate |
| --- | --- | --- | --- |
| R1 — closed return decision | Technical spec 1–4; validate same-tab flow and destination, no marker | Unit test for malformed/replaced/expired resume and Cart/Checkout precedence | Focused unit + unchanged reset regressions |
| R2 — request/return navigation | Functional 1,3,5; only validated flow in both links | Browser PDP→login→recover→login loses resume today | Focused browser, USER dual-context and zero cart PUT |
| R3 — emailed reset continuity | Functional 2,4; requires request↔reset correlation | No safe correlation exists today | **Deferred / NO-GO** in this cut |
| R4 — visual/a11y and closeout | Functional 6; explicit SET confirmation, no duplicate | Browser focus/responsive assertions | 320/390/1440, `npm run verify`, dual reviews, hosted Verify |

R1, R2 and the local/browser part of R4 received GO and are implemented. R3 is explicitly outside this implementation and remains NO-GO. After #561 merged, this branch was rebased onto master `f9b165da36ad32a413f895992caad1144cd9df1c`. The final-base review, hosted Verify and postmerge Verify parts of R4 remain open.
