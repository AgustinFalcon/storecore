VERDICT: APPROVED
Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 70b30116e199fea2e3d0cf89fa87b39b7e02cece
Base SHA: ac2ed1fe1d52eb7c390c647c6808f9a77b08f8aa

## What I read

- PR #518 title/body via `gh pr view 518 --repo AgustinFalcon/storecore --json title,body,headRefOid`. Title: `docs(sdd): add E34-B gates, fuera list and carry PR 514 receipts`. `headRefOid` equals local HEAD. Base on the PR object is `ac2ed1fe1d52eb7c390c647c6808f9a77b08f8aa`.
- `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` E34-B (RED items 1–10, GREEN, gates, baseline, Fuera), worktree `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-v53-reconciliation`, branch `cursor/pcc015e3-e34b-red-plan-1de3`.
- `git diff origin/master...HEAD`: five files, +276/−2. `plan.md` plus four carried `sdd/reviews/20261201-grok-pr514-*` receipts. No Kotlin and no Flyway.
- `MpCheckoutAttemptPolicy.kt` `start` (124–140), `allowsRemoteBinding` (121–122, 182), `allowsRedirect` (183).
- `MpCheckoutAttemptService.kt` `startForLocalOrder` (45–67), `postAndBind` (141–167), `recover` (169–202), `bind` (204–228), `markRecovery` (244–251), `markInconclusiveRecovery` (254–261), `lockAttemptOrder` (280–284).
- `V4__mp_orders_checkout.sql` `error_sanitized VARCHAR(200)` (line 44) and the state CHECK that already allows `RECOVERY_REQUIRED` (53–56).
- `V53__loyalty_terminal_reconciliation.sql` `loyalty_validate_unpaid_retry_fence` (17–55), especially the every-attempt predicate (53–54).

## Round-1 P2s (both resolved)

- **P2-1 resolved.** RED item 7 (plan.md:58) is attempt-side only: a fence committed before create admission yields zero rows and zero provider calls. The reverse order is a V53 guard that must stay green (`SQLSTATE 23514` when any attempt is not `TERMINAL_UNPAID_VERIFIED`), matching V53:53–54. Release refusal while remote work is live is named as E33, not as a RED test of this cut. Fuera lists that release-side race (plan.md:89). The GREEN sentence (plan.md:63) defers release refusal to E33 and limits E34-B to making the work visible.
- **P2-2 resolved.** Recover admission is `RECOVERY_REQUIRED` plus closed marker `error_sanitized='RECOVER_SEARCH_IN_FLIGHT'` (plan.md:61, plan.md:74). `allowsRedirect` is only `READY_FOR_REDIRECT` and `AWAITING_RESULT` (policy:183), so `RECOVERY_REQUIRED` is not redirect-eligible. `start` maps `POSTING` to `RetryCreate` and `RECOVERY_REQUIRED` to `RequireRecovery` (policy:131–132). RED item 10 covers the in-flight window and the crash. The plan rejects `AWAITING_RESULT` and `POSTING` for this admission and says why.

## Marker, lock order, second create

The marker does not weaken lock order. Admission stays an order-locked conditional update: the same prefix as `lockAttemptOrder` (orders `FOR UPDATE`, then the attempt update). No new table lock and no attempt-before-order order is specified. `error_sanitized` is the existing V4 `VARCHAR(200)` column; the constant is 24 characters, inside that limit, and the state CHECK already contains `RECOVERY_REQUIRED`. No migration is required for the marker.

A crashed recover that leaves `RECOVERY_REQUIRED` + `RECOVER_SEARCH_IN_FLIGHT` does not open a second create:

- `start` returns `RequireRecovery`, and `startForLocalOrder` returns null before `prepare`/`postAndBind` (service:54). An allowlisted `checkout_url` does not short-circuit that state (policy:127–132).
- `RECOVERY_REQUIRED.blocksAnotherAttempt` is true, so `propose` refuses another attempt.
- `postAndBind` updates only `CREATED`/`POSTING` (service:147). After the planned affected-row gate, that update admits zero rows and must not call `commands.create`. The active unique index already treats `RECOVERY_REQUIRED` as active (V4:61–63).

`bind` clears the column (`error_sanitized=NULL`, service:213). `markRecovery` overwrites it (`error_sanitized=?`, `reason.take(200)`, and the WHERE includes `RECOVERY_REQUIRED`, service:248–249). Both plan claims match the code. `markInconclusiveRecovery` can also overwrite the marker; that is still the existing recovery writer, not a second create.

## Validation

| Command | Exit |
|---|---|
| `git rev-parse HEAD` → `70b30116e199fea2e3d0cf89fa87b39b7e02cece` | 0 |
| `git rev-parse origin/master` → `ac2ed1fe1d52eb7c390c647c6808f9a77b08f8aa` | 0 |
| `gh pr view 518 --repo AgustinFalcon/storecore --json title,body,headRefOid` | 0 |
| `git diff --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` (empty) | 0 |
| `git diff --exit-code --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` | 0 |
| `git diff --stat origin/master...HEAD` (5 files, no `db/migration`) | 0 |

No test suite was run. The diff is documentation only.

Findings: none
