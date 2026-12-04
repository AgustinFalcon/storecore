# Diseño técnico

Container → View → ComponentStore → ManageCustomerLoyaltyUseCase.wallet → CustomerLoyaltyHttpRepository.wallet → walletFromWire. Una sola traducción wire existente; error tipado para distinguir contrato inválido. Sin endpoint nuevo, storage ni comando.

Fence local sigue #561: identidad CUSTOMER + authenticationEpoch + revisión monotónica, AccessCoordinator y AccessMutationFence; rota cancelación antes de reset y cancela anterior luego de limpiar. Admisión y publicación verifican autoridad viva. Destroy cancela transporte. La vista recibe snapshot coherente y usa clases cerradas con constructor privado/fromWire Unknown.

Pruebas unitarias contrato/estado/store con sujetos y transporte HTTP; Playwright productivo con transporte sintético controlado (no backend real), responsive, foco, axe, cero mutaciones wallet, logout retenido y no reaparición. Sin evidencia externa de homologación.

Review follow-up: la pérdida de actor con contexto CUSTOMER previamente admitido resuelve SignIn. empty(authority) produce Denied para SignIn. La cancelación del fence permanece inmediata y no depende de recibir el error después de authInterceptor. View ofrece acción routerLink al destino cerrado CustomerLoyalty. Integración real authInterceptor+HttpTestingController+repository/use case/store/container/view cubre 401 wallet y de otra lectura CUSTOMER con snapshot ya visible. Se prueba que no vuelve a salir GET sin autoridad. Importes tienen token semántico strong, nowrap y tamaño acotado dentro de grid adaptativo; Playwright mide número de rects y ancho del contenido a 390/1440.

## Amendment pendiente — retorno de login al wallet

El frontend reconoce `CustomerLoyalty` y `/customer/loyalty`, pero `UnifiedAccess.ReturnDestination` no reconoce ese wire/path y el CHECK publicado en V20 lo rechaza. Una modificación aislada del enum rompería la persistencia del challenge. V20 es inmutable. El corte necesita extender el único traductor backend existente y una migración forward que agregue `CUSTOMER_LOYALTY` sin quitar las alternativas existentes, además de paridad frontend/backend/DB.

### Asignación pendiente y dependencias — 2026-12-04

Coordinación inspeccionada en master `4d703ee1f6f036c09cc147040a06f1c560f50dbc`: [R0 y asignación candidata, líneas 172–200](https://github.com/AgustinFalcon/storecore/blob/4d703ee1f6f036c09cc147040a06f1c560f50dbc/sdd/wip/20261122-phase1-commercial-coordination/3-tasks/e33l-effective-role-precondition.md#L172) y [gate del censo R0A](https://github.com/AgustinFalcon/storecore/blob/4d703ee1f6f036c09cc147040a06f1c560f50dbc/sdd/wip/20261122-phase1-commercial-coordination/3-tasks/e33l-r0a-acl-manifest.md#L350). Son referencias al baseline inspeccionado, no evidencia de implementación en esta rama.

V57 es la última migración publicada en ese master; no hay SQL V58–V60. La reserva vinculante de #531 mantiene V58 para el primer E33-L. La propuesta V58 R0 ACL/provisioning → V59 E33-L → V60 wallet **no está aprobada** y V60 está **sin asignar**. Queda retirada la sugerencia anterior de proponer V59 para wallet tras V58: podría colisionar con esa coordinación. Este WIP no reserva V59, V60 ni V61, no saltea versiones y no autoriza SQL. Antes de escribirlo se requiere amendment de asignación exclusivo, revisado y fusionado, concordante con R0/E33-L y #572/#540. Si se acepta la reasignación candidata, la publicación de wallet espera R0 y E33-L fusionados y verificados, usando únicamente el número que resulte asignado.

El cierre R0A requiere resolver el censo pendiente y demostrar autoridad offline de upgrade sobre instalaciones con owners históricos mixtos; el documento R0A por sí solo no autoriza migración. Wallet no amplía el catálogo ni decide ownership o privilegios generales. Sus pruebas reales deben usar el contrato runtime finalmente aprobado: owner de contenedor, `SET ROLE` o `GRANT` de fixture no prueban login directo runtime. AC1 y la promoción de #572 permanecen **NO-GO** mientras falten asignación y pruebas; PCC-016 sigue partial y abierto.

### Corte de implementación futuro — pendiente, sin GO

1. Migración forward de número aún no asignado: reemplazar solamente `unified_access_challenges_return_destination_check`, conservar todos sus casos vigentes y agregar `CUSTOMER_LOYALTY`. Sin editar V20 ni otras migraciones publicadas, reescribir challenges existentes, agregar grants o activar settlement/proveedores.
2. Extender `ReturnDestination` en `backend/src/main/kotlin/com/storecore/identity/domain/UnifiedAccess.kt` con el caso CUSTOMER y sus traducciones wire/path exactas. Mantener `Unknown`, entradas inseguras fail-closed y USER→HOME; `JdbcAccessChallengeStore` sigue persistiendo/decodificando el tipo cerrado. No añadir otro traductor ni comparaciones de strings en vistas o stores.
3. Reutilizar el tipo cerrado frontend existente; completar sus pruebas de paridad. Ningún nuevo endpoint, comando wallet, almacenamiento browser ni cambio de reglas de saldo.

### Pruebas y aceptación futuras — no ejecutadas en este amendment

- `ReturnDestinationTest.kt` y `UnifiedAccessResolutionTest.kt`: wire/path exactos, permisos CUSTOMER, USER→HOME, Unknown y variantes con query/fragment/encoding rechazadas.
- `IdentityHttpIntegrationTest.kt`: login CUSTOMER simple y challenge dual contra PostgreSQL; comprobar el wire persistido y su lectura, selección CUSTOMER→wallet y USER→HOME, replay sin nueva sesión, cookie de challenge y cookies/CSRF por realm. Mantener las regresiones de origen, expiración y revocación.
- Prueba de migración PG16 dedicada: instalación limpia y upgrade sembrado desde el predecesor finalmente aprobado, challenges anteriores intactos y consumibles, todos los casos previos del CHECK admitidos, wallet admitido y wire futuro rechazado. `Flyway validate`, checksums históricos estables, sin permisos runtime adicionales, y recorrido con el login runtime aprobado. No fijar ahora un target V60/V61.
- `frontend/src/app/domain/access/access-types.spec.ts`: incluir CustomerLoyalty en roundtrip, path exacto y compatibilidad de realm. `frontend/e2e-real/unified-access.spec.ts`: browser contra backend real desde la ruta protegida y desde acción SignIn; CUSTOMER simple/dual retorna a wallet, USER termina en HOME sin GET wallet, y replay conserva aislamiento/cookies/CSRF. `frontend/e2e-real/customer-loyalty.spec.ts` cubre checkout D3 y no acredita esta aceptación.
- Repetir gates de frontend/rutas reales, dos reviews independientes y Verify sobre SHA/base final; registrar evidencia durable y actualizar AC1 sólo después. Playwright con transporte sintético y este amendment no acreditan retorno real, runtime ACLs ni homologación.
