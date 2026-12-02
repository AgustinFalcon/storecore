# PCC-015E33L contract cut — 2026-12-02

## Decision

This cut freezes the E33-L semantic spec only. It is not implementation, not
V58, not activation, and not E3/E35 closeout. Reviews of this PR are GO
(`reviews_as_go`) for the documentary scope in
`3-tasks/e33l-late-conflict-contract.md` and the matching plan/spec
amendments. SQL, worker hooks and codecs wait for a later implementation PR
after this plan and V57 (PCC-015E34A2) both merge.

## Frozen here

- Two phases: runtime commerce episode header plus per-inbox bindings
  under the order lock (every attempt locked; live owner before history
  Conflict) with zero loyalty DML and zero commercial financial effect;
  then an ungranted owner-invoked `loyalty_terminal_late_conflict_v1(JSONB)`
  that inserts a distinct OPEN case on **new E33-L relations**.
- Directions `LATE_CREDIT_AFTER_RELEASE` (ACCREDIT + RELEASED r2/r3) and
  `LATE_UNPAID_AFTER_COMMIT` (REJECT/CANCEL + COMMITTED r2/r3).
- Mutable quarantine, incidents and V57 remote-work owners are not proof.
- Additive versioned wire; V55 v1 codecs and the V56 settle body stay
  immutable; v1 LATE_* forgery stays rejected. Forward-replacing only the
  V56 reject trigger is not authorized (`UNIQUE(order_id,reservation_id)`).
- Provenance content hash preimage is frozen as
  `loyalty-bound-late-conflict-provenance-v1`. Result/rejection `UNKNOWN`
  is never a receipt row.
- Distinct case episode; reservation/wallet/stock/payment unchanged.
- V58 remains reserved by the already-merged allocation amendment and is
  not added in this PR.

## Out of scope

Item 9, `runCatching`, E2 activation, Cloudinary, deploy, E35/E3 completion.
