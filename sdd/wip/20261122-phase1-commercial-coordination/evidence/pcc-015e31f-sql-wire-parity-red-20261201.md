# PCC-015E31F Phase 1 — SDD and executable RED evidence

## Scope and baseline

Authorized Phase 1 only: frozen contract, independent starter corpus and
PostgreSQL RED tests. Base is PR #511 merge
`0342c2082b0e5f461f88befbd3a8eb4e897a5082`.
E31E2 postmerge Verify **46592080289** completed **7/7**, as verified by the
coordinator. E31/E3 remain open.

An escalated read-only `git ls-remote origin refs/heads/master` on 2026-12-01
confirmed exactly `0342c2082b0e5f461f88befbd3a8eb4e897a5082`. Its migration tree
and this worktree have V52 and no V53. The candidate V53 number must be checked
again before GREEN. No migration or production file was added or modified.

PR #507's merge `2bb81ebd55476582b68c334e62a0dfa8011fcbd5` is the base's first
parent; no media-broker, media WIP or shared STATUS file is touched.

## Independent expected data

`sql-wire-golden.json` freezes five framing inputs with literal bytes and hashes,
the pre-existing request hash, admitted/rejected request documents, empty and
all-seven-collection contradictory observations with explicit canonical frames,
money/time boundaries, case documents, four direct snapshot variants and their
command envelopes plus malformed combinations. Complete observation includes
numeric sort 2/10, shared payment, supplementary UTF-8, null reference/detail and
a known foreign incident link retained as contradictory evidence.

Framing and observation digests were calculated independently with .NET
SHA256 over manually specified positional fields and int32 big-endian byte
frames. Kotlin and PostgreSQL only consume expectations. The Kotlin test also
checks SHA256 of the literal basic frame bytes independently of the production
encoder. No production-generated expected output is checked in.

The receipt vectors were written directly from the frozen E31E2 wire contract.
During expansion, the first reconciliation applied envelope incorrectly copied
the nested case to its top-level caseAfter. The Kotlin corpus test rejected it.
The vector was corrected to the contract's null applied-envelope case fields;
the nested reconciliation snapshot retains its actual case. This was fixture
development, not RED evidence for missing SQL.

## Executed RED

Command from `backend`:

```powershell
mvn -B '-Dtest=LoyaltyTerminalGoldenVectorsTest,LoyaltyTerminalSqlWireParityTest,LoyaltyTerminalWireParityMigrationTest' test
```

The first complete run compiled production and tests, passed all three initial
Kotlin corpus tests, and started actual PostgreSQL **16.14** containers. Clean
migration reached V52, and the upgrade test migrated V51 then V52. It finished
2026-12-01T04:13:42-03:00, 02:05 total: **6 tests, 0 failures, 3 errors, 0 skips**.
All three errors were absent `public.loyalty_terminal_frame_hash_v1(text[])`:
the actual function invocation and both regprocedure metadata lookups failed
with PostgreSQL undefined-function semantics (42883). This is intentional RED;
Docker, compilation and historical migrations succeeded.

After expanding and correcting receipt fixtures, the current fixture was rerun
against the already successfully compiled tests with:

```powershell
mvn -B resources:testResources surefire:test '-Dtest=LoyaltyTerminalGoldenVectorsTest,LoyaltyTerminalSqlWireParityTest,LoyaltyTerminalWireParityMigrationTest'
```

Final rerun finished **2026-12-01T04:18:55-03:00**, **28.152 seconds**:
**7 tests, 0 failures, 3 errors, 0 skips**. All **4 Kotlin corpus tests passed**;
all **3 PostgreSQL tests failed only on the absent frame-hash helper**, as
intended. Maven returns failure intentionally while
the SQL helpers are absent. Errors after the first missing helper prevent later
assertions from executing: this evidence does **not** claim that SQL parity,
roles, no-DML, timezone assertions or stub assertions passed. They are executable
GREEN gates and require the later forward implementation.

Surefire reports are local generated artifacts under `backend/target/surefire-reports`
for the three named classes; they are not committed. Existing compiler warnings
were not changed.

## Remaining gates

The Phase 1 P2 review correction strengthens the deferred privilege gate without
adding SQL: explicit NULL function ACLs are expanded with PostgreSQL's default
function ACL before inspection. A closed eight-helper test type supplies exact
signatures and unambiguous invocation arguments. Every helper is checked through
effective EXECUTE inspection and actual 42501 denial for PUBLIC-only, runtime
and inherited-runtime probes. On V52 these assertions remain beyond the first
missing-helper failure; their presence is not a claim that they executed.

The complete Maven `test` command above was rerun after this P2 correction,
including compilation and real PostgreSQL 16.14 clean/V51-upgrade runs.
It finished **2026-12-01T04:25:01-03:00**, **02:21 total**:
**7 tests, 0 failures, 3 errors, 0 skips**. All four Kotlin tests passed;
the three PostgreSQL errors were exclusively the absent
`public.loyalty_terminal_frame_hash_v1(text[])` invocation/regprocedure
lookups. The P2 repair preserves intentional SQL RED without a compiler or
fixture failure. Hygiene self-tests passed 11/11 again, staged scanner passed
2,837 files, and the staged diff whitespace check passed.

Repository hygiene self-tests passed **11/11**. The scanner passed over the
staged **2,837 tracked files**, including all seven Phase 1 additions.
`git diff --cached --check` passed. These are local checks, not hosted gates.

No V53, product SQL, adapter, runtime grant, writer or activation is delivered.
The starter corpus is extensible and does not replace E30's complete mutation,
receipt/recheck, raw-boundary, role/shadowing and transaction acceptance matrix.
No E31/E3 completion, conservation, live authority verification, E32/E33 closure,
hosted E31F CI, PR, push or merge is claimed. GREEN requires the next explicit
authorization and exact-head independent reviews.
