# Ejecución y evidencia del corte CUSTOMER

Issue de trazabilidad: #560. Base inicial de desarrollo: `30bacf6cc7b313b24ead1dd7fd5860871060ae46`. Tras el merge de #549 se rebasó sin conflictos sobre `bc5b28434a742582ad8b52c44f045a1a99ca7803`. Master avanzó de nuevo con #555 y #562; se rebasó sin conflictos sobre `5d4583696da6444750495402f1355d569f8a2555`. Las pruebas, revisiones y CI del SHA final se repiten para esa base.

## RED

- Suite determinista `customer-orders-session-fence.store.spec.ts`: 23 casos iniciales, 19 fallos funcionales y 4 controles que ya pasaban. Reprodujo lectura sin autoridad, snapshot durante logout pendiente, éxito/error tardíos, cambio de actor y época y selección USER.
- Chromium con transporte controlado: 3/3 rutas fallaron en base porque un marcador privado de A seguía presente con el POST de logout retenido. Trazas fuera del repo en `work/customer-order-fence-browser-baseline-red/`.
- La revisión de seguridad añadió reproducciones de reentrancia de observadores y teardown. No se usaron temporizadores para probar orden de eventos.

## GREEN local

- Suite de stores: 38/38. Incluye limpieza al iniciar revocación, error de revocación, rechazo de GET, éxito/error tardíos, actor y época, CSRF/USER que no deben invalidar, refresh y cargas iniciadas de forma reentrante tras cancelar una lectura vieja. Los dos casos adicionales prueban una carga solicitada en la ventana entre `beginRevocation` y las notificaciones de sesión; no emite GET y la orden anterior desaparece.
- Tipos cerrados `CustomerOrderReadAuthority` y `CustomerOrderReadPhase`: prueba directa de resolución de autoridad, traducción wire y casos `Unknown`.
- Chromium: 6/6 en listado, detalle y resultado de checkout. Tres escenarios retienen el POST de logout con la ruta montada; los otros tres comprueban cambio de época, consulta explícita por teclado, contador no afirmado antes de respuesta y encabezados neutros. Trazas finales fuera del repo en `work/customer-order-fence-browser-pr561/`. Se usaron actores y respuestas sintéticos con transporte controlado; esto prueba el frontend, no la autenticación o entrega de un proveedor real.
- `npm run verify` local pasó sobre el árbol corregido: arquitectura 9/9, smoke de projectService 3/3, ESLint, 261 archivos / 1.898 pruebas Angular y build de producción. El build conserva la advertencia previa de presupuesto del bundle inicial: 786,10 kB frente al máximo de 700 kB; no falla el gate.
- La revisión del primer head del PR detectó que los controles de paginación también se usan en USER fulfillment. Se restauró el comportamiento por defecto `Loaded` para ese consumidor y se añadió regresión; CUSTOMER siempre pasa su fase explícita. La misma revisión detectó la ventana sincrónica de revocación, por lo que `admit` y `accepts` vuelven a consultar actor, época, contexto y `AccessMutationFence` en vivo.
- La revisión de código/seguridad y la de UX de esta iteración no reportan P0–P3 pendientes. La revisión dual obligatoria sobre el SHA exacto del PR y el CI alojado siguen pendientes; ninguna aprobación se transfiere anticipadamente a un commit posterior.

## Alcance y límites

El cambio protege las presentaciones CUSTOMER montadas y sus callbacks locales. No modifica el contrato HTTP, el backend, la autorización del servidor, USER, la operación de pago ni el flujo de logout. El reset distingue una consulta no admitida de una respuesta autorizada realmente vacía. La revalidación de sesión incluye actor, época, contexto activo, autoridad aceptada, revocación y revisión de solicitud.
