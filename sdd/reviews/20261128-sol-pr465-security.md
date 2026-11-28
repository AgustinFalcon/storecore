VERDICT: APPROVED

# PR #465 — security / authorization / TOCTOU / data integrity

- Provider: xAI
- Model: grok-4.7-medium-fast
- Effort: medium
- Authorized substitute after gpt-5.6-sol-medium quota was exhausted (requested provider/model was gpt-5.6-sol-medium)
- PR: https://github.com/AgustinFalcon/storecore/pull/465
- Branch: `cursor/media-task003-residual-c5a6`
- Head: `8722496a58a797e564b402fdcd3708a5c9de7edb`
- Merge-base at review start: `697a00aec2eaf58286112f4aa7c1c071291589ad`
- Range reviewed: `697a00aec2eaf58286112f4aa7c1c071291589ad...8722496a58a797e564b402fdcd3708a5c9de7edb` (11 files, +694/−11)
- GitHub approve: not submitted. No PR comment, commit, push, or merge.

## Evidence identity

Exact head `8722496a58a797e564b402fdcd3708a5c9de7edb` was checked out in `C:\Users\agustin\Desktop\worktree-media-task003`. `git merge-base 697a00aec2eaf58286112f4aa7c1c071291589ad 8722496a58a797e564b402fdcd3708a5c9de7edb` is `697a00aec2eaf58286112f4aa7c1c071291589ad`. The three-dot diff is the TASK-003 recovery residual only. `git diff --check` on that range exited 0 with no whitespace errors.

Files: `MediaCommandRepository.kt`, `MediaCommandWorkers.kt`, `JdbcMediaCommandRepository.kt`, `MediaCommandFixture.kt`, `MediaCommandScopePostgresTest.kt`, `MediaUploadRecoveryPostgresTest.kt`, plus SDD status/spec/plan/progress/meta. No migration, grant, HTTP controller, scheduler, secret, `media-broker`, or `003B-4C` path is in the diff.

## PR intent and SDD why

PR title: `feat(media): recover crashed upload claimants and prove TASK-003 crash replay`.

A claimant that dies between `putIfAbsent` and Tx-B leaves `media_upload_commands` in `CLAIMED` until orphan GC. `claimUpload` is actor-scoped and `recover(lease)` needs the dead process's lease. The spec subcorte "recuperación técnica de uploads" (`sdd/wip/20261116-catalog-media-upload-and-variant-gallery/2-technical/spec.md`) adds a technical worker with no actor and no CSRF: `claimStaleUpload` may take only `CLAIMED` commands whose lease is expired, whose asset is `AWAITING_BYTES`, and whose draft is `OPEN` and unexpired on `clock_timestamp()`. Lock order is draft `SKIP LOCKED`, then asset, then upload. It must not lock product or delete rows. After `head` outside the transaction, a proven object confirms Tx-B; an absent object returns to `AWAITING_BYTES`; `DigestMismatch` or an unproven object fails closed with `SCOPE_CONFLICT` and does not delete provider bytes; `Unavailable`/`Unknown` keeps the new lease until it expires. Closed or elapsed drafts stay with expiry/GC. Productive scheduling and the media kill switch stay on TASK-007.

TASK-003 acceptance (`3-tasks/tasks.json`) remains `in_progress`: crash points replay without a duplicate object or row, and cross actor/draft/product access is denied. `3-tasks/plan.md` keeps the TASK-003 checkbox open. `meta.md`, `4-implementation/progress.md`, and the top of `sdd/STATUS.md` say the residual is in validation and that TASK-003 stays open until exact-head CI and both reviews. This review does not close it. Prior security reviews `sdd/reviews/20261118-sol-pr303-security.md` and `sdd/reviews/20261118-sol-pr304-security.md` (opaque ownership, fail-closed unknown values, lock order, no external I/O inside a transaction) still apply to the surrounding repositories.

## Hosted Verify and focused validations

`gh run view 46185908581 --repo AgustinFalcon/storecore --json conclusion,headSha` returned `conclusion=success`, `status=completed`, `headSha=8722496a58a797e564b402fdcd3708a5c9de7edb`. All seven jobs succeeded:

| Job | databaseId | conclusion |
| --- | --- | --- |
| repository-hygiene | 141105630328 | success |
| backend | 141105700960 | success |
| productive-routes-real-e2e | 141105700977 | success |
| unified-access-real-e2e | 141105701015 | success |
| frontend | 141105701058 | success |
| media-broker-pid1 | 141105701071 | success |
| media-broker | 141105701078 | success |

Focused tests ran in a detached worktree at that SHA (`C:\Users\agustin\Desktop\worktree-pr465-security-review`), then the worktree was removed. Command: `mvn -B -q "-Dtest=MediaUploadRecoveryPostgresTest,MediaCommandScopePostgresTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` in that worktree's `backend`.

Surefire:

- `MediaUploadRecoveryPostgresTest`: Tests run: 10, Failures: 0, Errors: 0, Skipped: 0
- `MediaCommandScopePostgresTest`: Tests run: 4, Failures: 0, Errors: 0, Skipped: 0

Both repositories in the fixture execute as `storecore_runtime` (`SET ROLE`). No new grant was required.

## Security review

`claimStaleUpload` has no actor predicate because the spec defines technical scope. That does not let it attach or expose another actor's staging, and it does not let a caller settle a command the post-lock guards reject.

Selection (`JdbcMediaCommandRepository.kt` 134–141) requires `c.state='CLAIMED'`, `lease_until <= GREATEST(clock_timestamp(), caller now)`, `a.state='AWAITING_BYTES'`, `d.state='OPEN'`, and `d.expires_at > clock_timestamp()`, with `FOR UPDATE OF d SKIP LOCKED` and `LIMIT 1`. The composite FK `fk_media_upload_commands_asset_scope` binds asset id, draft, owner, and upload id, so the join cannot pair a command with another actor's asset. The candidate lock is only the draft row.

After that lock, `uploadRow(..., forUpdate = true)` (332–343) locks the asset and then the upload command. The same order is used by `claimUpload`, composition (`JdbcMediaCompositionRepository.kt` draft lock at 41–44, assets at 76–81), and atomic create (`JdbcMediaProductCreationRepository.kt` draft at 41–42, assets at 82–88). Orphan GC (`JdbcMediaDraftCleanupRepository.kt` 32–54) locks asset, then upload, then delete, and never takes a draft lock after an asset. `requestDelete` (216–218) locks asset then upload and does not take the draft. Recovery never locks product, variant, receipt, or delete rows. `SKIP LOCKED` lets a human draft transaction win; the sweeper does not wait on it (recovery test at `MediaUploadRecoveryPostgresTest.kt` 161–185). Create and composition already hold the draft before they lock assets, so they cannot hold an asset while waiting for a draft the sweeper holds. No opposite lock edge with GC or delete.

The post-lock recheck (148–153) reads draft state, a fresh `clock_timestamp()`, command state, lease expiry against `max(caller now, database clock)`, and asset state. Unknown wire values fail the closed `fromWire` equality and the claim returns null. The guarded `UPDATE` (154–162) still requires `state='CLAIMED'`, the locked `fence_version`, and an expired lease, then sets the new lease owner and `fence_version+1`. Draft and asset predicates are not repeated in that `UPDATE`. They do not need to be: both rows stay locked in the same `REQUIRES_NEW` transaction (repository lines 22–24 and 131), so a concurrent expiry, claim, delete, or GC cannot change them between the recheck and the update. A fence mismatch updates zero rows and commits no lease. Returning null does not write.

Settlement is a second transaction after `head`. `confirmStored`, `retryUpload`, and `failUpload` go through `lockedLiveUpload` (323–330): command `CLAIMED`, same `lease_owner`, same `fence_version`, lease still in the future, asset still `AWAITING_BYTES`. `confirmStored` (167–184) also rejects `UNKNOWN` and `UNCONFIGURED` provider kinds and any lookup that fails `MediaUploadLease.isProvenBy` (93–98: key, digest, size, format, dimensions), and the asset/command updates repeat `AWAITING_BYTES` / `CLAIMED` plus owner, fence, and a live lease. A stale claimant after fencing therefore cannot confirm, retry, or fail. The crash-after-put test (28–49) asserts the crashed lease's `confirmStored` and `retryUpload` are false, and a lost-response replay does not create a second object or row. `requestDelete` clears the lease and increments the fence even on a live `CLAIMED` command (226–231); the delete-during-recovery test (209–227) shows confirm then fails and the existing delete worker tombstones the late object. There is no provider delete on `DigestMismatch` or an unproven `Present` (recovery test 109–134: both assets `FAILED` / `SCOPE_CONFLICT`, two objects remain, zero `media_delete_commands`).

`Unavailable` and `Unknown` return `Deferred` without `retryUpload` or `failUpload` (`MediaCommandWorkers.kt` 110), so the lease taken at claim stays until it expires and the next sweep fences again (recovery test 87–107, fence ends at the crashed fence plus 3). `Absent` returns the command to `AWAITING_BYTES` and does not invent bytes. `head` runs only after `claimStaleUpload` has committed. `runOne` calls `ExternalMediaIoGuard.requireNoActiveTransaction()` first (97–99); the active-transaction test (229–239) throws and leaves the crashed command `CLAIMED`. `confirmStored` does not call the object store. Recovery does not call `signedPrivateRead` or `deleteIfDigest`.

`confirmStored` marks `STORED_PRIVATE` and `COMPLETED`. It does not insert `product_images` or move the asset to `ATTACHED`. Composition still requires the caller's draft, owner, `COMPLETED`, and `STORED_PRIVATE` (composition repository 87–95). A second admin can maintain a published association and still cannot `findUpload` or `requestDelete` the staging asset (`MediaCommandScopePostgresTest.kt` 103–132). Foreign register, find, claim, execute, and delete are `ScopeDenied` or `Denied` with the owner's asset and command left `AWAITING_BYTES`, fence 0, one asset row, zero delete commands, and zero objects (20–47). Cross-draft and cross-product composition attempts leave `media_revision` at 1, zero managed images, and zero composition audit rows (67–101). `claimStaleUpload` is intentionally absent from that actor matrix: it is not an actor API, and the tests above show the actor APIs still refuse with no side effects.

`MediaUploadWorker.finalize` now fails an unproven `Present` with `SCOPE_CONFLICT` instead of returning `Busy` while holding the lease (58–64). That matches the recovery predicate and still refuses the confirm inside `confirmStored`.

Closed states: `MediaUploadRecoveryRun` is a sealed interface. Lookup branches are the closed `ObjectLookupOutcome` cases, including `Unknown`. SQL state literals stay in the existing JDBC adapter, which is the wire/database edge already used by `claimUpload` and `claimDelete`.

No secret, provider key material, HTTP route, production scheduler, or broker/PID 1 change is introduced. `tasks.json` is outside the diff, so TASK-003 stays `in_progress`.

## P0–P3

None.

## Conclusion

The recovery claim is technical and fenced. It cannot confirm a live lease, a closed or elapsed draft, a non-`AWAITING_BYTES` asset, or a command whose fence moved. A stale claimant cannot settle after the sweep. Lock order stays compatible with delete, orphan GC, composition, and atomic create, and `SKIP LOCKED` keeps the sweeper off a human draft lock. Unproven, mismatched, unavailable, and unknown lookups fail closed or defer without provider deletes and without object-store I/O inside a transaction. Actor/draft/product denial still has no side effects. No new grant or migration. TASK-003 stays open.
