VERDICT: APPROVED
Provider: xAI/grok
Model: grok-4.7
Effort: medium
PR: #520
Lane: architecture
Round: 4
Reviewed head SHA: 5ed168bea31cca9c336e68a191c9828a781c18e7
Base SHA: 635fa686a4e29a30b5f3901af9707d5b81fd50f4 (`git rev-parse origin/master` after `git fetch origin master`; `git merge-base origin/master HEAD` is the same SHA)
PR title/body read: yes
full diff read: yes

PR: `docs(sdd): E34-B residuals plan cut (checkpoint seam, cached-URL window, stuck marker)`. `gh pr view 520 --repo AgustinFalcon/storecore --json title,body,headRefOid,baseRefOid` returns `headRefOid` `5ed168bea31cca9c336e68a191c9828a781c18e7` and `baseRefOid` `635fa686a4e29a30b5f3901af9707d5b81fd50f4`. Local HEAD on `cursor/pcc015e3-e34b-residuals-1de3` in `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-v53-reconciliation` matches. Diff is 3 files, +125/−9, all under `sdd/`: `plan.md` and the two carried PR #519 receipts (`sdd/reviews/20261201-grok-pr519-architecture-73d8b06.md`, `sdd/reviews/20261201-grok-pr519-security-73d8b06.md`). Commits: `a9c5235`, `41341e6`, `df06e9b`, `5ed168b`.

Plan read: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` section E34-B (items 1–10 at lines 51–61, checkpoint seam at 62, GREEN at 63–64, historical baseline at 70–73, admission-without-migration at 75, gates at 79–85, Fuera at 87–97). The current-baseline inventory at line 27 is in the same file.

Round 3 (head `df06e9b`) was CHANGES_REQUIRED. Status of findings (a)–(f) on `5ed168b`:

- (a) Closed. Item 7 (`plan.md:58`) says the zero-row admission is on master since PR #519 and classifies the test as a guard. It does not say current `postAndBind` calls `commands.create` after a zero-row update. `MpCheckoutAttemptService.postAndBind` (`148-152`) returns `Admission.Refused` before `commands.create` when the conditional update affects a row other than 1. The service blob is identical on HEAD and `origin/master` (`235826bf240b02955de3d7ddaf570e12c7ec6412`). `73d8b06` is an ancestor of `origin/master`.
- (b) Closed. Item 9 (`plan.md:60`) names a `QUARANTINED` or `RECOVERY_REQUIRED` transition in the window and says a fence cannot commit onto `READY_FOR_REDIRECT` or `AWAITING_RESULT`. `V53__loyalty_terminal_reconciliation.sql:53-54` raises SQLSTATE 23514 unless every attempt is `TERMINAL_UNPAID_VERIFIED`. The baseline bullet (`plan.md:73`) names the same reachable transition and states the fence cannot commit onto `READY_FOR_REDIRECT`.
- (c) Closed. Item 10 (`plan.md:61`) says recover admission is on master since PR #519, so the marker assertions are guard tests, and the stuck-marker re-admission "holds on the current code". `recover` (`175-184`) writes `RecoverSearchMarker.IN_FLIGHT.wire` and calls `commands.search` only after `Admission.Admitted`. `RECOVERY_REQUIRED` is in the `WHERE` (`176`).
- (d) Closed. Item 7 holds `startForLocalOrder` after the precheck and quarantines the `CREATED` attempt that the precheck selected for `RetryCreate`. `MpCheckoutAttemptPolicy.start` (`131`) maps `CREATED` and `POSTING` to `RetryCreate`. `ReturnExistingUrl` (`127-128`) returns at `startForLocalOrder` (`54`) before `postAndBind` (`63`). `markQuarantined` (`274`) accepts `CREATED`. The fence variant stays untested.
- (e) Closed. The gate (`plan.md:81`) puts the stuck-marker re-admission guard on its own commit that compiles on the current code, captures that pass output, and labels the test `GUARD`. The later commit that adds the checkpoint tests for items 7 and 9 records the compile failure until the port exists. GREEN then adds the port with a no-op binding. Verify 7/7 is on that head, not on the non-compiling commit. No sentence records a pass from the commit that fails to compile.
- (f) Closed. Line 27 is labelled `(Pre-#519 statement.)`. The create-admission and recover-admission clauses are past tense (`were incomplete`, `did not prove`, `had no`, `was returned`), and the next sentence says PR #519 closed those two while item 9 stays open. The baseline header is labelled `before PR #519`, says the block was read at `ac2ed1f`, and says PR #519 closed the first two bullets. Those two outcomes are past (`reached`, `marked`, `could`). The third bullet stays present because that cached return is still the open window, and it no longer uses a fence as the example.

## Validations performed (by reading; Maven not run)

| Check | Evidence |
|---|---|
| `git rev-parse HEAD` | `5ed168bea31cca9c336e68a191c9828a781c18e7` |
| `git fetch origin master`; `git rev-parse origin/master`; merge-base | both `635fa686a4e29a30b5f3901af9707d5b81fd50f4` |
| `git diff --name-only origin/master...HEAD` | three `sdd/` paths only |
| `git diff --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` | empty |
| `git diff --exit-code --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` | exit 0, no names |
| `git diff --stat origin/master...HEAD` | 3 files, +125/−9 |
| `git diff --check origin/master...HEAD` | exit 0 |
| `git merge-base --is-ancestor 73d8b062186a8cdb05c6a3875d98120bf820744c origin/master` | exit 0 |
| Service blob HEAD vs `origin/master` | both `235826bf240b02955de3d7ddaf570e12c7ec6412` |
| Zero-row create admission returns before the port | `MpCheckoutAttemptService.kt:148-152` |
| Recover admission gates search | `MpCheckoutAttemptService.kt:175-184`; `RECOVERY_REQUIRED` is in the `WHERE` |
| Fence validator | `V53__loyalty_terminal_reconciliation.sql:53-54`, `ERRCODE='23514'` |
| Cached URL returns after the read transaction commits | `startForLocalOrder` `46-54`; `selectLatestAttempt` `70-80`; `CartController.kt:36-39` calls `attachRemoteCheckout` after `mutations.execute`; `JdbcCartService.kt:218-223` is `runCatching` and has no `@Transactional` |
| RetryCreate is the admission path | `MpCheckoutAttemptPolicy.kt:131`; `startForLocalOrder` `56-63` |
| `QUARANTINED` blocks the next start and is not create-admitted | `MpCheckoutAttemptPolicy.kt:136-138`; `postAndBind` `148-151`; `V4__mp_orders_checkout.sql:53-56` allows the state |
| No production caller of checkout `recover` | `rg "\.recover\("` under `backend/src/main` finds no call; definition at `MpCheckoutAttemptService.kt:170` |
| Bind clears the marker | `MpCheckoutAttemptService.kt:219` sets `error_sanitized=NULL` on the `READY_FOR_REDIRECT` update |

Standards applied: `AGENTS.md` (single-tenant, no fiscal/physical adapter, no E2 activation); `sdd/PATTERNS.md` and `sdd/PROJECT.md` (domain free of frameworks, application ports, adapters at the edge, no feature flag); closed-domain rule (checkpoint is an in-process closed enum, not a persisted wire value, so it does not need `fromWire`). Fuera (`plan.md:87-97`) keeps Flyway, E32, E33, E34-A, the stuck-marker driver, the item 9 publication lock, E31F, E2, and fiscal/physical/carrier adapters out of this cut.

## Findings

No P0-P3 findings.

### P0

none

### P1

none

### P2

none

### P3

none

## Reviewed and not raised

**Seam shape.** `CheckoutAttemptCheckpoint` is a closed in-process enum with `AFTER_PRECHECK` and `AFTER_CACHED_READ`. `CheckoutAttemptCheckpoints.reached` is an outbound port in the same role as `OfficialOrderCommandPort`. Production no-op, no config property, and no feature flag matches `sdd/PROJECT.md`. Latches with a timeout bound, and no sleeps, fix order rather than timing. `reached` belongs after `selectLatestAttempt` commits and before either the cached return or `postAndBind` / `commands.create`, which is outside a transaction and not during a provider call (`46-67`, `142-154`). The seam paragraph is what places the call in the service. GREEN is the commit that makes that call compile against the no-op. The checkpoint-test commit is allowed to fail compilation and is not asked to record a pass.

**Item 7 oracle matches the RetryCreate row.** A `CREATED` attempt is `RetryCreate` (`MpCheckoutAttemptPolicy.kt:131`). The precheck transaction has already committed (`70-80`) before `postAndBind` (`63`). `markQuarantined` can move that row to `QUARANTINED` (`274`). The admission `WHERE` is only `CREATED` or `POSTING` (`148`), so the update affects zero rows and `commands.create` is not called (`151-152`). `startForLocalOrder` then returns null because `QUARANTINED` does not allow redirect (`65`, `183`). The opening "fenced state" clause is withdrawn by the next sentence, which leaves that variant untested. V53 still rejects it. Updating the same row does not fight `ux_mp_checkout_attempts_active` (`V4:61-63`), which is one row per order, not a second insert.

**Item 9 oracle matches current code once the seam exists.** `selectLatestAttempt` commits, then line 54 returns the snapshot URL. A later `QUARANTINED` row makes the next `start` return `Blocked` (`136-138`) and makes `postAndBind` match zero `CREATED`/`POSTING` rows (`148-151`). `RECOVERY_REQUIRED` does the same via `RequireRecovery` (`132`). The plan refuses to assert the in-window return. Fuera keeps the publication record and the cross-response lock out of E34-B (`plan.md:94`). The test is a guard of the later re-evaluation, and its RED is the missing port, not a behavior failure.

**Item 10 re-admission holds on the Bind path when a URL is already stored.** Admission commits before `commands.search` (`180-184`). There is no catch around the search, so a throw leaves `RECOVERY_REQUIRED` and `RECOVER_SEARCH_IN_FLIGHT`. A later `recover` matches `RECOVERY_REQUIRED` (`176`). `bind` (`217-222`) sets `error_sanitized=NULL` and `READY_FOR_REDIRECT`, and returns the stored `checkout_url` via `COALESCE`. The in-flight clause already assumes an allowlisted `checkout_url`. A healthy search is the `SearchDecision.Bind` path (`MpCheckoutAttemptPolicy.kt:247`). Nothing in `backend/src/main` calls this `recover`. `attachRemoteCheckout` (`218-223`) swallows exceptions. The driver stays in Fuera (`plan.md:93`), consistent with the ban on a new route, `@Scheduled`, or worker (`plan.md:12`).

**Historical narration under the pre-#519 label.** Bullets 1 and 2 still use present-tense verbs for the code at `ac2ed1f` (`runs`, `discards`, `checks`, `calls`). The header pins that commit as before PR #519 and says those two holes are closed. The effects #519 closed are past tense. That is not a current-baseline claim. Line 27's "Its tests seed fences…" stays present because `insertUnpaidRetryFence` (`MpOrdersCheckoutIntegrationTest.kt:890-902`) still disables triggers, and the fixture rule (`plan.md:77`) still labels that seed defensive-read only. The same paragraph says PR #519 closed the admission holes, so the sentence does not reopen them.

**Older GREEN paragraph.** Lines 63–64 still describe the admission design #519 already landed. The operative next step is the gate at line 81: the compiling GUARD commit, the compile-failure checkpoint commit, then GREEN adds the no-op port. This cut does not add DDL, a driver, or a second admission scheme.

**No E32, E33, or E2 creep.** No migration, grant, settlement body, or earning projection is in the diff. Carried receipts open with `VERDICT: APPROVED` and do not change runtime code. The PR body matches items 7, 9, and 10 and the split gate.

This verdict is for the plan text at `5ed168bea31cca9c336e68a191c9828a781c18e7` only. It does not approve an E34-B implementation, and it does not approve the PR on GitHub.
