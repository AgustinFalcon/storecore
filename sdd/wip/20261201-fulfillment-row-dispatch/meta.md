# Despacho por orden en la consola USER

**Prioridad** P2 · **Estado** propuesto para revisión de Sol · **Base** master #535, `6d7ec21d` · **Fecha** 2026-12-01.

Corte frontend StoreCore single-tenant. La auditoría Astra motivó revisar el nombre accesible del tracking, la activación repetida y el trabajo simultáneo sobre dos pedidos. Este WIP documenta comportamiento esperado y pruebas pendientes. El GO de implementación está pendiente.

## Evidencia de origen en la base

- `frontend/src/app/features/admin/fulfillment.view.html:38` usa name dinámico sin label. En la línea 46 el botón de envío carece de disabled. `fulfillment.view.ts` oculta las acciones de todas las filas cuando loading cambia.
- `frontend/src/app/features/admin/fulfillment.store.ts:52` inicia loading global antes de exhaustMap. El segundo despacho que llega con el primero pendiente se descarta. El efecto RMA usa otro exhaustMap. El reload global limpia la lista. La inspección acredita la estructura de código, no una medición en navegador.
- `user-order-detail.view.html:51–60` ya asocia tracking con un label envolvente y declara disabled. El detalle permanece como consumidor de regresión.
- Contrato previo en `sdd/features/20261006-commerce-closed-states-and-fulfillment-eligibility/` y cobertura en `frontend/e2e-real/commerce-fulfillment.spec.ts`. Este cambio conserva la autoridad de elegibilidad, las rutas y los DTO. Cierre sujeto a evidencia independiente de ejecución.

Primera revisión Astra del candidato documental `0601db0e`: cambios solicitados en plazos, foco y evidencia RED/GREEN. La revisión de este ajuste queda pendiente.

Segunda revisión Astra sobre `bed9a00b`: se corrige la planificación del transporte según la rotación de CSRF en la misma sesión USER, el destino de foco y la distinción entre evidencias de navegador y store.
