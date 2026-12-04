# PCC-015E33LR0A — next catalog evidence contract

Status: **proposed; SDD-only; R0A pending**. Baseline is merged #581,
`4d703ee1f6f036c09cc147040a06f1c560f50dbc`. This describes the next proof;
it supplies neither executable SQL nor authority to provision roles, change
owners/ACLs, allocate a migration, cut over runtime or activate a capability.
The [named manifest](e33l-r0a-acl-manifest.md) and
[effective-role prerequisite](e33l-effective-role-precondition.md) remain gates.
The [environment receipt](../evidence/pcc-015e33lr0a-catalog-readiness-20261204.md)
records why the proof was not executed locally.

## Bounded next step — observe before proposing changes

Use a separately identified disposable PostgreSQL **16** instance with no
production data or credentials. First capture a pristine install of the
published migrations at the exact baseline, using the existing offline
migration entry point; do not start Spring or scheduled workers. Preserve
migration hashes, Flyway history/checksums, server version and executor identity.
Do not add fixture grants, alter the runtime role to LOGIN, normalize owners,
or apply candidate V58/V59/V60 merely to make the observation succeed.

This initial capture uses an explicitly authorized offline observer. It is
**not** a runtime login test. If the observer cannot see an ACL or required
catalog field, record it as unknown and stop that claim rather than silently
granting access. PostgreSQL 18 observations cannot satisfy this contract.

Once an authorized historical fixture and its original ownership/provisioning
provenance are available, repeat for a V57 installation upgraded from the
reviewed historical checkpoint. An all-owner fresh database is not a
mixed-owner upgrade proof. Do not manufacture mixed ownership or role
memberships without a reviewed fixture specification. No customer DB dump is
needed. Preserve historical rows and published migration bytes/checksums.

## Required capture and reconciliation

Record stable schema-qualified object identities and exact overloads, not
ephemeral OIDs alone. Order output deterministically and identify the server,
database, schema, snapshot and observer for every artifact. Use catalog-only
reads in a read-only transaction; no application functions, nextval/setval,
user-table payloads, password hashes or pg_authid. Capture all relevant
application objects, including ones missing from the static inventory.

1. Identity and authority: session_user/current_user; server_version_num;
   pg_roles flags; pg_auth_members grantor and PostgreSQL 16 ADMIN, INHERIT
   and SET options; direct and transitive membership paths. Distinguish
   membership from actual SET/INHERIT reachability and implicit ownership.
2. Database/schema: owners and raw ACLs from pg_database/pg_namespace,
   including PUBLIC CONNECT/TEMP/CREATE/USAGE as applicable. NULL ACL means
   default behavior, not no access. Expand documented defaults explicitly.
3. Relations: pg_class owner, kind and relacl for every application table,
   partition, view and sequence; pg_attribute attacl for each live column.
   Preserve raw ACLs and expand grantor/grantee, privilege and grant option.
   Calculate runtime effective table privileges **and per-column** SELECT,
   INSERT, UPDATE and REFERENCES; table authority may make column access
   effective even when attacl is NULL. Record absent objects separately.
4. Sequences: owner, ACL, dependency on the exact identity/default column
   through pg_depend/pg_attribute/pg_attrdef, and effective USAGE/SELECT/UPDATE.
   Expand historical all-sequence grants against final names. Catalog
   observation does not invoke a sequence or prove an INSERT needs a grant.
5. Functions: pg_proc exact pg_get_function_identity_arguments identity,
   owner, kind, SECURITY DEFINER/INVOKER, proconfig/search_path and proacl.
   Reconcile every approved and denied signature, including final V48–V57
   replacements, earlier overloads, trigger helpers and dormant writers.
   Expand default PUBLIC EXECUTE and inherited paths; a visible explicit
   runtime revoke alone does not prove denial. Do not call these functions.
6. Defaults/dependencies: pg_default_acl for each relevant creator/schema,
   trigger targets and deferrability from pg_trigger, pg_constraint and
   function/view dependencies. Catalog dependencies do not fully resolve
   dynamic SQL or procedural trigger-body column use; keep those unknowns.

For each manifest object, attach observed owner, raw/default ACL source,
effective runtime access, supporting capture row and unresolved differences.
Classify a missing relation, inaccessible field or unexpected owner as a
blocking discrepancy. List the actual current owner and proposed authorized
offline executor for each future owner operation. A grant of ALL or a role
name does not prove transfer authority. Do not issue REASSIGN OWNED.

## Separate column-use proof

For every normal caller, enumerate each statement's SELECT expressions,
predicates, joins, RETURNING, INSERT/defaults, UPDATE targets, ON CONFLICT
reads/writes, locks and trigger/deferred writes. Resolve SELECT * to the
captured schema version. Keep ordinary, offline and dormant consumers
distinct; catalog ACLs show current authority, not legitimate minimum need.

Reconcile that union with the effective column capture before proposing a
grant change. In particular, users/roles/user_roles locks remain subject to
[R0C](e33l-r0c-identity-lock-contract.md); do not choose UPDATE(id) or broad
role-table UPDATE as a workaround. Each unresolved procedural/dynamic or
external consumer remains an explicit open row, not an inferred allowlist.

## Exit evidence and remaining gates

The smallest acceptable output is the immutable fresh-catalog capture plus a
named discrepancy list and a column-use worksheet for reviewed callers.
Report fresh and historical results separately, with omitted fields and
unexecuted checks explicit. Expected current role/ownership deficiencies
are evidence to review, not a reason to repair the environment in the probe.

Only a reviewed full manifest and authorized offline upgrade proof can
advance R0A. Actual direct-login positive/negative operations, pool lifecycle,
role escape and R0C race tests still need their own bounded implementation
GO. This observation contract does not close R0A/R0B/R0C/R1, modify task
status, reserve any migration number or declare E33-L GREEN.
