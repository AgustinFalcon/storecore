# PCC-015E33LR0B — local first-cut evidence, 2026-12-03

Base: `cd420f8d479566087b17b3de2000646b83a82172`. Scope:
`../3-tasks/e33l-r0b-migration-namespace.md`. Local implementation only; R0B,
R0A/R0C/R1 and E33-L GREEN remain pending. No push, PR, merge, deployment,
role/grant change or database migration was performed.

## Behavioral RED

Tests were added before production edits. Initial sandbox Maven execution
failed resolving the worktree path (`Acceso denegado`); this was infrastructure,
not behavioral RED. The same targeted Maven command outside that sandbox ran:

`mvn.cmd -B -q -Dtest=CatalogSchemaMigrationEnvironmentTest test`

Result: 5 tests, 5 assertion failures, 0 errors, 0 skips. The child loaded the
actual runner and rejected `STORECORE_DB_URL` instead of enforcing the new
offline contract. No ClassNotFound failure or database connection supplied RED.
The process tests cover partial credentials, mixed runtime environment,
configuration overrides and invalid/credential-bearing URLs. Each child has
a bounded wait, redirected temporary output and forced cleanup on timeout.

An independent Git Bash wrapper invocation supplied only the complete offline
namespace and mock unzip/Java executables. Before implementation it exited 78
with `STORECORE_DB_URL must be a PostgreSQL JDBC URL`, rather than invoking the
dedicated runner. A later whitespace-only credential case also produced RED
(harness exit 1) before correcting shell blank validation.

## Local GREEN and static checks

`mvn.cmd -B -q '-Dtest=CatalogSchemaMigrationEnvironmentTest,CatalogSchemaInterlockTest' test`

Exit 0. Environment subprocess tests: 5 passed, 0 errors/skips. Existing and
extended wrapper JUnit tests: 10 skipped by their Windows guard; this is not
Linux JUnit coverage. Runtime Java was Microsoft OpenJDK 21.0.12.1+1-LTS;
Maven was `C:/maven/bin/mvn.cmd`.

`bash scripts/test-catalog-migration-environment.sh` from `backend/`, using
Git Bash: 36 checks passed. This reproducible harness runs the actual wrapper
with mock unzip/Java, without database connections. It proves dedicated entry
invocation, missing/blank and mixed namespaces, empty/nonempty authority
overrides, denied URL userinfo/query/fragment and refusal logs without fixtures'
passwords. POSIX sh/bash syntax checks and `git diff --check` passed.

`node .github/scripts/repository-hygiene.mjs`: PASS (3097 tracked files at the
pre-commit check). No runtime launcher, application.yml, bootstrap or SQL file
was changed. CI media-interlock fixture uses its existing disposable owner
credential via shell builtin export in a subshell; this is not production
credential separation or upgrade-authority evidence.

## Limits and resource cleanup

Docker API pipe `docker_engine` was absent, and Docker config read was denied.
No full backend/Testcontainers run, real PostgreSQL upgrade, production ACL,
pool confinement or hosted Verify is claimed. WSL enumeration also returned
E_ACCESSDENIED; Git Bash supplied only the stated shell coverage.

The supported wrapper blocks JVM/loader options before Java startup; direct
Java `main` cannot undo options already processed by the JVM. Offline URLs
with TLS/query settings are deliberately rejected pending a reviewed allowlist;
this cut must not be deployed by removing required TLS.

Task-created Maven/Java sessions terminated normally. Child processes are
bounded and cleaned by tests. Temporary manual fixture files and raw local
RED/GREEN logs were removed after extracting this sanitized evidence. The
shell harness cleans its own mock fixture on exit. No background process was
left running. Build reports remain in ignored `backend/target` for inspection.

No independent review, hosted CI, GO or production cutover is asserted here.
The agent runtime did not expose a verifiable provider/model/effort identifier;
none is invented in this evidence.
