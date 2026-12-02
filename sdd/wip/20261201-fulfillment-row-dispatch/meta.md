# Despacho por orden en la consola USER

**Prioridad** P2 · **Estado** implementación local candidata; cierre pendiente · **Base de implementación** `f170456672d226c29d7d28dd721ccb480966500f` · **Fecha** 2026-12-01.

Corte frontend StoreCore single-tenant. La auditoría Astra motivó revisar el nombre accesible del tracking, la activación repetida y el trabajo simultáneo sobre dos pedidos. El SDD sobre `f170456` recibió GO documental por doble revisión antes de implementar; los gates de CI real y revisión del código candidato siguen pendientes. La evidencia local y los límites están en `4-implementation/progress.md`.

## Evidencia de origen en la base

- `frontend/src/app/features/admin/fulfillment.view.html:38` usa name dinámico sin label. En la línea 46 el botón de envío carece de disabled. `fulfillment.view.ts` oculta las acciones de todas las filas cuando loading cambia.
- `frontend/src/app/features/admin/fulfillment.store.ts:52` inicia loading global antes de exhaustMap. El segundo despacho que llega con el primero pendiente se descarta. El efecto RMA usa otro exhaustMap. El reload global limpia la lista. La inspección acredita la estructura de código, no una medición en navegador.
- `user-order-detail.view.html:51–60` ya asocia tracking con un label envolvente y declara disabled. El detalle permanece como consumidor de regresión.
- Contrato previo en `sdd/features/20261006-commerce-closed-states-and-fulfillment-eligibility/` y cobertura en `frontend/e2e-real/commerce-fulfillment.spec.ts`. Este cambio conserva la autoridad de elegibilidad, las rutas y los DTO. Cierre sujeto a evidencia independiente de ejecución.

Primera revisión Astra del candidato documental `0601db0e`: cambios solicitados en plazos, foco y evidencia RED/GREEN. Esas observaciones se incorporaron en la revisión posterior del SDD.

Segunda revisión Astra sobre `bed9a00b`: se corrigió la planificación del transporte según la rotación de CSRF en la misma sesión USER, el destino de foco y la distinción entre evidencias de navegador y store. La implementación se basó en el contrato dual aprobado `f170456`; este estado no declara TASK-004–007 completos.
