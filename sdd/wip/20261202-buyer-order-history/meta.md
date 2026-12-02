# Buyer order history presentation

- Status: functional and technical specs approved by two independent reviewers; implementation and local gates in progress.
- Source: Phase 1 buyer order list/detail audit after price presentation PR #545.
- Value: a buyer can recognize a purchase by its public number, local date and recorded state without seeing a technical route key.
- Scope: StoreCore buyer order list/detail, shared historical facts date presentation, typed empty state, and affected route fixtures/probes. This branch is stacked on PR #545 head `03f93f2e`; it cannot ship before that PR.
- Sensitivity: order identities and amounts in tests are synthetic. No customer data, payment command or backend change.
