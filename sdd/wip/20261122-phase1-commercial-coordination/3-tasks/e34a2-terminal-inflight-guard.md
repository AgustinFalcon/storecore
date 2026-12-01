# PCC-015E34-A2 — guardia de terminal impago durante trabajo remoto

Estado: contrato de implementación propuesto; sin GO de código ni activación.
Base examinada: StoreCore `066c29fb70856c2015599f60c2ce330e2c7fe9e7`.
Autoridad: `1-functional/spec.md`, `2-technical/spec.md` (guardias de pago),
`3-tasks/plan.md` E34-A/E34-B y `AGENTS.md`.

## Motivo y límite de negocio

Una observación oficial REJECT/CANCEL para un provider order no autoriza
cancelar toda la orden mientras una búsqueda o creación remota del mismo
checkout sigue en vuelo, o hay otro intento sin contabilizar. El worker debe
conservar pago, orden, stock, intento, aplicación comercial, evento, outbox y
evidencia de lealtad hasta que esa incertidumbre se resuelva. El inbox debe
quedar durable y reprocesable; no se pierde la notificación ni se inventa una
autoridad terminal. La finalización legítima, una vez que todos los intentos
están contabilizados, debe seguir funcionando.

El E34-A anterior cubrió historia comercial conocida y `UNKNOWN`; E34-B
publicó la admisión durable de `recover` con
`RecoverSearchMarker.IN_FLIGHT`. En el worker actual `terminateUnpaid`
actualiza pago y orden antes de cambiar el attempt con `WHERE id=?`, sin
revisar marker o hermanos. Este corte cierra esa carrera específica. No
implementa el writer E32/E33 ni activa la proyección E2.

## Contrato de estados cerrado

`CheckoutAttemptState` y `RecoverSearchMarker` son los únicos traductores de
wire en el borde JDBC. La política pura recibe todos los intentos de la orden
como valores tipados, el id del intento de la notificación y la observación
oficial ya validada. Devuelve un resultado sellado: `Admit`, `Retryable` o
`Conflict` con motivo cerrado. Ninguna capa posterior compara textos de
estado, error o rol. Cualquier estado/marker `UNKNOWN` es `Conflict`, sin
efectos comerciales; nunca se presenta ni persiste el wire crudo como válido.

- El intento objetivo con `RECOVERY_REQUIRED` + `IN_FLIGHT`, `POSTING` o
  `CREATED` es `Retryable`: la respuesta remota aún no puede cerrar toda la
  orden. `RECOVERY_REQUIRED` sin marker conocido también es incierto y
  retryable; un marker desconocido es `Conflict`.
- `READY_FOR_REDIRECT` y `AWAITING_RESULT` del objetivo pueden admitir
  REJECT/CANCEL sólo con identidad oficial exacta, marker `NONE`, historia
  comercial compatible y todos los otros intentos contabilizados.
- `ACCREDITED`, `QUARANTINED`, `SUPERSEDED` o `UNKNOWN` en el objetivo no
  autorizan un nuevo terminal impago. El replay de
  `TERMINAL_UNPAID_VERIFIED` se resuelve por la aplicación comercial durable
  existente, sin reescribir efectos.
- Cualquier hermano `CREATED`, `POSTING`, `RECOVERY_REQUIRED`,
  `READY_FOR_REDIRECT`, `AWAITING_RESULT`, `QUARANTINED`, `ACCREDITED` o
  `UNKNOWN`, o cualquier marker `IN_FLIGHT`/`UNKNOWN`, impide terminar la
  orden. Una aplicación acreditada previa y el fence siguen gobernados por
  la política de historia comercial. `SUPERSEDED` y
  `TERMINAL_UNPAID_VERIFIED` sólo se consideran contabilizados si su
  identidad y evidencia persistida son coherentes; no se infiere autoridad
  por nombre de estado.

`Retryable` conserva el inbox como `RETRYABLE` con código cerrado y sin
efectos de dominio. `Conflict` lo deja en `QUARANTINED` y puede registrar el
incidente operacional existente, pero no cambia autoridad financiera. La
política no contiene HTTP, SQL ni framework. La elección entre retry y
quarantine es observable y probada para cada caso de la matriz.

## Orden transaccional y atomicidad

1. Revalidar identidad del provider order y bloquear la orden.
2. Bloquear **todos** los intentos de esa orden por id ascendente; leer estado,
   marker, provider order, pago e historia relevante bajo el mismo lock. La
   búsqueda remota sigue fuera de la transacción después de su admisión
   durable; el worker nunca presupone que el lock la detiene.
3. Aplicar la política pura y comprobar la admisión condicional del intento
   objetivo **antes** de mutar pago u orden. Cero filas modificadas significa
   `Retryable`/`Conflict`, cero efectos y ningún provider call nuevo.
4. Sólo con admisión efectiva: actualizar pago/orden, persistir transacciones
   y aplicación, emitir evento/outbox y marcar inbox procesado en la misma
   transacción. Un fallo revierte todo. La transición no puede borrar el
   marker `IN_FLIGHT` a través de un update amplio.
5. Reproceso del inbox después de que `recover` limpia o resuelve el marker:
   debe releer todo y producir un único efecto terminal. La historia comercial
   y el provider order son idempotentes.

No se modifica una migración publicada, no se agrega DDL ni grant. El worker
permanece bajo `storecore_runtime` sin DML de lealtad. La futura release
E33 releerá membership completa y rechazará cualquier trabajo vivo o incierto.

## TDD y evidencia exigida

RED primero en `MpOrdersCheckoutIntegrationTest`, con `CountDownLatch` y el
`searchHandler` existente: confirmar la admisión durable de `recover`, dejar
`commands.search` bloqueado, procesar REJECT y CANCEL y probar que no cambian
pago, orden, stock, attempt/marker, transacciones, aplicaciones, evento/outbox
ni lealtad; el inbox queda reprocesable. Tras resolver search, reejecutar el
worker y probar exactamente un terminal legítimo cuando corresponde.

Agregar RED por marker dejado tras crash, marker/estado desconocido, hermano
en vuelo, hermano acreditado, replay terminal, orden inversa de los dos
workers y rollback tras una transición condicional de cero filas. Probar
`Retryable` y `Conflict` con tests unitarios de la política cerrada y de
`RecoverSearchMarker.fromWire`. Los tests de historia comercial previa siguen
como regresión y no cuentan falsamente como RED del nuevo predicado.

GREEN sólo después de capturar la falla base. Luego suites focalizadas de
política/worker/checkout en PostgreSQL 16, suite backend completa, higiene,
Verify 7/7 del PR y dos revisiones independientes GPT-6.1 Sol medium del
head exacto. Registrar proveedor/modelo/esfuerzo solicitado y limitación de
identidad de runtime. Repetir los gates después de cada cambio de base; merge
fijado por SHA y Verify postmerge. Mantener E31/E3 abiertos hasta su cierre
real, y no usar `/sdd.finish` para este subcorte.

## Fuera

Publicación de URL ya leída, driver automático del marker atascado,
`runCatching` de `JdbcCartService`, writer terminal E32/E33, E2, endpoints,
homologación fiscal/logística, integraciones BlackStore y cualquier permiso
runtime nuevo. Esos puntos tienen cortes y decisiones propios.
