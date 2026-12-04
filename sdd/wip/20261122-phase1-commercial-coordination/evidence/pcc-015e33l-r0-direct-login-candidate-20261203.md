# R0 direct LOGIN and allocation decision — candidate only, 2026-12-03

Status: selected **proposal for review**, not approved allocation or GO.
SDD-only changes from local `31ae75ee7534db0e430d39bbc2efc95c74b08f47`;
no production, SQL, test, credential, launcher or deployment change.
E33-L, R0/R0A/R0B/R0C/R1 remain pending. No GREEN or runtime cutover.

## Evidence and decision input

Two independent R0 ACL/topology audits relayed their findings through the
coordinator. They are decision inputs, not exact-head approval receipts for
this amendment. Direct source inspection confirms:

- `application.yml:10-15` shares default `storecore` authentication with
  Flyway; `.github/workflows/verify.yml` creates/uses that PostgreSQL login.
  External production settings remain unknown.
- `run-with-catalog-schema-interlock.sh` rejects overrides, uses that same
  login for marker/read/application launch and forces Flyway true. Artifact
  catalog marker is **3**, not migration **57**.
- `migrate-catalog-schema.sh` and standalone `CatalogSchemaMigrationRunner`
  already provide non-Spring migration execution, but use the same
  `STORECORE_DB_*` namespace as runtime. They are not separated today.
- `BootstrapAdminRunner` is a conditional Spring ApplicationRunner writing
  users/user_roles/audit/bootstrap marker; launching normal Spring as
  migrator would also expose scheduled-worker startup.
- `JdbcIdentityService.loadRolesForIssuance` uses `FOR SHARE OF u,ur,r`;
  related identity mutation/recovery paths also lock memberships. Making
  those reads work through broad roles/user_roles UPDATE would add unwanted
  authority; weakening locks would risk stale session/role issuance.
- V1/V2/V4 do not supply the base runtime manifest. V3 conditionally creates
  NOLOGIN roles and grants migrator table/sequence privileges; later snapshot
  sequence grants and selective catalog grants do not establish a complete
  runtime ACL or owner-authorized upgrade path. Static inventory spans all
  normal datasource consumers, not merely the seven-table worker fixture.

## Candidate, subject to review

Canonical contract: `../3-tasks/e33l-effective-role-precondition.md`.

Use direct LOGIN `storecore_runtime`, with session_user=current_user and
non-owner/nonprivileged role attributes. Runtime receives no migration
secret, owner fallback or privileged membership; its Flyway is false.
Preserve the fail-closed runtime marker check and reject credential/role
override paths. Separate offline owner-authorized migration authentication
and a distinct proposed migration namespace; verify authority across mixed
historical owners rather than assume a new login can ALTER everything.

Move initial-admin bootstrap offline without starting Spring. Before
cutover, complete the named ACL/sequence/function/owner manifest for all
normal consumers and safely refactor/guard identity FOR SHARE behavior,
with revocation/session-issuance race proofs and no broad role-table UPDATE.
No source change or final grant manifest is delivered by this evidence.

## Exact reservation conflict; no silent reassignment

Merged #531, commit `30bacf6cc7b313b24ead1dd7fd5860871060ae46`, reserves
V58 for E33-L; #567 depends on that. Inspected cached master
`1608ee91c19165c9315d06aa35aa04e6be735bb7` contains V57 but no V58–V60
migration files. The new documentation branch is based on the #575 merge
`d972fc1a3a0d7510b106e34fa37f9b66231a3871`; its migration directory
still contains no V58–V60 file. The candidate would supersede an unpublished reservation:

- V58: R0 forward ACL/provisioning, excluding E33-L/wallet SQL.
- V59: first E33-L provenance/versioned conflict cut, after merged/verified R0.
- V60: tentative wallet return destination, **currently unassigned**. The
  wallet WIP/#572/#540 require matching review and exclusive allocation
  before a number or SQL can be authorized there.

#531 remains binding until a superseding coordinating amendment is reviewed
and merged. This local proposal does not approve that change, rename a
published file, authorize a gap, or allocate a wallet migration. Preserve
all V41–V57 files/data, and V58 once it becomes published. No broad/default
grants or migrator membership may replace the manifest.

## Ordered proof, without a circular gate

R0 implementation itself needs an explicit bounded GO after allocation,
topology, privilege and identity-lock contracts are reviewed. R1 prerequisite
then proves actual direct runtime authentication on pristine candidate V58
and seeded V57→V58, with full normal routes, offline bootstrap, identity
races, runtime Flyway false, marker mismatch refusal and negative role/DML/
function tests. No manual SET ROLE, owner application login or rescue grants.
Only afterward may cutover or a separately authorized E33-L GREEN proceed.

After candidate V59 exists and V58 is merged/verified, R1 publication tests
pristine V59 and seeded V58→V59, adding provenance INSERT/SELECT-only,
E33-L DML/EXECUTE refusal and owner-positive Phase B actual-COMMIT closure.
Aggregate R1 remains pending until both stages; future E33-L positives do
not precede its implementation. All other E33-L RED/GREEN/race/upgrade/Verify
and dual exact-head GPT-6.1 Sol medium review gates remain required.

Existing genuine 22-case RED, initial setup failures and their exact logs
are preserved unchanged in the four accompanying RED evidence files. The
failing RED test source remains on the isolated, unmerged implementation branch.
These records neither prove direct LOGIN nor close eight
unreachable COMMITTED+sibling fixture permutations. No role/allocation
decision waives those gates or activates E2, E3/E35 or external integration.

## Local documentary validation

On the original isolated branch, repository hygiene tests passed **11/11**;
the staged hygiene scan passed **3063 tracked files**. Task JSON parsed with
unique IDs and all six E33-L/R0 tasks pending. That original staged diff
contained only six SDD files, with no backend source/SQL/test or prior
RED-evidence change. The current documentation PR also carries the four
unchanged RED evidence files for review; its exact-base checks and hosted
Verify must be recorded separately. No database/backend tests were run for
this proposal. No implementation, role cutover or migration publication is
claimed by this document.
