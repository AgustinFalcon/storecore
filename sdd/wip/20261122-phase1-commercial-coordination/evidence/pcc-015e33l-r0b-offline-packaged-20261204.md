# PCC-015E33LR0B — local fixed-entry packaging evidence

Base: `d1814e2272176640cc9acb7afd764f6d5e2004e2`.
Integrated local commits: migration namespace `73b72160`, historical receipts
`fd08c501`, offline bootstrap `aac95446`. The bootstrap cherry-pick had only
the expected README/plan conflicts; both contracts and SDD links were retained.
The correction is specified in `../3-tasks/e33l-r0b-offline-packaged.md`.

## Review status and scope

The earlier architecture APPROVED was revoked for a missed P1 in configurable
launch selection. Imported receipts refer only to their historical heads and
do not approve the combined implementation. The previous architecture reviewer
now implements this correction and cannot provide an independent review of it.
Two new independent reviews approved the implementation head `2a4cb9f2`
without P0-P3 findings; see the architecture and security receipts in
`sdd/reviews/20261204-sol-r0b-offline-packaged-*.md`. Hosted Verify on the
final documentation head remains required.

No SQL, grant, role, runtime Flyway/launcher or catalog compatibility version
was changed. No alternate-main reproduction, real credential, PostgreSQL
connection, migration or deployment was performed during local validation.

## Behavioral RED

Before changing either production wrapper, both shell harnesses were updated
to expect exactly `-jar` plus the artifact path and to supply/check manifests.
Running each harness from `backend/` exited 1 against the old invocation.
This is wrapper-invocation RED, not a packaged-launcher or database proof.
The inherited migration/bootstrap implementations have their separate original
RED/GREEN histories; this correction does not reattribute those results.

## Local GREEN

From `backend/`, Git Bash:

- `bash scripts/test-catalog-migration-environment.sh`: 51 checks passed.
- `bash scripts/test-bootstrap-admin-environment.sh`: 51 checks passed.

These use mock Java/unzip and cover invocation, folded/invalid/duplicate main
manifest headers, namespaces (including reciprocal bootstrap refusal), loader
aliases, empty/nonempty overrides, URL refusal and no fixture secrets in output.

`mvn.cmd -B -q '-Dtest=CatalogSchemaMigrationEnvironmentTest,CatalogSchemaInterlockTest,OfflineBootstrapAdminTest,OfflineBootstrapMainProcessTest,BootstrapRuntimeBoundaryTest' test`

Exit 0: 14 tests passed (5 migration environment, 6 bootstrap unit, 1 bootstrap
process, 2 runtime boundary); 10 interlock tests skipped by the Windows guard.
The first sandbox attempt could not resolve the worktree path; it supplied no
behavioral result. The authorized rerun generated the reported Surefire files.

POSIX shell syntax checks and `git diff --check` passed. Repository hygiene
passed again after staging, including all new files (3121 tracked files).

## Packaging validation

`mvn.cmd -B -q '-Dmaven.test.skip=true' package`: exit 0. All three real
Boot jars were generated with the expected fixed manifests.

`bash scripts/test-offline-packaged-artifacts.sh target/storecore-backend-0.1.0-SNAPSHOT.jar target/storecore-backend-0.1.0-SNAPSHOT-migration.jar target/storecore-backend-0.1.0-SNAPSHOT-bootstrap-admin.jar`

11 checks passed: 3 manifests, 2 packaged runner class entries, 2 real-main
argument refusals, and 4 wrong-artifact wrapper refusals. No database is used.

The exact four packaging executions were then repeated without recompiling:
`mvn.cmd -B -q jar:jar@migration-jar jar:jar@bootstrap-admin-jar spring-boot:repackage@migration-repackage spring-boot:repackage@bootstrap-admin-repackage`.
Exit 0, then the same real packaged smoke again passed 11/11. This checks
regeneration of both offline classifiers; a second full lifecycle package was
not run locally.

An initial PowerShell invocation without quoting `-Dmaven.test.skip=true`
failed argument parsing before build execution; it was corrected, not counted
as a packaging or behavioral failure.

## Limits

No full backend/Testcontainers, real bootstrap transaction/rollback/duplicate/
concurrency, real offline owner authority, production TLS, runtime secret/pool
confinement or hosted CI is claimed. R0B/R0A/R0C/R1 and E33-L GREEN remain open.
Real packaged smoke is deliberately database-free and uses only ordinary
argument refusals and harmless ambient fixture properties. Shared application
classes/dependencies remain in all three jars; packaging is not class isolation.

Runtime model/provider/effort identity is not independently exposed or attested.

## Cleanup

Task Maven/Java executions terminated. No task Java process remained after the
last packaged smoke. Harnesses removed their own temporary files/directories;
no manual launch fixture or raw log file was left. Ignored backend/target jars
and Surefire reports remain for inspection. No task background service started.
