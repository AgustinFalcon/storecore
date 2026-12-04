# PCC-015E33LR0B — offline bootstrap local evidence, 2026-12-04

Base: `cd420f8d479566087b17b3de2000646b83a82172`. Independent second code cut;
the first migration-namespace worktree was not edited. Contract:
`../3-tasks/e33l-r0b-offline-bootstrap.md`. R0B/R0A/R0C/R1 and E33-L GREEN
remain pending. No push, PR, merge, deployment, SQL/grant change or database
migration was performed.

## Behavioral RED

Before production changes, `BootstrapRuntimeBoundaryTest` was added and run:

`mvn.cmd -B -q -Dtest=BootstrapRuntimeBoundaryTest test`

Result: 2 tests, 2 assertion failures, 0 errors/skips. A real annotation
application context with `storecore.bootstrap-admin.enabled=true` registered
the privileged component, and its type implemented ApplicationRunner. Mocked
JDBC/transaction dependencies prevented any database work; context creation
itself succeeded, so infrastructure errors did not supply RED.

## Local GREEN

`mvn.cmd -B -q '-Dtest=BootstrapRuntimeBoundaryTest,OfflineBootstrapAdminTest' test`

Exit 0: 2 runtime-boundary and 6 console/configuration tests passed without
errors or skips. This lifecycle compiled all production/test sources, including
the subsequent standalone-process test. Then:

`mvn.cmd -B -q '-Dtest=BootstrapRuntimeBoundaryTest,OfflineBootstrapAdminTest,OfflineBootstrapMainProcessTest' surefire:test`

Exit 0: 9 tests passed, 0 failures/errors/skips. The actual standalone main,
launched with piped I/O, refused missing TTY and extra arguments with exit 78
and only the fixed redacted message. Subprocesses have bounded waits, output
files owned by JUnit TempDir and forced cleanup on timeout. Console tests
prove password-buffer clearing on success and failure and no callback on EOF.
Configuration tests cover missing/blank credentials, mixed namespaces,
authority overrides and forbidden URL forms.

`bash scripts/test-bootstrap-admin-environment.sh` from backend/ under Git
Bash: 42 checks passed. The actual wrapper invokes only the dedicated entry
using a mocked Java executable; neither database nor real JVM is launched by
that harness. It proves namespace/blank/override/URL refusal, no fixture
passwords in logs or Java argv, and dedicated PropertiesLauncher main.

`sh -n` for both new scripts and `git diff --check`: PASS. Repository hygiene
passed on 3097 tracked files before adding the new files. Java was Microsoft
OpenJDK 21.0.12.1+1-LTS; Maven was `C:/maven/bin/mvn.cmd`. Known Spring logging
and Mockito dynamic-agent warnings were emitted; they were not test failures.
Elevated targeted Maven execution was used because the same environment's
sandbox had previously denied Maven worktree path resolution.

## Preserved guarantees and limits

The transaction-service body was compared with the base after newline
normalization and was unchanged. Its transaction, advisory lock, duplicate
checks, membership/audit/marker writes remain intact. The original PostgreSQL
rollback/concurrency test `IdentityTask004EvidenceTest` is unchanged. SQL,
runtime application.yml, runtime launcher/Flyway and role grants are unchanged.

Docker/PostgreSQL was unavailable (the prior local Docker probe found no
docker_engine pipe). No real bootstrap/rollback/concurrency, database privilege,
historical upgrade or full backend/Testcontainers run is claimed. Hosted Verify,
dual review, actual offline authority and production credential isolation remain
open. Spring JDBC/transaction utilities are used explicitly; no Spring app
context, HTTP listener, worker scheduler or Flyway is started offline.

The wrapper blocks global JVM/loader variables before Java starts. A direct main
cannot undo options processed by the JVM or sandbox hostile operator/classpath
configuration. TLS/query URL properties remain denied pending a reviewed
allowlist; required TLS must not be removed to deploy this cut.

Task-created Maven sessions terminated normally; subprocess tests and the shell
harness clean their temporary resources. Raw local RED/GREEN logs were removed
after extracting this evidence. No Java/background process remained. Ignored
backend/target reports remain available for inspection. No independently
verifiable agent provider/model/effort identifier was exposed, so none is
invented here. No GO or R0B closure is asserted.
