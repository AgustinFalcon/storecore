VERDICT: APPROVED
Provider: xAI/grok
Model: grok-4.7
Effort: medium
PR: #520
Lane: security
Reviewed head SHA: 5ed168bea31cca9c336e68a191c9828a781c18e7
Base SHA: 635fa686a4e29a30b5f3901af9707d5b81fd50f4 (`git rev-parse origin/master` after `git fetch origin master`; `git merge-base origin/master HEAD` is the same SHA)
PR title/body read: yes (`gh pr view 520 --repo AgustinFalcon/storecore --json title,body`)
Full diff read: yes
Round: 4 security. Read-only. No Maven, commit, push, or GitHub approve.

PR: https://github.com/AgustinFalcon/storecore/pull/520
Title: docs(sdd): E34-B residuals plan cut (checkpoint seam, cached-URL window, stuck marker)
Worktree: C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-v53-reconciliation
Branch: cursor/pcc015e3-e34b-residuals-1de3
Local `git rev-parse HEAD`: 5ed168bea31cca9c336e68a191c9828a781c18e7 (matches the reviewed head)

Plan read: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` section E34-B, items 7–10 (lines 58–61), Checkpoint seam (line 62), GREEN (lines 63–64), baseline (lines 70–73), Gates (lines 79–85), Fuera (lines 87–97). The pre-#519 inventory is line 27.

## Prior findings (a)–(e) on 5ed168b

- (a) Closed. Items 7, 9 and 10 call the post-#519 admissions guard tests, not current RED. Item 7 (`plan.md:58`) says the zero-row admission is on master since PR #519. Item 9 (`plan.md:60`) says the checkpoint test passes once the seam exists and pins the later re-evaluation, not the window. Item 10 (`plan.md:61`) says the marker assertions are guard tests because admission is on master since PR #519, and that re-admission already holds.
- (b) Closed. Item 9's open window is a `QUARANTINED` or `RECOVERY_REQUIRED` transition committed after the cached read and before the return. A fence cannot commit onto `READY_FOR_REDIRECT` or `AWAITING_RESULT` (V53). The baseline third bullet (`plan.md:73`) names the same reachable transition and no longer says a fence committed after the read withholds nothing.
- (c) Closed. Item 7 holds `startForLocalOrder` after the precheck and quarantines the `CREATED` attempt that the precheck selected for `RetryCreate`. The fence variant on `CREATED` or `POSTING` stays untested.
- (d) Closed. The gate (`plan.md:81`) splits the outputs. The stuck-marker re-admission guard is its own commit that compiles on the current code; that commit records the pass and the test name contains `GUARD`. The later commit that adds the item 7 and 9 checkpoint tests records the compile failure until the port exists. GREEN then adds the no-op binding. A non-compiling commit is not recorded as a pass.
- (e) Closed. Line 27 is labelled `(Pre-#519 statement.)` and uses past tense for the closed holes (`were incomplete`, `did not prove`, `had no`, `was returned`). It states that PR #519 closed the first two and that the third remains open at item 9. The baseline header is `ac2ed1f`, after PR #514 and before PR #519, read from the code at that commit. The closed outcomes are past (`reached`, `marked`, `could commit`). The still-open third bullet stays present and names `QUARANTINED` or `RECOVERY_REQUIRED`.

## Validations

- `git rev-parse HEAD` = `5ed168bea31cca9c336e68a191c9828a781c18e7`.
- `git fetch origin master`; `git rev-parse origin/master` = `635fa686a4e29a30b5f3901af9707d5b81fd50f4` (`Merge pull request #519`). Merge-base with HEAD is the same SHA. `ac2ed1f` (`Merge pull request #514`) is an ancestor of `origin/master`. `8b56bb5` is an ancestor of `ac2ed1f`, so V53 is already in the cited baseline.
- `git diff --name-only origin/master...HEAD` is only:
  - `sdd/reviews/20261201-grok-pr519-architecture-73d8b06.md`
  - `sdd/reviews/20261201-grok-pr519-security-73d8b06.md`
  - `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md`
- `git diff --stat origin/master...HEAD` is 3 files, +125/−9. Every path is under `sdd/`.
- `git diff --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` is empty. `git diff --exit-code --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` exits 0. No DDL, grant, or V41–V53 blob is in the diff.
- `origin/master` and HEAD share the blob of `MpCheckoutAttemptService.kt` (`235826bf240b02955de3d7ddaf570e12c7ec6412`). `git diff --exit-code --name-only origin/master HEAD` on that file, `MpCheckoutAttemptPolicy.kt`, `JdbcCartService.kt`, and `V53__loyalty_terminal_reconciliation.sql` exits 0. The fail-closed checks were read from that tree.
- `postAndBind` locks the order, refuses a fence, and returns `Admission.Refused` before `commands.create` unless the conditional `POSTING` update affects exactly one row (`MpCheckoutAttemptService.kt:145-152`). The predicate is `state IN ('CREATED','POSTING')`.
- `recover` writes `RecoverSearchMarker.IN_FLIGHT` and `RECOVERY_REQUIRED` under the same order lock, and calls `commands.search` only after one row is admitted (`:172-184`). The `WHERE` includes `RECOVERY_REQUIRED`. There is no catch around `commands.search`, so a throw leaves the admission row.
- `MpCheckoutAttemptPolicy.start` returns `Blocked` when `unpaidRetryFenced` is true, before any URL return (`MpCheckoutAttemptPolicy.kt:124-125`). An allowlisted URL is returned only for `READY_FOR_REDIRECT` or `AWAITING_RESULT` (`:127-128`). `CREATED` and `POSTING` are `RetryCreate` (`:131`). `RECOVERY_REQUIRED` is `RequireRecovery` (`:132`). `QUARANTINED` is `Blocked` (`:136-138`). `allowsRemoteBinding` is false when fenced (`:121-122`). `bind` rechecks that under `orders FOR UPDATE`, withholds the URL on refusal, and on success sets `error_sanitized=NULL` and `READY_FOR_REDIRECT` (`MpCheckoutAttemptService.kt:210-222`).
- `startForLocalOrder` returns the cached URL from the snapshot after `selectLatestAttempt` commits, and calls `postAndBind` only on `RetryCreate` or `CreateNew` (`MpCheckoutAttemptService.kt:46-67`, `:70-80`). `markQuarantined` accepts `CREATED`, `POSTING`, `READY_FOR_REDIRECT`, and `AWAITING_RESULT` (`:274`). Recover admission and `markRecovery` can move `READY_FOR_REDIRECT` and `AWAITING_RESULT` to `RECOVERY_REQUIRED` (`:176`, `:254`).
- `JdbcCartService` has no class-level `@Transactional`. `attachRemoteCheckout` is `runCatching { ... }.getOrDefault(receipt)` (`JdbcCartService.kt:218-223`). `CartController.checkout` calls it only after `mutations.execute` returns (`CartController.kt:36-39`).
- No production caller of `MpCheckoutAttemptService.recover`. The definition at `:170` is the only checkout `fun recover`.
- V53 `loyalty_validate_unpaid_retry_fence` raises SQLSTATE 23514 when any attempt for the order is not `TERMINAL_UNPAID_VERIFIED` (`V53__loyalty_terminal_reconciliation.sql:53-54`). A fence cannot commit onto `CREATED`, `POSTING`, `READY_FOR_REDIRECT`, or `AWAITING_RESULT`.
- Diff contains no secret, route, config property, feature flag, scheduler, or fence bypass.

## What 5ed168b gets right

Zero-row create admission and recover admission are already on `origin/master` `635fa686`. The plan does not send the next cycle to re-open them. Item 7's checkpoint is after the precheck transaction commits and before `postAndBind`. Quarantining that `CREATED` row makes the `POSTING` update match zero rows, so `commands.create` is not called. That is a guard of a gate that already fails closed.

The cached-URL window is bounded and still open. `startForLocalOrder` returns the snapshot URL with no second read (`MpCheckoutAttemptService.kt:54`). A `QUARANTINED` or `RECOVERY_REQUIRED` transition can commit in that gap; a fence cannot. Item 9 says E34-B does not close the window, the test does not assert the window's own return value, and the next `startForLocalOrder` and `postAndBind` withhold the URL and perform zero creates. The next `start` on `QUARANTINED` is `Blocked`; on `RECOVERY_REQUIRED` it is `RequireRecovery`. `postAndBind` admits only `CREATED` or `POSTING`. Closing the window stays in Fuera (`plan.md:94`) as a durable publication record or a lock held across the HTTP response.

A stuck `RECOVERY_REQUIRED` row with `RECOVER_SEARCH_IN_FLIGHT` withholds the cached URL. `start` does not treat that state as redirect-eligible. A later `recover` re-admits because `RECOVERY_REQUIRED` is in the admission set, and a successful `bind` clears `error_sanitized`. Item 10 states that this re-admission needs no production change, and that the open gap is the missing `recover` driver plus the `runCatching` swallow in `attachRemoteCheckout`. Both are in Fuera (`plan.md:93`). The withhold is fail-closed. The swallow is named, not hidden.

The seam is a closed enum `CheckoutAttemptCheckpoint { AFTER_PRECHECK, AFTER_CACHED_READ }` and a port `reached(point)`. Production binds a no-op, with no config property and no feature flag. `reached` is outside any transaction and never during a provider call. Tests use a latch pair bounded by timeouts and no sleeps (`plan.md:62`). That specification adds no production switch and no fence bypass.

## Findings

No P0-P3 findings.

P0: none
P1: none
P2: none
P3: none

## Reviewed and not raised

Item 7's opening clause still lists a "fenced state" after the precheck, then says that variant cannot commit onto `CREATED` or `POSTING` and is not tested (`plan.md:58`). The tested transition is `QUARANTINED` on the `RetryCreate` row. That matches V53.

The baseline mechanism verbs for the two closed bullets stay in historical present (`runs`, `discards`, `checks`, `calls`) inside a block labelled before PR #519 and prefixed with "PR #519 closed the first bullet and the second" (`plan.md:70-72`). The effect clauses are past. They do not restate a current provider hole. The third bullet's present tense is the open window, and it names `QUARANTINED` or `RECOVERY_REQUIRED`. Its parenthetical mentions `READY_FOR_REDIRECT` only; item 9 also names `AWAITING_RESULT`. V53 rejects a fence for every non-`TERMINAL_UNPAID_VERIFIED` attempt, so the omitted state is the same refusal. Item 9 is the operative window.

The older GREEN paragraph (`plan.md:63-64`) still describes the admission design PR #519 already landed. The operative next step is the gate at line 81: the compiling `GUARD` commit, then the compile-failure commit for the checkpoint tests, then a no-op port. This cut does not add a second admission scheme, a driver, or DDL.

`terminateUnpaid` and the E33 release-side race stay in Fuera (`plan.md:90-91`). The carried PR #519 receipts do not change runtime code. The PR body matches items 7, 9 and 10.
