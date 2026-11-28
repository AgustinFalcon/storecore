# PCC-015D3 historical migration expectations — 2026-11-28

Scope: test-only maintenance for the forward V46/V47 cut. No migration source, historic target, checksum assertion, production behavior, CI, merge, deployment or D3 closeout is changed or claimed.

## RED evidence and root cause

The pre-fix Surefire XML inventory contained 172 suites, 999 tests, 16 failures, 0 errors and 9 skipped. All 16 failures asserted `expected: <45> but was: <47>` at the final-version assertion, after the current unbounded Flyway runner correctly applied V46/V47. The 16 failing tests in 14 classes were:

- `com.storecore.catalog.CatalogAttributeOrderMigrationTest` — `V11 forward upgrade backfills stable order and preserves published history`.
- `com.storecore.catalog.CatalogOptionSchemaMigrationTest` — `V23 upgrade preserves all legal legacy data and published migration checksums`.
- `com.storecore.catalog.CatalogOptionSchemaMigrationTest` — `offline runner upgrades V23 without starting the application`.
- `com.storecore.catalog.media.CatalogMediaMigrationTest` — `V27 upgrades every legal legacy image deterministically without truncating galleries`.
- `com.storecore.catalog.media.MediaProductCreationPostgresTest` — `current schema upgrades V29 and preserves published checksums`.
- `com.storecore.catalog.VariantPriceMigrationTest` — `V21 upgrades preserved history with inherited defaults and constrained amounts`.
- `com.storecore.commerce.DeliveryMigrationTest` — `V22 upgrades legacy without invented actor and validates schema two without runtime DML`.
- `com.storecore.commerce.StockAdjustmentMigrationTest` — `clean install and V15 upgrade preserve history and constrain append-only receipts`.
- `com.storecore.commercialcalendar.CalendarPersistencePostgresTest` — `clean and V35 upgrade preserve every published checksum and default disabled least privilege`.
- `com.storecore.commercialcalendar.CalendarPersistencePostgresTest` — `V38 upgrade preserves all published calendar migration checksums`.
- `com.storecore.identity.RecoveryHttpIntegrationTest` — `V17 upgrade preserves history and recovery privileges constraints and immutable evidence`.
- `com.storecore.notification.NotificationEmailIntegrationTest` — `projection and preference audit failures roll back atomically and V34 upgrade is least privileged`.
- `com.storecore.notification.NotificationHttpIntegrationTest` — `V33 upgrade grants only read guard execution and preserves published checksums`.
- `com.storecore.notification.NotificationPersistencePostgresTest` — `clean install and V32 upgrade preserve checksums and enforce domain constraints and least privileges`.
- `com.storecore.schema.CfeBaselineUpgradeMigrationTest` — `published V13 baseline upgrades forward and preserves historical rows`.
- `com.storecore.schema.RecoveryDeliveryMigrationTest` — `V18 upgrade preserves history and starts with unknown ownership`.

## Minimal correction

Exactly 16 final-version assertions now require `47` instead of `45`. Full history/checksum comparisons, published baseline targets, constraints, privilege assertions, validation and no-op migration checks are preserved. `LoyaltyAtomicCheckoutMigrationTest` intentionally targets V45 and retains its V45 expectation. No checksum was updated.

## Validation

The affected suite command was run from `backend`:

```powershell
mvn -B -o '-Dtest=CatalogAttributeOrderMigrationTest,CatalogOptionSchemaMigrationTest,CatalogMediaMigrationTest,MediaProductCreationPostgresTest,VariantPriceMigrationTest,DeliveryMigrationTest,StockAdjustmentMigrationTest,CalendarPersistencePostgresTest,RecoveryHttpIntegrationTest,NotificationEmailIntegrationTest,NotificationHttpIntegrationTest,NotificationPersistencePostgresTest,CfeBaselineUpgradeMigrationTest,RecoveryDeliveryMigrationTest' test
```

Result: **BUILD SUCCESS — 124 tests, 0 failures, 0 errors, 0 skipped**, 14 affected classes, 07:45 min, finished 2026-11-28T12:17:49-03:00. This reruns every previously failing test and all neighboring tests in those classes against real PostgreSQL 16 containers. The original 16 assertions were backed by the pre-fix XML failure evidence; all now pass together with their subsequent checksum, data, validation and least-privilege checks.

The sandbox could not invoke Maven's runtime or access Docker directly, so the successful run used an approved elevated Maven process. The local test runtime reports Java 21.0.8; the hosted Temurin 21.0.13 gate and hosted CI were not run or claimed. Existing compilation warnings were outside this test-only scope.

After this focused correction, the complete backend suite was rerun with `mvn.cmd -B test`: **BUILD SUCCESS — 999 tests, 0 failures, 0 errors and 9 skipped**, finished 2026-11-28T12:42:09-03:00. The nine local skips are not presented as executed coverage: eight `CatalogSchemaInterlockTest` cases require the Linux deployment wrapper and one `MediaWorkerPackagedCapabilityIntegrationTest` requires `storecore.media.worker.packagedJar`; their Linux/package evidence remains a hosted gate. Latest-version expectations intentionally pin V47 and must advance again if a later migration is added. At this evidence point no commit, push, PR, hosted CI or merge is claimed.
