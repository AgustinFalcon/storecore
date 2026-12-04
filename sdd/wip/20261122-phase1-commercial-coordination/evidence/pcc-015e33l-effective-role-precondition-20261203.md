# PCC-015E33L effective-role prerequisite — proposed amendment, 2026-12-03

Status: SDD-only proposal. No topology selected, no implementation/SQL,
permission repair, deployment setting, migration number, review approval
or GO. V58 remains reserved; E33-L and new R0/R1 tasks remain pending.

Baseline for this documentary slice:
`17e385bc64d16a0c49283d300eaae22b604a9032`, the local commit capturing
22 genuine worker RED assertions on published V57. The earlier 30 Docker
errors and recovered 30 fixture/privilege errors remain historical failures,
not behavioral RED. Exact execution and cleanup evidence is in
`pcc-015e33l-red-worker-20261203.md`.

## Why the contract needs this prerequisite

The first worker RED sets the real runtime role on one physical connection
only after explicitly synthetic commerce grants. Published migration roles
and the application connection are different facts: application.yml has one
datasource defaulting `storecore`, shared by Flyway; hosted Verify supplies
that login. No production Kotlin role switch/worker datasource establishes
runtime confinement. External production configuration is unknown. This
P2 must not be hidden by test provisioning or inferred from role names.

The security audit independently confirmed the single-datasource and
base-commerce grant gap and the need for a separate real-role precondition.
That is audit input, not a formal exact-head approval of this amendment.

## Proposed change

Canonical text: `../3-tasks/e33l-effective-role-precondition.md`, linked
from technical spec, semantic E33-L contract and plan. Two pending tasks:

- `PCC-015E33LR0`: select/review distinct non-owner runtime/migration
  authentication or a restricted session login with fail-closed startup
  SET ROLE. Freeze ownership/membership, pool/migration lifecycle, exact
  legacy privileges and failure/reset behavior; inventory all consumers of
  the selected datasource. Starting as owner/migrator and allowing RESET
  ROLE to regain authority is not an accepted alternative.
- `PCC-015E33LR1`: after that design's bounded approval, capture/verify
  prerequisite effective roles through the actual PG16 pristine/seeded
  V57 connection path before a separate bounded V58 GREEN GO. No rescue
  grants or owner connection may substitute for production confinement.
  Preserve legacy allowlists and denied escalation/loyalty DML/dormant
  function execution. After V58 exists, its publication subset repeats
  real-role install/upgrade and proves new provenance ACLs, late-writer
  denial and owner-positive Phase B COMMIT closure before publication.
  Aggregate R1 stays pending until both subsets pass; positive V58 tests
  are not a circular precondition for writing V58.

The canonical text lists each first-slice commerce relation/operation and
distinguishes the test's UPDATE(id)/whole-processing UPDATE conveniences
from the production column allowlist still needing review. It allocates no
general role migration inside V58. Any additional SQL/provisioning scope
requires explicit reviewed ownership/order/allocation before writing it;
V41–V57 and historical data stay immutable. The eight COMMITTED+sibling
permutations remain unproved and are not waived by this role amendment.

The existing catalog-schema launcher uses the configured application login
for its marker query, forces Flyway on and rejects datasource/Flyway/config
overrides. R0 explicitly includes that launcher and preservation of its
fail-closed compatibility check; no unsupported override is a selected design.

## Validation and gate

Local documentary checks: repository-hygiene Node tests **11/11 pass**,
repository-hygiene scan PASS, `tasks.json` parses with unique task IDs and
E33-L/R0/R1 all pending, and `git diff --check` passes. This slice's diff
from `17e385bc` contains no backend source/test or migration changes.
No database suite is rerun for this documentation-only change; it does not
claim the pending effective-role acceptance tests exist or pass.

Two independent GPT-6.1 Sol medium architecture/security exact-head reviews
and required hosted documentary validation remain outstanding. The user's
current model choice applies to this new amendment and subsequent E33-L
work; historical Grok receipts are not rewritten. Documentary review cannot
approve runtime implementation, V58 SQL, deployment changes or activation.
Role preconditions and all remaining E33-L delivery/Verify/merge gates
remain required before publication. E2, E3/E35 and #572 stay open.
