# Implementación local — despacho por orden

Base documental y de código: `f170456672d226c29d7d28dd721ccb480966500f`. Este corte sólo cambia frontend y tests; no cambia Spring, PostgreSQL, CUSTOMER ni transportista. No se declara homologación ni integración externa.

## RED ejecutado sobre la base

Se extrajo `f170456` a un checkout temporal separado del candidato. Las aserciones nuevas se ejecutaron allí antes de atribuirles GREEN al candidato:

- `npx vitest run --globals src/app/features/admin/fulfillment-red.spec.ts`: 1 test, 1 fallo esperado. Tras admitir A y B y completar A, las llamadas reales al use case fueron `['A']`; la aserción exigía `['A','B']`.
- `npx playwright test e2e/fulfillment-red.spec.ts --grep 320px`: 1 test, 1 fallo esperado. El textbox de A no se encontró por el nombre accesible «Tracking de la orden 101».
- `npx playwright test e2e/fulfillment-red.spec.ts`: el caso específico A/B falló porque el botón «Enviar» de B desapareció con la respuesta de A retenida. Los tres casos de tracking también fallaron. El servicio de Playwright se cerró al salir.

Estas pruebas RED viven sólo en el checkout temporal para no introducir tests que deben fallar en el candidato.

## GREEN del candidato

- `npx vitest run --globals src/app/features/admin/fulfillment.store.spec.ts src/app/features/admin/fulfillment-operation.spec.ts src/app/core/auth/user-csrf-recovery.spec.ts`: 11/11. Incluye FIFO A/B, slot ship/RMA, guard directo, Unknown/inelegible, respuesta perdida, GET fallido y relectura, reloj virtual 30/15 s, página obsoleta, cambio de generación USER y recuperación manual de CSRF.
- `npm run verify`: arquitectura, smoke, lint, 261/261 suites Angular con 1866/1866 pruebas y build. El build reporta la advertencia ya existente del presupuesto inicial (780,74 kB frente a 700 kB); terminó con código 0.
- `npm run test:a11y -- e2e/fulfillment-row-dispatch.spec.ts`: 3/3 en Chromium a 320, 390 y 1440 px. Comprueba nombre accesible, foco en estado no interactivo mientras el botón sigue deshabilitado, Enter repetido, cola B, payload y conteo por orden, ausencia de desborde de página y axe sin violaciones graves/críticas. Capturas de cola y resultado: `frontend/test-results/fulfillment-row-dispatch-*/{queued,completed}-*.png` (artefactos locales ignorados por Git).
- `npm run check:ua-real`: sintaxis, TypeScript, provider fixture y descubrimiento de tests, código 0.
- `npm run test:ua-real -- --fulfillment-row-only`: 2/2 contra Chromium, Spring y PostgreSQL 16 reales. Dos órdenes elegibles, misma sesión USER: respuesta de A retenida tras commit y respuesta de A perdida tras commit. B sale de la cola una vez, con CSRF vigente; ambos GET finales confirman `Preparing` y el conteo durable es un evento por orden. No se expusieron cookies ni tokens.

La última corrida completa `npm run test:ua-real` terminó 32/33. Falló el primer caso E01 por timeout mientras Angular mostraba un overlay transitorio `TS2339 transportError$` debido a una edición del agente durante el arranque del servidor; los dos casos nuevos y los otros 30 pasaron. Se requiere una corrida limpia completa sin ediciones para afirmar 33/33. Al intentar esa corrida, Docker Desktop respondió «manually paused»; no se reinició el servicio global. El contenedor descartable anterior fue eliminado. El gate completo y TASK-004/005/006/007 siguen pendientes hasta tener la evidencia final y las revisiones independientes.

## Correspondencia con el contrato

- US-1 / DD-1, DD-4: label único de tracking, transiciones cerradas y mapper existente; la pantalla no usa strings wire.
- US-2 / DD-2, DD-6: slots por orderId, command con payload congelado, una cola FIFO USER y CSRF instalado antes de suscribir el siguiente POST.
- US-3 / DD-3, DD-5: POST ambiguo nunca se reenvía automáticamente; GET de detalle autoritativo, plazos locales y relectura explícita.
- US-4 / DD-4: estado textual por fila, foco no interactivo, table scroll y verificación 320/390/1440.
- US-5 / DD-1, DD-3: guard de elegibilidad al admitir, generación de consulta y revisión de mutación, aislamiento USER y descarte de respuesta vieja.

El GET de orden no se interpreta como renovación CSRF. La renovación usa un observable único de `UserCsrfRecovery`, compartido con el interceptor, con plazo propio de 15 s. Una falla deja B en cola y expone reanudación manual sin repetir A.

## Ajuste tras revisión Bugbot del candidato 9a911ad8

Bugbot pidió dos correcciones P3. El borrador de tracking pasó a ser estado del store: sobrevive a una página distinta o un GET fallido que aún permita la misma transición, se elimina cuando la lectura autoritativa confirma el avance y se purga con la generación USER. El control «Volver a consultar» ahora referencia por `aria-describedby` el estado y el motivo de `ConsultaFallida`, también cuando la acción original fue `Packed` o RMA y no existe campo de tracking. Al reanudar la lectura, el motivo se retira.

Código corregido: `3499f7aafd331f007660a64f70b60335e7ba62c3`. Pruebas nuevas: tres casos del store para paginación/confirmación, misma transición todavía permitida y USER fence; un caso Chromium verifica `toHaveAccessibleDescription` para Packed y RMA y su limpieza tras GET válido. `npx vitest run --globals src/app/features/admin/fulfillment.store.spec.ts src/app/features/admin/fulfillment-operation.spec.ts` terminó 13/13; `npm run test:a11y -- e2e/fulfillment-row-dispatch.spec.ts` terminó 4/4; `npm run verify` terminó 261/261 suites, 1869/1869 pruebas, lint, arquitectura y build (con la advertencia de presupuesto inicial ya existente). El gate real completo permanece pendiente por Docker Desktop pausado manualmente; no se arrancó el servicio global para esta corrección.

## Ajuste tras revisión Astra del candidato 8ef93f6d

- P1: al cambiar filtro o página por decisión del usuario se limpian las filas de la consulta anterior antes del GET. Una recarga de fondo conserva las filas actuales. Los slots de mutación pendientes sobreviven al cambio de consulta. El test mantiene A en vuelo mientras B tarda y luego falla con 503; B no se puede admitir desde la página anterior y A conserva su bloqueo.
- P2: la lectura autoritativa posterior a un POST fallido distingue `NotApplied` (misma transición aún permitida: «Sin aplicar; podés volver a intentar»), `Applied` (transición confirmada) y `Unconfirmed` (otro estado). Son casos cerrados de `FulfillmentOperation`; `FulfillmentCommand` evalúa los estados de dominio cerrados. Tests cubren Packed y RMA con GET rápido, resultado ya aplicado y número de POST antes y después de un reintento explícito.
- P3: el campo de tracking tiene ancho mínimo dentro del scroll horizontal de la tabla. La celda de acción conserva semántica de tabla y su contenedor interno usa flex. En Chromium a 320 y 390 px, TRACK-A y TRACK-B completos son visibles al desplazar la tabla; se guardaron capturas locales ignoradas por Git.

RED sobre `8ef93f6dd34597ad455c5363a422804d6a486519`: `npx vitest run --globals src/app/features/admin/fulfillment.store.spec.ts` produjo dos fallos esperados (fila B retenida tras nueva consulta; «Disponible» en vez de «Sin aplicar; podés volver a intentar»). `npm run test:a11y -- e2e/fulfillment-row-dispatch.spec.ts --grep 320px` produjo el fallo visual esperado: ancho de textbox 58.39 px frente al mínimo de 160 px. GREEN: Vitest focal 16/16; TypeScript de tests y ESLint código 0; Playwright a11y 6/6 a 320/390/1440 px, incluidas consultas lentas/fallidas y estados aplicado/no aplicado; `npm run verify` código 0 con arquitectura, smoke, lint, 261/261 suites, 1872/1872 pruebas y build. La advertencia previa del presupuesto inicial persiste (780.85 kB frente a 700 kB). La primera repetición de `verify` bajo sandbox falló por permisos de lectura de archivos existentes del worktree en el compilador Angular; la repetición autorizada terminó verde. El E2E real completo y TASK-004/005/006/007 siguen pendientes de CI aislado; no se arrancó Docker Desktop global.

## Rebase y hallazgos de revisión final

Tras el merge documental #531, el corte se rebasó sobre `master` `30bacf6c`; el único conflicto de CHANGELOG conservó las entradas de #537 y #548. Dos revisiones independientes del head `288a5562` encontraron un P2 y dos P3. La prueba RED nueva del store reprodujo el P2: el GET de fondo publicó la transición nueva de B antes de que terminase su POST, mientras B seguía «Enviando» (1 fallo esperado, 14 tests restantes verdes). La corrección conserva el snapshot admitido de cada id pendiente sólo si la página devuelta todavía contiene ese id; el GET mantiene autoridad sobre membresía y total. El snapshot se libera al confirmar el POST o la relectura de detalle.

La recuperación de CSRF ahora publica Ready/Renewing/Failed como estado cerrado. Al reanudar, el foco pasa a una única región persistente `role=status`, que anuncia progreso o fallo con instrucción, y una segunda activación no abre otro GET. Una fila sin transición usa el caso cerrado neutral `NoAction`. Las pruebas focales de store, operaciones y vista pasaron 19/19 después de la corrección; el agente de navegador ejecutó 9/9 en Chromium, incluidos commit B adelantado, regreso de página, reanudación con teclado y filas Delivered/Unknown sin acción. `npm run verify` final pasó arquitectura, smoke, lint, 262 suites/1875 tests y build; permanece la advertencia preexistente del presupuesto inicial 780.85 kB frente a 700 kB. ESLint focal y `git diff --check` pasaron. Dos revisores independientes aprobaron el contenido corregido sin P0–P3; falta fijar su SHA definitivo y completar Verify alojado exacto y postmerge. Docker Desktop local permaneció pausado; no se declara homologación externa.
