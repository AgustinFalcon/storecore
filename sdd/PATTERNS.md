# Patterns — StoreCore

## Persistent agent contracts

`AGENTS.md` indexa reglas permanentes en `.cursor/rules/`: migraciones publicadas forward-only, estados de dominio cerrados, límites de seguridad y evidencia exacta por PR. Los controles y sus pruebas se especifican en el WIP activo; estas reglas no reemplazan un GO, la homologación ni prueban por sí mismas integridad de migraciones o CI.

## Installation and profile boundary

Una instalación equivale a un merchant/VM/base/dominio. No agregar shared runtime, `store_id`, `store_hosts`, TenantContext ni routing de tenant. `universal-tools-profile@1.0.0` es un artefacto de datos versionado: declara compatibilidad core 1.x, se previsualiza, se importa mediante merge explícito y auditado, y nunca reescribe valores históricos. Secrets, credenciales y ownership no viajan en perfiles.

## Production architecture

Kotlin domain no importa frameworks; application expone use cases/ports; web, persistence, MP y ML son adapters. Angular usa domain/application/repository/infrastructure/presentation. El storefront productivo usa repository HTTP; `storefront-prototype` fixture-only conserva banner DEMO y no satisface las tareas de producción.

## Capability configuration and kill switches

Cada módulo tiene configuración tipada y estado `DISABLED | READ_ONLY | ACTIVE | PAUSED | ERROR`. Un estado limita el comportamiento del módulo; no es una bandera arbitraria. Un kill switch es estrecho, auditable y temporal: `owner`, `reason`, `created_at`, `expires_at`, `removal_ticket` y acción afectada obligatorios. No crear `feature_flags`, booleanos permanentes ni switches que habiliten escritura sin capability `ACTIVE`.

## Canonical inventory and channel authority

SKU es la identidad canónica. WEB reserva/consume/libera mediante operation key y ledger append-only. ML se vincula explícitamente por account/listing/variation; inbox durable precede ACK, refetch oficial precede efectos y reconciliación es acotada/auditable. ML puede reflejar ventas publicadas, pero StoreCore registra una sola venta local y no duplica decremento. POS no es módulo del core: el companion opcional BlackStore usa `storecore-pos-integration-contract-v1` (prefijo `/blackstore-integration/v1`, tablas `blackstore_integration_*`, delta **no** aprobado). Prohibido `channel=POS`, `store_id` y acceso cruzado a DB.

## Commercial safety

Precio base, desired, observed y effective promo son valores distintos. Sólo un writer local de precio puede estar `ACTIVE` por listing; automatización ML y writer manual son mutuamente excluyentes. Market intelligence usa únicamente señales oficiales/read-only permitidas; no scraping, elusión de términos ni supuesto “top 5”. Campañas requieren vigencia, prioridad, margen, auditoría, aprobación y rollback. Black Friday es un evento configurable, no una regla hardcodeada.

## Frontend production path

Container → view → ComponentStore → use case → HTTP repository. CUSTOMER y USER no comparten cookie. El browser no guarda Bearer/JWT. UX DS-00…U-10 está en código; axe corre con `npm run test:a11y`.

## Bounded list contracts

La semántica de continuación se calcula con el offset absoluto en ambos lados del wire: `page * size + items.size < total`, con aritmética ancha en backend. Los controles de paginación permanecen montados durante cargas y límites; un estado tipado bloquea activaciones inválidas sin destruir el foco. Stores protegidos atan cada publicación a la generación del actor y limpian el snapshot al cambiar principal o cerrar sesión. Filtros editados pero no aplicados son un estado de presentación propio y nunca se anuncian como resultado vacío del servidor.

## Unified access without identity merging

Una entrada visual no es un principal compartido. Realm, rol, destino, etapa,
resultado de probe y navegación son tipos cerrados; el wire se traduce una vez y
`Unknown` falla cerrado. El challenge fresco y la selección local entre dos
sesiones existentes son fuentes distintas y no comparten comando. Los probes
por realm son independientes, pero principal, roles y CSRF se publican juntos
bajo una generación; una respuesta vieja nunca pisa login, logout o
rehidratación nuevos. Logout afecta sólo su realm. El presupuesto lógico de
login es atómico, compartido y no se resetea por éxito; la identidad de red sólo
confía en proxies configurados. Compatibilidad HTTP legacy se retira únicamente
mediante inventario, E2E real y revisión de un cambio separado.

## Compliance boundary

No ocultar ventas, alterar montos, evadir ni bypass fiscal. El adapter fiscal no se implementa en StoreCore core: queda como integración/biblioteca externa diferida y auditable.

## PostgreSQL runtime integrity

Los triggers que protegen invariantes fijan `search_path = public, pg_temp` (o
un conjunto aún más estrecho) para que una tabla temporal no sombree relaciones
autoritativas. Las migraciones conceden al rol runtime sólo los permisos que el
writer `SECURITY INVOKER` necesita, incluidas secuencias, y las pruebas ejecutan
el writer real mediante `SET ROLE`; no alcanza con probar como owner de la base.

_Agregado 2026-11-17 desde `catalog-option-schema-pdp`._
