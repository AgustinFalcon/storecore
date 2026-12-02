# Recovery purchase continuity

- Status: R1/R2/R4 GO from two independent GPT-6.1 Sol reviews after scope correction; bounded implementation complete locally, with final-base gates pending. Emailed reset continuity R3 is deferred / NO-GO.
- Source: StoreCore Phase 1 buyer journey; `20261014-storecore-commercial-ux-hardening` SC-SURF-02/03; current login, recovery and purchase-intent code.
- Value: a buyer who chose a product, variant and quantity can return from the recovery request screen to login in the original tab without losing that selection or creating an unconfirmed cart write.
- Boundaries: StoreCore CUSTOMER browser only. USER access, credentials, recovery tokens and BlackStore are outside this continuation.
- Sensitivity: no merchant data, secret, address or captured token in this spec.
