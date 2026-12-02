# Checkout line identity

- Status: functional and technical specs reviewed GO; implementation in local validation, not yet shipped.
- Source: Phase 1 buyer checkout UX; read-only audit of current checkout summary and cart line entity.
- Value: buyers can distinguish identically named variants before paying.
- Scope: StoreCore Angular checkout summary and the shared shell breakpoint needed to prevent horizontal overflow at 200% text enlargement. No price, stock, payment or backend contract change.
- Sensitivity: example SKUs and money are synthetic; no client or provider data.
