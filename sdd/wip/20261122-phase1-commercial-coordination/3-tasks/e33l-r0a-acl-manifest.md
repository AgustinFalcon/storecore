# PCC-015E33LR0A — named ACL and historical ownership census

Status: **pending; reviewable static inventory, not an approved grant manifest**.
Documentation only. No SQL, role provisioning, migration reservation, source or
test change, runtime cutover, connector activation or implementation GO.

This follow-on starts from PR #576 head
`83975ac2a57ac9bbd43367f2985539a188a12377`, compared with master
`d972fc1a`. That comparison changes SDD only; the implementation inspected here
is unchanged. Parent decision and gates:
[`e33l-effective-role-precondition.md`](e33l-effective-role-precondition.md).

Static follow-up inspected master
`d1814e2272176640cc9acb7afd764f6d5e2004e2` on 2026-12-04; see the
[source census and check receipt](../evidence/pcc-015e33lr0a-static-census-20261204.md).
It resolves selected source gaps and enumerates V48-V57, without closing the
real-catalog gate.
The proposed [next catalog proof](e33l-r0a-runtime-catalog-proof.md) freezes
the observation boundary; its linked readiness receipt records the local
PostgreSQL 16 blocker. It does not approve grants or implementation.
The proposed [artifact reconciliation contract](e33l-r0a-artifact-reconciliation.md)
defines the next raw-input/ACL/Unknown and caller-worksheet work. It does not
replace this manifest or close historical mixed-owner and runtime gates.
Identity serialization is a separate prerequisite:
[`e33l-r0c-identity-lock-contract.md`](e33l-r0c-identity-lock-contract.md).

## Interpretation and evidence limits

All object names below are in `public` unless qualified otherwise. Evidence
paths are repository-relative; Kotlin paths start at
`backend/src/main/kotlin/com/storecore/`, migration paths at
`backend/src/main/resources/db/migration/`.

- `S`, `I`, `D`, `X` mean SELECT, INSERT, DELETE, EXECUTE. `U(columns)` names
  observed UPDATE targets. `U(?)` means operation observed but the complete
  column union is **not frozen**. It does not authorize table-wide UPDATE.
- `L` records row-lock dependencies. PostgreSQL locking reads require UPDATE
  authority on a column of each locked relation; this is not permission to
  invent a harmless UPDATE grant. R0C handles identity membership locking.
- `H` means no explicit final owner transfer was established by this static
  audit: historical migration executor/actual catalog owner is **unknown**.
  It does not mean `storecore_migrator`, `storecore`, or runtime owns it.
- `M` means the cited migration explicitly assigns `storecore_migrator`.
  Actual deployed ownership, modifications after migration, and the authority
  allowed to perform a future transfer still require catalog evidence.
- Rows describe observed consumers or existing published ACLs, as identified
  in the evidence column. They are not instructions to issue grants. Every
  grouped object is named; a group is not a schema/prefix wildcard.
- SELECT columns, INSERT columns and `RETURNING`/predicate/upsert read columns
  still need a complete per-statement union. A relation-level S/I entry is an
  operation census, not a claim that its narrowest column ACL is complete.
- Static source cannot establish effective PUBLIC/default/inherited/SET
  privileges, database/schema owners or actual role flags. These are open
  deployment/upgrade inputs. No production database was accessed.

## Identity and offline bootstrap

| Exact relation | Observed normal operation / unresolved restriction | Owner evidence | Caller / evidence |
| --- | --- | --- | --- |
| `users` | S; U(password_hash,credential_version,updated_at) for recovery; L; no ordinary I/D | H, V1:59 | `identity/infrastructure/persistence/JdbcIdentityService.kt:108,335`; `JdbcRecoveryRepository.kt:73` expands realm table |
| `roles`, `user_roles` | S and membership L; **no ordinary I/U/D**; helper alternative pending R0C | H, V1:58 and role membership DDL | `JdbcIdentityService.kt:108,335-340`; `IdentityMutationLocks.kt:64`; `JdbcRecoveryRepository.kt:117` |
| `customers` | S/I; U(email,first_name,last_name,phone,password_hash,credential_version,active,updated_at); L; no D | H, V1:62 | `JdbcIdentityService.kt:49,247`; `JdbcRecoveryRepository.kt:73`; `customers/infrastructure/JdbcCustomerAdministrationRepository.kt:60` |
| `customer_addresses` | S/I/D; U(street,number,city,province,postal_code,is_default,updated_at); L | H, V1:63 | `JdbcIdentityService.kt:259-274`; checkout `commerce/infrastructure/JdbcCartService.kt:149` FOR SHARE |
| `identity_sessions` | S/I; U(last_seen_at,idle_expires_at,revoked_at,revocation_kind,revoked_by_customer_id,revoked_by_user_id,revocation_correlation_id,revoked_reason); no D | H, V2:14 | `JdbcIdentityService.kt:184-223,295,320`; `JdbcRecoveryRepository.kt:83`; customer-admin revocation also applies |
| `identity_session_csrf_tokens` | S/I; U(retired_at); no D | H, V2:26 | `JdbcIdentityService.kt:158,310` |
| `unified_access_challenges` | S/I; U(consumed_at); no D | M, V11:53 | V11:55-58; `identity/infrastructure/persistence/JdbcAccessChallengeStore.kt:101-103`; SELECT/INSERT columns remain pending |
| `identity_recovery_tokens` | S/I; U(state,terminal_at,terminal_reason,terminal_correlation_id); no D | M, V18:62 | V18:65-69; `JdbcRecoveryRepository.kt:36,67,76` |
| `identity_email_verification_tokens` | S/I; U(state,terminal_at,terminal_correlation_id); no D | M, V19:196-200 dynamic loop | `JdbcEmailVerificationRepository.kt:42,68`; V19:210 published table UPDATE still needs narrowing review |
| `identity_email_verification_evidence` | S/I; no U/D | M, same V19 loop | `JdbcEmailVerificationRepository.kt:74`; V19:196-200 |
| `identity_message_outbox`, `identity_message_secret` | Published S/I; no ordinary U/D; secret erasure through bounded function/trigger | M, same V19 loop | V19:196-210; delivery reads need privacy/column review, not indiscriminate extra SELECT |
| `identity_message_delivery` | S/I; U(state,attempts,lease_owner,lease_until,updated_at,handoff_started_at,last_error,terminal_at,available_at); L; no D | M, same V19 loop | `JdbcIdentityDeliveryQueue.kt:33,38,103,121,131,151`; V19:210 |
| `installation_bootstrap_markers` | **offline only** S/I; ordinary runtime no mutation | H, V2:38 | `identity/infrastructure/bootstrap/BootstrapAdminRunner.kt:36-43` |
| `audit_events` | I; SELECT only needed returned fields/read consumers after full census; no U/D/TRUNCATE | H, V1 immutable trigger :134 | `JdbcIdentityService.kt:231,348`; bootstrap :42 returns id; `commerce/infrastructure/CommerceSupport.kt:18` |

`BootstrapAdminRunner.kt:39-43` inserts `users`, `user_roles`, `audit_events`
and `installation_bootstrap_markers` in its one-time protocol. Those writes
must move to the authorized offline non-Spring bootstrap before direct-login
cutover; they do not justify runtime membership assignment or user creation.
Audit remains shared with normal runtime consumers; bootstrap-only authority
must not be inferred from its shared audit INSERT.

V19's dynamic relation set is exactly the five delivery/verification objects
named above. Its dynamic function-owner set is exactly
`enforce_identity_email_version()`,
`enforce_email_verification_token_mutation()`,
`validate_email_verification_evidence()`, `validate_identity_outbox_token()`,
`validate_identity_message_secret_insert()`,
`enforce_identity_delivery_mutation()`,
`erase_terminal_identity_message_secret()`,
`retire_verification_after_email_change()` (V19:202-204).
All become M and lose PUBLIC/runtime direct EXECUTE. Do not regrant these
trigger functions to solve a trigger-side permission error.

## Commerce, cart, inventory and fulfillment

| Exact relation | Observed operation / column gap | Owner evidence | Caller / evidence |
| --- | --- | --- | --- |
| `carts` | S/I; U(updated_at,expires_at); L | H, V1 | `commerce/infrastructure/JdbcCartService.kt:83,140,235` |
| `cart_items` | S/I/D; U(quantity,original_unit_price,discount_amount,offer_id,campaign_reference,effective_unit_price); L | H, V1 | `JdbcCartService.kt:115,118,207,245`; upsert UPDATE must not be missed |
| `checkout_idempotency_claims` | S/I; U(state,updated_at); no D | H, V1 | `JdbcCartService.kt:182,206`; immutable-evidence trigger remains authoritative |
| `orders` | S/I; U(status,updated_at); L; no D | H, V1 | `JdbcCartService.kt:194`; `JdbcOrderService.kt:44`; `mporders/MpOrderApplicationWorker.kt:182,360` |
| `order_items` | S/I; no U/D | H, V1 | `JdbcCartService.kt:201`; V1 immutable order-items trigger |
| `payments` | S/I; U(status,updated_at) in main Kotlin; L; no D | H, V1 | `JdbcCartService.kt:203`; `mporders/MpOrderApplicationWorker.kt:301,356`; `JdbcPaymentService.kt:13-14` is retired and executes no SQL; full source evidence in static receipt |
| `inventory_balances` | S/I; U(available_quantity,reserved_quantity,updated_at); L; safety-stock writers still need full census | H, V1 | `JdbcInventoryService.kt:27-32,109,114-115`; BlackStore/MP/RMA also consume |
| `inventory_reservations` | S/I; U(status); L; no D | H, V1 | `JdbcInventoryService.kt:31`; `blackstore/JdbcBlackStoreSagaEngine.kt:199,390`; MP lock :235 |
| `inventory_ledger` | S/I; no U/D/TRUNCATE | H, V1 | `JdbcInventoryService.kt:32,120`; V1:128 immutable trigger |
| `inventory_adjustment_commands` | S/I; no U/D | H, V16; grant is not owner transfer | V16:23-25; `JdbcStockAdjustmentService.kt` |
| `shipments` | S/I; U(status,tracking_code,shipped_at,delivered_at,updated_at); L census | H, V1 | `JdbcFulfillmentRecords.kt:25-30`; checkout :205 |
| `fulfillment_events` | S/I; no U/D | H, V1 | `JdbcFulfillmentRecords.kt:30`; `JdbcOrderProjection.kt:88` |
| `returns` | S/I; U(status,updated_at); L | H, V1 | `JdbcFulfillmentRecords.kt:34`; `JdbcReturnDispositionService.kt:72,113` |
| `return_items` | S/I; U(disposition_command_id,restock_quantity,damaged_quantity,rejected_quantity,damage_reason,rejection_reason,inspection_observation,adjustment_ledger_id); L | H, V1/V15 | `JdbcFulfillmentRecords.kt:36`; `JdbcReturnDispositionService.kt:105,140` |
| `rma_disposition_commands` | S/I; no U/D | H, V15 | `JdbcReturnDispositionService.kt:90`; V15:65-67 |

Additional authorization locks in `JdbcStockAdjustmentService.kt:77` and
`JdbcReturnDispositionService.kt:160` lock `users`, `user_roles`, `roles`.
Their safe preservation remains a distinct R0A obligation coordinated with
R0C; the identity helper proposal does not silently authorize a commerce
helper, role-table UPDATE or weaker locks.

## MP and Mercado Libre workers

| Exact relation | Observed operation / column gap | Owner evidence | Caller / evidence |
| --- | --- | --- | --- |
| `mp_checkout_attempts` | S/I; U(state,remote_work_kind,remote_work_id,updated_at,error_sanitized,provider_order_id,checkout_url); L; includes V57 owner-CAS updates and stuck-marker timestamp claim | H, V4/V57; no owner transfer established here | `commerce/infrastructure/mporders/MpCheckoutAttemptService.kt:137,156,196,250,271,312`; application worker :183,345 |
| `mp_order_notification_inbox` | S/I; no U/D | H, V4 | `MpOrderInboxService.kt:85`; immutable trigger V4 tail |
| `mp_order_notification_processing` | S/I; U(status,locked_by,lease_expires_at,attempt_count,last_error,updated_at); L | H, V4 | `MpOrderInboxService.kt:101`; `MpOrderApplicationWorker.kt:452-473` |
| `mp_order_commercial_applications` | S/I; no U/D | H, V4 | `MpOrderApplicationWorker.kt:194,365`; V4 immutable trigger |
| `mp_order_incidents`, `mp_order_reversal_cases` | S/I observed; no main Kotlin U/D found; external/admin consumers unknown | H, V4 | `MpOrderApplicationWorker.kt:186,218,407`; `JdbcOrderProjection.kt:119` |
| `mp_order_payment_transactions` | S/I; U(status,status_detail,amount_paid,updated_at) through upsert | H, V4 | `MpOrderApplicationWorker.kt:421-424` ON CONFLICT DO UPDATE |
| `mp_verified_business_events`, `mp_order_outbox` | I plus SELECT of RETURNING id; other read consumers pending; no U/D | H, V4 | `MpOrderApplicationWorker.kt:434-442`; V4 immutable triggers |
| `mp_order_outbox_delivery` | I observed; outbound/other consumers pending; no speculative U | H, V4 | `MpOrderApplicationWorker.kt:447` |
| `channel_accounts` | S/I; U(account_key) no-op upsert in JdbcPromoService:47-49; no other main Kotlin UPDATE found | H, V1 | `commerce/infrastructure/JdbcMercadoLibreService.kt`; `JdbcPromoService.kt` |
| `channel_listings` | S/I; U(variant_id,manual_intervention_required,observed_quantity,updated_at) observed; complete union pending | H, V1 | `JdbcMercadoLibreService.kt:43`; `InboxApplicationWorker.kt:88,95`; BlackStore projection also updates |
| `ml_notification_inbox` | S/I; no U/D | H, V1 | `JdbcMercadoLibreService.kt:67`; worker :44-48 |
| `ml_notification_processing` | S/I; U(status,locked_by,lease_expires_at,attempt_count,last_error,updated_at); L | H, V1 | `JdbcMercadoLibreService.kt:69`; `InboxApplicationWorker.kt:120-165` |
| `channel_sales` | S/I; no observed U/D | H, V1 | `InboxApplicationWorker.kt:108` and ML projection |
| `channel_outbox` | I observed; SELECT/read-delivery consumers pending; no U/D on immutable payload | H, V1 | `InboxApplicationWorker.kt:112`; BlackStore projection |
| `reconciliation_runs` | I observed; read consumers pending | H, V1 | `InboxApplicationWorker.kt:71` |
| `channel_price_policies` | S/I; U(status,approved_by,approved_at); L | H, V1 | `commerce/infrastructure/JdbcPromoService.kt:28,68-79` |
| `universal_profile_imports` | I(profile_name,profile_version,core_compatibility,diff_snapshot,merge_selection,imported_by); no main Kotlin S/U/D observed | H, V1:53 | `commerce/infrastructure/JdbcProfileService.kt:57-63`; shared home upsert/audit also apply |

`InboxApplicationWorker.kt:120-165` interpolates processing-table names, but
its exact allowlist is `ml_notification_processing`. Do not infer generic
processing-table privileges. V57 and `StuckMarkerRecoverDriver` require an
additional remote-work ownership/column census before this MP section closes.
External provider calls/activation remain separately gated.

## Catalog, media, content, offers and branding

| Exact relation | Observed operation / restriction | Owner evidence | Caller / evidence |
| --- | --- | --- | --- |
| `brands`, `categories` | S/I; U(name,slug,updated_at); no observed D | H, V1 | `catalog/infrastructure/CatalogService.kt:30,166-173`: bounded dynamic names, including writers |
| `products` | S/I; U(brand_id,category_id,name,description,base_price,status,updated_at,option_schema_revision) observed; has_option_schema and all-writer union pending; L | H, V1/V24 | `CatalogService.kt:66,70,153`; INVOKER V24:88 |
| `product_variants` | S/I; U(label,active,updated_at,base_price_override,attributes,attribute_order) observed; option-writer union pending; L | H, V1/V24 | `CatalogService.kt:67,91,115,129-136`; V26:15-18; BlackStore lock :433 |
| `product_images` | S/I; U(sort_order,is_primary,alt_text); D | H, V1/V27 | `CatalogService.kt:94-95`; `catalog/infrastructure/media/JdbcMediaCompositionRepository.kt` |
| `product_option_axes`, `product_option_values`, `variant_option_values` | Published S/I/U/D; per-column narrowing unresolved | H, V24 | V25:5-26; `catalog/infrastructure/JdbcProductOptionWriter.kt` |
| `variant_option_vectors`, `product_option_validation_guard` | Published S/I/U/D needed by INVOKER trigger protocol; complete operation/column minimization unresolved | H, V24 | V24:82,88,100-145; V25:16-22 |
| `catalog_schema_compatibility_version` | S only; artifact marker 3, not Flyway version | H, V24 and marker evolution | V25:14; runtime launcher compatibility interlock |
| `catalog_media_drafts`, `media_assets`, `media_upload_commands`, `variant_images` | Published S/I/U/D; actual cleanup/composition column union unresolved | H, V27 | V27:349-360; `catalog/infrastructure/media/JdbcMediaCommandRepository.kt`, cleanup/composition repositories |
| `media_delete_commands` | Published S/I/U/D; column minimization pending | H, V28 | V28:69-73 |
| `catalog_media_product_creation_commands` | Published S/I/U; no D | H, V30 | V30:49-58; `JdbcMediaProductCreationRepository.kt` |
| `offers` | S/I; U(status,approved_by,approved_at); L | H, V1 | `offers/infrastructure/JdbcOfferRepository.kt:36,66-70` |
| `offer_products` | S/I; no observed U/D | H, V1 | `JdbcOfferRepository.kt:43,83` |
| `home_content_sections` | S/I/D; U(content,active,sort_order,updated_by,updated_at) in mergeSelected upsert :100-104; replacement itself uses D/I | H, V1 | `content/infrastructure/JdbcHomeContentRepository.kt:59-62,100` |
| `home_content_compositions` | S; U(revision,updated_at); L | H, V13 | same repository :68,109; V13:10 published S/U |
| `installation_settings` | S; U(business_name,logo_url,primary_color,on_primary_color,branding_revision,updated_at); profile import uses home merge, no settings mutation observed; L | H, V1/V23 | `branding/infrastructure/JdbcMerchantBrandingRepository.kt:16,21,26-29` |
| `customer_favorites` | S/I/D; no U | H, V12 | `favorites/infrastructure/JdbcFavoriteRepository.kt:50,57`; V12:9 |

V24 trigger functions `mark_product_option_validation()`,
`validate_product_option_schema()`, `protect_product_option_validation_guard()`
execute as INVOKER; V26:4-11 pins their search paths. V24:82 inserts a guard,
:88 performs a no-op product UPDATE, :135-145 rebuilds vectors and removes
guards. Application SQL alone cannot supply their ACL matrix. Do not grant
runtime direct EXECUTE on trigger helpers merely because they are invoked by
existing triggers.

V28:62-73 `catalog_media_owner_exists(BIGINT)` is SECURITY DEFINER with
`search_path=pg_catalog,public`, explicit runtime X and PUBLIC revoke. **Its
owner remains H**: this audit found no OWNER TO for that function. A legacy
privileged Flyway executor may therefore remain its definer owner. Future
normalization requires actual-owner evidence and authorized transfer, not a
runtime workaround.

## Notifications and calendar — published bounded ACL baseline

The following rows reproduce published ACL intent, not a complete caller or
column-use proof. Normal real-login smoke tests and trigger dependencies must
still reconcile them with the whole-datasource manifest.

| Exact relation | Existing published runtime privilege | Owner evidence | Migration evidence |
| --- | --- | --- | --- |
| `notification_alerts` | S/I; U(lifecycle,revision) | H | V33:120-123 |
| `notification_source_events`, `notification_command_receipts`, `notification_lifecycle_audit` | S/I; no U/D | H | V33:120-123 |
| `notification_command_bindings`, `notification_email_delivery_evidence` | S; no direct I/U/D | H | V35:262-267 |
| `notification_email_preferences` | S/I; U(state,revision,categories,severities,email_version,email_digest,consented_at) | H | V35:264-265 |
| `notification_email_preference_receipts`, `notification_email_preference_audit`, `notification_email_outbox` | S/I; no U/D | H | V35:264 |
| `notification_email_delivery` | S/I; U(state,attempts,lease_owner,lease_until,handoff_started_at,available_at,terminal_at,updated_at,reason) | H | V35:264,266 |
| `calendar_events` | S/I; U(revision,definition_revision,lifecycle,snapshot) | H | V36:260-265 |
| `calendar_definitions`, `calendar_reminder_rules`, `calendar_preflights`, `calendar_command_receipts`, `calendar_audit`, `calendar_command_bindings`, `calendar_preflight_requests` | S/I; no U/D | H | V36:260-265 |
| `calendar_reminder_occurrences` | S/I; no direct U/D; lease/handoff through named functions | H | V36:261; V38:173; V39:214 |
| `calendar_reminder_switch`, `calendar_switch_command_receipts`, `calendar_switch_audit` | S; no direct I/U/D | H | V36:264; V37:168-170 |
| `calendar_occurrence_handoffs` | S; no direct I/U/D | M, V39:206 | V39:206,212-214 |

## Loyalty and dormant authority

| Exact relation | Published ordinary runtime boundary | Owner evidence | Evidence |
| --- | --- | --- | --- |
| `loyalty_wallets`, `loyalty_source_applications`, `loyalty_ledger`, `loyalty_lots`, `loyalty_lot_partitions`, `loyalty_allocation_events`, `loyalty_command_bindings`, `loyalty_command_receipts`, `loyalty_audit` | S only; no DML/TRUNCATE | H; V41 grants ALL to migrator, not OWNER TO | V41 final ACL block |
| `loyalty_reservations`, `loyalty_reservation_allocations`, `loyalty_reservation_states`, `loyalty_reservation_history` | S only; no DML/TRUNCATE | H | V42:167-171 |
| `loyalty_reservation_command_results` | S only | H | V43:355-357 |
| `catalog_loyalty_price_profiles`, `loyalty_quote_snapshots`, `loyalty_quote_lines`, `loyalty_order_snapshots`, `loyalty_order_lines`, `loyalty_checkout_bindings`, `catalog_loyalty_price_profile_heads` | S only | H; view owner also requires census | V44:357-367 dynamic ACL set |
| `loyalty_price_profile_audit` | S only | H | V47:25-27 |
| `loyalty_unpaid_retry_fences` | S only; no direct I/U/D/TRUNCATE; MP retry readers observed | M, V49:52; actual catalog still required | V49:53-56; MpCheckoutAttemptService:398; MpOrderApplicationWorker:379 |

V48-V57 add terminal, projection, reconciliation and ownership-evidence
objects/functions. Their exact new relation set and final function signatures
are enumerated in the linked static receipt. Actual ownership/effective ACLs
and full trigger-side column dependencies remain open. V50 and
V56 contain named dynamic OWNER TO/revoke loops; V48 explicitly owns selected
functions. Preserve the published absence of ordinary runtime loyalty DML
and dormant writer EXECUTE, including
`loyalty_terminal_settle_v1(JSONB)` and
`loyalty_project_unbound_earning(UUID,BIGINT,BIGINT,VARCHAR)`. The existence of
a dormant Kotlin adapter is not an authorized caller or grant rationale.

## Existing BlackStore adapter references — no activation

| Exact relation | Observed SQL operation; not activation authority | Owner evidence | Evidence |
| --- | --- | --- | --- |
| `blackstore_companions` | S in adapter; published V5 S/I/U/D must be reconciled with admin consumers | H | V5:132; `blackstore/JdbcBlackStoreSagaEngine.kt` |
| `blackstore_companion_credentials` | Published V5 S/I/U/D; consumer/column census remains open | H | V5:132 |
| `blackstore_integration_operations` | S/I; U(state,reservation_ref,receipt,expires_at,updated_at); D for purge/terminal cleanup; L | H | `JdbcBlackStoreSagaEngine.kt:50,173,202,251,314,393,481` |
| `blackstore_integration_reservation_lines` | S/I/D; no observed U | H | same :153,313,480 |
| `blackstore_integration_operation_tombstones` | S/I; no observed U/D | H | same :299 |
| `blackstore_catalog_cursors` | S/I; U(catalog_version,expires_at) through upsert :140-143; no main Kotlin DELETE found | H | `blackstore/JdbcBlackStoreCatalogQuery.kt` |

Shared SQL also reads products, variants, images, installation settings and
channel listings; updates inventory balances/reservations and listings; and
inserts ledger/outbox. `JdbcBlackStoreSagaEngine.kt:433` locks variants. Shared
objects are listed in their owning-domain sections. Freeze per-capability
callers before deciding whether dormant-only relations need runtime ACLs.

## Named callable function baseline and unresolved signature census

These are directly observed normal calls or published callable contracts.
Preserve exact overload identity; name-prefix grants are prohibited.

| Exact function signature | Runtime boundary / owner | Evidence |
| --- | --- | --- |
| `shred_identity_message_secret(UUID)` | X; M; no direct secret DELETE | V19:207-209 |
| `catalog_media_owner_exists(BIGINT)` | X; H, ownership remediation prerequisite | V28:62-73 |
| `notification_admin_authorized(BIGINT,UUID)` | X; M | V33:117-119 |
| `notification_read_authorized(BIGINT,UUID)` | X; M | V34:19-21 |
| `notification_email_account(BIGINT)` | X; M | V35:254,261 |
| `notification_email_begin_handoff(UUID,UUID,INTEGER,TIMESTAMPTZ,TIMESTAMPTZ)` | X; M | V35:259-261 |
| `calendar_admin_authorized(BIGINT,UUID)`, `calendar_lock_preflight(UUID)` | X; M | V36:192-202 |
| `calendar_lock_reminder_switch()` | X; M | V37:132-138 |
| `calendar_record_switch_command(BIGINT,UUID,UUID,TEXT,BIGINT,JSONB,TEXT,TEXT,JSONB,JSONB,TIMESTAMPTZ)` | X; M | V37:145-166 |
| `calendar_lock_due_occurrences(TIMESTAMPTZ,INTEGER)` | X; M | V38 final owner/ACL block |
| `calendar_lease_occurrence(UUID,TEXT,INTEGER,UUID,TIMESTAMPTZ,TIMESTAMPTZ)` | X; M | same |
| `calendar_skip_occurrence(UUID,TEXT,INTEGER,UUID,TEXT,TIMESTAMPTZ)` | X; M | same |
| `calendar_exhaust_occurrence(UUID,UUID,INTEGER,TIMESTAMPTZ)` | X; M | same |
| `calendar_settle_occurrence_failure(UUID,UUID,INTEGER,TEXT,TIMESTAMPTZ)` | X; M | same |
| `calendar_lock_occurrence(UUID)`, `calendar_skip_leased_occurrence(UUID,UUID,INTEGER,TEXT,TIMESTAMPTZ)`, `calendar_complete_occurrence_handoff(UUID,UUID,INTEGER,UUID,TIMESTAMPTZ)` | X; M | V39:209-219 |
| `calendar_reminder_runtime_admission()` | X; M; deployed owner verification remains open | V40:41-43 |
| `loyalty_admin_authorized(BIGINT,UUID)` | X; M | V41 final owner/ACL block |
| `loyalty_admission_context(TEXT)` | X; M | V46:69-71 |
| `loyalty_customer_read_wallet(BIGINT,UUID)`, `loyalty_customer_read_reservation(BIGINT,UUID,UUID)`, `loyalty_customer_record_rejection(BIGINT,UUID,UUID,BIGINT,VARCHAR,VARCHAR)` | X; M | V46:388-395 |
| `loyalty_customer_cancel_reservation(BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR)`, `loyalty_customer_read_receipt(BIGINT,UUID,UUID)` | X; M | V46:527-529,558-560 |
| `loyalty_lock_checkout_catalog(BIGINT,UUID,BIGINT[])`, `loyalty_prepare_checkout(BIGINT,UUID,UUID,BIGINT,VARCHAR)` | X; M | V45:240-246 |
| `loyalty_freeze_checkout(BIGINT,UUID,UUID,BIGINT,BIGINT,BIGINT,VARCHAR,JSONB,VARCHAR)` | X; M | V45:248-250 |
| `loyalty_quote_checkout_reservation(BIGINT,UUID,UUID,UUID,BIGINT,BIGINT,BIGINT,BIGINT,BIGINT,BOOLEAN,VARCHAR,VARCHAR,VARCHAR,JSONB)` | X; M | V45:252-254 |
| `loyalty_read_price_profile_command(BIGINT,UUID,UUID)`, `loyalty_append_price_profile(BIGINT,UUID,UUID,BIGINT,TEXT,BIGINT,BIGINT,BIGINT,BIGINT,TEXT,TEXT,TEXT)` | X; M | V47:130-133 |

V10:209-213,228-231 explicitly owns the following four signatures as M and
grants runtime X: `capability_session_change_configuration(BIGINT,UUID,VARCHAR,INTEGER,VARCHAR,JSONB,UUID,VARCHAR)`,
`capability_session_create_kill_switch(BIGINT,UUID,VARCHAR,VARCHAR,VARCHAR,VARCHAR,TIMESTAMPTZ,VARCHAR,UUID)`,
`capability_session_remove_kill_switch(BIGINT,UUID,VARCHAR,BIGINT,VARCHAR,UUID)`,
`capability_session_replace_kill_switch(BIGINT,UUID,VARCHAR,BIGINT,VARCHAR,VARCHAR,TIMESTAMPTZ,VARCHAR,UUID)`.
Its :215-222 retires direct helper/legacy overload access. Complete caller
evidence and denied-overload enumeration remain pending. V43:365-377
reserves its seven lower-level quote/reservation helper signatures to
migrator, not runtime. Internal helpers, trigger functions and dormant
terminal/projection functions need an exact **negative** signature inventory,
including PUBLIC and inherited execution. This document does not replace it
with a name-pattern assertion. Built-in advisory/time/hash/JSON functions
also need the database-level effective-access baseline, not extra grants on
application helpers.

## Sequences and ownership transfer authority

| Exact sequence set or historical source | Observed published ACL / unresolved minimum | Owner |
| --- | --- | --- |
| `product_option_axes_id_seq`, `product_option_values_id_seq` | runtime USAGE/SELECT, V25:24-27 | H; inspect sequence dependency and owner |
| `product_variants_id_seq`, `audit_events_id_seq` | runtime USAGE/SELECT, V26:18 | H |
| `product_images_id_seq` | runtime USAGE/SELECT, V27:354 | H |
| `products_id_seq`, `product_variants_id_seq`, `product_images_id_seq`, `inventory_ledger_id_seq`, `audit_events_id_seq` | runtime USAGE/SELECT, V30:54-57; overlaps above are historical grants on the same objects | H |
| `loyalty_wallets_id_seq`, `loyalty_ledger_id_seq`, `loyalty_lots_id_seq` | runtime/PUBLIC revoked, migrator ALL; V41 final ACL | H; ALL is not ownership |
| `catalog_loyalty_price_profiles_id_seq` | runtime/PUBLIC revoked; migrator USAGE/SELECT; V44:438-439 | H |

V5:133, V6:110 and V15:66 historically grant runtime USAGE/SELECT on **all
then-existing public sequences**. V3:6-7,142-143, V5:134-135 and V6:111-112
grant migrator privileges on all then-existing tables/sequences. Preserve
their published bytes; do not reproduce those statements as the new policy.
Expand their effects from the final catalog into exact object rows before
revoking or claiming an allowlist. Ownership, attached identity sequences,
views and functions all require their own evidence.

No direct `nextval`, `currval`, `setval`, SERIAL or explicit CREATE SEQUENCE
was found by the main Kotlin/SQL search; identifiers inspected use identity
columns. This is not proof that sequence USAGE/SELECT is required or absent:
test actual inserts, triggers, deferred checks and any omitted code paths
under the real login before choosing a narrower sequence policy. Runtime
must not obtain sequence UPDATE/setval authority.

## PUBLIC, inheritance and historical-owner checks still required

1. V3:2-3 creates missing runtime/migrator NOLOGIN roles only. It neither
   normalizes existing flags nor removes memberships, SET/ADMIN paths,
   database ownership, schema ownership or relation/function ownership.
2. No ALTER DEFAULT PRIVILEGES policy was found in main migrations. Actual
   creator-specific defaults and PUBLIC ACLs must be inspected, including
   functions left with default PUBLIC execution. Do not assume a clean
   database's defaults describe an upgraded installation.
3. V3:138-141 initially grants PUBLIC execution of legacy capability writers;
   V9/V10 revoke it. Assert final exact overload ACLs after all migrations;
   reading the V3 grant alone or a later explicit ACL alone is insufficient.
4. Capture database/schema ACLs; relation owners/ACLs and column ACLs;
   sequence owners/dependencies/ACLs; function owners, signatures, security
   mode, search_path and ACLs; role flags; pg_auth_members options and
   transitive INHERIT/SET/ADMIN reachability; and relevant default ACLs.
   Account for implicit owner authority and PUBLIC, not only ACL rows.
5. Every needed owner transfer must identify the actual current owner and
   the authorized offline executor able to perform that transfer. A GRANT
   ALL to migrator does not prove ALTER/OWNER TO/role-provisioning authority.
   Fail closed on unexpected owners rather than blanket REASSIGN OWNED.

## Existing test assumptions that must be reconciled explicitly

- `backend/src/test/kotlin/com/storecore/notification/NotificationEmailIntegrationTest.kt:289`
  asserts runtime has no SELECT on users. Full normal identity login does
  read users. Preserve that historical assertion for its schema checkpoint
  or revise the post-cutover contract deliberately; do not conceal the
  difference with a test fixture grant or falsely claim both boundaries.
- `backend/src/test/kotlin/com/storecore/configuration/CapabilityTask003Test.kt:51,118`
  grants migrator SELECT on users, roles, user_roles and identity_sessions.
  This is test-only authority, not evidence the upgrade owns/grants them.
- Existing wrapper tests commonly connect as the container owner and SET
  ROLE runtime. They are useful historical schema tests but cannot prove
  `session_user=current_user=storecore_runtime`, direct-login confinement,
  reconnect/pool behavior or absence of owner fallback.
- The first-slice RED evidence uses test-only commerce grants. Keep its
  behavioral result distinct from the bare-migration/full-datasource ACL
  gate. A historical test passing after GRANT is not an R0A completion.

## Bounded implementation/test split and exit gate

1. **Complete and review the census first.** Resolve every H/U(?) entry,
   unnamed sequence/signature set and remaining
   caller/column/trigger dependencies. The linked static receipt names overview,
   created-order reporting, profile import, MP remote work, catalog cleanup and
   the V48-V57 relation/function deny inventory; it does not prove effective ACLs
   or close their full SELECT/INSERT/trigger column minimization. No main-Kotlin
   reversal-administration UPDATE was found; external consumers stay unknown.
   Classify ordinary, offline and
   dormant-only consumers. Record explicit negative privileges alongside
   each approved operation. R0A remains pending while any required census
   is open; this document alone is not permission to write a migration.
2. **Prove offline upgrade authority.** Fresh and historical mixed-owner
   installations must provide an authorized non-runtime executor for each
   named operation. No runtime credentials, owner membership, privileged
   runtime startup, blanket reownership or edits to published migrations.
3. **Reserve/review a forward cut only through the parent amendment.** Once
   approved, normalize only named owners/ACLs, remove unintended effective
   privileges and retain approved bounded function calls. No ALL TABLES,
   ALL SEQUENCES, broad defaults or speculative dormant grants. This file
   reserves no version and changes no published V58/V59 decision.
4. **Test real-login normal paths** on fresh install and historical upgrade:
   identity issuance/recovery/revocation/CSRF, customer/address, cart/upsert,
   checkout/replay, catalog facets/options/media including commit-time
   triggers, content/offers/branding/favorites, inventory/RMA/fulfillment,
   MP/ML local worker paths, notifications/calendar and approved loyalty
   functions. Existing inactive adapters can have SQL/deny probes without
   activating connectors. No fixture GRANT or privileged SET ROLE may make
   these tests pass.
5. **Test negatives and lifecycle identity:** pool borrow/reuse/reconnect,
   denied migration/bootstrap at runtime, no owner/SET/ADMIN escape, no role
   assignment, schema mutation, immutable-evidence mutation, internal helper
   or dormant settlement/projection EXECUTE, PUBLIC/inherited bypass or
   sequence setval. Preserve R0C races and the separate commerce lock proof.
6. Only the reviewed manifest, authorized upgrade proof and honest real-login
   gates can close R0A. R0B/R0C/R1 and E33-L GREEN/activation remain separate
   gates; this SDD follow-on grants none of them.
