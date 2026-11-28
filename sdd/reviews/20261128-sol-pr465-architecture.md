VERDICT: APPROVED

# PR #465 — architecture / concurrency / SDD fidelity

## Evidence identity

- Provider: xAI
- Model: grok-4.7-medium-fast
- Effort: medium
- Authorized substitute after gpt-5.6-sol-medium quota was exhausted. This review replaces that lane. It is not a GitHub approval and it does not close TASK-003.
- PR: https://github.com/AgustinFalcon/storecore/pull/465
- Branch: `cursor/media-task003-residual-c5a6`
- Head: `8722496a58a797e564b402fdcd3708a5c9de7edb` (`git rev-parse HEAD` in `C:\Users\agustin\Desktop\worktree-media-task003`)
- Reviewed range: `697a00aec2eaf58286112f4aa7c1c071291589ad...8722496a58a797e564b402fdcd3708a5c9de7edb`
- `origin/master` at review time: `4e91ab8ea2b3b6d3a7c03bdb3c2a33aa234b207f`. Merge-base with HEAD remains `697a00aec2eaf58286112f4aa7c1c071291589ad`. Commits on master after that base were not reviewed.
- Commits inside the range: `e939be05` (recovery implementation), `a3b29c73` and `8722496a` (merges). The reviewed patch is the three-dot diff, 11 files, +694/−11.
- `git diff --check` on that range: clean, exit 0.
- Worktree for the focused tests: detached `C:\Users\agustin\Desktop\worktree-pr465-arch-review` at the same head, removed after the run. The implementation worktree was not used as the Maven reactor.

## PR intent and SDD why

PR title: `feat(media): recover crashed upload claimants and prove TASK-003 crash replay`.

The residual is the technical recovery of an upload claimant that dies between `putIfAbsent` and Tx-B, plus the PostgreSQL crash-replay corpus and the cross actor/draft/product matrix. V27–V30, registration/replay, leases, composition CAS, attach/delete/GC locks, draft expiry, and atomic create stay as already merged. The PR does not add a migration, HTTP API, production scheduler, provider, or secret, and it does not change `003B-4C` or `media-broker`.

SDD contract read before the diff:

- `AGENTS.md`: single-tenant core, closed states, external I/O only behind an explicit contract, no live provider in this cut.
- `.cursor/rules/pr-dual-sol-review.mdc`: exact-head review, validations before the verdict, TASK-003 not archived by this file.
- `sdd/STATUS.md` top entry: recovery is in implementation; TASK-003 stays open until exact-head CI and both reviews.
- `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/meta.md`: same open-task statement; the residual is “en validación”.
- `2-technical/spec.md`: Persistencia (no published migration rewritten; no remote I/O inside a PostgreSQL transaction), Upload y consistencia externa (Tx-A, lease, `putIfAbsent`, `head`, Tx-B, fencing), draft expiry/GC (`clock_timestamp()`, asset `SKIP LOCKED`, cleanup never takes a draft after an asset), the new recovery subcorte (expired `CLAIMED` lease, asset `AWAITING_BYTES`, open unexpired draft, draft `SKIP LOCKED` then asset then upload, recheck, fence, `head` outside the transaction), and atomic catalog create (ledger → draft → product → variants → assets → upload → delete).
- `3-tasks/plan.md`: TASK-003 remains unchecked, with recovery, crash-replay, and the scope matrix “en validación”.
- `3-tasks/tasks.json`: TASK-003 `status` is `in_progress`. AC-1 crash replay without a duplicate object or row; AC-2 cross actor/draft/product denial; gate is PostgreSQL concurrency.
- Newest `4-implementation/progress.md` entry records local 10/10 and 4/4 and leaves CI and both reviews pending. That commit does not claim the task is done.

## Hosted Verify and focused validations

Hosted Verify run `46185908581` (`gh run view --json conclusion,headSha`): `conclusion=success`, `status=completed`, `headSha=8722496a58a797e564b402fdcd3708a5c9de7edb`. Jobs, all `success`:

| Job | Database id |
| --- | --- |
| repository-hygiene | 141105630328 |
| backend | 141105700960 |
| productive-routes-real-e2e | 141105700977 |
| unified-access-real-e2e | 141105701015 |
| frontend | 141105701058 |
| media-broker-pid1 | 141105701071 |
| media-broker | 141105701078 |

Independent focused run, PostgreSQL 16.14 (`postgres:16-alpine`, Testcontainers), Maven exit 0:

```text
mvn -B -q "-Dtest=MediaUploadRecoveryPostgresTest,MediaCommandScopePostgresTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

Surefire:

- `MediaUploadRecoveryPostgresTest`: tests run 10, failures 0, errors 0, skipped 0, 30.42 s
- `MediaCommandScopePostgresTest`: tests run 4, failures 0, errors 0, skipped 0, 23.95 s
- Combined: 14 run, 0 failures, 0 errors, 0 skipped

Both suites build the repository with `SET ROLE storecore_runtime`. Flyway applied the existing chain through v45; this diff does not add a migration.

## Architecture review

Standards applied: `my-backend-standards.mdc` (hexagonal port/adapter, short transactions, domain/application free of the JDBC adapter), `closed-domain-states.mdc`, and the concurrency bar in `sdd/reviews/20261118-sol-pr303-architecture.md` and `sdd/reviews/20261118-sol-pr304-architecture.md`. `my-architecture-standards.mdc` is the Android ViewModel/UiState standard; this diff has no Android surface, so it adds no finding.

Hexagonal boundary. `claimStaleUpload` is a method on the application port `MediaCommandRepository`. `JdbcMediaCommandRepository` is the only adapter. `MediaUploadRecoveryWorker` depends on that port, `MediaObjectStore`, `ExternalMediaIoGuard`, and `Clock`. It has no Spring stereotype and no scheduler. `isolated` is `PROPAGATION_REQUIRES_NEW` (`JdbcMediaCommandRepository.kt:22-24`), so the claim transaction commits before `head`. The worker calls `ioGuard.requireNoActiveTransaction()` before the claim (`MediaCommandWorkers.kt:98`). The guard test holds a Spring transaction on the thread and expects `IllegalStateException` with the command still `CLAIMED`.

`MediaUploadRecoveryRun` (`MediaCommandWorkers.kt:76-83`) is a sealed application result: `Idle`, `Recovered`, `AwaitingBytes`, `Deferred`, `Failed`, `LeaseLost`. It is not a wire enum. JDBC still enters draft, command, and asset state through `fromWire`. `Unknown` fails the equality checks in `claimStaleUpload` and the claim returns null (`JdbcMediaCommandRepository.kt:148-153`).

`MediaUploadLease.isProvenBy` (`MediaCommandRepository.kt:93-98`) is the single object proof: provider key, normalized digest, size, format, and dimensions. `PixelDimensions` implements value equality. `confirmStored` (`JdbcMediaCommandRepository.kt:167-169`) uses that predicate and still rejects `UNKNOWN` and `UNCONFIGURED` provider kinds before taking locks. Both `MediaUploadWorker.finalize` (`MediaCommandWorkers.kt:58-64`) and `MediaUploadRecoveryWorker.runOne` (`MediaCommandWorkers.kt:100-109`) call it. An unproven `Present` now goes to `failUpload` with `SCOPE_CONFLICT`. The previous upload-worker path treated a failed `confirmStored` as `Busy` and could hold that outcome until the lease expired. `confirmStored` remains a second gate if a caller reaches it with an unproven lookup. Digest mismatch stays a distinct store outcome and uses the same failure code. Neither failure path inserts a delete command or calls the provider delete. The recovery corpus keeps both the mismatched object and the unproven object (`objects.size()==2`, `media_delete_commands==0`).

Lock order. `claimStaleUpload` (`JdbcMediaCommandRepository.kt:131-165`) locks the draft with `FOR UPDATE OF d SKIP LOCKED`, then `uploadRow(..., forUpdate = true)`, which locks the asset and then the upload command (`JdbcMediaCommandRepository.kt:332-343`). The statement list in that transaction does not name `products`, `product_images`, or `media_delete_commands`. After those locks it re-reads `clock_timestamp()` and rejects a draft that is not `OPEN` or whose `expires_at` has elapsed, a command that is not `CLAIMED`, a lease that is still live, and an asset that is not `AWAITING_BYTES`. The update increments `fence_version` only when the locked fence and the expired-lease predicate still match.

That order matches `claimUpload` (draft, then asset, then upload). It does not invert cleanup. `JdbcMediaDraftCleanupRepository` is unchanged: it locks the asset with `SKIP LOCKED`, then the upload, then the delete command, and it reads the draft without locking it (`JdbcMediaDraftCleanupRepository.kt:11`, `32-59`). Composition and atomic create still take the draft before any asset. A recovery transaction that holds the draft cannot form a cycle with a transaction that holds an asset and then waits for that draft, because those other transactions either already hold the draft (and recovery skips it) or they never acquire the draft after the asset. `requestDelete` locks asset then upload and fences the upload in place; the recovery lease then fails `confirmStored`. The user-delete test covers that fence and the existing delete worker removing the object that was stored before Tx-B.

Clocks. Draft eligibility and the post-lock draft recheck use PostgreSQL `clock_timestamp()` only. Lease expiry uses `GREATEST(clock_timestamp(), app now)` on both the candidate select and the update, and the Kotlin recheck uses `maxOf(now, draftCheckedAt)`. A slow application clock cannot keep a dead lease alive past the database clock. The crash-replay tests advance the application clock by five minutes without waiting out wall-clock lease time, so they depend on that `GREATEST`. The elapsed-draft case sets `expires_at=clock_timestamp()` and is left `CLAIMED` for the existing expiry/GC sweep, together with drafts moved to `EXPIRED`, `ABANDONED`, and `CLAIMED`.

Fencing and outcomes. A live lease is not selected (`Idle` before the clock advance). The stale claimant’s `confirmStored`, `retryUpload`, and `failUpload` return false after the sweep. Absence returns the command to `AWAITING_BYTES` and stores nothing; the owner’s later `executeRegistered` stores one object and one row. A completed Tx-B replays by `uploadId` with a regenerated asset id and key and does not schedule recovery. `Unavailable` and `Unknown` keep the new lease (`Deferred`); the next sweep after expiry fences again (observed fence `crashed + 3`). Two concurrent `claimStaleUpload` calls on separate runtime connections return one lease. A human `FOR UPDATE` on the draft is skipped in under five seconds, and the free draft’s stale upload is claimed.

Scope matrix. A foreign actor cannot register, find, claim, execute, or delete another owner’s staging, and cannot rebind the draft. A draft target rejects a different product, a null target on an edit draft, and a product target on a create draft. Composition denies a foreign owner on the owner’s draft, a foreign draft, a cross-product command, another draft of the same product, and a legacy image that belongs to another product; `media_revision` and the audit row stay unchanged. After publication, the other owner’s draft can replace the published association, the staged asset becomes `ATTACHED`, and that owner still cannot find the staging upload or delete the asset.

SDD honesty. `tasks.json` is not in the diff, so TASK-003 stays `in_progress`. The plan checkbox stays open. STATUS, meta, and progress describe validation, not closure, and they do not mark `003B-4C` or issue #7 done. Scheduling and media kill-switch revalidation remain on TASK-007, which matches the absence of a production bean.

The upload-worker `Present` branch is the same `isProvenBy` plus `SCOPE_CONFLICT` path the recovery suite executes, and `confirmStored` still refuses an unproven lookup. That is sufficient for this cut; no separate finding.

## P0–P3

None.

## Conclusion

The three-dot diff implements the TASK-003 recovery subcorte at the application port, keeps object-store I/O outside `REQUIRES_NEW` transactions, proves an object through one predicate, and claims stale work in draft → asset → upload order using the PostgreSQL clock for draft expiry and `GREATEST` for leases. The PostgreSQL corpus covers the crash points, fencing, concurrency, `SKIP LOCKED`, closed drafts, and the cross-scope matrix. TASK-003 remains open. This file is not a GitHub approval; merge still requires the independent security lane on this same head and an honest SDD close-out only when that gate is actually met.
