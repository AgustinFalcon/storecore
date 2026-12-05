# Propuesta de amendment — asignación forward R0 / E33-L / retorno CUSTOMER

Estado: **propuesta documental local, sin reserva ni GO**. Base y `origin/master`
observados sin fetch: `519591054200f6a8261d438a0f5bdc7a277f424b` (2026-12-04).
No modifica SQL, tareas, permisos ni el estado de R0A. La reserva vinculante
continúa siendo V58 E33-L de [#531](https://github.com/AgustinFalcon/storecore/pull/531),
merge `30bacf6cc7b313b24ead1dd7fd5860871060ae46`, hasta un amendment revisado
**y fusionado**. Este texto no lo supersede por sí solo.

Preparación de publicación, 2026-12-04: el corte documental se rebasó sin
conflictos sobre master `3c4470cc017ddb5cf0c644e1fc8c42278815a0cc`, merge real
de #591. El censo original de `51959105` se conserva como evidencia histórica
acotada; el rebase no lo convierte en una consulta de ambientes desplegados.
No hay diferencias SQL contra la nueva base. #591 obtuvo Verify exact-head
`47454158072` 7/7 y dos revisiones independientes; su Verify postmerge
`47458913208` sigue en curso, sin afirmación de éxito.

El usuario eligió expresamente mantener no disponible por ahora el checkpoint
histórico con evidencia de propietarios y ejecutor offline. Ese gate continúa
abierto y no se sustituye con una instalación sintética. La publicación de esta
propuesta no puede cerrar esa prueba, asignar números ni autorizar SQL.

## Evidencia local y alcance de la inspección

El registro activo es [plan.md](plan.md#forward-migration-allocation-amendment--e34-a2-and-e33-l).
Se contrastó con [el prerequisite R0](e33l-effective-role-precondition.md#forward-only-scope-and-allocation),
[el manifiesto R0A](e33l-r0a-acl-manifest.md), [la reconciliación](e33l-r0a-artifact-reconciliation.md)
y [el contrato E33-L](e33l-late-conflict-contract.md). V57 es el último archivo
publicado en la base: `V57__mp_checkout_remote_work_owner.sql`. No hay V58–V60
allí. Ausencia de archivo no equivale a número libre.

Se censaron los directorios físicos `storecore-*/backend/src/main/resources/db/migration`
de los worktrees hermanos. Único SQL V58 o superior encontrado:
`storecore-customer-loyalty-history/backend/src/main/resources/db/migration/V59__unified_access_customer_points_destination.sql`.
Está **trackeado**, con worktree limpio, branch `feat/storecore-customer-loyalty-history`,
HEAD e introducción del archivo `4d273dfe4f42b5715c2435a78027b4157cd1cbfb`.
Su `sdd/wip/20261201-customer-points-history/4-implementation/backend-evidence.md`
lo declara local-only y prohíbe publicarlo antes de V56–V58; su evidencia vieja
V1–V55→V59 no demuestra upgrade contiguo desde el master actual. Extiende el
constraint de destinos con `CUSTOMER_POINTS`; no es el destino `CUSTOMER_LOYALTY`
solicitado por wallet. No se adopta ni renombra ese SQL en este corte.

El worktree `storecore-customer-wallet-page`, HEAD
`c8132315f83ea3ac919548f51a408ad0e54ed79b`, contiene el amendment documental
2026-12-04 en `sdd/wip/20261202-customer-wallet-page/{meta.md,plan.md,2-technical/spec.md,execution.md}`:
retira V59 wallet, deja V60 sin asignar y mantiene AC1/#572 NO-GO. Remite a
[#572](https://github.com/AgustinFalcon/storecore/pull/572) y
[#540](https://github.com/AgustinFalcon/storecore/issues/540) como coordinación.
El coordinador consultó GitHub durante este trabajo y reportó issue #540 OPEN,
“Add private customer points history and login return”: reserva explícita V59
tras V56–V58, destino `/customer/points` y preservación V41–V58. Es evidencia
remota atribuida al coordinador; este subcorte no hizo una consulta de red propia
ni verificó el head remoto de un PR de points. La pretensión de #540 colisiona
con el V59 E33-L propuesto y se solapa semánticamente con `/customer/loyalty`
de #572. El issue no reemplaza el amendment revisado del registro activo; su
pretensión debe resolverse explícitamente, no omitirse como simple sugerencia.
El censo acotado no garantiza ausencia de otros repositorios, archivos ignorados
fuera de esa ruta o branches remotas no materializadas. Repetirlo al aprobar.

## Alternativas para revisión — ninguna asignada

Recomendación documental: elegir la opción 2, sólo prerequisites, y dejar
CUSTOMER sin número hasta reconciliar la reserva de #540 y su alcance points.
La opción 1 queda como alternativa condicionada a ese acuerdo expreso.

1. **Reasignación coordinada completa:** V58 R0 ACL/provisioning → V59 primer
   E33-L → V60 retorno wallet. Es la candidata ya planteada en el prerequisite;
   exige superseder expresamente #531 y alinear #567, R0 y wallet en el mismo
   acuerdo. V60 sólo podría adjudicarse tras resolver la colisión con el V59
   local de points: retirar ese candidato de publicación y acordar el destino
   de dominio de cada producto, o darle luego otro número contiguo mediante
   amendment propio. No asumir que renombrar V59 a V60 resuelve diferencias
   semánticas. Un segundo corte R0/E33-L desplaza la cola y exige nueva revisión.
2. **Asignar sólo los prerequisites, diferir CUSTOMER:** proponer V58 R0 →
   V59 E33-L y dejar el siguiente número sin dueño hasta reconciliar #572/#540.
   También requiere superseder #531. Evita adjudicar una misma versión a dos
   variantes de retorno; wallet sigue bloqueado hasta su amendment exclusivo.
   No reserva implícitamente V60 ni V61, ni habilita publicar el V59 local.

Ambas opciones son contiguas y sin doble propietario **sólo si** el amendment
aprobado retira las pretensiones incompatibles y congela un único dueño por
versión. Si se conserva V58 E33-L de #531, R0 no puede tomarla; con el orden
actual R0-before-E33-L tampoco basta mover R0 a V59. Mantener esa reserva
sin cambios deja SQL y publicación bloqueados. Adelantar E33-L dormante requeriría
rediseñar y revisar expresamente sus prerequisites; no se ofrece como atajo.

## Dependencias y autorización por separado

R0A continúa pending: censo/ACL efectiva, callers por columna/statement y prueba
de autoridad offline sobre owners históricos mixtos deben quedar completos y
revisados. La asignación no convierte captura raw ni reconciliación parcial en
manifiesto de grants. R0B separación offline/runtime y bootstrap, R0C locks de
identidad y R1 pruebas de login real mantienen sus gates. El artefacto de schema
sigue en marker 3; la versión Flyway no sustituye ese valor.

Antes de cualquier SQL se requiere decisión explícita del coordinador/owner,
revisión de arquitectura y seguridad independiente sobre el mismo head del
amendment, acuerdo de los responsables R0/E33-L/wallet/points, actualización
concordante del registro activo, prerequisite, contrato E33-L y ambos WIP CUSTOMER,
y merge del amendment. Aplicar la política de reviewers vigente y registrar
modelo solicitado, runtime verificable, base/head y límites; este corte no crea
recibos ni afirma aprobación. Luego, cada implementación necesita su propio GO
acotado, reviews, CI, merge y Verify postmerge. Ningún número cierra E3/E35,
AC1, PCC-016, R0A ni activa proveedores o integración.

Orden condicional de publicación: V57 verificada → R0 forward verificado →
E33-L verificado → retorno CUSTOMER del número finalmente aprobado. Wallet debe
rebasarse en los predecesores publicados y probar login simple y challenge dual,
persistencia/replay, cookies/CSRF y browser real bajo el contrato runtime final.
Su caso nuevo pertenece al tipo cerrado `ReturnDestination` y su traductor único;
wire desconocido produce Unknown, nunca una cadena válida inventada por la UI.

## Historia, checksums y evidencia exigida antes de publicar

Preservar nombre, versión y bytes de **todos V1–V57**, además del baseline mínimo
V41–V57 citado en el plan. Comparar blobs con el master remoto actualizado al
momento de publicación, no sólo contra la misma rama. Toda migración que se
publique posteriormente se incorpora al conjunto inmutable. Una reserva no
publicada se cambia mediante amendment; SQL ya aplicado/publicado se corrige
con otro forward, nunca rename, edición, borrado, checksum repair, baseline ni
`outOfOrder` para esconder un hueco. Primero comprobar si el V59 local fue aplicado
en algún ambiente; no hay consulta de DB ni conclusión sobre ello en este corte.

Para cada corte: PG16 pristine y upgrade sembrado contiguo desde V57 por todos
los predecesores, `flyway validate`, nombres/blobs/checksums de historial,
conservación de challenges/datos/receipts/cases y pruebas positivas/negativas con
login runtime real. El camino offline debe demostrar autoridad efectiva sobre
owners históricos mixtos sin reownership masivo ni grants de fixture. El censo
raw pristine no prueba esa historia desplegada. No se ejecutó DB en esta propuesta.

## Validación documental

Se ejecutó Desktop `sdd-kit/tools/validation/validate-spec-conflicts.sh` con
Git Bash, feature `sdd/wip/20261122-phase1-commercial-coordination`, modo
`blocking --json`, sobre candidato y baseline. Ambos terminaron exit 1 por
`jq: command not found` (líneas 483/491): fallo de herramienta, sin veredicto
de conflictos. Baseline de comparación: worktree reconciliation-contract,
HEAD `afce69fdb6076b38d200aec7120dc0e96724e7f6`, cuyo árbol SDD es idéntico
a `519591054200f6a8261d438a0f5bdc7a277f424b` (diff vacío). Las dos specs de
entrada y los otros WIP/specs permanecen idénticos en este candidato; el
checker no valida directamente este archivo de propuesta. La repetición en
modo texto se interrumpió sin veredicto para no dejar scanners activos; no
se presenta como gate aprobado ni comparación de hallazgos. No se alteró
el kit compartido ni se descargó jq.

Links Markdown locales: 15 destinos existentes; `3-tasks/tasks.json` parsea
como JSON. Higiene: 11/11 pruebas del script y escaneo de índice PASS.
`git diff --check` PASS; diff de migraciones contra origin/master vacío.
Sin pruebas de aplicación ni DB: no hay código ni SQL. No hubo push, PR,
merge, despliegue ni asignación. Los límites de herramienta siguen abiertos.
