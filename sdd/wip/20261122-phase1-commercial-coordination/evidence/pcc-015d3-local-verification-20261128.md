# PCC-015D3 local verification — 2026-11-28

## Status

PCC-015D3 remains `in_progress`. This record proves local gates only; it does not claim a committed head, PR, exact-head approval, hosted CI, merge, deployment, activation or D3 completion.

## Backend

The first complete `mvn.cmd -B test` run executed 999 tests and exposed 16 failures, all stale final-Flyway-version expectations (`45` versus the forward V47 schema), with 0 errors and 9 skips. The 14 affected classes were corrected without changing migrations, checksums, historical targets or assertions other than the current final version. Their focused PostgreSQL run passed 124/124. After the final closed SQL-rejection translator and its regression tests were added, the complete final run passed **1005 tests, 0 failures, 0 errors, 9 skips** on Java 21.0.8.

The nine skips are explicit: eight Linux-wrapper assumptions in `CatalogSchemaInterlockTest` and one packaged-media-worker assumption in `MediaWorkerPackagedCapabilityIntegrationTest`. Hosted Linux/package gates still have to prove them.

The first exact-PR security review then found that `AppendPriceProfile.fromWire` normalized leading/trailing U+0020 in `sourceReference` before hashing. A RED translator regression proved that the non-canonical payload was accepted. The boundary now rejects the original wire bytes without normalization; the GREEN translator plus HTTP integration run passed **3/3**, including `400` and zero command binding, receipt or audit effects. The full exact-head backend suite remains a hosted gate after this review fix.

The second exact-head review found that the pre-existing checkout admission used Unicode `trim()` while the D3 wire contract and V47 prohibit only leading/trailing U+0020. A RED domain regression proved that an accepted byte-preserved U+2003 profile became `UNKNOWN` during quote admission. Admission now applies the same exact U+0020 rule and preserves all admitted bytes. The isolated domain regression passed **9/9**, and the combined translator, HTTP, decoder, admission and V46/V47 migration gate passed **19/19** before the next head was published.

The third exact-head review found two additional fail-closed gaps. First, a rejected V2 `CANCEL_RESERVATION` receipt could publish a missing or unrelated reservation when its before/after snapshots matched. The decoder now requires the exact aggregate reservation for rejected cancellation and requires no reservation for rejected creation. Second, capability denials returned `409` without the private-response cache policy. `CapabilityExceptionAdvice` now emits `Cache-Control: no-store`. The branch also incorporated the previously reviewed D2 net-total checkout proofs that had advanced the remote head in parallel. After integration, the combined decoder, advice, checkout-evidence, translator and two PostgreSQL HTTP integration classes passed **60/60**, including corrupt rejected-receipt cases, the denial header, discounted provider totals and explicit-null zero-redemption earning.

## Frontend

After the durable loyalty and checkout journals, exact nullable checkout boundary, closed translators and auth-generation fences were implemented, the final `npm run verify` passed architecture 9/9, project-service smoke 3/3, lint, **252 test files / 1836 tests**, and the production build. The build emitted only the warning that the 771.16 kB initial bundle exceeds the 700 kB warning budget; it remained below the configured error gate.

Two later parity findings were fixed test-first: the durable checkout translator now enforces Kotlin `Int` bounds and `Instant.toString()` canonical fractions, and the loyalty translator rejects a quote attached to a legacy cart identity. Their focused Angular run passed **2 files / 44 tests**.

The first complete Playwright rerun after the durable journals exposed three deterministic fixture regressions: mock actor ids such as `buyer-1` and `customer-1` no longer satisfied the production `Long` identity boundary, so the journals correctly failed closed. The fixtures now use decimal ids just like the backend. The three affected checkout/catalog journeys passed **3/3** in isolation. A subsequent 10-worker full run passed **197/202** and timed out on five unrelated cases under local saturation; all five exact failures passed **5/5** immediately when replayed serially. The complete bounded-worker rerun then passed **202/202** in 1.7 minutes.

The synthetic pickup browser contract now asserts explicit `addressId:null`, `addressRevision:null` and `loyaltyReservation:null`. Synthetic evidence is not real backend/PostgreSQL evidence.

The strict UA runner then passed **31/31 real-browser tests in 3.6 minutes** against a freshly provisioned PostgreSQL 16 database, the packaged backend JAR, the production Angular build and the local official-provider contract. Eight D3 loyalty journeys prove quote/selection/checkout binding, duplicate-submit fencing, explicit-null pickup, exact manual checkout replay after response loss, private receipt recovery, a stale reservation becoming a correctable `CHECKOUT_CONTEXT_CHANGED`, authoritative `INVALID_STATE` reconciliation after a concurrent release, late-response isolation after logout, durable rejection/privacy-equivalent 404s and authentication-generation invalidation. The pre-review finding that known `loyalty_prepare_checkout` rejections escaped as 500 was fixed with the closed `LoyaltyCheckoutPrepareRejection` translator; its focused test passed **6/6** and unknown/corrupt SQL failures remain fail closed.

The UA static gate also passed its provider-journal restart test, TypeScript compilation and Playwright discovery. The temporary PostgreSQL container was stopped and removed after the successful run.

## Open gates

- clean diff/hygiene and a committed exact head;
- two independent GPT-6.1 Sol medium implementation reviews against the exact PR head and base;
- receipt-head re-review if review receipts are committed;
- hosted CI and merge evidence;
- a separate post-merge closeout before any task status changes.
