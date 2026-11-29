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

Two GPT-6.1 Sol medium pre-PR lanes reviewed architecture/domain and database/security/concurrency. The first architecture pass found two P2 issues—distinct-payment coherence and bound-evidence correlation—which were fixed RED-first. A follow-up fail-closed review found the unavailable-bound fallback and it was also fixed RED-first. The final pre-PR lanes returned APPROVE with no P0-P3.

PCC-015E1 remains in progress until the PR head receives two fresh exact-head approvals, all hosted checks pass, the PR is merged and post-merge evidence is recorded. E2 must add canonical hash recomputation and coherent V41 issuance/recovery persistence before any runtime writer. E3 owns atomic bound settlement, V44 terminal closures and the payment-attempt fence. No external activation or homologation is claimed.

## Hosted schema-version assertion correction — 2026-11-29

PR #480's backend gate correctly installed V48 but exposed sixteen stale historical assertions across fourteen migration suites that still named V47 as the current terminal schema. The assertions were advanced to V48; the intentional tests that first migrate to V47 and then prove the V47-to-V48 upgrade remain unchanged. No migration, production source, runtime privilege or domain behavior changed in this correction.

The fourteen affected suites were rerun locally against PostgreSQL 16 through Testcontainers: 124 tests, zero failures, errors or skips. `git diff --check` is clean. PCC-015E1 remains in progress until this correction receives two exact-head approvals, hosted CI is green and post-merge evidence is recorded.
