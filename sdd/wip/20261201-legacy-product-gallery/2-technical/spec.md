# Design and verification

Pure gallery model projects existing ProductMedia in deterministic order, uses primary for initial/fallback selection, preserves valid identity across rereads, quarantines failed IDs and provides closed Ready/Empty/Failed/Unknown states. Component owns keyboard/button presentation and native image events. Active-image DOM is keyed by stable ID so a delayed event from an old image cannot mark a replacement as failed. Legacy images[] is used only when no media entries exist; no invented variant media.

Shared gallery presentation accepts owner identity, product name, media metadata and legacy URLs. Admin URL editor emits immutable arrays through the current draftChange boundary; it neither uploads nor saves independently. Explicit instructions explain HTTPS URLs and the parent Save product action. Browser fixtures supply deterministic photos and broken responses; backend route/write shape remains unchanged.

RED first: domain cover/order/reread/failure assertions and component row edits. GREEN: unit regression, build, lint, architecture and viewport browser tests with keyboard/axe. No claim of real storage/upload E2E.
