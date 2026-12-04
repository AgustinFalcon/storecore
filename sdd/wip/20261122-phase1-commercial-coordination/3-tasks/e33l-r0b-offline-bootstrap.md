# PCC-015E33LR0B — bounded offline initial-admin bootstrap

Independent code cut based on `cd420f8d479566087b17b3de2000646b83a82172`.
R0B as a whole remains pending. No runtime cutover, SQL/grant change, credential
provisioning, migration execution or deployment is authorized by this artifact.

The existing initial-admin transaction service is explicitly constructed only
by a standalone offline entry point. It is neither a Spring component nor an
ApplicationRunner. The former `storecore.bootstrap-admin.enabled` property has
no effect on normal component scanning and cannot start privileged bootstrap.
The offline entry point creates no Spring application context, HTTP listener,
scheduled worker or Flyway instance. Spring JDBC/transaction utilities remain
implementation dependencies of the existing transaction service.

The supported shell wrapper and direct entry require a complete, nonblank
`STORECORE_BOOTSTRAP_DB_URL`, `STORECORE_BOOTSTRAP_DB_USERNAME` and
`STORECORE_BOOTSTRAP_DB_PASSWORD`. They reject runtime `STORECORE_DB_*` and
migration `STORECORE_MIGRATION_DB_*`, including empty values, with no fallback.
Spring datasource/Flyway/config/JSON, Flyway, loader and global JVM-option
environment overrides are forbidden. URL syntax is a plain PostgreSQL JDBC
host/optional-port/database form, without userinfo/query/fragment. TLS and
other query properties need a separately reviewed allowlist before deployment;
required TLS must never be silently removed to adapt a URL.

No email or admin password is accepted through arguments or environment.
Interactive console is required before opening a connection. Password input
uses a mutable char buffer cleared on success or failure. The existing atomic
transaction, advisory transaction lock, empty-users precondition, one-time
marker refusal, ADMIN membership and audit/marker writes remain intact.

Acceptance includes behavioral RED/GREEN for removal from component scanning,
console input/EOF and password cleanup, environment/argument refusal and
wrapper invocation without credentials in argv/logs. Real PostgreSQL rollback,
duplicate and concurrent-bootstrap proofs remain mandatory before cutover;
preserve their existing integration tests, but do not claim them run without
Docker/PostgreSQL. Source namespace separation alone does not prove the actual
offline principal's authority or isolation from the runtime process.

The supported wrapper checks JVM/loader variables before Java starts. Direct
`main` cannot undo JVM options already processed or sandbox hostile classpath,
executable or operator configuration. R0A ownership, runtime Flyway/launcher,
R0C identity locks, R1 and hosted review/Verify remain separate pending gates.
