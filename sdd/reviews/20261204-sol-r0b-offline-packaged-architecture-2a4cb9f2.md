VERDICT: APPROVED

# R0B fixed-entry offline artifacts — independent architecture review

- Repository/worktree: `C:/Users/agustin/Documents/Codex/2026-10-01/bien/work/storecore-r0b-offline-packaged`.
- Exact base: `d1814e2272176640cc9acb7afd764f6d5e2004e2`.
- Exact implementation head: `2a4cb9f2041161c9bd546bfbbfd0f236ff02051b`.
- Independent reviewer lane: architecture/bugs, separate from the implementer and security reviewer. The coordinating request identified the Sol review lane; independently verifiable runtime provider/model/effort identity was not exposed and is not asserted.
- This approval applies only to the reviewed base/head and bounded packaging change. It is not a GitHub approval click, hosted CI result or authorization to deploy.

## Scope and findings

Read applicable AGENTS.md, domain/security/dual-review rules, review skill, `sdd/STATUS.md`, `sdd/PROJECT.md`, `sdd/PATTERNS.md`, active R0B contracts and the complete base/head diff across 27 files. No PR title/body was supplied for this local cut; its purpose and limits were reviewed through the task and SDD instead.

No actionable P0–P3 findings. Maven builds independent classifier inputs and fixed JarLauncher entries while preserving the runtime main. Both wrappers validate the unfolded manifest and reject the wrong artifact before Java. Namespace refusals and plain JDBC URL restrictions agree with their Kotlin boundaries. Initial-admin bootstrap is no longer a component or ApplicationRunner; its transaction body remains unchanged and its offline composition root requires console input before JDBC. No SQL, grants, runtime Flyway or compatibility-marker changes were introduced. CI adds database-free packaging coverage independent of marker transitions. Reviewed shell constructs are compatible with the Linux CI path; local Git Bash is not Linux CI evidence.

## Independent local validation

Commands run from `backend/` using `C:/Program Files/Git/bin/sh.exe`:

- `sh scripts/test-catalog-migration-environment.sh`: exit 0, **51 checks passed**.
- `sh scripts/test-bootstrap-admin-environment.sh`: exit 0, **51 checks passed**.
- `sh scripts/test-offline-packaged-artifacts.sh target/storecore-backend-0.1.0-SNAPSHOT.jar target/storecore-backend-0.1.0-SNAPSHOT-migration.jar target/storecore-backend-0.1.0-SNAPSHOT-bootstrap-admin.jar`: exit 0, **11 checks passed** against the existing real packaged jars. Checks cover manifests, runner classes, ordinary argument refusals and wrong-artifact refusals without a database.
- `sh -n scripts/bootstrap-admin.sh scripts/migrate-catalog-schema.sh scripts/offline-artifact-contract.sh scripts/test-bootstrap-admin-environment.sh scripts/test-catalog-migration-environment.sh scripts/test-offline-packaged-artifacts.sh`: exit 0.
- `git diff --check d1814e2 2a4cb9f`: exit 0, no output.
- `git rev-parse HEAD`: exact head above. `git status --short`: clean before creating this receipt.

Own attempted `mvn.cmd -B -q '-Dtest=CatalogSchemaMigrationEnvironmentTest,CatalogSchemaInterlockTest,OfflineBootstrapAdminTest,OfflineBootstrapMainProcessTest,BootstrapRuntimeBoundaryTest' surefire:test` failed before tests with `Acceso denegado` / error computing the worktree real path. This is an infrastructure limitation, not a test failure or pass.

Separately inspected the implementer's existing Surefire XML reports: migration environment 5 passed, bootstrap unit 6 passed, bootstrap process 1 passed, runtime boundary 2 passed; interlock 10 skipped under Windows; zero failures/errors. Those **14 passes and 10 skips are existing reports, not independently rerun Maven evidence**. This reviewer did not rebuild the jars or repeat the Maven lifecycle.

## Limits and remaining gates

No full backend/Testcontainers, PostgreSQL bootstrap/rollback/duplicate/concurrency, real offline authority, production TLS, runtime credential/pool confinement or hosted Verify was executed by this reviewer. No hosted run ID/status is asserted. R0B/R0A/R0C/R1 and E33-L GREEN remain open; this approval does not close them. Shared application classes/dependencies remain in the jars, as documented; fixed launch selection does not establish class or privilege isolation.

Only benign database-free smoke/refusal checks were performed. No alternate-main configuration or bypass reproduction, migration, secret use, deployment, commit, push or PR publication was performed. Harnesses clean their temporary fixtures; no background service was started. The result was shared with the independent security reviewer. This receipt is the only file created by this review task.
