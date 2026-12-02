# Functional specification — buyer order history

The buyer order list and detail currently print the technical order ID, raw timestamps and internal copy such as "Cuenta customer" and "Snapshot". PR #545 addresses monetary formatting and SKU in order detail; this cut starts after that work and must not duplicate it.

## Acceptance

1. The list link and detail heading identify a purchase by its authoritative public `orderNumber` when present. The technical `id` remains the route key and tracking identity but is absent from visible copy and accessible names. If `orderNumber` is absent, the link says "Ver detalle del pedido" and the heading says "Detalle del pedido"; no number is inferred from `id`.
2. Creation, update and recorded timeline instants use one `es-AR` presenter in `America/Argentina/Buenos_Aires`, with date and time and a visible "Hora de Argentina" explanation in the detail. `2026-11-08T02:30:00Z` displays as 7 November 2026 at 23:30; an explicit offset has the same deterministic interpretation. A date without time or a date-time without `Z`/offset is not an admitted instant. Null/invalid creation or update shows "Fecha no disponible"; invalid timeline evidence follows the existing unavailable fact boundary, without fabricating an event or today's date.
3. Buyer-facing copy uses "Mis pedidos", "Volver a mis pedidos", "Código de seguimiento" and a neutral historical description. The list identifies each unit amount as "c/u". It does not expose "Cuenta customer", "Snapshot" or "Lectura solamente". Status labels continue to come only from closed domain types; a delivered shipment does not receive a fixed warning color.
4. The empty message distinguishes no purchases in the account from no matches under active typed status filters and from an empty later page. Loading and errors with retry do not claim the account has no orders. An empty later page takes precedence over filters, so "Anterior" remains available. Unknown query state never asserts an empty account. Pagination and filter commands keep their existing typed query behavior.
5. With technical `id=87` and public `orderNumber=SC-481`, the list shows `SC-481`, navigates to `/customer/orders/87`, the detail heading shows `SC-481`, and back returns to the list. The same behavior holds for a missing number with no technical ID leakage. The detail retains a visible H1 "Detalle del pedido" while loading, on error and when absent, so `aria-labelledby` is never orphaned. Do not change customer authorization, payment, delivery or return eligibility.
6. At 320/390/768/1440 px, long public numbers, dates, statuses and line descriptions remain readable without page overflow. Keyboard navigation and axe serious/critical checks pass. Shared historical facts continue to render safely in the USER order detail.

## Deferred

- Late customer reads after actor/session changes need a separate generation-fence security gate; this presentation cut makes no claim of fixing it.
- No fulfillment workflow, invoice download, carrier tracking lookup, refund command or backend projection change is implied.
