# PCC-015E33LR0B — fixed-entry offline artifacts

This local cut combines the namespace and offline-bootstrap implementations on
base `d1814e2272176640cc9acb7afd764f6d5e2004e2`. R0B remains incomplete.

The earlier configurable PropertiesLauncher invocation did not establish a
fixed offline entry. Its architecture approval is revoked. Imported review
receipts describe historical heads only; this implementation requires two new
independent reviews and hosted Verify before any merge.

Maven builds separate plain classifier inputs, then repackages the runtime,
`migration` and `bootstrap-admin` jars with standard `JarLauncher` and fixed
manifest Start-Class entries. The runtime main stays StoreCoreApplicationKt.
Both offline wrappers check the unfolded main manifest section for exactly one
matching Main-Class and Start-Class, reject the wrong artifact, then use
`java -jar`. No configurable PropertiesLauncher is invoked by either wrapper.
Global JVM options remain forbidden before startup. Loader aliases (dotted,
lowercase underscore and uppercase) are rejected at both offline boundaries.
Migration also refuses any bootstrap credential variable, including empty
values; bootstrap already refuses runtime and migration namespaces.

The real packaged smoke is database-free and benign: it checks manifests,
runner class entries, ordinary argument refusals and wrong-artifact refusals.
It supplies no alternate main or custom classloader. It runs independently of
the compatibility-marker transition gate. Shell mock tests additionally cover
folded headers, missing/invalid/duplicate manifest entries and environment
refusals. Repeated package must preserve all three manifest contracts.
The environment harnesses retain platform `sh` for ordinary cases and use bash
only for dotted aliases, which Ubuntu dash removes before wrapper execution.
The [Linux harness follow-up evidence](../evidence/pcc-015e33l-r0b-ci-shell-20261204.md)
records the CI failure, native Ubuntu RED/GREEN and pending fresh review gate.

All artifacts still share application classes and dependencies. Packaging
fixes launch selection, not isolation from an operator controlling Java or the
artifact itself. No runtime Flyway, SQL, grant, role, compatibility marker or
bootstrap transaction semantics change. Full PostgreSQL bootstrap rollback,
duplicate/concurrency, actual offline authority, runtime confinement, R0A/R0C/R1
and E33-L GREEN remain separate pending gates. No deployment is authorized.
