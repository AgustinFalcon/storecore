# PCC-015E33LR0/R1 — effective database role prerequisite

Status: **candidate decision selected for review**, not approved. Direct
LOGIN `storecore_runtime` is the proposed application identity; offline
migration/bootstrap credentials stay separate. Documentation only: no
connection, credential, grant, login, migration, source or test changes.
Merged #531 still reserves V58 for E33-L until a superseding amendment is
reviewed and merged. Candidate reallocation below is V58 R0, V59 E33-L,
tentative V60 wallet; none is newly approved here. All tasks remain pending.

## Observed boundary and P2

`backend/src/main/resources/application.yml:10-15` configures one datasource,
defaulting `${STORECORE_DB_USERNAME:storecore}`, and enables Flyway on it.
Hosted `verify.yml` supplies `storecore` as both PostgreSQL/application login.
No production Kotlin worker-specific datasource or `SET ROLE` establishes
`current_user = storecore_runtime`. V3 creates runtime/migrator as NOLOGIN
roles, grants base-schema authority to migrator and does not establish a
runtime login membership or base-commerce permission set. The actual
externally configured production login/memberships are unknown.

`backend/scripts/run-with-catalog-schema-interlock.sh` also uses the same
configured login for its compatibility query and application launch, forces
Flyway enabled and rejects datasource/Flyway/config overrides. R0 must
review this launcher explicitly; neither candidate design can be assumed
compatible with it or installed through a forbidden environment override.

The corrected first slice captured 22 genuine behavioral failures after
test-only commerce grants and same-connection `SET ROLE storecore_runtime`.
That isolates worker behavior. It does not prove the application's real
login is confined to that role, or that bare V57 supplies its permissions.
The initial recovered 30-case run instead hit permission/fixture errors.
Canonical evidence: `../evidence/pcc-015e33l-red-worker-20261203.md`.

This is a P2 prerequisite for E33-L Phase A's existing promise that the
worker has zero loyalty DML and no settlement EXECUTE. Source-level
abstention under an owner-style login cannot prove database confinement.

## Candidate R0 decision — direct runtime LOGIN, separate offline authority

The two R0 audit inputs favor direct authentication as `storecore_runtime`.
The candidate requires **session_user = current_user = storecore_runtime**
on application startup, every pool borrow/reuse and reconnect. It rejects
privileged startup SET ROLE as a substitute. Any identity mismatch fails
closed before a worker, HTTP request or scheduled job can use the connection.
No external production configuration or credential is assumed to exist.

Runtime must be LOGIN, NOSUPERUSER, NOCREATEDB, NOCREATEROLE,
NOREPLICATION and NOBYPASSRLS, with no database/schema/relation/function
ownership or privileged membership/SET/ADMIN route. RESET ROLE and SET ROLE
NONE must leave the same confined identity; SET ROLE to owner/migrator must
fail. Persistent protected-object/role CREATE, ALTER and DROP must be denied.
Existing NOLOGIN role creation in V3 does not implement this decision
or validate the attributes of an already existing role.

Migration uses a **separate offline owner-authorized credential**, unavailable
in the runtime process, pool, environment or secret mount. Its namespace
must be distinct from runtime `STORECORE_DB_*`; candidate
`STORECORE_MIGRATION_DB_*` is proposed for review, with no values specified.
No shared password, owner fallback datasource or migrator membership is
allowed. The existing `migrate-catalog-schema.sh` and standalone
`CatalogSchemaMigrationRunner` are the starting point, not an already
separated implementation: both currently read the shared namespace.

R0 must prove the actual offline authority can install and upgrade mixed
V1–V57 ownership. V3's grants and the migrator role name do not establish
ALTER/OWNER TO/role-provisioning authority over every historical object.
Inventory owners and required operations; keep bootstrap/provisioning
authority offline and fail if insufficient, without blanket reownership or
changing historical migration files. Do not start Spring under that login:
the normal context can register scheduled workers even without an HTTP port.

Runtime Flyway is **false**. The runtime launcher must enforce that and
reject credential/role/Flyway overrides, including JDBC URL properties,
Spring environment/arguments and connection-init options that could select
another identity. Freeze a safe URL/property allowlist rather than silently
losing needed TLS settings. The catalog compatibility query runs as runtime
and remains fail-closed on absent, denied, malformed or mismatched markers.
The artifact marker is currently **3**, distinct from Flyway **57**; neither
candidate V58 nor V59 is a replacement marker value. Preserve the marker
contract and reject runtime migration attempts instead of retrying as owner.

`BootstrapAdminRunner` is currently a Spring ApplicationRunner that writes
users, memberships, audit and the installation marker. Move privileged
initial-admin bootstrap to a separately authorized offline, non-Spring
entry point before cutover; preserve its one-time transaction, advisory
lock, audit, console/password handling and duplicate refusal. Runtime must
not obtain those powers by enabling a profile/property, and offline bootstrap
must not register HTTP listeners or scheduled workers. This is a required
future refactor, not code delivered by this proposal.

## Required full ACL inventory and identity-lock safety before cutover

R0A must freeze a named relation/column/sequence/function privilege manifest,
its owner, normal caller and capability/realm boundary, including indirect
writers, qualified dynamic names and effective PUBLIC/inherited privileges.
Static audit inventory is evidence,
not a final grant manifest. Cover identity users/customers/roles/memberships,
sessions/CSRF/addresses/recovery; carts/checkout/orders/payments; inventory
and fulfillment; MP workers; dynamic catalog brand/category writers;
offers/home/branding; notifications/calendar/loyalty; and existing BlackStore
adapter references. An inactive adapter is not authorization to activate
integration or add unused grants. No new fiscal/physical-sale integration.

R0C must resolve `JdbcIdentityService.loadRolesForIssuance`'s
`FOR SHARE OF u,ur,r` and related identity/recovery membership lock paths
**before cutover**. Those locks need UPDATE authority in PostgreSQL; do not
grant broad UPDATE on roles/user_roles, identity keys or other immutable
authority merely to make a read lock work. Review a safe lock/refactor or
narrow guarded helper contract that preserves serialization with role
removal/deactivation/session issuance. If a SECURITY DEFINER helper is
chosen, it needs its own explicit bounded contract, fixed search path,
schema-qualified SQL and no arbitrary write/role escalation. No helper is
authorized or added here. Concurrency/revocation RED and real-login tests
must prove no stale role/session issuance and no ability to edit role
definitions or assign ADMIN directly. Missing proof blocks cutover; SELECT
alone or weakened locking is not a safe workaround.

Only the full reviewed manifest can authorize normal existing datasource
consumers. Every extra permission needs a named object, legitimate operation
and negative-access proof. No ALL TABLES/SEQUENCES/default grants or
migrator membership may replace that inventory.

## Exact first-slice commerce prerequisite, not a production grant script

The observed E33-L admission/refusal path requires these existing operations:

- `mp_order_notification_inbox`: SELECT to claim/identify durable input.
- `mp_order_notification_processing`: SELECT, row locking and UPDATE of
  `status`, `locked_by`, `lease_expires_at`, `attempt_count`, `last_error`,
  `updated_at`. No inbox mutation is implied by processing updates.
- `orders`, `mp_checkout_attempts`, `payments`: SELECT and the SQL permission
  needed by the existing `FOR UPDATE` locks. PostgreSQL requires an UPDATE
  privilege on at least one column for those locks. The RED harness uses
  UPDATE(id) only; that synthetic choice is not a production recommendation
  to mutate identities. R0 must select the exact column permissions from
  the reviewed legitimate normal commerce writers, without granting a new
  payment/order/attempt effect to the late-conflict path.
- `mp_order_commercial_applications`, `mp_order_payment_transactions`:
  SELECT for history and amount/transaction contradictions; no INSERT or
  effect rewrite is authorized by this prerequisite.
- Existing loyalty SELECT only: `loyalty_reservation_states` and binding
  evidence in `loyalty_checkout_bindings`, plus
  `loyalty_unpaid_retry_fences`. Existing V42/V44/V49 read grants remain
  subject to the real-role tests; no loyalty DML or new broad read grant is
  derived from this list.

The current first-slice harness grants only those seven commerce-table
SELECTs, UPDATE on the processing projection and UPDATE(id) on the three
locked commerce tables. It never grants future provenance access, loyalty
DML, settlement EXECUTE or migrator membership. Its whole-table processing
UPDATE is another test convenience, not approval of extra production
columns. R0 freezes a column-specific allowlist for the selected runtime.

Future E33-L grants (candidate V59) remain INSERT/SELECT on its two append-only
commerce provenance relations. No runtime UPDATE/DELETE/TRUNCATE there;
no runtime wallet, reservation, fence, E30/E33-L case/receipt/audit/event DML;
no runtime EXECUTE on the V49 stub, v1 settle, E2 projection, or new late
writer. A separately justified existing commerce capability must not be
mistaken for authority to call Phase B or write loyalty evidence.

## Forward-only scope and allocation

La [propuesta coordinada de asignación](migration-allocation-proposal.md)
actualiza el censo local y presenta opciones para revisión; no reasigna números.

V41–V57 migration files and historical data are immutable; published settle
bodies/codecs stay unchanged. Any effective ACL correction requires the
explicitly reviewed forward grant/provisioning scope and allocation below,
never editing the grant text in an already published migration.
No `GRANT ALL`, grants on ALL TABLES/SEQUENCES, broad default privileges,
migrator membership, disabled guard, adopted historical provenance or
owner-style test login may repair a missing runtime boundary silently.
**Binding reservation conflict:** merged PR #531, merge
`30bacf6cc7b313b24ead1dd7fd5860871060ae46`, reserves V58 for E33-L, and
merged #567 relies on it. V57 is published. Cached master
`1608ee91c19165c9315d06aa35aa04e6be735bb7` has no V58, V59 or V60 SQL.
The #575 merge base `d972fc1a3a0d7510b106e34fa37f9b66231a3871` also has
no V58, V59 or V60 migration file.
The requested candidate therefore changes an **unpublished reservation**,
not published SQL. It cannot take effect by this local commit alone.

Proposed contiguous ownership, pending coordinating review and merge:

- **V58 — R0 forward ACL/provisioning prerequisite.** Only the reviewed
  login/ACL/owner-authority scope for the complete existing runtime surface;
  no E33-L provenance, settlement activation, historical evidence rewrite
  or automatic feature enablement. Separate offline credential/bootstrap/
  launcher and identity-lock refactors accompany their own bounded code
  scope. Role provisioning requiring elevated cluster authority is explicit
  offline work, never assumed executable by a nominal migrator login.
- **V59 — first E33-L provenance/versioned terminal-conflict migration.**
  Same semantic direction, wire, zero-effects and owner-only Phase B
  obligations; rebase on merged/verified R0 V58 before publication. Once
  V58 is published its file/checksum joins the immutable baseline for V59.
- **V60 — tentative wallet return destination only.** Currently unassigned;
  this proposal does not reserve or authorize wallet SQL. The wallet WIP,
  #572/#540 coordination and exclusive next-number allocation need their
  own matching reviewed amendment before it could become assigned.

If accepted, publication order is V57 → V58 R0 → V59 E33-L → a separately
assigned wallet migration. Existing V58 E33-L reservation remains binding
until the superseding amendment is reviewed and merged. No V58/V59/V60 SQL,
version-gap repair, deploy, credential change or allocation GO is authorized
now. A changed topology, privilege scope or extra migration requires review.

## R1: PostgreSQL 16 prerequisite and publication subsets

R1 stays pending until both subsets below pass. Candidate numbering is
conditional on the superseding allocation amendment; the proof order is
role prerequisite, then E33-L publication. Positive future-provenance tests
are not a circular condition for writing that future migration.

**R1 prerequisite:** after reviewed allocation/topology/ACL and a separate
bounded R0 implementation GO, capture role/bootstrap/identity RED before
that role/configuration change, then prove pristine candidate V58 and
seeded V57→V58 (including historical V55→V56→V57 preservation). The pool must
authenticate directly as runtime through the actual launcher/connection
path, without test SET ROLE, owner test authentication, ad hoc GRANT or
fixture permissions. Complete manifest, offline bootstrap, identity race
proof, marker 3 and runtime Flyway false must all pass before cutover or a
separate bounded E33-L GREEN GO. This proposal implements none of them.

Record `session_user`, `current_user`, login/role membership and ownership
at first borrow, reuse, reconnect and failed initialization. Prove the real
worker and its transaction manager use the confined physical connection.
Exercise `RESET ROLE`, `SET ROLE NONE`, attempts to SET privileged roles,
and denied initialization: none may restore migrator/owner authority or
permit a worker query before confinement.

Probe actual separate sessions for runtime, an inherited runtime principal,
PUBLIC-only principal and offline owner. Before E33-L GREEN, prove the exact legacy
operation allowlist and deny direct wallet/reservation/fence/E30 DML plus
EXECUTE of already-published dormant settle/projection functions, including
inherited membership. Role names or catalog checks alone are insufficient.

**R1 publication:** after candidate E33-L V59 exists and predecessor R0 V58
is merged/verified, repeat those proofs on pristine V59 and seeded
V58→V59 with every published V41–V58 checksum stable. Add
positive INSERT/SELECT-only provenance with denied UPDATE/DELETE/TRUNCATE,
denied E33-L case/receipt/audit/event DML and late-writer EXECUTE for every
unprivileged principal. Prove same-connection owner-positive Phase B and
actual-COMMIT closure separately. These E33-L assertions cannot be replaced
by the pre-GREEN role checks or the first conditional worker RED.

For seeded upgrade, preserve reservations/receipts/cases/wallets/history and
every V41–V57 migration blob/checksum. Do not adopt historical inbox rows as
new provenance. Migration-only tests must fail missing privileges/effective
roles without the synthetic RED grants. Existing successful normal payment,
checkout and processing paths must retain their reviewed access; late
conflicts still have zero financial/loyalty effects.

## Honest exit gate

R0 and aggregate R1 remain pending. A candidate topology is selected for
review, not approved or implemented; the new allocation is not approved.
The first 22-case RED clears neither task/subset. The eight COMMITTED plus
sibling permutations remain unproved under published V56 admission; this
role amendment does not waive or fabricate that matrix.

This amendment needs two independent GPT-6.1 Sol medium architecture/security
reviews on its exact head, with provider/model/effort/head/base recorded,
plus required documentary validation. That is documentary review only.
Candidate R0 V58 needs its own bounded implementation/review/Verify gate;
E33-L GREEN needs separate GO after R0 and R1's prerequisite subset. This
proposal supplies neither. Candidate E33-L V59 publication also needs
R1's publication subset, all remaining E33-L RED/GREEN groups,
exact-head dual reviews, hosted Verify 7/7, SHA-pinned merge and postmerge Verify.
No role amendment activates E2, Phase B, E3/E35 or external integrations.
