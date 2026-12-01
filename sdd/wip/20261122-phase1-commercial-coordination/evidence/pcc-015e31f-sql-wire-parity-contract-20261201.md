# PCC-015E31F — frozen SQL wire-parity contract (Phase 1: SDD/RED)

## Baseline and authority

This cut starts at exact StoreCore merge `0342c2082b0e5f461f88befbd3a8eb4e897a5082`
(PR #511, E31E2). The coordinator verified post-merge Verify run **46592080289,
7/7**. This records the completed dormant E31E2 delivery, not E31 or E3 closure.
The exact tree includes PR #507 media attestation through first parent
`2bb81ebd55476582b68c334e62a0dfa8011fcbd5`.

AGENTS.md, PROJECT.md, PATTERNS.md, the E30 amendment in functional/technical
specs and E31 plan remain authority. STATUS's broad historical E3 NO-GO language
is not silently rewritten. The coordinator authorized only E31F Phase 1:
contract, independent fixtures and meaningful RED tests. Production SQL/GREEN
requires the next explicit gate. E31 and E3 remain open.

## Scope and exclusions

E31F establishes pure, dormant SQL transformations matching the C request
codec, D complete observation translator, E1 closed domain and E2 receipt codecs.
It reads only its arguments: no table lookups, locks, DML, authority selection,
financial effect, case creation/resolution, receipts, audit, backfill or adoption
of V51 scaffolds. It neither implements nor proves E32/E33 transaction closure.

Published V41–V52 remain unchanged. In particular
`public.loyalty_terminal_settle_v1(JSONB)` stays exactly the inert owner-only
V52 function and always raises SQLSTATE `0A000`; V49's old signature stays
unchanged and ungranted. No adapter, bean, caller, scheduler, route, provider,
grant to runtime or activation is added. Media-broker sources, its WIP and shared
STATUS are outside Phase 1 edits.

## Proposed SQL signatures and failure boundary

Candidate forward migration:
`backend/src/main/resources/db/migration/V55__loyalty_bound_terminal_wire_parity.sql`.
V53 is absent from exact base `0342c208` and the local migration directory.
Recheck current remote HEAD and migration versions immediately before GREEN;
the number is conditional, never reserved by this document. Phase 1 adds no V53.

## Current migration allocation (2026-12-01)

The historical baseline above records the original RED cut. On current master,
V53 is published terminal reconciliation and V54 is the published terminal
authority guard from PR #526. Both stay byte-for-byte unchanged. The E31F pure
wire helpers therefore take the next forward version, V55. Any operational
E32/E33 body must use a later version and recheck the migration directory at
its own implementation gate.

```sql
public.loyalty_terminal_frame_hash_v1(p_fields TEXT[]) RETURNS TEXT
public.loyalty_terminal_ars_minor_v1(p_amount NUMERIC, p_currency TEXT) RETURNS BIGINT
public.loyalty_terminal_instant_v1(p_at TIMESTAMPTZ) RETURNS TEXT
public.loyalty_terminal_request_hash_v1(p_request JSONB) RETURNS TEXT
public.loyalty_terminal_observation_hash_v1(p_observation JSONB) RETURNS TEXT
public.loyalty_terminal_case_wire_v1(p_case JSONB) RETURNS JSONB
public.loyalty_terminal_snapshot_wire_v1(p_snapshot JSONB, p_request JSONB) RETURNS JSONB
public.loyalty_terminal_result_wire_v1(p_result JSONB, p_request JSONB) RETURNS JSONB
```

Invalid/UNKNOWN input returns SQL NULL. This is a fail-closed pure admission
sentinel, not a persisted status or substitute financial result. JSON validators
return the admitted JSONB value unchanged; they never fabricate variant fields.
SQL NULL array is invalid; nullable elements are valid framing. Other helpers
reject SQL NULL, including nullable required arguments. Any private helper added
in GREEN inherits the same privilege and qualification rules.

All helpers: owner `storecore_migrator`, SECURITY INVOKER, immutable where honest,
fixed `search_path=pg_catalog,pg_temp`, schema-qualified builtins/functions,
no dynamic SQL, no extension requirement. REVOKE ALL from PUBLIC and
storecore_runtime immediately in the creation migration transaction; no
non-owner EXECUTE through direct or inherited roles. SECURITY DEFINER is
unnecessary for argument transformations. No alternate operational entrypoint.

The ACL gate expands `COALESCE(proacl, pg_catalog.acldefault('f', proowner))`:
a NULL explicit ACL means PostgreSQL's default grants, not no grants. For each
of the eight exact signatures, PUBLIC-only, runtime and inherited-runtime probes
must both report false effective EXECUTE privilege and fail actual invocation
with SQLSTATE 42501. Testing only one helper or only an explicit ACL is
insufficient.

## JSONB versus raw JSON

Kotlin raw codecs retain strict duplicate-key detection, UTF-8/resource admission
and trailing-token rejection. JSONB has already parsed input and discarded
duplicate keys, whitespace, key ordering and some numeric lexical distinctions.
SQL promises parity for JSONB semantic values and canonical emitted documents;
it cannot certify original raw bytes or detect duplicate keys discarded before
entry. Raw-only rejection vectors run against Kotlin, not as false SQL claims.
Fractional schema tokens whose lexical/type distinctions collapse to an equal
JSONB numeric value remain a Kotlin raw-boundary responsibility.

Every field set, scalar type and cross-variant invariant is checked before
admission. Numeric identities/revisions/points are canonical decimal text,
not JSON numbers; UUIDs are lower canonical nonzero text; hashes lower 64-hex.
Schema is JSON numeric 1. Missing and explicit null are different. Unknown closed
enum text returns NULL; raw text is never emitted as a valid domain status.
Error text is not a state model.

## Framing, money and time

Frames begin with signed int32 big-endian field count. Each field is signed int32
big-endian UTF-8 byte length plus bytes; null has length -1 and no bytes; empty
has length zero. SHA-256 is lowercase hex. Preserve supplementary Unicode and
distinguish null/empty; no locale collation or Unicode normalization. Invalid
UTF-8 fails at the parser/encoding boundary. SQL arrays must be one-dimensional,
unit lower-bound 1, or the canonical empty array; reject exotic array shapes.
The existing E2 hash/instant helpers remain unchanged: their non-null and
variable-fraction contracts are different.

NUMERIC money is persisted major-unit input. Require exactly ARS, finite,
nonnegative and `amount * 100` integral within 0..9223372036854775807. Never
round or cast before checking; reject NaN, infinities, fractional centavos and
overflow. All canonical money fields in hash frames are minor-unit decimal text.

Instant output is UTC with exactly six fractional digits and trailing Z,
independent of session timezone/DateStyle. Reject infinities. The finite range
is now explicitly the complete PostgreSQL 16 TIMESTAMPTZ signature range:
ISO astronomical `-4713-11-24T00:00:00.000000Z` through
`+294276-12-31T23:59:59.999999Z`, inclusive, at microsecond resolution.
Every finite value representable by that signature must format exactly as
Kotlin appendInstant(6); there is no AD-only or four-digit-year restriction.
Kotlin's existing scalar supports this entire interval without production changes.

PostgreSQL BC era numbering has no year zero. At UTC, let p be its signed
extracted year: astronomical ISO year is p+1 when p<0, otherwise p. Therefore
1 BC is ISO 0000, 2 BC is ISO -0001, and 4714 BC is ISO -4713. Format years
0000..9999 with four digits, negative years with minus and at least four digits,
and years >=10000 with an explicit plus. Preserve UTC month/day/time and six
microsecond digits directly from calendar components. Avoid floating-point epoch
conversion; extended-year microseconds must not be rounded.

Canonical ISO date strings in observation/receipt arguments use this same
astronomical mapping when parsed into PostgreSQL: ISO y<=0 maps to BC era year
1-y; a positive extended-year plus is representation, not a calendar change.
After range validation, exact reformat equality remains required. Kotlin can
represent instants outside the PostgreSQL signature interval; this contract
does not promise SQL admission for those values or change the existing Kotlin
domain's wider Instant support. PostgreSQL literal year 0000 and the instant
just beyond either endpoint are parser/range errors before helper invocation,
not formatter NULL cases. Both +/-infinity are representable non-finite SQL
values and must return NULL.

SQL timestamptz has already rounded incoming finer precision;
raw sub-microsecond rejection is proved at Kotlin's boundary, not after an SQL
cast. Terminal recorded/observed instants retain microseconds. No helper floors
them; only future positive earning acceptedAt has the separate whole-second rule.

## Request identity

The exact JSON field set is the set in `LoyaltyTerminalRequestCodec`:
kind, schema, requestKind, commandId, actorId, operation, aggregateType, orderId,
reservationId, policy, expectedReservationRevision, sourceKind, applicationId,
observationHash, caseId, expectedCaseRevision, requestHash.

Rebuild these 16 framed fields, in order:
discriminator `loyalty-bound-terminal-request-v1`, schema `1`, requestKind,
commandId, actorId `1`, operation `TERMINAL_SETTLE`, aggregate `ORDER`,
orderId, reservationId, policy `loyalty-policy-v1`,
expectedReservationRevision, sourceKind, nullable applicationId, observationHash,
nullable caseId, nullable expectedCaseRevision.

BOUND_SETTLEMENT requires null case fields; BOUND_RECHECK requires nonzero case
UUID and positive case revision. APPLICATION requires positive applicationId;
NO_APPLICATION/CONTRADICTORY_SET require null applicationId. Compare requestHash
with independently rebuilt frames before returning it; exclude supplied
requestHash itself from the hash. E2 and E3 share global UUID admission but
different hashes/semantics. Hashing alone does not establish current authority
or reject a stale observation against live data.

## Complete observation

JSON field names and required nullable shapes exactly mirror
`LoyaltyPersistedTerminalObservation` and its row DTOs in
`LoyaltyTerminalObservationTranslation.kt`. Money DTO fields remain major-unit
decimal text and cross the exact checked conversion before canonical hashing.
All seven collection fields are mandatory arrays; fence is mandatory nullable.
All rows are retained, sorted by positive numeric id (2 precedes 10), with no
duplicate identity within a collection. Shared-payment attempts are not deduped.
Unknown wire values fail closed. Known crosslink conflicts remain complete
CONTRADICTORY_SET observations, not silently discarded rows or selected subsets.

Frames start `loyalty-terminal-authority-observation-v1`, `1`, orderId.
Then each collection count followed by row fields in this exact order:

- applications: id, transition, inboxId, attemptId, providerOrderId, currency,
  confirmed minor, appliedAt (six-digit UTC).
- inboxes: id, disposition, queryDataId, providerOrderCandidate.
- attempts: id, paymentId, state, providerOrderId?, currency, amount minor.
- payments: id, orderId, provider, externalReference, providerPaymentId?, status,
  currency, amount minor. No provider-order field exists in this physical tuple.
- transactions: id, attemptId, providerPaymentId, providerOrderId, status,
  detail?, total minor, paid minor. DTO currency is validated as ARS, not an
  additional frame field.
- reversals: id, attemptId, providerOrderId, providerPaymentId?, refundId?,
  chargebackId?, kind, review.
- incidents: id, attemptId?, orderId, kind, review.

Append fence orderId?, reservationId?, applicationId?; then binding identity:
reservationId, bindingHash, reservationId, quoteHash, reservationId,
reservationHash. Validate outer/binding order agreement. Settlement-owned
reservation/wallet/case revisions are deliberately absent. Identical authority
after r1 to r2 reconciliation retains the observation hash. NO_APPLICATION still
includes all other memberships. Hashing known contradictory evidence is not
financial authorization and performs no current database read.

## Receipt variants

SQL case/snapshot/result validators reproduce E31E2's exact field sets and
factories, including request correlation and canonical equality. OPEN/RESOLVED,
closed reason/resolution and command rejection vocabularies remain distinct.
UNKNOWN never becomes persisted authority. New OPEN case r1; changed uncertain
observation advances once; unchanged observation preserves revisions. Successful
recheck requires OPEN to RESOLVED +1 and matching final resolution.

COMMITTED zero earning is REDEEMED + ZERO_ELIGIBLE_EARNING; positive is
REDEEMED_AND_CREDITED + CREDITED; RELEASED is RELEASED + NONE. Each terminal
wallet revision advances exactly one. RECONCILIATION alone uses NONE + NONE and
null wallet revisions. Direct final settlement has null case projection; final
recheck has its matching resolved case. A rejected first stale settlement has no
fabricated reconciliation snapshot/case. STALE_CASE/STALE_OBSERVATION/UNCHANGED
preserve exact allowable projections. Proof IDs are structural references only;
these validators never prove database membership, witnesses or conservation.

## Fixtures and executable gates

Frozen fixture:
`backend/src/test/resources/loyalty/terminal/v1/sql-wire-golden.json`.
It contains manual positional frames and fixed hashes checked independently with
.NET SHA-256. The existing request hash is preserved. Test consumers load
expected values; neither Kotlin nor SQL produces the other's expected results.
Adding a vector requires independent bytes/expected review, never updating a
golden from production output. Closed test admission is ADMITTED/REJECTED/UNKNOWN;
UNKNOWN fixture admission fails the test.

Phase 1 corpus includes null/empty/UTF-8/supplementary framing, fixed request
and forged/unknown/extra/numeric/leading-zero/cross-variant rejects; complete
empty NO_APPLICATION and all-seven-collection contradictory observations,
numeric ordering/shared payment/null references, duplicate/unknown/missing
membership rejection; checked money boundaries, exact microseconds and OPEN/
unknown case. Four direct snapshot variants (zero/positive commit, release and
reconciliation), their applied envelopes, first-stale rejection without case and
cross-variant rejects are also fixed independently. This is an executable
starter corpus, not full E31F acceptance.

Before GREEN is accepted, extend independent vectors/tests for every source and
request variant, every authority-field mutation/membership and permutation,
stale observation versus later authority (future writer gate), same-observation
r1/r2 equality, null attempt/detail/fence variants, all terminal/reconciliation/
rejection receipt variants, raw-only invalid Unicode/duplicate keys/trailing
tokens, integer exhaustion, finite time ranges, NaN/infinities, unsupported
currency and fractional minors. E31E2's existing receipt tests remain mandatory;
the starter corpus does not claim complete receipt SQL coverage.

Run Kotlin golden checks first to establish sound fixtures/compilation. Then
real PostgreSQL 16 Testcontainers tests must fail on V52 specifically because
E31F helpers do not exist (SQLSTATE 42883), not missing Docker/compiler errors.
GREEN must add the forward migration only after RED and approval of this
contract. Prove clean install, V51 and V52 upgrades, preserved history/rows and
checksums, idempotent migrate, exact helper signatures/config/owner/ACL,
runtime/PUBLIC/inherited denial, pg_temp/public shadow resistance, timezone/
DateStyle independence, zero DML across commercial/loyalty tables and v1 0A000
for null/malformed/canonical C requests. Existing V52 tests must pass unchanged.

Two independent exact-head reviews, affected regression, repository hygiene,
hosted CI and honest postmerge evidence remain gates for any later delivery.
No Phase 1 result closes E31/E3, activates E2/E3, or proves E32/E33.
