# Evidencia local — CUSTOMER wallet (PCC-016 partial)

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
