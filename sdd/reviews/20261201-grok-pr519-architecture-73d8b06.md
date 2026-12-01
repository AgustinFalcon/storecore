VERDICT: APPROVED
Provider: xAI/grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 73d8b062186a8cdb05c6a3875d98120bf820744c
Base SHA: 08b40b94bf90417090221cb7c9cd353a8f111497 (`git rev-parse origin/master` after `git fetch origin master`; `git merge-base origin/master HEAD` is the same SHA)
PR title/body read: yes
full diff read: yes

PR: `fix(commerce): E34-B checkout admission guards (RED-first)`. `gh pr view 519 --repo AgustinFalcon/storecore --json title,body,headRefOid,baseRefOid` returns `headRefOid` `73d8b062186a8cdb05c6a3875d98120bf820744c` and `baseRefOid` `08b40b94bf90417090221cb7c9cd353a8f111497`. Local HEAD on `cursor/pcc015e3-e34b-guards-1de3` matches. Diff is 8 files, +385/−33: `RecoverSearchMarker.kt`, `MpCheckoutAttemptService.kt`, `MpOrdersCheckoutIntegrationTest.kt`, `RecoverSearchMarkerTest.kt`, and four carried PR #518 receipts. Commits: `398c5ed` (RED), `201fccc` (GREEN), `845ddb1` (receipts), `ffd0e8a` (typed marker and admission result), `73d8b06` (domain enum).

Plan read: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` E34-B (RED items 1–10 at lines 51–61, GREEN at 62–63, admission-without-migration at 74, gates at 78–83, Fuera at 85–93).

Round 1 (`review-out/20261201-grok-pr519-architecture-845ddb1.md`) was CHANGES_REQUIRED: loose marker string and no column read-back. Round 2 (`review-out/20261201-grok-pr519-architecture-ffd0e8a.md`) was CHANGES_REQUIRED: the marker was still a private service enum with no `fromWire`/`Unknown`, and the integration test copied the literal. `73d8b06` closes that P2.

## Validations performed (by reading; Maven not run)

| Check | Evidence |
|---|---|
| `git rev-parse HEAD` | `73d8b062186a8cdb05c6a3875d98120bf820744c` |
| `git fetch origin master`; `git rev-parse origin/master`; merge-base | both `08b40b94bf90417090221cb7c9cd353a8f111497` |
| `git diff --stat origin/master...HEAD -- backend/src/main/resources/db/migration` | empty |
| `git diff --exit-code --name-only origin/master...HEAD -- backend/src/main/resources/db/migration` | exit 0, no names. No V41–V53 file is in the diff |
| Domain enum, no framework imports | `RecoverSearchMarker.kt:1-14`: `IN_FLIGHT("RECOVER_SEARCH_IN_FLIGHT")`, `NONE(null)`, `UNKNOWN(null)`; `fromWire` maps null to `NONE`, the in-flight wire to `IN_FLIGHT`, every other string to `UNKNOWN` |
| Same closed-domain shape as `CheckoutAttemptState` | `MpCheckoutAttemptPolicy.kt:171-184`: enum plus one `fromWire`, unrecognized wire becomes `UNKNOWN`. The marker uses an explicit `wire` because the column value is not the enum name |
| Service writes the enum, not a copied literal | `MpCheckoutAttemptService.kt:20` imports the domain type; `177` writes `RecoverSearchMarker.IN_FLIGHT.wire`. No `SearchMarker` and no `"RECOVER_SEARCH_IN_FLIGHT"` remain in the service |
| Unit test owns the spelling | `RecoverSearchMarkerTest.kt:11-12` is the only production-token literal, and it is the wire value under test. `17-19` lock null as `NONE` and any other text, including a trailing-space copy, as `UNKNOWN` |
| Integration tests speak the type | in-flight read-back `MpOrdersCheckoutIntegrationTest.kt:843` selects `error_sanitized` and `855` asserts `fromWire(column) == IN_FLIGHT`. Crash seed `865` persists `IN_FLIGHT.wire`. Repo-wide, those two call sites and the unit test are the only marker references |
| Create admission is a sealed result and gates the provider call | `MpCheckoutAttemptService.kt:145-151`: order lock, `UPDATE ... state='POSTING' ... state IN ('CREATED','POSTING')`, `Admission.Admitted` only when `admitted == 1`; `Refused` returns before `commands.create` (`152`) |
| Recover admission writes the enum wire and gates search | `171-181`: same order lock, conditional `RECOVERY_REQUIRED` update, `commands.search` only after commit (`184`) |
| Both paths share the sealed result | `Admission` at `280-283`; null from `TransactionTemplate.execute` throws `ATTEMPT_ADMISSION_FAILED` (`150`, `180`) |

Standards applied: closed-domain rule (`closed-domain-states.mdc`: one closed type, one `fromWire`, `Unknown` for any other wire, tests speak the type); backend layering (domain enum has no Spring, Jackson, or JDBC import; the JDBC service only writes `IN_FLIGHT.wire`); plan GREEN/Fuera. `error_sanitized` is `VARCHAR(200)` (`V4__mp_orders_checkout.sql:44`). `RECOVERY_REQUIRED` is already in the state check (`V4:53-56`). `RECOVER_SEARCH_IN_FLIGHT` is 24 characters. The four `sdd/reviews/20261201-grok-pr518-*` files are carried receipts and do not change runtime code.

## Findings

### P0

none

### P1

none

### P2

none

### P3

none

## Reviewed and not raised

**Round-2 marker P2 is closed.** The type lives in `com.storecore.commerce.domain`. `NONE` and `UNKNOWN` both have a null `wire`, so they are not round-tripped through `.wire`. `fromWire` does not use that property for them: null is absence (`NONE`), and any other text, including a recovery-reason name, is `UNKNOWN`. Production writes only `IN_FLIGHT.wire`. That matches a nullable `VARCHAR` whose only meaningful token is the in-flight marker.

**Admission stays in the service.** `Admission.Admitted` / `Admission.Refused` (`280-283`) are the in-memory result of an affected-row count. They are not persisted, so they do not need `fromWire`. Both remote paths return the sealed type before the port call. A row-count decision belongs next to the conditional update, not in `MpCheckoutAttemptPolicy`.

**Lock order.** `lockAttemptOrder` (`291-295`) reads `order_id`, then `orders FOR UPDATE`. The attempt row is locked by the conditional `UPDATE` or by `bind`'s `FOR UPDATE` (`213`). Order is orders, then attempts. `loyalty_validate_unpaid_retry_fence` takes the same order lock first (`V53__loyalty_terminal_reconciliation.sql:20`).

**Transaction boundary.** `commands.create` (`152`) and `commands.search` (`184`) run after `transactions.execute` returns. Fence refusal and a zero-row update both return `Admission.Refused` before the port call. `bind` (`210-213`), `markRecovery` (`250-256`), `markInconclusiveRecovery` (`260-266`), and `markQuarantined` (`270-276`) reacquire the order lock. Bind sets `error_sanitized=NULL` (`219`). Both recovery writers overwrite the column. `markRecovery` includes `RECOVERY_REQUIRED` in the `WHERE` (`254`), so a completed search replaces the in-flight marker. A search that throws leaves `RECOVERY_REQUIRED` and the marker; `start` then withholds the cached URL (`MpCheckoutAttemptPolicy.kt:132`). The PR states that fail-closed trade-off.

**Item 7 residual.** A production fence cannot commit between the in-transaction `EXISTS` and the conditional update while this transaction holds `orders FOR UPDATE`. The zero-row state race is what the quarantined tests prove (`796-824`). The fenced recover test (`745`) proves refusal before remote work. The remaining interleaving needs a barrier that bypasses that lock. Not a production hole in this cut. V53 still rejects a fence unless every attempt is `TERMINAL_UNPAID_VERIFIED` (`V53:53-54`).

**Item 9 residual.** `startForLocalOrder` still returns the URL from the snapshot taken in `selectLatestAttempt` after that transaction commits (`46-54`, `70-80`). A fence against a non-`TERMINAL_UNPAID_VERIFIED` attempt is already rejected by V53. The post-commit window is the one the PR discloses. Accepted as the stated residual.

**Fixtures do not drop the conflict path.** `bound checkout admits no contradictory provider create` (`702-725`) asserts zero creates and an unchanged bound URL. `start already in flight cannot return a url after provider conflict quarantine` (`906-947`) still binds a different provider while the first create is in `POSTING`, then the late bind ends `QUARANTINED` (`947`). `bindRemote` (`1825-1828`) only rewinds a provider-less `RECOVERY_REQUIRED` row to `CREATED`. Pre-existing fence seeds still use `session_replication_role = replica` and stay labelled defensive-read (`885-889`); this PR does not add one and does not claim that gate.

**`POSTING` and `RECOVERY_REQUIRED` remain re-admissible for their own operation.** The create `WHERE` still includes `POSTING` (`148`), matching `plan.md:74`. The recover `WHERE` includes `RECOVERY_REQUIRED` (`176`), which is what lets a crashed marker be searched again instead of created. A second call after the first admission commits can repeat that same remote operation. Recover admission blocks create by leaving a state outside `CREATED`/`POSTING`.

**PR body commit list stops at `845ddb1`.** `ffd0e8a` and `73d8b06` are on the branch and in the diff. The body does not claim those two commits are absent from the tree. Not a code gap.
