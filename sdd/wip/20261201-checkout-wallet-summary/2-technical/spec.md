# Technical contract

Extend the existing single `walletFromWire` translator projection to retain already-validated held/recovery/expiry fields. Exact field, decimal, policy and expiry validation remains unchanged. Pure closed WalletReadState exposes Unknown/Loading/Ready/Unavailable with private constructor and fromWire Unknown fallback.

Checkout container provides a dedicated wallet ComponentStore; view receives state and emits refresh. Container subscribes to customer actor/authentication and access context with a generation fence, cancellation and component teardown. Store calls existing ManageCustomerLoyaltyUseCase.wallet; no HTTP in view, domain or component. Summary does not read/write loyalty journal or command state. Explicit refresh clears old snapshot before read; refresh cannot overlap. Actor change triggers a new authorized read and clears all prior data. No new repository/mock in production.

Tests first: preserve all magnitudes; unknown/malformed wallet fails closed; latest authorized read only; logout/context/epoch clears pending and completed snapshots; refresh failure hides old data; large-value rendering/zero/expiry; browser keyboard refresh/error/retry/mobile/desktop and zero POST evidence. Existing checkout suite protects command behavior.
