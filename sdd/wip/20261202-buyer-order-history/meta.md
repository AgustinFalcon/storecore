# Buyer order history presentation

- Status: draft PR #559; own commit rebased onto current #545 HEAD `4f1d58e2`, local gates passed, renewed exact-head reviews and hosted/final-base gates pending.
- Source: Phase 1 buyer order list/detail audit after price presentation PR #545.
- Value: a buyer can recognize a purchase by its public number, local date and recorded state without seeing a technical route key.
- Scope: StoreCore buyer order list/detail, shared historical facts date presentation, typed empty state, CUSTOMER authority/phase integration, and affected route fixtures/probes. This branch is stacked on PR #545; it cannot ship before that PR.
- Sensitivity: order identities and amounts in tests are synthetic. No customer data, payment command or backend change.
