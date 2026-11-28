# PCC-015D3 backend RED/GREEN evidence — 2026-11-28

This is an in-progress local evidence log. It does not claim D3 completion,
hosted CI, review approval, merge, deployment or provider/scheduler activation.

## Observed gates

- Initial admission/checkout tests failed at test compilation because their
  closed types and strict translator did not exist. After implementation,
  `mvn -q -Dtest=LoyaltyActionAdmissionTest,CheckoutHttpTranslatorTest test`
  passed six tests.
- The quote identity RED failed on missing `LoyaltyQuoteIdentity`; its GREEN
  plus historical reservation translator passed eleven tests.
- The migration RED failed because V46 did not exist. Initial narrow clean and
  V45 upgrade passed after V46 was added. These results predate the expanded
  V2 receipt writers and are not final evidence for the current migration.
- Expanded focused regression executed 190 tests: six failures and seven
  errors. It exposed SQL identifier ambiguity, a Mockito null matcher fixture,
  historical fixtures using numeric cart revision zero, invalid fixture
  password-hash prefixes, the old latest-version expectation, suppressed Origin
  in the chunked HTTP client, and a changed legacy currency error code.
- The next narrow retry proved the strict checkout mock and real chunked HTTP
  fixes, but exposed another SQL identifier ambiguity (`held`) in the newly
  added wallet overflow query. The missing selected-reservation boundary also
  reproduced HTTP 500 where privacy-equivalent 404 is required.

## Revisited assumption: PL/pgSQL identifier authority

Two wallet-reader attempts exposed the same mistaken assumption: unqualified
SQL fields and short local names were treated as independent namespaces.
PostgreSQL resolves PL/pgSQL variables and SQL columns in a shared namespace.
The error was reproduced both through CUSTOMER HTTP (503, rolled back) and
the real runtime-role quote writer (SQL ambiguity). Further symptom patches
are stopped. All new helper locals will use the existing `v_` convention and
new helper SQL will qualify relation fields. The empty-wallet read and the
runtime-role populated-wallet quote remain the behavior gates for that design.

No SQL exception is translated generically into a committed 409. Known
quote/cancel outcomes return typed receipts after the identity transaction
commits; technical/corrupt failures roll back.

## Structural correction and remaining RED

- The corrected helpers use `v_` locals and qualified partition columns.
  The next 20-test retry proved V46 clean/upgrade and the runtime-role NULL
  fingerprint quote (2/2), selected checkout with an unrelated wallet revision
  (1/1), real chunked 8192/8193 behavior, disabled-state wallet reads, privacy
  404 for missing selection and rejection of legacy numeric binding, all
  snapshot decoder tests, and the strict checkout tests.
- That retry had one deliberate cross-version collision failure: a historical
  schemaVersion 1 binding whose hash happens to equal the new tuple returned
  200 on new POST. New POST must require V2 snapshots even if the tuple matches;
  GET continues to expose the validated, redacted historical result.
- One integration assertion unboxed a deliberately NULL JDBC Long. Its SQL
  `IS NULL` replacement proves the intended persistence fact without unboxing.

## Expanded local GREEN

After the V2 replay discriminator, typed selected-reservation ownership/cap
checks, structural SQL fix and fixture corrections:

```text
mvn -q -Dtest=Loyalty*Test,CustomerLoyalty*Test,CheckoutHttp*Test,CommerceHttpIntegrationTest,MpOrdersCheckoutIntegrationTest,PriceProfile*Test test
exit 0; 197 tests; 29 suites; zero failures/errors
```

This includes all 37 Commerce HTTP and 40 Mercado Pago fake-provider
integration tests; private quote/cancel recovery; durable business rejection
and CSRF rotation; foreign/missing 404; historical GET and cross-version POST
collision; real chunked body limits; typed selection and disabled-after-commit
checkout replay; and clean/upgrade/role/checksum/migration regressions.
V41–V45 source files remain unchanged. The current V46 promotes only the
reviewed LOYALTY dictionary entry from future-optional while preserving its
DISABLED configuration and every other module/configuration.

## Final paired-wallet correlation RED/GREEN

The additional PostgreSQL adversarial check reproduced a real identity gap:
paired CANCEL JSON snapshots agreed with each other but named a different
wallet from the immutable reservation definition.

```text
mvn -q kotlin:test-compile surefire:test -Dtest=LoyaltyBoundaryMigrationTest#fingerprint*
RED: exit 1; one test; one expected assertion failure; zero errors

mvn -q resources:resources surefire:test -Dtest=LoyaltyBoundaryMigrationTest,CommerceHttpIntegrationTest#*loyalty*+*wallet*+*selection*
GREEN: exit 0; eight tests; zero failures/errors
```

The reader now correlates both historical wallet identities to the immutable
reservation wallet for schema versions 1 and 2. A missing, mixed or contradictory
correlation makes the complete private receipt unavailable through the existing
closed decoder. The read creates no audit or receipt. Only V46 SQL changed after
the broad 197-test GREEN; the final SQL was exercised by both clean/upgrade
migration methods and all six CUSTOMER HTTP journeys.

Local backend scope is implemented and verified as above. Full repository
backend verification, real browser evidence, independent exact-head reviews,
hosted CI and shipping/closeout remain outside this local evidence. This file
does not mark PCC-015D3 completed.

## Backend lane file inventory

Paths below are relative to `backend/src/`.

Domain/application:

- `main/kotlin/com/storecore/loyalty/domain/LoyaltyActionAdmission.kt`
- `main/kotlin/com/storecore/loyalty/domain/LoyaltyQuoteIdentity.kt`
- `main/kotlin/com/storecore/loyalty/domain/LoyaltyReservationAggregate.kt`
- `main/kotlin/com/storecore/loyalty/domain/LoyaltyValues.kt`
- `main/kotlin/com/storecore/loyalty/application/CustomerLoyaltyCommands.kt`
- `main/kotlin/com/storecore/loyalty/application/LoyaltyActionAdmissionPort.kt`
- `main/kotlin/com/storecore/loyalty/application/LoyaltyReservationTranslation.kt`

Infrastructure/commerce:

- `main/kotlin/com/storecore/loyalty/infrastructure/JdbcLoyaltyActionAdmission.kt`
- `main/kotlin/com/storecore/loyalty/infrastructure/JdbcLoyaltyWalletRepository.kt`
- `main/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltyController.kt`
- `main/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltyHttpTranslator.kt`
- `main/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltyService.kt`
- `main/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltySnapshotDecoder.kt`
- `main/kotlin/com/storecore/commerce/infrastructure/CheckoutHttpTranslator.kt`
- `main/kotlin/com/storecore/commerce/infrastructure/CartController.kt`
- `main/kotlin/com/storecore/commerce/infrastructure/CommerceExceptionAdvice.kt`
- `main/kotlin/com/storecore/commerce/infrastructure/JdbcCartService.kt`
- `main/kotlin/com/storecore/commerce/infrastructure/LoyaltyCheckoutEvidenceService.kt`
- `main/resources/db/migration/V46__loyalty_boundary_admission.sql`

Tests:

- `test/kotlin/com/storecore/commerce/infrastructure/CheckoutHttpBoundaryTest.kt`
- `test/kotlin/com/storecore/commerce/infrastructure/CheckoutHttpTranslatorTest.kt`
- `test/kotlin/com/storecore/commerce/CommerceHttpIntegrationTest.kt`
- `test/kotlin/com/storecore/commerce/MpOrdersCheckoutIntegrationTest.kt`
- `test/kotlin/com/storecore/loyalty/domain/LoyaltyActionAdmissionTest.kt`
- `test/kotlin/com/storecore/loyalty/domain/LoyaltyQuoteIdentityTest.kt`
- `test/kotlin/com/storecore/loyalty/application/LoyaltyReservationTranslatorTest.kt`
- `test/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltyHttpTranslatorTest.kt`
- `test/kotlin/com/storecore/loyalty/infrastructure/CustomerLoyaltySnapshotDecoderTest.kt`
- `test/kotlin/com/storecore/schema/LoyaltyBoundaryMigrationTest.kt`
- `test/kotlin/com/storecore/schema/LoyaltyReservationCommandMigrationTest.kt`

The separate profile lane owns V47, profile classes, and its shared command
identity enum/test additions. This lane did not edit frontend files, commit,
push, merge, deploy, enable a provider, install a scheduler or activate terminal
accreditation.
