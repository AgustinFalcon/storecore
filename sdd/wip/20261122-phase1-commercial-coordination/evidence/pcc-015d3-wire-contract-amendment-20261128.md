# PCC-015D3 exact wire amendment — 2026-11-28

## Status

This exact D3 wire amendment was approved before implementation by two independent GPT-6.1 Sol medium contract reviews:

- `sdd/reviews/20261128-sol-pcc015d3-contract-architecture.md`;
- `sdd/reviews/20261128-sol-pcc015d3-contract-security.md`.

Those receipts approve only this contract, not the later implementation, exact PR head, CI, merge or D3 completion. Existing approved request, authorization, privacy, no-store, status-class, replay and committed-receipt rules remain authoritative. No V41–V45 history is rewritten.

## Canonical scalars

- `D`: canonical non-negative decimal text within signed Long; `D+` is positive.
- `U`: canonical non-zero lowercase UUID.
- `H`: lowercase 64-hex.
- `T`: canonical whole-second UTC timestamp.
- Monetary minors, point magnitudes, revisions and identities use text, never JSON/JavaScript numbers.

## CUSTOMER public projections

`Wallet` is exact:

```json
{"walletId":"D+","revision":"D","policyVersion":"loyalty-policy-v1","availablePoints":"D","heldPoints":"D","recoveryPendingPoints":"D","nextExpiryAt":"T|null","nextExpiryPoints":"D"}
```

The projection is calculated at one authoritative read instant. Missing wallet is 404 without a write. Inconsistent or unsupported recovery evidence is 503, never an invented zero.

`Reservation` is exact:

```json
{
  "reservationId":"U","revision":"D","state":"ReservationState","policyVersion":"loyalty-policy-v1","points":"D+",
  "createdAt":"T","expiresAt":"T",
  "cartIdentity":{"kind":"FINGERPRINT","cartFingerprint":"H"}|{"kind":"LEGACY_REVISION","cartRevision":"D"},
  "quote":"Quote|null"
}
```

`Quote` is exact:

```json
{
  "snapshotRevision":"D","quoteHash":"H","currency":"ARS",
  "walletRevisionBefore":"D","walletRevisionAfter":"D","eligiblePreRedemptionMinor":"D",
  "selectedPoints":"D+","monetaryDiscountMinor":"D+",
  "cap":{"availablePoints":"D","merchandisePoints":"D","tenPercentPoints":"D","policyLimitPoints":"D","maximumPoints":"D"}
}
```

Fingerprint quotes require a quote. Legacy rows may expose `quote:null`; they remain readable/cancellable but are not selectable for new checkout. No fingerprint or numeric placeholder is guessed. Pagination retains the already-approved envelope.

## Receipt historical snapshot union

The already-approved receipt envelope stays exact. Its JSON `originalHttpStatus` is canonical decimal text `"200"|"409"` translated by the closed receipt-status type; the actual HTTP response status remains the corresponding integer. New CUSTOMER reservation commands use:

```json
{"schemaVersion":2,"snapshotType":"CUSTOMER_RESERVATION_COMMAND","wallet":"Wallet","reservation":"Reservation|null"}
```

CREATE has null reservation before and the created immutable reservation after. A known rejected CREATE has null reservation in both. CANCEL contains the same reservation before/after plus wallet projections. A known rejection has identical before/after state. New public snapshots exclude lots, allocations, request hashes, provider payload and ADMIN reason.

Existing schemaVersion 1 evidence is never reinterpreted or rewritten. It is validated and redacted into one of these exact public legacy cases without consulting mutable current state:

```json
{
  "schemaVersion":1,"snapshotType":"LEGACY_WALLET_COMMAND","walletId":"D+","revision":"D",
  "policyVersion":"loyalty-policy-v1","at":"T","createdReservationId":"U|null"
}
```

`LEGACY_WALLET_COMMAND` is sourced only from the immutable V43 wallet snapshot plus the same command's immutable `loyalty_reservation_command_results` row. The persisted lots are validated by the historical decoder but never exposed. `createdReservationId` is present only when that immutable result correlates to the same CREATE command; it is recovery evidence, not a bindable priced quote.

```json
{
  "schemaVersion":1,"snapshotType":"LEGACY_RESERVATION_COMMAND",
  "reservationId":"U","walletId":"D+","walletRevision":"D","revision":"D","state":"ReservationState",
  "policyVersion":"loyalty-policy-v1","points":"D+","createdAt":"T","expiresAt":"T","at":"T",
  "cartIdentity":{"kind":"LEGACY_REVISION","cartRevision":"D"}
}
```

`LEGACY_RESERVATION_COMMAND` is sourced only from the immutable V43 reservation snapshot. Before redaction the decoder requires the exact persisted keys/types, canonical positive wallet/lot identities, canonical non-negative revisions, canonical positive points, unique lot ids, ordinals ordered and contiguous from 1 through N, checked no-overflow point sum equal to reservation points, and identity/state/revision/window correlation with the immutable binding and the paired before/after transition. Gaps, duplicate lots, cross-identity evidence and contradictory transitions are corrupt. It never gains a fingerprint, quote, cap, recovery split or current wallet projection. A schemaVersion 1 CREATE recovery therefore reports the immutable legacy result but cannot be selected for a new checkout. A schemaVersion 1 CANCEL recovery reports its immutable before/after legacy reservation evidence.

Unknown/future schema versions, mixed snapshot kinds, missing command-result correlation, invalid lots/allocations or contradictory legacy evidence return 503. RED tests cover historical CREATE and CANCEL recovery, lot/allocation redaction, ordinal gaps, duplicate lots, cross-identity/transition contradictions, absence of fabricated V2 fields and corrupt/future evidence. Applied quote/cancel POST returns 200 with the exact receipt; committed known rejection returns 409 with that envelope; private recovery GET returns 200 with the immutable receipt and its original status. For schemaVersion 2, `after.reservation` is the sole source of the created bindable reservation; no extra result field exists.

## USER ADMIN catalog price-profile command

The exact routes are:

- `POST /api/v1/user/catalog/variants/{variantId}/loyalty-price-profiles`
- `GET /api/v1/user/catalog/loyalty-price-profile-commands/{commandId}`

The POST body is exact:

```json
{
  "expectedProfileRevision":"D","currency":"ARS","grossUnitMinor":"D",
  "merchandiseExcludingTaxUnitMinor":"D","excludedTaxUnitMinor":"D",
  "classification":"STANDARD|OUTLET|GIFT_VALUE|LOYALTY_VALUE",
  "evidenceKind":"MERCHANT_ACCOUNTANT_PROFILE","sourceReference":"string"
}
```

`expectedProfileRevision:"0"` means no current head. The applied revision is the checked next positive revision. Gross must equal the locked authoritative current variant gross and the two components. `sourceReference` is trimmed, nonblank, control-free valid UTF-8, 1–128 bytes.

`PriceProfile` is exact:

```json
{
  "profileId":"D+","variantId":"D+","revision":"D+","currency":"ARS","grossUnitMinor":"D",
  "merchandiseExcludingTaxUnitMinor":"D","excludedTaxUnitMinor":"D","classification":"Classification",
  "evidenceKind":"EvidenceKind","sourceReference":"string","authorizingCommandId":"U","recordedAt":"T"
}
```

New closed command identity cases are operation `APPEND_PRICE_PROFILE` and aggregate `CATALOG_VARIANT`. They are admitted only for a live USER ADMIN, canonical positive variant id and CATALOG write authority. Profile commands do not require or fabricate a wallet. Persistence uses a narrow profile audit correlated to command, actor, variant and profile revision. Applied POST is 200; a committed known rejection is 409. Unknown/malformed input creates no receipt.

Profile receipts use:

```json
{"schemaVersion":2,"snapshotType":"PRICE_PROFILE_COMMAND","variantId":"D+","headRevision":"D","profile":"PriceProfile|null"}
```

The receipt read revalidates current USER ADMIN CATALOG authority and original actor ownership.

## Replay and collision

The global command UUID namespace and binding tuple stays `(realm,actorId,operation,aggregateType,aggregateId,requestHash)`. Every new request hash uses `LoyaltyFingerprint.canonical`: signed positive 32-bit big-endian field count, then for each field its signed positive 32-bit big-endian UTF-8 byte length and bytes, followed by SHA-256 lowercase hex. The ordered tuples are exact:

- CREATE v2: `["storecore-loyalty-command-create-reservation-v2","CUSTOMER","CREATE_RESERVATION","WALLET",walletId,cartFingerprint,expectedWalletRevision,points]`.
- CANCEL v2: `["storecore-loyalty-command-cancel-reservation-v2","CUSTOMER","CANCEL_RESERVATION","RESERVATION",reservationId,"CANCEL",expectedReservationRevision]`.
- PROFILE v1: `["storecore-loyalty-command-append-price-profile-v1","USER","APPEND_PRICE_PROFILE","CATALOG_VARIANT",variantId,expectedProfileRevision,"ARS",grossUnitMinor,merchandiseExcludingTaxUnitMinor,excludedTaxUnitMinor,classification,evidenceKind,sourceReference]`.

Each scalar above is its already-validated canonical wire text. `sourceReference` must already be valid UTF-8, contain no C0/C1 control code point, contain 1–128 UTF-8 bytes, and have no leading/trailing U+0020; it is hashed byte-for-byte with no Unicode or internal-whitespace normalization. There is no absent/null field in these command tuples. Wire `CANCEL` translates exactly once to stored `CANCEL_RESERVATION`. CSRF, session id, token, server time and server-generated reservation/profile ids are excluded.

Known vectors for the framing above are:

- CREATE with wallet `42`, fingerprint 64 `a` characters, wallet revision `7`, points `100` -> `274869b0b16520c3a34e4ba0ef5554353c67bd15caa227a7aa9d417f6c3e6495`.
- CANCEL for reservation `11111111-1111-1111-1111-111111111111`, revision `3` -> `160961b98be37f0b402d856ea8a71ece85b632577007e7bb5611da9e606a6569`.
- PROFILE for variant `99`, expected `0`, minors `10000/8264/1736`, STANDARD, MERCHANT_ACCOUNTANT_PROFILE, source `contador-2026-11` -> `69ab8f9c94736a0131532a7705e8b81bf391529e253fd07afb9e384b58334a19`.

V43/V45 bindings have no persisted hash-version discriminator and cannot be safely recomputed from a new request. They remain available through authenticated private recovery GET and their existing internal legacy readers. Reuse of a historical command UUID through a new POST v2/v1 hash is a collision and returns 409; it does not pretend to be an exact replay. Tests pin all vectors, replay after upgrade for each new version, historical GET recovery and cross-operation/cross-version UUID collision.

Exact replay within the same explicit hash version revalidates live actor/ownership and command authorization, then returns immutable evidence without rerunning CAS or repricing. A UUID collision with another binding/payload/version returns 409 without replacing the original receipt or creating a second audit. A 404 recovery result never proves non-application and never authorizes a new key.

All success, error and recovery responses remain `Cache-Control: no-store`; foreign and missing receipts remain indistinguishable 404 with no evidence creation.
