# PCC-015E1 domain and non-operative schema evidence — 2026-11-28

## Scope

E1 implements closed pure accreditation authority, earning-outcome and terminal-settlement planning plus V48 relational evidence scaffolding. It adds no Spring bean, JDBC writer, route, runtime grant, provider call, scheduler, worker hook, payment fence, V44 terminal transition or V41 issuance/recovery linkage.

## RED-first evidence

- Domain compiler RED preceded production types: terminal authority, outcome planner, settlement planner and persisted translator were unresolved.
- PostgreSQL RED reached PostgreSQL 16 and failed because target migration V48 did not exist.
- Behavioral RED then proved and fixed: live orphan payment admission; incomplete earning evidence returning rejection instead of one-time reconciliation; shared-payment retries being confused by current payment state; separate PENDING payment being admitted; bound reservation committing unbound/no-redemption evidence; and bound reservation committing legitimate unavailable evidence.
- RED logs remain build artifacts under `backend/target/` and are not committed.

## Local green evidence

- Pure loyalty domain/application plus `ArchitectureBoundaryTest`: 110 tests, zero failures, errors or skips. This includes 23 terminal-planning and 10 authority-translator tests.
- Eight loyalty migration suites: 32 tests, zero failures, errors or skips.
- Focused reservation-command migration rerun: 15 tests, zero failures, errors or skips.
- V48 clean install and V47-to-V48 forward upgrade preserve a historical reservation and receipt.
- `git diff --check` is clean.

## Closed design

- Persisted strings enter through one translator and become closed Kotlin types with UNKNOWN fail-closed behavior.
- Financial authority covers the complete order, exact application/inbox/attempt/payment/provider/ARS correlation, every attempt and each distinct payment's coherent current state.
- Historical zero-paid proof belongs to its attempt; a shared payment identifier cannot discharge another attempt's obligation.
- Available bound evidence must match reservation, cart fingerprint, frozen quote hash/revision/points, deterministic line reconstruction and exact `points * 100` discount before planning COMMITTED.
- Unavailable evidence remains a valid unbound accredited outcome but cannot commit a bound reservation.
- The checkout snapshot identity is the original order id; persisted D3 snapshot revision zero is valid and remains distinct from positive merchant-profile revisions.
- Positive earning partitions into recovery plus new lot intent; zero/unavailable creates no ledger or lot intent. Acceptance begins only after full-precision future-source validation and expires at exactly 31,536,000 seconds.
- V48 stores immutable authority witnesses, same-transaction sealed complete attempt membership and closed structural earning plans. Tables are append-only, have fixed-search-path validation, and grant no runtime access or writer.

## Review history and remaining gates

Two GPT-6.1 Sol medium pre-PR lanes reviewed architecture/domain and database/security/concurrency. The first architecture pass found two P2 issues—distinct-payment coherence and bound-evidence correlation—which were fixed RED-first. A follow-up fail-closed review found the unavailable-bound fallback and it was also fixed RED-first. The final pre-PR lanes returned APPROVE with no P0-P3. The PR #480 comments that repeat those approvals say the specialized runners were unavailable and the lanes were strict manual equivalents. Neither the pre-PR lanes nor those comments count as real reviews; see `sdd/reviews/20261130-pr480-review-provenance.md`.

PCC-015E1 merged in PR #480 (`9c9516a`) and was `in_progress` until the 2026-11-30 closeout, which marks it `completed` (see the 2026-11-30 section below). E2 must add canonical hash recomputation and coherent V41 issuance/recovery persistence before any runtime writer. E3 owns atomic bound settlement, V44 terminal closures, the `loyalty_unpaid_retry_fences` insert and the `accredit` / `terminateUnpaid` guards. The V48 text above predates PCC-015E1A: the fence table, the `SYSTEM/TERMINAL_SETTLE/ORDER` command arm and the dormant `loyalty_terminal_settle` function were added by PR #486 as forward-only V49 (`943164b`), and V48 stayed immutable (SHA-256 `37561499DC9CDBD93A7622B5935B3D800B3E922496A4319602A8C592AC2950E2`). No external activation or homologation is claimed.

## Hosted schema-version assertion correction — 2026-11-29

PR #480's backend gate correctly installed V48 but exposed sixteen stale historical assertions across fourteen migration suites that still named V47 as the current terminal schema. The assertions were advanced to V48; the intentional tests that first migrate to V47 and then prove the V47-to-V48 upgrade remain unchanged. No migration, production source, runtime privilege or domain behavior changed in this correction.

The fourteen affected suites were rerun locally against PostgreSQL 16 through Testcontainers: 124 tests, zero failures, errors or skips. `git diff --check` is clean. The correction merged as #482 (`62f441b`); master run `46210914672` on `62f441b` was 7/7. This correction does not close PCC-015E1, which was in progress until the 2026-11-30 closeout marked it `completed` (see that section below).

## Hosted and real-review evidence — 2026-11-30

- PR #480 merged `e60f4e2` as `9c9516a` at 2026-11-29T00:25:03Z before its Verify finished. The PR run `46205657252` ended `cancelled`: `backend` failed at 00:31:08Z on the stale V47 assertions and `media-broker-pid1` was cancelled. The test-only fix is PR #482 (`62f441b`). Post-merge run `46206277545` on `9c9516a` was `cancelled`. There was no 7/7 on the merged E1 head.
- Master is green after the fix: `46210914672` on `62f441b`, `46216238174` on `8e12f0f` and `46221611420` on `943164b`, each 7/7. `943164b` includes V48 and the V49 alignment.
- First real, non-manual reviews of the merged E1 code: two runs of `grok-4.7-medium` (reported as "Grok 4.7"), medium effort, on master `943164b` with base `4e0eaf0`. Security/database/concurrency: APPROVED, no findings (`sdd/reviews/20261130-grok-master943164b-e1-e1a-security.md`). Architecture/domain/SDD: CHANGES_REQUIRED, one P2 (this file and the E0 contract evidence were stale) and two P3 (STATUS; the `Pending` constructor and unemitted reasons) (`sdd/reviews/20261130-grok-master943164b-e1-e1a-architecture.md`).
- Provenance of the #480 PR-time review claims: `sdd/reviews/20261130-pr480-review-provenance.md`.

PCC-015E1 is `completed`. PCC-015E1B (the `Pending` and reason cleanup, PR #488, `6538b39`) merged with its own exact-head gate, and the E1/E1A closeout is recorded in `evidence/pcc-015e1-hosted-closeout-20261130.md`.
