# Buyer order history presentation

- Status: draft PR #559. Local-only rebase onto #545 `227fdd678d769d5fe71a02af920f4b15b3f9d738` prepared on 2026-12-04; current-head full local/hosted gates and renewed reviews pending. Historical approvals and Verify apply only to the older reviewed head. See `local-preparation-20261204.md`.
- Source: Phase 1 buyer order list/detail audit after price presentation PR #545.
- Value: a buyer can recognize a purchase by its public number, local date and recorded state without seeing a technical route key.
- Scope: StoreCore buyer order list/detail, shared historical facts date presentation, typed empty state, CUSTOMER authority/phase integration, and affected route fixtures/probes. This branch is stacked on PR #545; it cannot ship before that PR.
- Sensitivity: order identities and amounts in tests are synthetic. No customer data, payment command or backend change.
