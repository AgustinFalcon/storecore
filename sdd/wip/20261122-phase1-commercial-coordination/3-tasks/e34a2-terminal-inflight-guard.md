# PCC-015E34-A2 — guardia de terminal impago durante trabajo remoto

Estado: contrato en revisión; sin GO de código ni activación. Las dos revisiones
del primer corte `48bd9a8` exigieron cambios; este texto requiere nueva revisión.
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
`RecoverSearchMarker.IN_FLIGHT`. Esa marca única no prueba exclusividad:
`recover` admite una segunda búsqueda desde `RECOVERY_REQUIRED` y la primera
puede limpiar la marca mientras la segunda continúa. En el worker actual `terminateUnpaid`
actualiza pago y orden antes de cambiar el attempt con `WHERE id=?`, sin
revisar marker o hermanos. Este corte cierra esa carrera específica. No
implementa el writer E32/E33 ni activa la proyección E2.

## Contrato de estados cerrado

`CheckoutAttemptState`, una disposición cerrada de diagnóstico histórico y un
propietario durable de trabajo remoto son los traductores del wire en el borde
JDBC. El propietario contiene tipo cerrado `CREATE|SEARCH` y UUID opaco; un
intento no puede tener dos propietarios. `error_sanitized` también guarda
razones históricas legítimas (`ZERO_CANDIDATES`, `SEARCH_INCOMPLETE`,
`CHECKOUT_URL_NOT_ALLOWLISTED`, `PROVIDER_ORDER_CONFLICT`): el traductor distingue
razones retryable, razones de cuarentena, vieja marca `IN_FLIGHT`, ausencia y
valor realmente desconocido. La política pura recibe todos los intentos de la
orden, pago y transacciones locales como valores tipados y la observación
oficial validada. Devuelve un resultado sellado: `Admit`, `Retryable` o
`Conflict` con motivo cerrado. Ninguna capa posterior compara textos de
estado, error o rol. El wire desconocido es `Conflict`, sin efectos comerciales.

El parser oficial exige `paidAmount` explícito, numérico, finito, no negativo
y exactamente cero antes de clasificar REJECT/CANCEL. Nunca interpreta campo
ausente, `null` o texto inválido como cero. Si existen alias de importe pagado,
los decodifica con la misma regla y exige concordancia. Alias contradictorios
son `Conflict`. También valida identidad, moneda, total, pago y transacciones
locales. Un pago local aprobado, reembolsado o desconocido, o una transacción
acreditada contradictoria, bloquea terminal impago.

- El intento objetivo con propietario remoto persistido, vieja marca
  `IN_FLIGHT`, `POSTING` o
  `CREATED` es `Retryable`: la respuesta remota aún no puede cerrar toda la
  orden. Un propietario persistido tras caída dura no se libera por edad,
  reinicio ni pérdida de sesión DB. `RECOVERY_REQUIRED` con razón conocida es
  incierto y retryable o conflictivo según su disposición; wire desconocido
  es `Conflict`.
- `READY_FOR_REDIRECT` y `AWAITING_RESULT` del objetivo pueden admitir
  REJECT/CANCEL sólo con identidad oficial exacta, importe pagado cero
  verificado, propietario ausente, diagnóstico compatible, pago/transacciones
  locales compatibles, historia comercial compatible y hermanos contabilizados.
- `ACCREDITED`, `QUARANTINED`, `SUPERSEDED` o `UNKNOWN` en el objetivo no
  autorizan un nuevo terminal impago. El replay de
  `TERMINAL_UNPAID_VERIFIED` se resuelve por la aplicación comercial durable
  existente, sin reescribir efectos.
- Cualquier hermano `CREATED`, `POSTING`, `RECOVERY_REQUIRED`,
  `READY_FOR_REDIRECT`, `AWAITING_RESULT`, `QUARANTINED`, `ACCREDITED` o
  `UNKNOWN`, o cualquier propietario/marca `IN_FLIGHT`/wire desconocido, impide terminar la
  orden. Una aplicación acreditada previa y el fence siguen gobernados por
  la política de historia comercial. `SUPERSEDED` y
  `TERMINAL_UNPAID_VERIFIED` sólo se consideran contabilizados si su
  identidad y evidencia persistida son coherentes; no se infiere autoridad
  por nombre de estado.

La enumeración de hermanos debe excluir inserciones concurrentes. Toda ruta
que cree un intento, lo reemplace o admita una operación remota para uno
existente bloquea primero la misma fila de `orders` con `FOR UPDATE`, antes de
leer/escribir intentos, y conserva ese lock hasta confirmar su transacción.
La resolución terminal toma ese lock primero y luego enumera y bloquea los
intentos por id ascendente. No hay ruta de escritura ni atajo de prueba que
inserte un intento sin ese protocolo. Bajo PostgreSQL `READ COMMITTED`, la
enumeración se ejecuta en una sentencia posterior a adquirir el lock, para que
vea una inserción que haya confirmado mientras esperaba. Si otra aislación
puede conservar un snapshot anterior, la implementación debe demostrar una
serialización equivalente o abortar/reintentar de forma cerrada ante el
conflicto; nunca puede terminar usando una lista parcial.

`Retryable` conserva el inbox como `RETRYABLE` con código cerrado y sin
efectos de dominio. `Conflict` lo deja en `QUARANTINED` y puede registrar el
incidente operacional existente, pero no cambia autoridad financiera. La
política no contiene HTTP, SQL ni framework. La elección entre retry y
quarantine es observable y probada para cada caso de la matriz.

## Orden transaccional y atomicidad

1. Traducir y validar toda la observación oficial, incluidos los alias de
   `paidAmount`, antes de cualquier replay o escritura; revalidar identidad del
   provider order y bloquear la orden.
2. Adquirir primero el lock de la orden; después bloquear y enumerar **todos**
   sus intentos por id ascendente; leer estado, propietario/diagnóstico,
   provider order, pago, transacciones e historia relevante bajo el mismo lock.
   Todas las inserciones/admisiones usan la misma fila como punto de
   serialización, por lo que la lista no puede ganar un hermano fantasma. La
   búsqueda remota sigue fuera de la transacción después de su admisión
   durable; el worker nunca presupone que el lock la detiene.
3. Aplicar la política pura y comprobar la admisión condicional del intento
   objetivo **antes** de mutar pago u orden. Cero filas modificadas significa
   `Retryable`/`Conflict`, cero efectos y ningún provider call nuevo.
4. Sólo con admisión efectiva: actualizar pago/orden, persistir transacciones
   y aplicación, emitir evento/outbox y marcar inbox procesado en la misma
   transacción. Un fallo revierte todo. La transición no puede borrar el
   propietario remoto a través de un update amplio.
5. Reproceso del inbox después de una resolución propietaria verificable:
   debe releer todo y producir un único efecto terminal. La historia comercial
   y el provider order son idempotentes.

La exclusividad requiere columnas durables de tipo/UUID (o un envoltorio
equivalente que demuestre la misma atomicidad), agregadas sólo por migración
forward tras coordinar numeración: V55 pertenece a #517, V56 a E32/E33 y la
enmienda de asignación en `plan.md` reserva V57 exclusivamente a E34-A2
solamente cuando esa enmienda quede aprobada y fusionada.
Este PR documental no agrega DDL. La implementación V57 sólo puede fusionarse
después de V56 y requiere upgrade tests y gate de compatibilidad; no edita
migraciones publicadas. V58 pertenece al primer corte E33-L, no a este guard. El
worker permanece bajo `storecore_runtime` sin DML de lealtad. La futura release
E33 releerá membership completa y rechazará cualquier trabajo vivo o incierto.

### Protocolo de propietario remoto

`CREATE` y `SEARCH` comparten admisión. Bajo locks orden→intento, una
transacción inicia una operación sólo cuando no hay propietario; persiste
tipo+UUID antes del I/O. El HTTP ocurre fuera de la transacción. Todo resultado
de `create`, `search`, `bind`, replay, diagnóstico o cuarentena compara UUID,
tipo, estado esperado y fence de orden al escribir; limpia sólo su propio
propietario atómicamente. Un CAS de cero filas devuelve el estado actual sin
publicar URL ni borrar evidencia ajena. Otra llamada no ejecuta HTTP mientras
la primera posee el intento. Una búsqueda que devuelve excepción controlada
puede cerrar su propio propietario con razón tipada de reconciliación; un
`recover` posterior revalida la evidencia y se admite. Una muerte real deja
propietario persistido y terminal cerrado. Una creación ambigua exige
reconciliación autoritativa con la misma clave de idempotencia; ni reloj ni
mutex de sesión prueban que terminó.

El despliegue debe drenar admisiones y callbacks de binarios anteriores antes
de usar el protocolo nuevo. Las viejas marcas quedan en espera/cuarentena
según disposición cerrada; no se reinterpretan como propietario liberado.
Recuperación automática de propietarios abandonados y driver de conciliación
quedan para un diseño específico posterior.

## TDD y evidencia exigida

RED primero en `MpOrdersCheckoutIntegrationTest`, con `CountDownLatch` y el
`searchHandler` existente: confirmar la admisión durable de `recover`, dejar
`commands.search` bloqueado, procesar REJECT y CANCEL y probar que no cambian
pago, orden, stock, attempt/marker, transacciones, aplicaciones, evento/outbox
ni lealtad; el inbox queda reprocesable. Tras resolver search, reejecutar el
worker y probar exactamente un terminal legítimo cuando corresponde.

Agregar RED por marker dejado tras crash, marker/estado desconocido, hermano
en vuelo, hermano acreditado, replay terminal, orden inversa de los dos
workers y rollback tras una transición condicional de cero filas. Agregar una
carrera determinista entre la inserción/admisión de un intento hermano y la
resolución terminal: si el escritor obtiene primero el lock de orden, confirma
su cambio y el worker debe ver el hermano; si el worker obtiene primero el
lock, el escritor espera y al continuar relee la orden/fence y rechaza crear o
admitir un intento para la orden ya terminal. Verificar que cada ruta de
creación, reemplazo y admisión use el mismo lock de orden. Ninguna ejecución
puede evaluar una lista parcial de intentos. Agregar dos búsquedas solapadas
donde A termina y B continúa bloqueada; CREATE/CREATE y
CREATE/SEARCH en ambas direcciones; callback tardío y CAS propietario fallido;
excepción manejada seguida de retry, caída dura con propietario persistido,
creación ambigua e idempotencia y coexistencia de binario viejo. Los RED de
respuesta oficial usan JSON crudo: importe positivo/parcial, ausente, `null`,
mal formado, negativo, alias alternativo positivo y alias discordantes; el
cero explícito compatible conserva el caso feliz. Probar pagos locales
aprobados/reembolsados/desconocidos y transacciones contradictorias. Probar
`Retryable` y `Conflict` con tests unitarios de política y traductores cerrados,
incluidas todas las razones históricas conocidas. Los tests de historia comercial previa siguen
como regresión y no cuentan falsamente como RED del nuevo predicado.

GREEN sólo después de capturar la falla base. Luego suites focalizadas de
política/worker/checkout en PostgreSQL 16, suite backend completa, higiene,
Verify 7/7 del PR y dos revisiones independientes GPT-6.1 Sol medium del
head exacto. Registrar proveedor/modelo/esfuerzo solicitado y limitación de
identidad de runtime. Repetir los gates después de cada cambio de base; merge
fijado por SHA y Verify postmerge. Mantener E31/E3 abiertos hasta su cierre
real, y no usar `/sdd.finish` para este subcorte.

## Fuera

Publicación de URL ya leída, driver automático de propietario atascado,
`runCatching` de `JdbcCartService`, writer terminal E32/E33, E2, endpoints,
homologación fiscal/logística, integraciones BlackStore y cualquier permiso
runtime nuevo. Esos puntos tienen cortes y decisiones propios.
