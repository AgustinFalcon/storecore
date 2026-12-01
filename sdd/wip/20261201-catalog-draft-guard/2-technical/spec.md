# Design

Track product edits at the existing store edit boundary; server option-authority reconciliation is not a user edit. Reset the edit marker only on deliberate replacement, successful product save or actor invalidation. Preserve it on errors and reads. A closed navigation decision type owns labels/results; Unknown denies departure. Component owns one native modal and one pending callback; duplicate requests cannot replace the first intent. Route guard awaits the modal decision. Component destruction and actor changes cancel outstanding navigation, clear modal state and discard all protected data through the existing actor boundary. Beforeunload warns for unsaved drafts and in-flight work. No persistence and no backend changes.

Verification: RED store regression, decision type and component/guard tests; browser fixture journey for cancel/discard and route departure. Evidence is exact-head local only until coordinator review/CI.
