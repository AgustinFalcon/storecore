# Functional specification — dashboard ARS precision

The operator home currently formats accredited revenue, pending-payment totals and fulfillment totals with zero fractional digits. An authoritative ARS value with cents is silently rounded in the UI, misleading an operator who compares the dashboard with an order or a payment.

## Acceptance

1. Every known monetary value in those three dashboard locations displays its exact value to two decimal places in explicit Argentine peso formatting. The cases 0, 100, 100.01, 100.49, 100.50 and 100.99 remain distinguishable; examples include `$ 0,00` and `$ 100,50` (the symbol separator may be a normal or nonbreaking space). 100.49 never appears as 100 or 101.
2. Unknown or unavailable revenue continues to show "No disponible" with its typed reason, never a fabricated zero. Queue unavailable and bounded-count messages keep their current meaning.
3. The same monetary display contract holds when the operator changes between Today, Last 7 Days and Last 30 Days, using distinct response amounts in each period and asserting the KPI and both queue rows after each selection. Each effective selection reads once; rendering again or selecting the current period performs no extra read. Order counts, role shortcuts, exact order links and time-zone labels remain unchanged.
4. At 390 px and 1440 px, `$ 12.345.678,99` in the KPI and a row of each queue remains fully visible inside its own card/row without overlapping a neighbor. No page-level horizontal overflow or serious/critical accessibility violation occurs.
5. Rendering monetary values does not initiate an extra request or mutate an order, payment, stock or session.

## Deferred

- Inventory risk drill-down and cross-module alert destinations require separate typed query/read contracts; this display cut does not infer them from a bounded queue or arbitrary source ID.
- Financial arithmetic and amount authority remain at the backend boundary; this cut is presentation only.
