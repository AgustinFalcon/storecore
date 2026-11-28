# PCC-015D3 implementation plan — 2026-11-28

## Status and boundary

PCC-015D3 is `in_progress`. This plan records the reviewed RED-to-GREEN implementation boundary; it does not claim implementation, tests, review approval, hosted CI, merge, deployment, provider activation, scheduler activation or completion. PCC-015D, PCC-015 and the later PCC-015E/PCC-015F/PCC-016/PCC-017/PCC-018 cuts remain open.

The exact source baseline is StoreCore commit `484d6ad2ca3e2b52e6403d90b71ee508b974f72d`. Two independent senior planning reviews inspected the SDD and current backend/frontend before this file was written: an architecture/backend lane and a frontend/security lane. Both identified the legacy numeric cart-revision placeholder and the missing CUSTOMER authentication-generation fence as release-blocking design gaps.

RED implementation also exposed response/snapshot vocabulary that the approved input contract did not close. The additive exact proposal is recorded in `pcc-015d3-wire-contract-amendment-20261128.md` and was approved before implementation by the two contract receipts linked there. Those receipts do not approve the implementation or close any PR gate.

## Decisions closed before implementation

1. A new reservation quote is identified by the canonical lowercase 64-hex `CartFingerprint`. Its legacy `cart_revision` persistence value is `NULL`; no production caller may hash, truncate or substitute `0` to satisfy the historical numeric contract. Historical numeric rows and readers remain supported through an explicit closed legacy/fingerprint translation.
2. Checkout JSON always contains the required `loyaltyReservation` field. It is either explicit `null` or exactly `{reservationId,expectedReservationRevision}`. Missing, extra, duplicate, trailing, malformed, invalid UTF-8, noncanonical identifiers/revisions, wrong media type and bodies larger than 8192 bytes fail before any mutation.
3. Loyalty admission is a dedicated closed action matrix: `READ_SELF|READ_ADMIN|RESERVE|BIND_CHECKOUT|CANCEL_HELD|EXPIRE_QUOTED|ADMIN_ADJUST|TERMINAL_SETTLE|UNKNOWN`. Unknown actor, action, configuration or corrupt kill state fails closed. Safety mutations are never mislabeled as reads and do not bypass admission.
4. Exact authenticated replay precedes new-effect BIND admission. A matching completed claim returns its immutable local result without revalidating current QUOTED/TTL/spend state. A changed reservation, revision or explicit-null choice conflicts.
5. Known business rejections become typed durable outcomes only when their receipt/audit has committed. The controller maps that result to 409 after the transaction returns. Technical/corrupt failures roll back and are not generalized from SQLSTATE into a committed conflict.
6. CSRF adoption is allowlisted by exact command route, realm and `AccessMutationFence` generation. CUSTOMER quote/cancel and USER profile commands may adopt a committed rejection token; similar routes, GETs, foreign realms or stale generations may not.
7. Browser recovery is fenced by realm, canonical principal, authentication generation and operation sequence. Reauthentication as the same email still invalidates prior work. A missing receipt never proves non-application and never authorizes a new idempotency key.
8. D3 adds only the minimum quote/cancel/private-receipt/profile/checkout boundary and typed selection/recovery. It does not add the general wallet/admin UI scheduled for PCC-016, terminal accreditation, external provider behavior or a production scheduler.

## Delivery units and RED gates

### D3.1 — closed admission and forward persistence authority

RED first:

- exhaustive action × actor × configuration × kill-state matrix, including every `UNKNOWN` case;
- runtime role cannot perform broad DML and can execute only reviewed writers/readers;
- fingerprint quote persists `cart_revision=NULL`; legacy numeric rows still decode;
- clean install and upgrade preserve all prior migration checksums;
- profile append is CAS/revisioned, immutable, audit/receipt correlated and price-resolved under canonical product/variant locks.

GREEN scope:

- pure `LoyaltyActionAdmission` domain and port/adapter;
- the next free forward-only migration (expected V46, verified immediately before creation);
- a closed legacy/fingerprint quote identity and narrow SECURITY DEFINER writers with fixed `search_path`, qualified objects and migrator ownership;
- a guarded `LOYALTY.future_optional` TRUE→FALSE promotion only when its existing installation configuration is `DISABLED`; the migration preserves `DISABLED`, changes no other module and creates no implicit activation. This completes D3 capability delivery while keeping spending fail closed until an explicit audited configuration command activates it.

### D3.2 — exact backend HTTP and committed receipts

Minimum routes:

- `GET /api/v1/customer/loyalty`;
- `GET /api/v1/customer/loyalty/reservations`;
- `POST /api/v1/customer/loyalty/reservations`;
- `POST /api/v1/customer/loyalty/reservations/{reservationId}/commands`;
- `GET /api/v1/customer/loyalty/commands/{commandId}`;
- existing `POST /api/v1/customer/checkout` with the required nullable selection;
- `POST /api/v1/user/catalog/variants/{variantId}/loyalty-price-profiles` plus an explicit private profile-command receipt read.

RED first:

- bytes 8192 accepted where structurally valid and 8193 rejected, including chunked/no Content-Length;
- duplicate/extra/trailing/invalid UTF-8/malformed/wrong media type and canonical UUID/decimal-string revision boundaries;
- explicit null differs from missing;
- privacy-equivalent 404 for foreign/missing receipt without new receipt/audit;
- known 409 receipt/audit and realm CSRF exist after commit; failures before commit leave zero claim/order/receipt/audit/remote effects;
- exact replay before new BIND, including disabled-after-commit recovery.

GREEN scope:

- dedicated byte-bounded strict translators and mappers, not conventional permissive DTO binding;
- focused controller/application responsibilities;
- the existing transaction coordinator returns a typed committed result before HTTP mapping and remote attachment;
- no generic SQL exception-to-409 conversion.

### D3.3 — typed Angular selection, CSRF and durable recovery

RED first:

- a private-constructor closed selection translates only explicit null or a canonical reservation object; `Unknown` is non-actionable;
- repository never omits `loyaltyReservation` and never converts revisions/points/identities to JavaScript number;
- exact CUSTOMER and USER business-409 routes rotate only their own CSRF under the captured generation;
- late quote/checkout/receipt responses after logout, A→B, or same-A reauthentication publish no state, URL or token;
- duplicate submit emits one request; retry preserves the same key, fingerprint and selection;
- reload of a loyalty mutation recovers through its private receipt; foreign/corrupt/unknown/future receipts fail closed and 404 does not create a new loyalty command. Checkout has no private receipt surface in the approved contract: its separate durable journal permits only a user-triggered exact replay of the same frozen command and idempotency key against the existing checkout idempotency authority. It never auto-posts on reload or creates a replacement intent.

GREEN scope:

- closed Angular loyalty values and one wire translator;
- required selection on checkout command/repository/store/view;
- exact route allowlists in the interceptor;
- a minimal durable attempt journal containing no cookie, CSRF or provider payload and bound to CUSTOMER principal plus authentication generation;
- general wallet/admin presentation remains outside D3.

### D3.4 — real boundary and regression evidence

Required proof:

- backend domain, translator, integration, PostgreSQL clean/upgrade/role/concurrency suites;
- D2 regression matrix and application smoke;
- Angular domain/repository/interceptor/store/view suites;
- synthetic checkout E2E explicitly identified as synthetic;
- a real backend/PostgreSQL browser journey for quote → select → checkout, explicit null, durable conflict/recovery, reload, duplicate submit, principal/generation change and foreign 404;
- one order/payment/binding/discount per idempotency key with gross/net evidence preserved;
- full repository hygiene and hosted CI on the exact reviewed head.

## PR and completion policy

Implementation may be split into backend authority/boundary and Angular/recovery PRs only when each PR remains independently fail closed and reviewable. Every PR needs its own SDD evidence, focused and regression tests, two independent exact-head GPT-6.1 Sol medium reviews using architecture/bug and security/concurrency criteria, hosted CI and merge evidence. Receipt-only commits are re-reviewed against their new exact head. PCC-015D3 becomes `completed` only after every required D3 PR is merged and a separate closeout reconciles the exact SHAs and test evidence.
