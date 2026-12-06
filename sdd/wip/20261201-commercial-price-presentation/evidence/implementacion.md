# Evidencia de implementación · 1 de diciembre de 2026

La especificación revisada corresponde a `c5c2a9549cc6ccd7f1186d871854f74c1e7db8b9`. El coordinador comunicó el GO y las dos aprobaciones Astra en el chat. El WIP carece de recibos de archivo para esas dos revisiones de especificación. El código y las pruebas corresponden a `49fd4dc750321cad55378aba3476c511a0a13c66`.

## Evidencia funcional

- **F1 y F2.** La tarjeta usa la cotización representativa elegida por el dominio. La ficha consulta la variante seleccionada. Ambas usan `CatalogPricePresentation.original` para el badge, «Antes» y el original tachado. El test Angular prueba una oferta sin ahorro en el mínimo mientras otra variante tiene un descuento real. El browser comprueba la supresión conjunta al cambiar de variante. Los comandos siguen enviando SKU y cantidad.
- **F3 y F5.** El pipe compartido recibe la moneda de la respuesta. El catálogo usa la moneda del contrato de instalación. Los derivados del carrito y el total del checkout comparten suma en centavos seguros. La prueba unitaria cubre cero, decimales, importe máximo, escala inválida, valores fuera de rango y desbordamiento. La tabla distingue precio unitario y subtotal extendido. El resumen identifica el total de productos.
- **F4 y F5.** El mapper reconoce `CartCurrency` en el borde y valida el total histórico antes de cualquier coerción. Se conserva un total ARS cero. Los cinco casos HTTP interceptados pasan por el mapper productivo y el DOM de la orden. Cubren moneda ausente y futura, total ausente o malformado y cero numérico. El detalle y los hechos repetidos muestran el mismo resultado.
- **F6.** En Chromium, la selección por teclado A → B → Unknown conservó el foco en el selector y registró una actualización atómica por transición. La opción con precio desconocido permite consultar su estado y mantiene deshabilitada la compra. Las pruebas inspeccionan el árbol accesible y comprueban cero violaciones axe de impacto serio o crítico en las superficies examinadas. Las capturas del carrito y de la orden comprueban el importe máximo sin recortes. La cifra entera y sus decimales quedan juntos en una línea y la tabla se puede desplazar con foco de teclado. [Capturas y registros DOM](responsive/)
- **F7.** El caso `real SKU quote follows the buyer from the minimum card to the created order` integra la suite `test:showcase-commerce-real`. Usa el producto promocionado del dataset local, prepara un segundo SKU mediante la API del runner y crea un CUSTOMER descartable. Lee las respuestas de catálogo, PDP, carrito, checkout y orden y correlaciona el identificador creado. La suite sintética se ejecutó por separado. La ejecución del caso real continúa pendiente.

## Ciclos RED y GREEN

1. **Snapshot.** El mapper anterior convirtió un total ausente en `0`. Angular reprodujo `expected +0 to be null`. La misma prueba pasó tras validar el valor histórico.
2. **Aritmética y formato.** El primer build de las pruebas falló por faltar el presentador y la suma compartida. Tras implementarlos pasaron los dos tests para formato, límites y cálculo.
3. **Reflow.** El máximo ARS produjo desplazamiento horizontal de página a 320, 390 y 768 px. A 1440 px pasó la prueba inicial. Tras ajustar la grilla, se comprobó además con `Range.getClientRects()` que ningún dígito del máximo salta a otra línea. Pasaron 8/8 recorridos de precio y reflow en los cuatro anchos.
4. **Fixture de tarjeta.** El mapper rechazó un fixture de inventario incompleto. Se agregó su proyección válida y pasaron los 20 tests focalizados de dominio, mapper y componentes.

## Gates

- `npm run test:a11y -- --workers=3` pasó **219/219** en Chromium en 3,6 minutos. Los cuatro anchos fueron 320, 390, 768 y 1440 píxeles CSS.
- `npm run check:ua-real` pasó la verificación estática y descubrió 38 pruebas en cinco archivos, incluido el caso F7.
- La primera ejecución de `npm run verify` tuvo un timeout de cinco segundos en una prueba de lazy routes (1859/1860). La repetición con dos workers pasó 1861/1861 tests en 261 archivos.
- Sobre el SHA final de código 49fd4dc7, `npm run verify` terminó con código 0. Pasaron arquitectura, smoke, lint y las 1862 pruebas de 262 archivos Angular/Vitest. Terminó el build de producción. Se usaron VITEST_MAX_WORKERS=5 y NG_BUILD_MAX_WORKERS=3.
- El build base de c5c2a954 midió 780,23 kB iniciales. La implementación midió 781,61 kB, un incremento de 1,38 kB. Ambos builds superaron el umbral de aviso de 700 kB y quedaron por debajo del umbral de error de 900 kB. Los presupuestos se preservaron.
- El recorrido Chromium de tarjeta, navegación, selección y axe tardó entre 2,5 y 3,3 segundos por ancho en la corrida focalizada. El tiempo de dos cambios con la captura intermedia fue de 134–160 ms según las trazas. Es tiempo de interacción end-to-end. El pipe Angular es puro y reutiliza una instancia de Intl.NumberFormat.

## Pendientes de aceptación

- El runner real requiere un JAR en `backend/target` y una base PostgreSQL descartable vacía. El worktree carecía del JAR. La revisión automática rechazó compilarlo porque escribir en backend excedía el alcance de esta ejecución. No se inició el runner ni se aprovisionó PostgreSQL.
- Las trazas se tomaron del DOM y del árbol accesible de Chromium. Sigue pendiente el registro de voz de un lector de pantalla real para confirmar el único anuncio audible de cada transición.
- El coordinador gestiona las dos revisiones independientes de implementación. TASK-005 permanece abierta y las tareas de revisión conservan su dependencia del recorrido real.

## Correcciones de revisión UX sobre 2433533a

La corrección de código corresponde a `b6a1b14b2d7ca1c87686d3af1f843d45562562c0`.

- **Fulfillment USER.** La prueba Angular reprodujo «Moneda no disponible 150» y el total ARS sin importe. La lista ahora usa el mismo pipe comercial que el detalle. Se verificaron moneda desconocida, total ARS 150, total ausente y cero ARS válido.
- **Líneas históricas CUSTOMER.** La prueba Chromium falló al intentar identificar dos artículos homónimos por SKU. El detalle ahora muestra el SKU del snapshot debajo del nombre. Chromium comprobó cada SKU junto a su cantidad y precio unitario. El E2E del backend real también ubica la fila por el SKU vendido antes de verificar los números.
- **Carrito.** El test Angular encontró el descuento donde debía estar el subtotal. El nombre/SKU, el precio unitario vigente y el subtotal ocupan las tres primeras columnas. La cantidad, el precio original y el descuento siguen disponibles en la tabla. Chromium verificó dos líneas con y sin promoción a 320, 390, 768 y 1440 px. Midió los límites visibles de los dos importes principales antes de desplazar y comprobó el desplazamiento por teclado cuando la tabla desborda. [Captura móvil](responsive/cart-priority-320.png) y [captura de escritorio](responsive/cart-priority-1440.png).
- **Gates focalizados.** RED de 2/2 Angular y del caso Chromium de SKU. GREEN de 2/2 Angular y 9/9 Chromium. `npm run check:ua-real` pasó y descubrió 38 pruebas. En esta corrección se verificó estáticamente el E2E real. No se inició Docker.
- **F6.** La comprobación de voz por lector de pantalla sigue pendiente. Las trazas DOM previas continúan siendo evidencia de actualización de la región live y foco.
- **Verify del frontend.** `npm run verify` terminó con código 0. Pasaron arquitectura, lint, smoke y 1863 pruebas en 263 archivos. El build de producción midió 781,76 kB iniciales y conserva el aviso de presupuesto de 700 kB.

## Rebase sobre master · 2 de diciembre de 2026

- El código rebasado y la adaptación del fixture cerrado de moneda llegaron a `fe048bbb34a95bbe337650a021f28128d652c5df` sobre `f9b165da36ad32a413f895992caad1144cd9df1c`. El conflicto de fulfillment conservó la operación y el foco ya integrados en master y añadió el formateo histórico del importe.
- `npm run verify` pasó: arquitectura, smoke, lint, 267 archivos / 1922 pruebas y build de producción. El bundle inicial midió 788,11 kB, con aviso no bloqueante del umbral de 700 kB.
- Los 31 E2E focalizados de catálogo, precios, carrito y postventa pasaron. La primera suite completa encontró 237/239 correctos: dos pruebas del cercado de sesión aún buscaban el número sin formato. Se cambió el marcador para comprobar el importe comercial visible y mantener la exigencia de que desaparezca al cerrar sesión. Sus 6 E2E pasaron y la repetición completa de `npm run test:a11y -- --workers=4 --reporter=line` pasó **239/239** en Chromium sobre `c4b0e1214a01ef7960b2d27c101c1464aae81c92`.
- Dos revisores GPT-6.1 Sol independientes examinaron el diff rebasado hasta `fe048bbb`: arquitectura/UX aprobó sin P0-P3 tras 45 pruebas focalizadas; seguridad/integridad aprobó sin P0-P3 y ejecutó `npm run check:ua-real`. La última corrección de un selector de E2E es posterior a esas revisiones y requiere comprobación final del delta.
- **F6 y F7 siguen abiertos.** El registro audible de un lector de pantalla real y la ejecución del recorrido con backend/base descartables no se sustituyen por estas suites de navegador ni por la comprobación estática del runner.

## Primer F7 alojado · 2 de diciembre de 2026

Verify `46984776427` ejecutó el job real de acceso y comercio sobre `4d25a911708d561473ebc0b8627047e65813eb9c`. Seis escenarios del job pasaron y el nuevo caso F7 falló en el test al leer `response.json()` de una respuesta de orden que la navegación había descartado (`Network.getResponseBody: No resource with given identifier found`). No se atribuye este error al checkout ni se afirma el recorrido F7 como aprobado. La prueba ahora consulta el snapshot autenticado con el `page.request` que comparte las cookies del navegador y consume el JSON antes de navegar a la vista histórica; después compara la vista con ese snapshot. `npm run check:ua-real` pasó localmente (prueba del proveedor 1/1, TypeScript y descubrimiento de 40 escenarios). El runner real con PostgreSQL/backend debe repetirse en el nuevo SHA; F6 audible también continúa pendiente.
