# R0A pristine raw collector — local implementation receipt

Base: `f78c422d48d4ddbc89b2d1458bf927b461f11580` (documentary #583 stack).
Branch: `feat/storecore-r0a-pristine-capture`; separate worktree:
`work/storecore-r0a-pristine-capture`. The #583 worktree is untouched.
Tasks and scope: [capture-only plan](../3-tasks/e33l-r0a-pristine-capture.md).
The coordinator relayed explicit user authorization for development; push/merge
wait for #583 integration and independent review. Requested/exposed model or
effort identifiers are not claimed in this receipt.

## Check — local tests

`node --test backend/scripts/capture-pristine-catalog.test.mjs
.github/scripts/repository-hygiene.test.mjs` passed 17/17: six collector tests
and eleven repository-policy tests. Tests exercise libpq/environment isolation,
fail-closed version/read-only response checks, dirty checkout/invalid input,
mutation-query boundaries and exclusive receipt/checksum publication. `node
--check` passed for the collector. No SQL execution or hosted success is claimed.

## Check — scope and remaining validation

The independent workflow creates an empty PostgreSQL 16 service, runs only the
published migration classifier, then collects raw metadata. It does not run
Spring, fixtures, integration tests or bootstrap. PostgreSQL service cleanup is
owned by the hosted job lifecycle. No local DB, Docker daemon/container, PG18,
server, worker or other persistent resource was started. No published migration,
domain/runtime code, role configuration or ACL was edited.

The SQL has not been parsed/executed against PostgreSQL 16 locally; hosted
capture and artifact inspection are required before acceptance. Success means
raw observation only. Public/default ACL expansion, runtime effective privileges,
membership reachability, manifest differences and column-use worksheet remain
unimplemented and unproved. Historical mixed-owner provenance remains a separate
blocker. R0A/R0B/R0C/R1 and E33-L/runtime GO remain pending; existing canonical
task statuses are unchanged. No push, PR or merge is performed by this subtask.
