VERDICT: CHANGES_REQUIRED
Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: 0e6e2a21f27e1a85ce744252b5bc46048a218cb9
Base SHA: ac2ed1fe1d52eb7c390c647c6808f9a77b08f8aa

PR: https://github.com/AgustinFalcon/storecore/pull/518
Title: docs(sdd): add E34-B gates, fuera list and carry PR 514 receipts
Worktree: C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\storecore-v53-reconciliation
Branch: cursor/pcc015e3-e34b-red-plan-1de3
No tracked file was modified. No commit, push, checkout, or reset.

## What was read, in order

1. `gh pr view 518 --repo AgustinFalcon/storecore --json title,body,headRefOid,baseRefName`. Head `0e6e2a21f27e1a85ce744252b5bc46048a218cb9`, base ref `master`. Body claim: docs only; RED items 1–9 and the GREEN bullet unchanged; baseline gaps in `postAndBind`, `recover`, and cached `startForLocalOrder`; gates for this plan scope only; no migration, grant, E2 activation, or PR #517 edit.
2. `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` E34-B: RED items 1–9 (lines 51–60), GREEN bullet (lines 61–62), new gates block (lines 64–90). Also the existing lock order at lines 46 and 125–129 and E33 release item 5 (line 136).
3. Full `git diff origin/master...HEAD`. Five files, +271/−0. Plan insertion is only the new block after the GREEN bullet. RED 1–9 and GREEN are unchanged context. No file under `backend/src/main/resources/db/migration`.
4. Carried receipts `sdd/reviews/20261201-grok-pr514-{architecture,security}-{d068975,8b56bb5}.md` against `C:\Users\agustin\Documents\Codex\2026-10-01\bien\work\review-out\20261201-sol-pr514-*`.
5. `MpCheckoutAttemptService.kt` (`startForLocalOrder`, `selectLatestAttempt`, `postAndBind`, `recover`, `bind`, `markRecovery`, `lockAttemptOrder`) and `V4__mp_orders_checkout.sql` state check. `MpCheckoutAttemptPolicy.start` and `CheckoutAttemptState.allowsRedirect` for the admission-state effect.

## Validations

- `git rev-parse HEAD` → `0e6e2a21f27e1a85ce744252b5bc46048a218cb9`. Exit 0. Matches PR `headRefOid`.
- `git rev-parse origin/master` → `ac2ed1fe1d52eb7c390c647c6808f9a77b08f8aa`. Exit 0. Plan citation `ac2ed1f` is that commit. PR base ref is `master`.
- `gh pr view 518 --repo AgustinFalcon/storecore --json title,body,headRefOid,baseRefName`. Exit 0.
- `git diff --check origin/master...HEAD`. Exit 0.
- `git diff --name-only origin/master...HEAD -- backend/src/main/resources/db/migration`. Empty. Exit 0.
- `git diff --name-only origin/master...HEAD`. Exit 0. Only the plan and the four receipts.
- Byte comparison (`ReadAllBytes`, length and every byte). Exit 0. Bodies match:
  - `20261201-sol-pr514-architecture-8b56bb5.md` = `20261201-grok-pr514-architecture-8b56bb5.md` (7252 bytes)
  - `20261201-sol-pr514-security-8b56bb5.md` = `20261201-grok-pr514-security-8b56bb5.md` (7765 bytes)
  - `20261201-sol-pr514-architecture.md` = `20261201-grok-pr514-architecture-d068975.md` (10274 bytes; body head SHA `d068975ab5c8ecaedbc858d72556d7f7f364e210`)
  - `20261201-sol-pr514-security.md` = `20261201-grok-pr514-security-d068975.md` (7776 bytes; same `d068975` head SHA)
- Provenance: each original already records `Provider: grok` and `Model: grok-4.7-medium`. The carried names replace the `sol` filename prefix with `grok` and add the `d068975` suffix that is already inside the unsuffixed bodies. Bytes were not edited. That rename does not misrepresent the recorded reviewer. Not a finding.
- Maven was not run. The diff has no production or test code. This is not a test pass.

## Baseline claims (code matches the plan)

- `postAndBind` (`MpCheckoutAttemptService.kt` 144–151): inside the order-locked transaction it runs `UPDATE ... SET state='POSTING' ... WHERE id=? AND state IN ('CREATED','POSTING')` and drops the update count. The lambda returns null. After commit, line 151 calls `commands.create` whenever the fence precheck did not return a state. `QUARANTINED` and `RECOVERY_REQUIRED` are legal (`V4__mp_orders_checkout.sql` 53–56) and are outside that WHERE, so a stale precheck still reaches the provider with zero admitted rows.
- `recover` (169–180): one order-locked transaction reads the fence and commits. There is no state change. `commands.search` runs after that commit.
- `startForLocalOrder` (45–53, 69–79): `selectLatestAttempt` commits the `orders FOR UPDATE` read, then `ReturnExistingUrl` returns `existing.checkoutUrl` with no second fence check.
- V4 check allows both admission values the plan names: `POSTING` and `AWAITING_RESULT` (lines 53–55). No new state is required for those two literals.

## Controls the plan keeps

- Lock order is not inverted. GREEN line 62 keeps an order-locked transition and “the same financial lock prefix”. That prefix is `orders FOR UPDATE` before `mp_checkout_attempts ... FOR UPDATE` (plan lines 46 and 128–129). Current `lockAttemptOrder` (280–283) locks `orders` before the attempt update. The new text does not say to lock attempts first.
- Least privilege is unchanged by this diff: no grant, no `SECURITY DEFINER`, no function body. Gates (lines 80–81) and Fuera (lines 85–89) require an empty migration diff, unchanged V41–V53, and zero runtime `EXECUTE` on `loyalty_terminal_settle(UUID,BIGINT)`, `loyalty_terminal_settle_v1(JSONB)`, and `loyalty_project_unbound_earning(UUID,BIGINT,BIGINT,VARCHAR)`.
- Create idempotency is not weakened. Admission stays on the existing attempt row (`POSTING` already in the WHERE). `commands.create` is called with `attempt.idempotencyKey` (line 152). The partial unique index (`V4__mp_orders_checkout.sql` 61–63) still allows only one active attempt.
- Secrets: the diff adds no credential, token, or private key. Create and search stay behind `OfficialOrderCommandPort`.
- Fuera line 88 leaves PR #517 and `V53__loyalty_bound_terminal_wire_parity.sql` untouched. Fuera line 89 leaves E2 (`loyalty_project_unbound_earning`, `JdbcLoyaltyEarningProjection`), scheduler, route, and UI unactivated. Neither appears in the diff. E34-A worker is listed as out of scope (line 87) and is not in the diff.
- Create admission as `POSTING` does not by itself satisfy `allowsRedirect` (`MpCheckoutAttemptPolicy.kt` 183). The release-versus-admission race for create is the row count plus the order lock, which RED 6–7 require.

## Findings

1. P2 — Recover admission persists `AWAITING_RESULT`, which is already redirect authority, before search revalidation. `plan.md` line 73 says durable recover admission is `AWAITING_RESULT` and that no new column exists to tell “search in flight” from any other use of that state. `CheckoutAttemptState.allowsRedirect` is true for `AWAITING_RESULT` (`MpCheckoutAttemptPolicy.kt` 183). `start` returns `ReturnExistingUrl` when that state has an allowlisted URL (lines 127–128). `markRecovery` (service lines 247–249) moves `READY_FOR_REDIRECT` and `AWAITING_RESULT` to `RECOVERY_REQUIRED` without clearing `checkout_url`, and `RECOVERY_REQUIRED` is not redirect-eligible (policy lines 132 and 183). A conditional transition that then commits `AWAITING_RESULT` makes that stored URL returnable as soon as the admission transaction commits, which is before `commands.search` returns. RED 9 (plan line 60) withholds a cached URL only after a fence or terminal transition. A fence recheck passes in this window, so a compliant implementation republishes a URL that recovery had stopped returning, while the same state blocks release as “remotely live” (RED 7). `POSTING` would not do this (`allowsRedirect` is false) but `start` maps `POSTING` to `RetryCreate` (policy lines 131), which calls `postAndBind` / `commands.create`. The plan does not say that search admission is excluded from both `ReturnExistingUrl` and `RetryCreate`. The no-DDL rule leaves the state value as the only signal, and the chosen value is the publication signal.

## Result

The docs diff matches the PR scope, the three baseline gaps, the receipt bytes, E2 dormancy, and PR #517 exclusion. Lock order, grants, create idempotency, and secrets are not weakened. The recover admission state weakens the cached-redirect path. That is the P2 above.
