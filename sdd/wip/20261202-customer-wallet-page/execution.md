# Evidencia local — CUSTOMER wallet (PCC-016 partial)

**Corrección de alcance 2026-12-03, coordinación actualizada 2026-12-04:** la afirmación histórica de AC1 implementado abajo cubre ruta y frontend con HTTP sintético, no el retorno de login real. El backend vigente resuelve `/customer/loyalty` como HOME y V20 no admite `CUSTOMER_LOYALTY` en challenge. AC1 permanece abierto y #572 NO-GO hasta asignación forward revisada y fusionada, predecesores publicados/verificados, pruebas reales, reviews y CI en base final. V58 sigue reservada para E33-L por #531; la alternativa R0 V58/E33-L V59/wallet V60 es propuesta no aprobada, con wallet sin asignar. No se ejecutó esa homologación en este corte documental.

Base: `7e03e54e5f12c7a9a2de3a731a15e05976d2bbf8` (#561). Rama aislada `feat/storecore-customer-wallet-page`.

Implementado AC1–AC5: ruta guardada, retorno cerrado de login, enlace, página read-only; clasificación cerrada y walletFromWire; fence exacto de actor/época/contexto/revocación, cancelación y control antes de dispatch/publicación. El refresh elimina el snapshot anterior. Se reutiliza adapter/use case GET existentes, sin storage de wallet, endpoint nuevo ni comando.

Validación local del 2026-12-02:

- Arquitectura: 9/9 + scan passed. Smoke del servicio TS: 3/3.
- Unitarios focales iniciales: 51/51. Se agregaron cinco casos de errores y cero legítimo después.
- Playwright inicial: 78/82. Se corrigieron semántica dl detectada por axe y el intento del test de click sobre aria-disabled; el segundo se prueba con teclado para verificar que la regla impide dispatch.
- Playwright final focal: 7/7, incluyendo las dos rutas responsive de la matriz productiva; screenshots 390/1440 e inspección visual móvil. Loading retenido, precisión Int64, fecha UTC, cero, denied, unavailable, Unknown por recovery no cero, foco, axe sin serious/critical, cero writes wallet; logout POST retenido, GET tardío ignorado/cancelado y guard de ANONYMOUS/OPERATOR sin GET.
- Transporte Playwright sintético controlado sobre Angular HTTP productivo. NO se ejecutó backend real ni se afirma homologación. El binding real agregado describe la aceptación futura, no acredita ejecución real.
- Build productivo passed. Warning de presupuesto inicial 789.25 kB frente a 700 kB; no error. Lint final passed.
- Primera suite completa: 1945/1947; sólo fallaron censos que debían incorporar nueva leaf/surface (38/37). Se actualizaron. Resultado final abajo.

Sin push, PR, merge ni despliegue. NO-GO movimientos/historial/ledger y ADMIN; PCC-016 sigue partial y abierto. Revisiones independientes, CI alojado y coordinación de base final pendientes. Playwright administra y detiene su servidor local 4338; no queda servicio propio iniciado.

Resultado final unitario: 267/267 archivos, 1947/1947 tests passed (114.74 s). No quedan fallos locales conocidos.

## Gate hosted de rutas reales · 2 de diciembre de 2026

El job `productive-routes-real-e2e` del Verify `46981860490` falló antes de arrancar el runner real: `psd-calendar-routes.test.mjs` exigía literalmente 37 rutas, pero la nueva leaf wallet eleva el manifiesto a 38. `e2e-psd-real/route-matrix.spec.ts` repetía ese número y habría fallado después. Ambos controles ahora comparan los patrones ordenados de los bindings con `productiveRouteDefinitions`; así comprueban cobertura exacta sin codificar un censo obsoleto. `npm run check:psd-real` pasó localmente: checks de seguridad, 13 pruebas Node, compilación TypeScript, lint y descubrimiento de 150 escenarios reales. La ejecución real alojada aún debe repetirse en el nuevo SHA; este resultado local no la reemplaza.

Verify `46985892098` sobre el siguiente SHA mostró un fallo diferente en el job frontend: de 231 E2E, 230 pasaron y el caso wallet de 1440 px falló en el control de legibilidad de Int64. El caso 390 px y las pruebas de autorización pasaron. El CSS redujo el tamaño máximo de las cifras largas, manteniendo al menos 1.1 rem; el E2E ahora mide todos los rectángulos de texto de ancho positivo dentro de la tarjeta y cuenta líneas por su posición vertical, con geometría en el mensaje de fallo. La suite focal wallet pasó 6/6 en Chromium local sin retries, y se inspeccionaron capturas de 390/1440. La diferencia de fuentes Linux/Windows obliga a repetir el CI alojado; no se afirma aprobación de ese gate todavía.

Verify `46990742748` llegó a ejecutar la matriz real PSD: el artefacto JUnit registró 150 casos, 3 fallos, exactamente la nueva ruta `/customer/loyalty` en 390/768/1440 px. Las tres peticiones reales `GET /api/v1/customer/loyalty` devolvieron 200; el fallo ocurrió antes de reflow/axe porque `requiredReads` no incluía un binding explícito para esa leaf. Se agregó el read `customer/loyalty` en la matriz existente y una regresión que exige binding para todas las rutas productivas y ese read exacto para wallet. `npm run check:psd-real` pasó localmente: seguridad del runner, 14 pruebas Node, TS, lint y descubrimiento de los 150 casos. La aceptación real y el gate frontend Linux quedan pendientes de un nuevo Verify; no se los da por aprobados.

## Correcciones de review posteriores a daadd280

- UX P2: disponibles es saldo informado; la nota aclara cotización y condiciones de checkout, sin prometer puntos utilizables.
- UX P3: token numérico en una línea, tamaño acotado y grid adaptativo. Browser mide rects/ancho de cada importe y screenshots revisadas visualmente a 390/1440; Int64 completo legible sin quiebres ni overflow.
- Security P2: authInterceptor puede cancelar el subscriber antes de emitir 401. El fence sigue limpiando inmediatamente; la pérdida de actor con CUSTOMER previamente admitido resuelve SignIn, y el store publica Denied. Hay acción Iniciar sesión con retorno cerrado. No se modifica interceptor ni otros dominios.
- Nueva integración real de interceptor, HTTP repository, use case, store y view cubre 401 wallet y 401 de otra lectura CUSTOMER con saldo visible; valida actor borrado, wallet null, SignIn/Denied y href de login, sin nuevo GET mientras falta autoridad.
- Focal unitario: 4 archivos / 50 tests passed. Playwright final: 8/8 passed con transporte sintético controlado (incluye 401 real del interceptor), medición de números y axe. Un intento previo falló únicamente por aserción de texto concatenado después de introducir strong; se corrigió para verificar el token semántico exacto.
- PCC-016 permanece partial y movimientos/ADMIN NO-GO. Sin push/PR/merge.

Verify completo posterior a correcciones: passed arquitectura 9/9+scan, smoke 3/3, lint, 268/268 archivos unitarios y 1949/1949 tests, build productivo. Warning inicial 789.39 kB/700 kB. Puerto 4338 confirmado sin listeners. Capturas 390/1440 inspeccionadas visualmente, números completos en una línea.

## Re-review security sobre cc8f3ebb — fixture logout durable

El reviewer observó 5/6 en browser: el fixture original seguía respondiendo CUSTOMER autenticado después del logout simulado y la aserción final sobre /login podía capturar una navegación transitoria. Se corrige únicamente el test, sin cambio de producto: el fixture /customer/me pasa a 401 antes de liberar el POST logout retenido. Se exige UI de login sin logout/wallet, se recarga el login y se navega nuevamente a /customer/loyalty. El guard debe mantener login con retorno cerrado; no puede haber nuevo GET de wallet ni ninguno de los marcadores privados previos/tardíos. Se adjunta evidencia durable-signed-out con conteo de probes401 y lecturas wallet.

La suite wallet completa se ejecuta con --retries=0 (6 casos), no depende de URL transitoria ni de sleeps. Lint del archivo y diff-check passed. No se repite verify completo porque el cambio es exclusivamente fixture/aserciones Playwright; el verify de producto anterior (1949 tests, build, lint, arquitectura) sigue siendo la evidencia de producto, sin afirmar una nueva corrida completa.

PCC-016 permanece partial, movimientos/ADMIN NO-GO. Sin push/PR/merge.

Resultado final posterior a fixture/aserciones: Playwright wallet 6/6 passed, --retries=0, 11.7 s. Puerto 4338 sin listeners al finalizar.

## Trazabilidad y revisión preliminar

- Issue #571 acota el corte CUSTOMER de solo lectura; `CHANGELOG.md` registra el alcance. Master base final de esta preparación: `f9b165da36ad32a413f895992caad1144cd9df1c`; el rebase local no tuvo conflictos.
- Dos revisores independientes solicitados con GPT-6.1 Sol/medium volvieron a inspeccionar el HEAD con el fixture corregido y dieron aprobación preliminar sin P0–P3. Seguridad ejecutó 6/6 browser sin retries; UX revisó el delta test/SDD y las correcciones previas. El runtime no expone una identidad verificable de modelo/esfuerzo. Esto no reemplaza los dos recibos obligatorios del PR ni el Verify alojado.

## Publicador PSD del Verify 46994147844

La matriz Playwright real terminó con exit 0, pero el job `productive-routes-real-e2e` falló al publicar el censo: `Unknown published surface` para `PCC-016-WALLET`. El publicador seguía aceptando únicamente SC-SURF-01..34 y las dos superficies RD. Se agrega la nueva superficie a `PublishedSurface`, tipo cerrado del borde de publicación con `fromWire` y `Unknown`; valores ajenos siguen rechazados antes de escribir `route-census.json`. Una fixture positiva exige que la ruta wallet se publique con identidad exacta y la negativa conserva el rechazo de una superficie futura. `npm run check:psd-real` pasó localmente (seguridad/redacción, 15 pruebas Node, TS, lint y 150 escenarios descubiertos). Falta revisión dual y Verify alojado del nuevo SHA; esta evidencia no cierra PCC-016 ni acredita aún 7/7.

Las dos revisiones independientes detectaron además que la decisión final del runner todavía exigía 111 aceptaciones del censo histórico, mientras la ruta nueva lleva la matriz a 38 × 3 = 114. El contrato de evidencia ahora declara cantidad de rutas y anchos, el runner deriva el total esperado y una prueba contrasta ese contrato con el manifiesto productivo. Se repite el check local y ambas revisiones sobre el SHA corregido antes de publicar.

## Amendment SDD-only de coordinación — 2026-12-04

Preparado sobre HEAD `11bb419d`, sin rebase ni cambio de código. Se consultaron los blobs de coordinación de master `4d703ee1f6f036c09cc147040a06f1c560f50dbc`: SQL publicado hasta V57; reserva vinculante #531 V58 E33-L; propuesta no aprobada V58 R0 → V59 E33-L → V60 wallet, con wallet sin asignar. Se retira la sugerencia obsoleta de V59 y se vincula el gate de asignación/censo/ownership con el plan de migración forward y pruebas futuras. No se reserva V60/V61 ni se declara GO. Cambian únicamente `meta.md`, `plan.md`, `2-technical/spec.md` y esta evidencia.

Validación local de este corte:

- Leídos AGENTS y sdd-kit Desktop v1.8.0 (`README.md`, `commands/sdd.spec.md`, `commands/sdd.check.md` y validador de conflictos). Se conserva el formato existente del WIP; no se archiva ni se marca ninguna aceptación completada.
- `validate-spec-conflicts.sh sdd/wip/20261202-customer-wallet-page blocking`: exit 0, sin conflictos detectados por su análisis heurístico de los specs presentes en esta rama. No acredita la asignación ni reemplaza el contraste manual con los blobs master citados. El intento anterior con `--json` falló porque Git Bash no tiene `jq`; el modo texto blocking terminó correctamente, sin instalar dependencias ni modificar el kit.
- `node --test .github/scripts/repository-hygiene.test.mjs`: 11/11 passed. `node .github/scripts/repository-hygiene.mjs`: PASS (3053 tracked files). `git diff --check`: passed.
- Diff de backend/frontend respecto de `11bb419d`: vacío; ningún SQL cambiado. No se ejecutan tests backend/browser porque no hay implementación nueva. PG16, Flyway, login real, reviews del amendment, Verify alojado y revisión de base final siguen pendientes.

Commit local únicamente; sin push, merge ni despliegue. AC1 y #572 permanecen NO-GO; PCC-016 partial y abierto, movimientos/ADMIN y activación fuera de este corte.
