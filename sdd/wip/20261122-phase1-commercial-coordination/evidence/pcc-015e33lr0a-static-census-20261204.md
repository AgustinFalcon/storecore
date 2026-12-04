# PCC-015E33LR0A — static source census, 2026-12-04

Status: **partial static census; R0A pending**. Base inspected:
`d1814e2272176640cc9acb7afd764f6d5e2004e2` (master merge of #577).
Branch: `docs/storecore-r0a-static-census-20261204`.
Documentation only; no DB connection, executable SQL, roles, migration changes,
runtime credentials, connector activation, push or PR. No new GO is claimed.
The parent [manifest](../3-tasks/e33l-r0a-acl-manifest.md) remains the gate.

Paths below are relative to `backend/src/main/`; Kotlin shorthand starts at
`kotlin/com/storecore/`; Vn denotes the exact Vn migration in
`resources/db/migration/`. Line references refer to the inspected base.
`M` is explicit published OWNER TO storecore_migrator, **not observed deployed
ownership**. `H` leaves the historical/actual owner unknown. A GRANT is never
substituted for OWNER TO. No effective inherited/PUBLIC/catalog ACL is inferred.

## Checks — scope and reproducibility

Read AGENTS.md, sdd/STATUS.md, PROJECT.md, PATTERNS.md, the parent R0 decision
and the manifest before editing. Inspected all main Kotlin sources with rg
for each changed relation's SQL and all V48-V57 declarations/ACL blocks;
followed earlier migrations for replacement-function ownership and revokes.
This is a bounded source census, not PostgreSQL parsing or an effective-access
proof. Dynamic SQL, trigger/commit-time dependencies and SELECT/INSERT column
minimization still require statement-by-statement follow-up and real-login tests.

SDD-kit check attempted with Git Bash:
`C:/Users/agustin/.sdd-kit/tools/validation/validate-spec-conflicts.sh sdd/wip/20261122-phase1-commercial-coordination blocking --json`.
It **failed before validation**, exit 1: missing
`tools/shared/validator-utils.sh`; its first line also contains a BOM that Bash
reports as an invalid shebang command. Local installation has only five tool
files and lacks the required utility. This is tooling availability evidence,
not a conflict finding or a passed gate. No shared kit files were modified.
The relationship auditor was not used because it backfills UUIDs in other WIPs.

Follow-up validation used the complete desktop kit at
`C:/Users/agustin/Desktop/skills/sdd-kit/tools/validation/validate-spec-conflicts.sh`
without modifying either kit. JSON mode exited 1 because `jq` is absent from
Git Bash. Text blocking mode completed and exited 1 with one candidate:
`ENTITY: the` in `sdd/wip/20261202-checkout-line-identity/2-technical/spec.md`.
The **identical** candidate and exit 1 occurred when running the same command
on the pre-census `#578` branch/head, so this is a pre-existing broad-spec
validator result, not a newly introduced R0A conflict. No validator PASS is
claimed and no unrelated spec was edited to silence the heuristic.

Alternative documentary checks: git diff --check, documentation-only path
allowlist, relative Markdown-link existence, and coverage of every V48-V57
CREATE TABLE/function signature against the inventory below. Results are
recorded at the end after execution. No application test is claimed.

## Column unions and caller corrections

These are observed main-Kotlin UPDATE target unions, including no-op upserts.
They do not choose locking-column grants or claim minimum SELECT/INSERT ACLs.
The main manifest records operations; negatives below constrain interpretation.

- `identity_sessions`: U(last_seen_at,idle_expires_at,revoked_at,revocation_kind,
  revoked_by_customer_id,revoked_by_user_id,revocation_correlation_id,revoked_reason).
  `identity/infrastructure/persistence/JdbcIdentityService.kt:184-224,320-321`,
  `JdbcRecoveryRepository.kt:83-86` and
  `customers/infrastructure/JdbcCustomerAdministrationRepository.kt:64-67`.
  No main-Kotlin DELETE observed; ordinary callers do not gain user-role writes.
- `unified_access_challenges`: U(consumed_at),
  `identity/infrastructure/persistence/JdbcAccessChallengeStore.kt:101-103`.
  `identity_message_delivery`: U(state,attempts,lease_owner,lease_until,updated_at,
  handoff_started_at,last_error,terminal_at,available_at),
  `JdbcIdentityDeliveryQueue.kt:38-39,103-106,131-132,151-154`.
  No main-Kotlin DELETE observed for either relation. Trigger-dependent secret
  erasure is still a bounded-function/trigger operation, not direct DELETE.
- `payments`: U(status,updated_at),
  `commerce/infrastructure/mporders/MpOrderApplicationWorker.kt:179,356`.
  `commerce/infrastructure/JdbcPaymentService.kt:13-14` rejects the retired
  notification entry and executes no SQL; it supplies no extra ACL rationale.
- `mp_checkout_attempts`: U(state,remote_work_kind,remote_work_id,updated_at,
  error_sanitized,provider_order_id,checkout_url),
  `commerce/infrastructure/mporders/MpCheckoutAttemptService.kt:156-158,196-199,
  271-274,312-366`; `MpOrderApplicationWorker.kt:183,345-348`;
  `StuckMarkerRecoverDriver.kt:53-57` updates only updated_at in its claim.
  No DML authority on loyalty follows from these commerce writers.
- `mp_order_payment_transactions`: U(status,status_detail,amount_paid,updated_at),
  `MpOrderApplicationWorker.kt:421-425`, including ON CONFLICT. No observed D.
- `channel_accounts`: U(account_key), the no-op upsert in
  `commerce/infrastructure/JdbcPromoService.kt:47-49`. The INSERT/RETURNING path
  still needs account_key/id read authority. No other main-Kotlin UPDATE found.
  `channel_price_policies`: U(status,approved_by,approved_at), same file :76-78.
- `home_content_sections`: U(content,active,sort_order,updated_by,updated_at),
  `content/infrastructure/JdbcHomeContentRepository.kt:100-104` in mergeSelected.
  Replacement :59-62 uses DELETE/INSERT; it does not erase the distinct upsert
  obligation. `commerce/infrastructure/JdbcProfileService.kt:50-63` delegates
  selected home merge, inserts `universal_profile_imports` with columns
  (profile_name,profile_version,core_compatibility,diff_snapshot,merge_selection,
  imported_by), and appends audit; :134 reads home sections for diff.
  `universal_profile_imports` is H (V1:53), ordinary I observed, no main-Kotlin
  S/U/D observed. Profile import does not update installation_settings.
- `product_images`: U(sort_order,is_primary,alt_text),
  `catalog/infrastructure/media/JdbcMediaCompositionRepository.kt:111,127-128`.
- `blackstore_integration_operations`: U(state,reservation_ref,receipt,expires_at,
  updated_at), `blackstore/JdbcBlackStoreSagaEngine.kt:173-175,202,393`.
  `blackstore_catalog_cursors`: U(catalog_version,expires_at),
  `blackstore/JdbcBlackStoreCatalogQuery.kt:140-143`. No main-Kotlin cursor DELETE
  found. These SQL consumers do not authorize integration activation.

## Remaining read consumers now named

- `overview/infrastructure/JdbcOverviewRepository.kt:22-210`: S on
  installation_settings, customers, orders, payments, products, product_variants,
  inventory_balances, mp_order_commercial_applications, mp_checkout_attempts,
  mp_order_reversal_cases, mp_order_incidents and shipments. No DML/row-lock
  statement observed in this repository.
- `channelreporting/infrastructure/JdbcStoreCoreCreatedOrderReportRepository.kt:
  112-729`: S on installation_settings, orders, order_items, payments,
  mp_order_commercial_applications, mp_checkout_attempts, mp_order_reversal_cases,
  mp_order_incidents, loyalty_order_snapshots, loyalty_order_lines,
  inventory_ledger, products, product_variants, inventory_balances, returns,
  return_items, rma_disposition_commands, module_configurations,
  blackstore_companions, blackstore_integration_operations and
  blackstore_integration_operation_tombstones. No DML/row-lock statement
  observed. BlackStore report reads do not activate an adapter.
- `mp_order_reversal_cases` and `mp_order_incidents` are read by both reports and
  `commerce/infrastructure/JdbcOrderProjection.kt:73,115-119` and
  `JdbcFulfillmentEvidence.kt:30-31`. Worker INSERTs remain :169,186,218,407.
  No UPDATE/DELETE found across main Kotlin for either relation. An external
  or future reversal administrator is **unknown**, not an assumed runtime grant.
- `catalog/infrastructure/media/JdbcMediaDraftCleanupRepository.kt:20-95`:
  catalog_media_drafts S/U(state)/L; media_assets S/U(state,failure_code,
  delete_requested_at,updated_at)/L; media_upload_commands S/U(state,lease_owner,
  lease_until,outcome,result,fence_version,updated_at)/L; media_delete_commands
  S/I(asset_id,purpose,available_at)/L; product_images S(media_asset_id).
  No DELETE appears in this cleanup repository. These are cleanup-only unions;
  they do not close the media command/composition/trigger whole-relation union.

## V48-V57 new relations — exact published intent

Every CREATE TABLE in this interval is named here (18 relations); none adds a
sequence or view. V57 only extends mp_checkout_attempts columns/constraints.
All deny rows describe direct published PUBLIC/runtime ACL intent, not effective
access through owner authority or memberships in a deployed database.

| Relation | Owner evidence | Direct PUBLIC/runtime ACL intent |
| --- | --- | --- |
| `loyalty_terminal_authority_witnesses` | H; V48:4,148-149 grants ALL to migrator only | all revoked V48:148; no runtime S/DML |
| `loyalty_terminal_authority_attempts` | H; V48:29,148-149 | all revoked V48:148; no runtime S/DML |
| `loyalty_accredited_earning_outcomes` | H; V48:38,148-149 | all revoked V48:148; no runtime S/DML |
| `loyalty_unpaid_retry_fences` | M, V49:52 | all revoked then runtime S only V49:53-54 |
| `loyalty_earning_projections` | M, V50:110-114 | all revoked V50:114 |
| `loyalty_projection_receipts` | M, V50:110-114 | all revoked V50:114 |
| `loyalty_projection_audit` | M, V50:110-114 | all revoked V50:114 |
| `loyalty_projection_cases` | M, V50:179-183 | all revoked V50:183 |
| `loyalty_projection_case_evidence` | M, V50:179-183 | all revoked V50:183 |
| `loyalty_settlement_receipts` | M, V51:395-399 | all revoked V51:399; V53:9-11 labels V51_SCAFFOLD |
| `loyalty_settlement_audit` | M, V51:395-399 | all revoked V51:399; V53:9-11 labels V51_SCAFFOLD |
| `loyalty_reconciliation_cases` | M, V51:395-399 | all revoked V51:399; V53:9-11 labels V51_SCAFFOLD |
| `loyalty_reconciliation_case_events` | M, V51:395-399 | all revoked V51:399; V53:9-11 labels V51_SCAFFOLD |
| `loyalty_terminal_settlement_receipts_e30` | M, V56:147-155 | all revoked V56:155 |
| `loyalty_terminal_settlement_audit_e30` | M, V56:147-155 | all revoked V56:155 |
| `loyalty_terminal_settlement_cases_e30` | M, V56:161 | all revoked V56:162 |
| `loyalty_terminal_settlement_case_events_e30` | M, V56:147-155 | all revoked V56:155 |
| `loyalty_terminal_effect_claims_e30` | M, V56:147-155 | all revoked V56:155 |

Fence ordinary S callers: MpCheckoutAttemptService.kt:398 and
MpOrderApplicationWorker.kt:379. Its INSERTs belong to the dormant SQL writer;
there is no main-Kotlin fence DML. Other relations above are dormant structural,
projection, settlement or trigger evidence; their existence supplies no ordinary
runtime S/DML grant. Trigger bodies and the owner-authorized writer use shared
commerce/loyalty relations under their own execution contexts.

## V48-V57 function signature inventory — final definition and owner evidence

One row per distinct signature created or replaced in V48-V57, retaining the
last definition within that interval. Earlier M assignments are retained only
when an explicit ALTER FUNCTION OWNER TO exists; replacements do not create a
new owner. H entries are not normalized by inference. All signatures below
have published direct X revoked from PUBLIC/storecore_runtime; the last column
locates the explicit revoke, including earlier migrations for replaced helpers.
This is a negative direct-call census: it is never an application allowlist.

| Signature in public | Last definition | Owner evidence | PUBLIC/runtime direct X revoke |
| --- | --- | --- | --- |
| `loyalty_assert_lot_closure(BIGINT)` | V51:174 | H; no explicit OWNER TO found | V42:170 |
| `loyalty_check_binding_state()` | V51:102 | H; no explicit OWNER TO found | V44:368 |
| `loyalty_check_earning_projection_closure()` | V50:53 | M, V50:118 | V50:121 |
| `loyalty_check_order_evidence()` | V51:122 | M, V45:11 | V44:368 |
| `loyalty_check_projection_case_closure()` | V50:139 | M, V50:150 | V50:151 |
| `loyalty_check_projection_case_evidence()` | V50:152 | M, V50:176 | V50:177 |
| `loyalty_check_projection_receipt_closure()` | V50:97 | M, V50:120 | V50:121 |
| `loyalty_check_reconciliation_closure()` | V51:368 | M, V51:410 | V51:411 |
| `loyalty_check_settlement_receipt_closure()` | V51:307 | M, V51:407 | V51:411 |
| `loyalty_check_terminal_attempts()` | V48:102 | M, V48:152 | V48:154 |
| `loyalty_guard_attempt_after_terminal_authority()` | V51:244 | M, V51:403 | V51:411 |
| `loyalty_project_unbound_earning(UUID,BIGINT,BIGINT,VARCHAR)` | V50:231 | M, V50:428 | V50:429 |
| `loyalty_projection_hash(TEXT[])` | V50:189 | M, V50:424 | V50:429 |
| `loyalty_projection_instant(TIMESTAMPTZ)` | V50:201 | M, V50:425 | V50:429 |
| `loyalty_projection_recorded_result(UUID)` | V50:209 | M, V50:426 | V50:429 |
| `loyalty_projection_source_valid(TEXT)` | V50:222 | M, V50:427 | V50:429 |
| `loyalty_protect_reservation_state()` | V51:68 | H; no explicit OWNER TO found | V42:170 |
| `loyalty_protect_terminal_case_e30()` | V56:125 | M, V56:141 | V56:142 |
| `loyalty_terminal_allocation_set_hash_v1(UUID)` | V56:439 | M, V56:1166 | V56:1172 |
| `loyalty_terminal_ars_minor_v1(NUMERIC,TEXT)` | V55:27 | M, V55:40 | V55:41 |
| `loyalty_terminal_attempt_membership_hash_v1(BIGINT,UUID)` | V56:448 | M, V56:1167 | V56:1172 |
| `loyalty_terminal_binding_hash_v1(UUID,BIGINT,BIGINT,TIMESTAMPTZ)` | V56:428 | M, V56:1164 | V56:1172 |
| `loyalty_terminal_case_wire_v1(JSONB)` | V55:284 | M, V55:299 | V55:300 |
| `loyalty_terminal_check_history_effect_e30()` | V56:308 | M, V56:1162 | V56:1172 |
| `loyalty_terminal_check_receipt_audit_e30()` | V56:232 | M, V56:1160 | V56:1172 |
| `loyalty_terminal_check_receipt_effect_e30()` | V56:373 | M, V56:1163 | V56:1172 |
| `loyalty_terminal_claim_history_e30()` | V56:181 | M, V56:1157 | V56:1172 |
| `loyalty_terminal_claim_redeem_alloc_e30()` | V56:212 | M, V56:1159 | V56:1172 |
| `loyalty_terminal_claim_redeem_ledger_e30()` | V56:194 | M, V56:1158 | V56:1172 |
| `loyalty_terminal_fields_v1(JSONB,TEXT[],TEXT[])` | V55:153 | M, V55:167 | V55:168 |
| `loyalty_terminal_final_evidence_hash_v1(BIGINT)` | V56:531 | M, V56:1170 | V56:1172 |
| `loyalty_terminal_force_creation_xid_e30()` | V56:260 | M, V56:266 | V56:267 |
| `loyalty_terminal_frame_hash_v1(TEXT[])` | V55:5 | M, V55:24 | V55:25 |
| `loyalty_terminal_instant_v1(TIMESTAMPTZ)` | V55:43 | M, V55:58 | V55:59 |
| `loyalty_terminal_observation_hash_v1(JSONB)` | V55:247 | M, V55:281 | V55:282 |
| `loyalty_terminal_parse_instant_v1(TEXT)` | V55:61 | M, V55:81 | V55:82 |
| `loyalty_terminal_rebuild_observation_v1(BIGINT,UUID)` | V56:463 | M, V56:1169 | V56:1172 |
| `loyalty_terminal_reject_late_reason_e30()` | V56:282 | M, V56:1161 | V56:1172 |
| `loyalty_terminal_release_disposition_hash_v1(BIGINT,UUID,BIGINT,BIGINT)` | V56:457 | M, V56:1168 | V56:1172 |
| `loyalty_terminal_request_hash_v1(JSONB)` | V55:170 | M, V55:205 | V55:206 |
| `loyalty_terminal_require_trigger_claim_e30()` | V56:166 | M, V56:174 | V56:175 |
| `loyalty_terminal_reservation_hash_v1(UUID,BIGINT,TEXT,BIGINT,TIMESTAMPTZ,TIMESTAMPTZ)` | V56:433 | M, V56:1165 | V56:1172 |
| `loyalty_terminal_result_wire_v1(JSONB,JSONB)` | V55:396 | M, V55:436 | V55:437 |
| `loyalty_terminal_row_frames_v1(JSONB,TEXT)` | V55:208 | M, V55:244 | V55:245 |
| `loyalty_terminal_settle_v1(JSONB)` | V56:565 | M, V56:1171 | V56:1172 |
| `loyalty_terminal_settle(UUID,BIGINT)` | V49:60 | M, V49:66 | V49:67 |
| `loyalty_terminal_shape_v1(JSONB,TEXT[])` | V55:84 | M, V55:94 | V55:95 |
| `loyalty_terminal_snapshot_wire_v1(JSONB,JSONB)` | V55:302 | M, V55:393 | V55:394 |
| `loyalty_terminal_value_v1(JSONB,TEXT,BOOLEAN)` | V55:97 | M, V55:150 | V55:151 |
| `loyalty_validate_earning_outcome()` | V48:122 | M, V48:153 | V48:154 |
| `loyalty_validate_earning_projection()` | V50:34 | M, V50:117 | V50:121 |
| `loyalty_validate_evidence()` | V51:21 | H; no explicit OWNER TO found | V41:230 |
| `loyalty_validate_projection_receipt()` | V50:84 | M, V50:119 | V50:121 |
| `loyalty_validate_reconciliation_case()` | V51:335 | M, V51:408 | V51:411 |
| `loyalty_validate_reconciliation_event()` | V51:349 | M, V51:409 | V51:411 |
| `loyalty_validate_reservation_history()` | V51:83 | H; no explicit OWNER TO found | V42:170 |
| `loyalty_validate_settlement_receipt()` | V51:293 | M, V51:406 | V51:411 |
| `loyalty_validate_terminal_attempt()` | V48:89 | M, V48:151 | V48:154 |
| `loyalty_validate_terminal_timestamp()` | V54:3 | M, V54:89 | V54:90 |
| `loyalty_validate_terminal_witness()` | V48:67 | M, V48:150 | V48:154 |
| `loyalty_validate_unpaid_retry_fence()` | V53:17 | M, V49:55 | V49:56 |
| `loyalty_withhold_credited_outcome_for_reversal()` | V51:257 | M, V51:404 | V51:411 |
| `loyalty_withhold_positive_issuance_for_reversal()` | V53:59 | M, V53:141 | V53:143 |
| `loyalty_withhold_projection_for_reversal()` | V51:267 | M, V51:405 | V51:411 |

The 64 signature rows include five H replacement helpers. The 59 M rows have
explicit published function-owner transfers. No runtime caller to
loyalty_terminal_settle_v1 was found in main Kotlin. The V50 projection caller
is `loyalty/infrastructure/JdbcLoyaltyEarningProjection.kt:11-22`, explicitly
dormant and constructed without a component annotation; no activation or X grant
follows from that adapter. V49's UUID/BIGINT stub remains distinct from V56's
JSONB entrypoint. V51:8 changes the old stub's search_path without replacing
its body. Function security modes, final search_path and full SQL-body
column/lock dependencies must still be reconciled separately before an ACL cut.

## Open inputs — catalog and implementation gates

- Actual database/schema/relation/view/sequence/function owners and owner-role
  privileges are unknown. H remains H for the three V48 tables and five
  replacement helpers above, plus earlier manifest objects. Even M is only
  published intent until the deployed catalog corroborates it.
- Final relation/column/sequence/function/default ACLs, PUBLIC execution,
  creator-specific defaults, role flags and transitive INHERIT/SET/ADMIN paths
  are unknown. These cannot be settled by reading migration statements.
- Historical all-sequence grants still require expansion against real final
  sequence names, dependencies and privileges; generated identity names and
  ownership must not be guessed. INSERT defaults, RETURNING, expression reads,
  SELECT *, upserts, row locks and deferred/trigger writes need the complete
  per-statement column union and real-login proof.
- Every proposed owner transfer requires actual current-owner evidence and a
  separately authorized offline executor. No runtime membership/owner fallback
  or blanket REASSIGN OWNED is authorized.
- Whole-source media/catalog/notification/calendar helper reconciliation,
  built-in effective execution, remaining earlier negative signatures and
  external consumers remain explicit static work. This receipt closes only
  the named source gaps above, not the whole-datasource least-privilege manifest.
- R0A remains pending; R0B/R0C/R1, migration allocation, reviews, real-login
  fresh/upgrade/lifecycle tests, E33-L GREEN and activation gates are unchanged.
  The R0A task remains `pending`; its evidence pointer now links to the
  dedicated R0A manifest. No implementation approval is modified.

## Check results — local documentary validation

- PASS: `git diff --check` (rerun after the final documentary edits).
- PASS at the original static-census check (before the later evidence-pointer
  edit): changed/untracked path allowlist contained only this receipt and the
  parent manifest. The final documentary diff also changes the R0A evidence
  pointer in `tasks.json`; no SQL, Kotlin or test files are changed.
- PASS on the final base-to-head scope: `git diff --name-only
  005bfe855770ef7216a87cb18e26d6cce5bc79f6` lists five paths, all under
  `sdd/`: this receipt, the R0A manifest, two review receipts and `tasks.json`.
- PASS: four relative Markdown links in the two changed documents resolve.
- PASS: all 18 V48-V57 CREATE TABLE names occur as relation inventory rows.
- PASS: 64 distinct V48-V57 function declarations/replacements have final
  inventory rows; each cited final-definition line declares that function,
  each M line explicitly transfers that function to storecore_migrator and
  each direct-X revoke citation starts an explicit REVOKE ALL ON FUNCTION.
  This structural check does not replace catalog ACL evaluation or SQL parsing.
- NOT RUN SUCCESSFULLY: SDD-kit conflict validation, exit 1 before validation
  due to the missing validator-utils.sh dependency described above. No passed
  SDD gate, application tests or hosted CI are asserted.

The checks use repository files only. No SQL statement was executed and no
catalog, role, credential or production data was accessed. The base migration
and Kotlin trees have zero diff; this proves this commit does not modify their
published bytes, without making a claim about an unqueried remote branch.
