# PCC-015E31E2 — frozen dormant codec contract

Frozen before implementation on base `99b374557f00ea165b35df03c9f953fd79b40f47`.
E31/E3 remain open. This slice adds infrastructure codecs only, without SQL,
JDBC, Spring registration, callers, grants, activation or SQL parity claims.

`decode(snapshot, request)` and `decode(result, request)` require an admitted
`LoyaltyTerminalRequest` context. They never reconstruct a partial request.
Every field below is required, including explicitly nullable fields; extra,
missing and duplicate fields, trailing tokens, arrays, aliases, legacy V51/E2
envelopes and UNKNOWN enum values fail closed to the codec's `Unknown` result.
Object field order and insignificant JSON whitespace are immaterial.

Snapshot exact fields: `{kind,schema,commandId,requestHash,orderId,customerId,
reservationId,policy,sourceKind,observationHash,beforeState,beforeRevision,
afterState,afterRevision,result,walletEffect,earningEffect,issuedPoints,
selectedPoints,releasedPoints,wallet,commitProof,releaseProof,caseBefore,
caseAfter,recordedAt}`. Kind is `loyalty-bound-terminal-snapshot-v1`; schema is
integer JSON `1`. Common fields match the request and the domain factory's
projection exactly. Financial variants have positive selectedPoints and wallet;
COMMITTED has commitProof and null releaseProof/releasedPoints; RELEASED has
releaseProof and releasedPoints equal selectedPoints, null commitProof.
RECONCILIATION has null selectedPoints/releasedPoints/wallet/commitProof/releaseProof,
zero issuedPoints and NONE effects. Initial reconciliation has null caseBefore
and its new caseAfter. Initial financial variants have both cases null. Every
RECHECK has its validated transition's exact caseBefore and caseAfter. Cases
and financial proofs are restored using domain factories and transitions;
serialized redundant fields are checked against their resulting projection.

Wallet exact fields: `{walletId,before,after}`.
Commit proof: `{accreditedWitnessId,checkoutSnapshotId,checkoutSnapshotHash,
bindingId,redeemLedgerId,allocationSetHash}`.
Release proof: `{verifiedUnpaidWitnessId,completeAttemptMembershipHash,
unpaidApplicationId,bindingId,quoteId,quoteHash,allocationSetHash,fenceOrderId,
releaseDispositionHash}`.
Case (standalone and nested): `{id,orderId,reservationId,state,reason,resolution,
revision,observationHash}`; no inferred values or additional envelope.

Result exact fields stay `{kind,schema,commandId,requestHash,outcome,rejection,
snapshot,caseBefore,caseAfter,recordedAt}`. Kind is
`loyalty-bound-terminal-command-result-v1`; schema is integer JSON `1`.
APPLIED has null rejection/caseBefore/caseAfter and a non-null snapshot with
identical request binding and recordedAt. REJECTED has null snapshot, a known
rejection and identical unchanged case projections (or both null only for
initial STALE_OBSERVATION), according to the domain result factory.

UUIDs are canonical lowercase, nonzero. Fingerprints are 64 lowercase hex.
Long values are ASCII canonical unsigned decimal JSON strings within Long
range (zero only where the domain allows it). Instants are UTC with exactly
six fractional digits and `Z`. Encoders write all fields explicitly, without
reflective domain serialization. Enum input passes through closed `fromWire`.

Per complete input document: at most 16,384 UTF-8 bytes, nesting depth 8,
decoded string length 128 UTF-16 code units, numeric token length 19. No arrays.
Limits apply before domain admission; UTF-8 bytes are counted before parsing.
Boundary tests use insignificant whitespace padding to exercise exact byte
cap/cap+1 without inflating domain values. Parser limits supplement an explicit
tree walk. Case/snapshot/result encode output obeys the same limits.
