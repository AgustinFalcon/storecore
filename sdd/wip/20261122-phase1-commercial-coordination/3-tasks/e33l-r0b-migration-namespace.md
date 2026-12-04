# PCC-015E33LR0B — first bounded migration namespace cut

Scope: separate the existing offline migration command from runtime credentials.
R0B as a whole remains pending. This cut does not authorize runtime cutover,
provisioning, migration execution, deployment or E33-L GREEN.

The shell wrapper and direct `CatalogSchemaMigrationRunner` require all three
`STORECORE_MIGRATION_DB_URL`, `STORECORE_MIGRATION_DB_USERNAME` and
`STORECORE_MIGRATION_DB_PASSWORD` values. Missing or blank values fail before
connection. Any ambient `STORECORE_DB_*` or `STORECORE_BOOTSTRAP_DB_*` variable,
including an empty one, is rejected. Neither path falls back to runtime credentials.

The offline URL accepts only a plain PostgreSQL JDBC host/optional-port/database
form. Userinfo, query parameters, fragments and alternate URL forms are denied.
TLS and other connection properties require a separately reviewed allowlist
before production use; callers must not silently remove required TLS settings.
The first cut supplies no production deployment procedure.

Both boundaries reject Spring datasource/Flyway/config/application-JSON,
Flyway, loader and global JVM-option environment overrides. The wrapper accepts
exactly one artifact argument; the direct runner accepts none. Errors name the
violated contract without echoing values. The existing standalone Flyway path
is retained: no Spring context, HTTP listener or scheduled worker is started.
The supported wrapper rejects JVM/loader environment before launching Java.
A direct Java invocation cannot undo JVM options processed before `main`, and
is not a sandbox against hostile executable, classpath or process configuration.

Acceptance evidence must include behavioral RED before implementation, GREEN
for missing/partial/mixed credentials and configuration overrides, a successful
wrapper invocation of the dedicated runner, and no secret values in refusals.
No test may connect to a real database merely to validate environment refusal.

The compatibility marker remains 3, distinct from Flyway version 57. No SQL,
grant, runtime datasource, runtime Flyway or bootstrap change belongs here.
Actual offline owner authority, credential inequality, runtime secret isolation,
pool confinement, historical upgrade and R0A/R0C/R1 remain separate gates.
The existing media-interlock CI fixture deliberately reuses its disposable owner
credential in an isolated subshell, with the runtime namespace unset. Passwords
are exported by shell builtins rather than passed as external-command arguments.
That fixture verifies compatibility admission, not production role separation.

The combined [fixed-entry packaging correction](e33l-r0b-offline-packaged.md)
replaces the earlier configurable launcher with a dedicated executable jar.
The initial namespace-only approval is historical and does not approve this
correction; two new independent reviews and hosted Verify remain required.
