VERDICT: APPROVED

- Provider: Cursor (Grok)
- Requested model: GPT-6.1 Sol medium (unavailable: quota exhausted; fallback approved by user)
- Actual reviewer model: Grok 4.7
- Effort: medium
- Lane: security (database/security/web)
- PR URL: https://github.com/AgustinFalcon/storecore/pull/471
- Reviewed head SHA: eebc3bb873974ada2e43f3b25aeb7930f11c2a82
- Reviewed base SHA: 7faa0c1421b754e85e70be88a89065e515706229 (`git merge-base origin/master HEAD`; `origin/master` was the same SHA)
- Hosted Verify run: https://github.com/AgustinFalcon/storecore/actions/runs/46183062571 — run `46183062571`, head `eebc3bb873974ada2e43f3b25aeb7930f11c2a82`, observed conclusion `cancelled` (updated 2026-11-28T20:03:40Z). Jobs: `repository-hygiene`, `media-broker`, `frontend`, `unified-access-real-e2e`, and `productive-routes-real-e2e` success; `backend` succeeded through `Test backend` and supply-chain steps, then the job was cancelled on `Reject the previous real artifact against managed media schema`; `media-broker-pid1` was cancelled on `Start derived tmpfs and worker units through PID 1`. This is not a green run.
- Focused validations:
  - `git rev-parse HEAD` = `eebc3bb873974ada2e43f3b25aeb7930f11c2a82`; merge-base matched the assigned base. Local HEAD was unchanged at the end of the review.
  - `git diff --check origin/master...HEAD` — clean, exit 0.
  - `node .github/scripts/repository-hygiene.mjs` — `Repository hygiene PASS (2670 tracked files)`, exit 0.
  - `mvn -B -q "-Dtest=CheckoutHttpBoundaryTest,PriceProfileHttpBoundaryTest,LoyaltyBoundaryMigrationTest,LoyaltyPriceProfileMigrationTest" test` in `backend` — exit 0 (187s). `-q` printed no Surefire count. Flyway logged a V45→V46 upgrade and a clean install through V46 then V47, and `Successfully validated 47 migrations`. No FAILURE/ERROR lines.
  - PostgreSQL 16 spot check of the V47 source-reference class: `chr(10|9|1|127|159)` match `[\x01-\x1f\x7f-\x9f]`; space, NBSP, and letters do not.

This receipt approves only `eebc3bb`. At write time `gh pr view 471` reported live head `34a78daf1937a408cd02ca2ee0582a222ee35057` (`fix(loyalty): fail closed on corrupt receipts`, parent `eebc3bb`, 2026-11-28T20:02:13Z). That commit was not in this worktree and was not reviewed.

## Evidence read

PR title `feat(loyalty): deliver strict customer boundary` and body (PCC-015D3 HTTP boundary, admission, idempotent price-profile commands, Angular journals and auth-generation fencing; local evidence claimed; D3 left `in_progress`). `AGENTS.md`. Contract sections Persistence and state transition, Capability/HTTP/frontend, PCC-015D3, and RED items 12–14 and 16 in `sdd/wip/20261122-phase1-commercial-coordination/evidence/pcc-015d-contract-plan-20261127.md`, plus the 2026-11-28 wire amendment. Review shape `sdd/reviews/20261127-sol-pr453-database-security.md`.

Full `origin/master...HEAD` stat (120 files, +4696/−143). Production and tests read for the security surface: `V46__loyalty_boundary_admission.sql`, `V47__loyalty_price_profile_commands.sql` against V45 grants and `loyalty_lock_checkout_catalog`; checkout, customer-loyalty, and price-profile translators, controllers, services, snapshot decoder, admission, and exception paths; `IdentityMutationCoordinator`; cart checkout bind; Angular `auth.interceptor.ts`, `access-coordinator.ts`, `customer-session.ts`, both journals, and `cart.store.ts`. Migration diff names are only V46 and V47.

## Findings

No P0-P3 findings.

V46/V47 functions are `SECURITY DEFINER`, owned by `storecore_migrator`, with fixed `search_path=pg_catalog, public, pg_temp`. Runtime EXECUTE is limited to the customer read/quote/cancel/rejection/receipt writers, checkout prepare/quote (grants preserved by `CREATE OR REPLACE` from V45), and the profile append/read pair. `loyalty_require_action`, snapshot builders, `loyalty_customer_finish_reservation`, and `loyalty_profile_authorize` stay revoked from `PUBLIC` and `storecore_runtime`. Expire and terminal settlement are not granted. Loyalty stays `DISABLED`; only `LOYALTY.future_optional` flips, and the upgrade test keeps other modules and configurations unchanged. Runtime has no INSERT/UPDATE/DELETE/TRUNCATE on the loyalty and profile tables the migration test names. Profile audit is append-only. Quote snapshots gain a nullable cap; a null cap is not bindable. Historical Flyway checksums are compared before and after V46 and V47. Profile and quote/bind both take product then variant `FOR UPDATE` before reading the head.

HTTP translators reject non-JSON, non-UTF-8, bodies over 8192 bytes, duplicate keys, extra or missing fields, trailing tokens, and non-canonical UUIDs or revisions before `IdentityMutationCoordinator`. Explicit null loyalty is distinct from a missing field. Prices, classification, and actor are not taken from the browser. Foreign and missing reservations and receipts are the same 404 with no new binding. Known quote, cancel, and profile rejections return after the mutation transaction, which rotates realm CSRF before the 409 response. Checkout failures still roll back. Angular adopts a 409 CSRF only for the exact customer-loyalty and user price-profile routes, and only when the auth-generation fence still accepts the request. Journals store the command intent in `sessionStorage` under a decimal actor and UUID epoch; a mismatch is removed or fail-closed, and the cart store clears both journals when the actor or epoch changes. They do not store CSRF, passwords, street addresses, or payment instruments.

## Residual non-blocking notes

- Do not treat run `46183062571` as green, and do not apply this receipt to `34a78daf`.
- `CapabilityExceptionAdvice` still emits `CAPABILITY_ACTION_NOT_ALLOWED` without `Cache-Control`. Loyalty admission uses that type when spending is denied. The body is a static error code; POST 409 is not heuristically cacheable. Wallet 404, command 409, and price-profile responses set `no-store` on their own paths.
- `login.store.ts` calls `supersedeProbes()` with the default unknown context, which now rotates the customer epoch at login start. An in-flight customer journal is dropped. That fails closed; it does not replay another actor's command.
