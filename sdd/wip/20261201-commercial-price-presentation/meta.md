# P1 · Precios comerciales en el recorrido CUSTOMER

Base auditada: master `6d7ec21d`, 1 de diciembre de 2026. GO sobre la especificación c5c2a954. Implementación local de presentación terminada. La aceptación del recorrido real, la lectura hablada y las revisiones independientes siguen abiertas. Ver [evidencia de implementación](evidence/implementacion.md).

Alcance: tarjeta pública, ficha de producto, carrito y snapshot del pedido del comprador, incluidos los hechos monetarios repetidos dentro del detalle. Checkout actúa como referencia y punto de tránsito. Se preservan autoridad de servidor, historial, contratos de pago y entrega, DB y aislamiento de instalación.

Relaciones: consume `sdd/features/20261113-variant-price-authority`; aplica el diseño de `sdd/wip/20261014-storecore-commercial-ux-hardening` y el inventario P-01/P-02/P-03/C-05/C-09 de `sdd/wip/20260923-storecore-frontend-ux-system-v1`. Las tareas de wallet, catálogo y galería del 1/12 mantienen su propio seguimiento. Referencias y diferencias en [comparación UX](evidence/comparacion-ux.md).
