# PCC-015E33LR0C — identity membership lock contract

Status: **proposed SDD-only prerequisite; implementation and cutover remain
NO-GO**. Baseline: PR #576 head
`83975ac2a57ac9bbd43367f2985539a188a12377`. This contract adds no function,
SQL, migration reservation, grant, application change or executed test proof.
It refines [the effective-role precondition](e33l-effective-role-precondition.md)
and complements [the R0A manifest](e33l-r0a-acl-manifest.md). Historical
migrations retain their published bytes. Any implementation needs its own
bounded GO and the reviewed migration allocation/amendment.

## Existing paths and invariants

Source references below are relative to `backend/src/main/` at the baseline.

- `kotlin/com/storecore/identity/infrastructure/persistence/JdbcIdentityService.kt:94–111`
  acquires the subject mutation scope, rechecks credential version and active
  state, then loads current roles before issuing a session. Its
  `loadRolesForIssuance` at lines 335–340 uses `FOR SHARE OF u,ur,r`.
- `kotlin/com/storecore/identity/infrastructure/persistence/IdentityMutationLocks.kt:29–39`
  requires an active transaction, sorts all subject roots by realm/id, takes
  their two-int transaction advisory locks, then locks subject rows
  `FOR UPDATE`. `revalidateActor` at lines 57–68 reads active state and locks
  current memberships/role definitions `FOR SHARE OF ur,r`, translates them
  through `InternalRole.fromWire`, and compares them with the actor's roles.
- `kotlin/com/storecore/identity/infrastructure/persistence/JdbcRecoveryRepository.kt:17–24,54–65,113–120`
  acquires the subject scope for recovery issue/completion before evaluating
  eligibility; the shared snapshot reader locks memberships and definitions
  `FOR SHARE OF ur,r`. Completion subsequently consumes the token, changes
  credentials/version, supersedes siblings, locks/revokes sessions and audits
  in the same transaction.
- Recovery inspection at `JdbcRecoveryRepository.kt:45–50` reaches that
  snapshot without acquiring a mutation root. The application
  `kotlin/com/storecore/identity/application/RecoveryUseCases.kt:69–77` does
  not wrap inspection in `RecoveryTransactions`; its current row locks are
  statement-local. Inspection is advisory and authorizes no reset. Completion
  must independently revalidate under its existing transaction/root.

Preserve existing transaction boundaries and the order: all ordered subject
advisory roots, subject row locks, existing caller-specific session/token
locks and membership checks, effects, commit. Preserve each caller's current
relative ordering; the helper below must not acquire another subject root,
open a transaction, commit, or move checks outside the transaction. Session
issuance's later role read remains protected by the locks acquired earlier.
The existing `users` lock remains in place even if its redundant issuance
`FOR SHARE` is later removed under a separately proved refactor.

`resources/db/migration/V1__core_single_tenant_schema.sql:58–61` defines roles
and membership keys/foreign keys. Membership DELETE does not acquire the
identity advisory root. The membership/role triggers in
`resources/db/migration/V35__notification_email_projection.sql:201–222`
invalidate notification consent; they do not implement that root protocol.
Therefore a plain membership SELECT after taking the user root is insufficient
against an administrative membership deletion or role-definition change.

PostgreSQL requires UPDATE privilege on at least one column of each table
selected for row locking, including `FOR SHARE` and `FOR KEY SHARE`.
`FOR SHARE` blocks updates/deletes until transaction end; `FOR KEY SHARE`
also needs UPDATE authority and permits some non-key updates. Neither
SELECT-only grants nor weaker locking resolves this prerequisite. References:
[PostgreSQL 16 SELECT](https://www.postgresql.org/docs/16/sql-select.html)
and [explicit locking](https://www.postgresql.org/docs/16/explicit-locking.html).

## Bounded definer alternative for review

The selected alternative for a future bounded implementation is one
read-and-lock function, tentatively named
`public.identity_locked_role_codes(BIGINT)`, plus a small JDBC reader adapter.
This is a contract proposal, not authorization to create it.

1. Input is exactly one positive internal user ID. NULL/nonpositive IDs fail
   closed without returning authority. There are no relation, schema, role,
   predicate, SQL, realm or write-command arguments.
2. Output consists only of that subject's current membership role codes.
   It reads `public.user_roles AS ur` joined to `public.roles AS r` by their
   existing keys, restricted by the input user ID, retaining
   `FOR SHARE OF ur,r`. It must not filter away unknown wire codes or invent
   eligibility. The JDBC boundary alone applies `InternalRole.fromWire`;
   callers continue to use the closed type, known-role eligibility and the
   existing actor-role equality rule.
3. The function is `SECURITY DEFINER`, with exact fixed
   `search_path = pg_catalog, pg_temp`. All application relation/function
   references are schema-qualified; built-ins are qualified `pg_catalog`
   when called. No caller-controlled search path, dynamic SQL or untrusted
   schema resolution is permitted. Use ordinary volatile execution; do not
   mark a row-locking function STABLE/IMMUTABLE or PARALLEL SAFE.
4. The body performs only the bounded read and row locks. It does not mutate
   authority, issue credentials/sessions, assign roles, bypass eligibility,
   change settings, acquire a new subject root or return secrets. Locks belong
   to the caller's transaction. Direct invocation can read/lock membership;
   it cannot confer a USER principal or authorize an application effect.
5. Its owner is a reviewed dedicated NOLOGIN execution principal with only
   named SELECT columns and the minimum per-table column UPDATE privileges
   required by PostgreSQL to lock the membership/definition rows. R0A must
   freeze the exact owner and columns before implementation. None of those
   UPDATE privileges passes to runtime; runtime is neither owner nor a member
   of this principal and cannot SET ROLE to it, replace the function, create
   objects in a trusted schema or alter its owner. A migrator name or broad
   table grants do not establish historical ownership authority.
6. Create/own/revoke/grant changes must be atomic in the approved forward
   migration. Revoke default PUBLIC EXECUTE, grant only this exact signature
   to the reviewed direct LOGIN `storecore_runtime`, and verify effective
   inherited/PUBLIC privileges as well as direct ACLs. No broad default
   privileges, all-functions grant, grant option or privileged membership.

The shared JDBC adapter replaces only the three identity membership locking
queries listed above, retaining their caller-owned checks and transaction
order. A separate unlocked role-reader path can remain for ordinary
authentication/verification; this helper is not a substitute for session,
active-state, credential-version, realm, ownership or CSRF validation.
See PostgreSQL's [safe definer-function guidance](https://www.postgresql.org/docs/16/sql-createfunction.html).

An alternative without a definer would require a complete, enforced writer
protocol covering membership removal/reassignment, role-code changes and all
administrative/offline callers before removing the existing locks. Merely
adding advisory locks to readers or promising that writers cooperate does
not meet this contract. No such alternative is approved here.

## Real-login RED/GREEN evidence matrix

Tests must authenticate using actual direct runtime LOGIN credentials with
`session_user = current_user = storecore_runtime`, non-owner status and no
privileged memberships. Administrative fixture/migration connections remain
separate. Do not use a pooled owner connection plus SET ROLE as runtime proof.
Use two independent connections, explicit transaction latches and
worker-specific `pg_blocking_pids` evidence; global advisory-wait counts or
timing sleeps alone cannot prove the intended serialization.

- **ACL RED:** baseline issuance, actor revalidation and USER recovery
  issue/inspect/complete hit the existing row-lock permission failure when
  runtime has legitimate reads but no roles/membership UPDATE. GREEN must
  exercise these paths with the bounded helper and the same negative grants.
- **Membership revocation wins:** verify a candidate, hold an uncommitted
  membership deletion on administration, start issuance, prove the runtime
  worker blocks, commit deletion and require rejection with zero new session
  or CSRF rows. Cover deletion of the final known role and replacement of
  memberships; removal of one role while another known role remains follows
  the existing eligibility rule, not an invented total-revocation rule.
- **Issuance wins:** pause after the locked membership read, start deletion,
  prove the administrative writer blocks until issuance commits or rolls
  back. A committed session may precede the later revocation in this valid
  order; after revocation commits the next authentication must reject an
  account with no known roles. Do not claim automatic physical deletion of
  historical sessions or CSRF evidence.
- **Definition changes:** exercise role-code updates in both lock orders,
  membership reassignment and multiple memberships. The caller sees the
  post-wait current state or fails closed; it never emits stale role authority.
  Retain closed-type/translator tests for unknown codes even where existing
  database constraints reject unknown-code fixtures.
- **Deactivation/version wins:** hold subject deactivation or credential
  version mutation before issuance obtains its root, require the worker to
  wait and then reject with zero issuance effects. Reverse the ordering and
  prove the writer waits. Preserve the two-int advisory namespace and ordered
  multi-subject locking without a new lock cycle.
- **Actor mutation:** race role removal/definition change against locked
  actor revalidation in both orders. A changed role set must fail the
  existing equality check before protected effects or CSRF rotation. Verify
  revoked/expired session checks continue to reject independently.
- **Recovery:** repeat both membership lock orders for USER token issue and
  completion. Revocation winning prevents newly authorized token/reset
  effects; check credential/version, token state, sibling state, sessions,
  CSRF and audit changes atomically. Completion winning may commit before
  revocation and must block the writer until commit. Inspection after
  revocation reports ineligibility without writes; READY inspection before
  revocation cannot authorize a later completion. Preserve expiry recheck
  after hashing/waiting and CUSTOMER/USER separation.
- **Lock lifetime:** prove helper locks remain held through caller commit
  and rollback, not just function return; prove inspection still creates no
  long-lived mutation transaction. Audit failure must roll back reset and
  issuance-related effects as applicable to the existing paths.
- **Negative authority:** runtime cannot INSERT/UPDATE/DELETE role
  definitions or memberships, assign ADMIN directly, update identity keys,
  SET ROLE to the helper owner/migrator, alter/replace the helper or its owner,
  or acquire broader privileges via PUBLIC/inheritance. An ungranted login
  cannot EXECUTE it. Temporary objects and caller search-path shadowing do
  not change the helper's targets. Invalid IDs reveal no authority or writes.
- **Compatibility:** real-login USER and CUSTOMER login, unified challenge
  selection/rollback, actor mutation and recovery routes retain their existing
  success/fail-closed behavior. Preserve live-session/CSRF generation, realm,
  ownership, rate/attempt budgets and transaction rollback semantics.

No RED or GREEN result is asserted by this document. Before cutover, retain
both the reproducible baseline RED and exact-head GREEN logs, direct-login
identity/ACL assertions and the reviewed owner/function allocation.

## Future implementation/test targets and separate dependencies

Future bounded code targets are the three persistence classes above and a
small JDBC membership reader; the domain stays framework/SQL independent.
Future SQL belongs to a newly allocated forward migration, not V1/V2/V17
edits. The allocation in the parent R0 plan remains subject to its existing
amendment gate.

Test foundations under `backend/src/test/kotlin/com/storecore/identity/`:
`CredentialCoherenceIntegrationTest.kt:61–76,195–199` (root races),
`RecoveryHttpIntegrationTest.kt:195–216,241–278,354–369` (worker/blocker checks
and eligibility), `IdentityHttpIntegrationTest.kt:205–240,442–462` (role
revocation/challenge rollback) and `InternalRoleTest.kt:77–100` (closed-type
reader fixture). Add real-login PostgreSQL helper/ACL/race tests; existing
owner-backed integration tests alone are insufficient. Run relevant existing
identity/recovery regressions and the R0 route suite after the bounded change.

Commerce retains separate R0A lock/ACL obligations:
`kotlin/com/storecore/commerce/infrastructure/JdbcStockAdjustmentService.kt:77`
and `JdbcReturnDispositionService.kt:155–160` use `FOR SHARE OF u,ur,r`.
Do not grant roles/membership UPDATE to rescue these paths. Any future reuse
of the membership helper must separately preserve their user active-state
locks, authorization and transaction order with real-login tests. R0A also
owns other ordinary datasource row-lock dependencies; this identity contract
does not declare the full application manifest complete.

Existing notification/capability definers have their own owner/ACL contracts
(`V17:46–59`, `V34:6–13`, `V35:230–233`); they do not justify runtime UPDATE
authority or automatic reuse of this helper. Offline initial-admin bootstrap
is an R0B operation and cannot justify normal-runtime membership writes.

R0C remains pending until the bounded implementation is separately approved,
the ACL/owner manifest is reviewed, the races and negative grants pass under
real LOGIN, and exact-head evidence is recorded. R0/R1 cutover, E33-L writer
implementation and all activation gates remain unchanged and open.
