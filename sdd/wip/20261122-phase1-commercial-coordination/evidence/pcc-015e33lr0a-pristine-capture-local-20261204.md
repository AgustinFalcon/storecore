# R0A pristine raw collector — implementation and hosted observation

Initial base: `f78c422d48d4ddbc89b2d1458bf927b461f11580` (#583 stack).
Rebased base: merged `master` `1b2f391a960e3ff969531a4f70e966014026614b`.
Branch: `feature/storecore-r0a-pristine-capture`; separate worktree:
`work/storecore-r0a-pristine-capture`. The #583 worktree is untouched.
Tasks and scope: [capture-only plan](../3-tasks/e33l-r0a-pristine-capture.md).
Issue #584 and draft PR #585 track this isolated cut. Requested/exposed model
or effort identifiers are not claimed in this receipt.

## Check — local tests

`node --test backend/scripts/capture-pristine-catalog.test.mjs
.github/scripts/repository-hygiene.test.mjs` passed 17/17: six collector tests
and eleven repository-policy tests. Tests exercise libpq/environment isolation,
fail-closed version/read-only response checks, dirty checkout/invalid input,
mutation-query boundaries and exclusive receipt/checksum publication. `node
--check` passed for the collector. The same 17/17 tests, repository scanner and
`git diff --check` passed after the rebase.

## Check — hosted PostgreSQL 16 raw observation

[Run 47423066998](https://github.com/AgustinFalcon/storecore/actions/runs/47423066998)
passed its `raw-pristine-observation` job on PR head `733d5040f8b265e7feb7603972a49be0cc4f5bc0`.
Artifact `15890236319` was downloaded and inspected, then the temporary local
copy was removed. `catalog.sha256` matched the JSON bytes at
`67b2937a95d2d66f67e01572363d766a450e2d2d6dd53aa5ea259407e1f0d16a`;
the migration executable SHA was recorded. The response showed PostgreSQL
`160016`, transaction `read_only=on`, 57 successful Flyway records, 57 migration
SHA-256 values matching Git blobs, 566 relations, 388 functions and 1997
columns. Those are raw counts, not effective privilege conclusions.

The run began before PR #585 was retargeted from #583's branch to `master`.
Its GitHub synthetic merge `4117c6e2023b7208a664372659a81726cf4ea88b`
therefore still lists the old base `f78c422d` plus head `733d5040` as parents.
The next pushed head must rerun capture and Verify on the actual `master` base;
this earlier artifact cannot be the final exact-base acceptance receipt.

## Check — scope and remaining validation

The independent workflow creates an empty PostgreSQL 16 service, runs only the
published migration classifier, then collects raw metadata. It does not run
Spring, fixtures, integration tests or bootstrap. PostgreSQL service cleanup is
owned by the hosted job lifecycle. No local DB, Docker daemon/container, PG18,
server, worker or other persistent resource was started. No published migration,
domain/runtime code, role configuration or ACL was edited.

The SQL was not executed locally; hosted capture succeeded as described above.
Final exact-base hosted capture and artifact inspection are still required.
Success means raw observation only. Public/default ACL expansion, runtime
effective privileges, membership reachability, manifest differences and
column-use worksheet remain
unimplemented and unproved. Historical mixed-owner provenance remains a separate
blocker. R0A/R0B/R0C/R1 and E33-L/runtime GO remain pending; existing canonical
task statuses are unchanged. PR #585 remains draft and unmerged.
