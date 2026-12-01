# TASK-005 — plan de slices A, B y C del broker

Estado: plan, sólo documentación. No implementa nada, no marca ninguna casilla
y no habilita HTTP, proveedor live, secretos, deploy ni `Ready`.

## Por qué

Una auditoría de sólo lectura sobre `master 9d8c8fb2` (ver
`4-implementation/progress.md`) encontró que `003B-4B-3`, `003B-4B-4` y
`003B-4C` siguen abiertos por brechas concretas:

- el broker Rust es una biblioteca: no hay `main`, binario, bind de socket,
  configuración root-owned ni helper `storecore-media-broker-client`;
- la attestación efectiva en producción sólo evalúa `CPUQuotaPerSecUSec` y
  `RestrictAddressFamilies` (`ready.rs`); UID/GID, `NoNewPrivileges`, swap,
  `memory.max`, `memory.oom.group`, `pids.max` y RLIMIT sólo se afirman en
  helpers de prueba `#[ignore]` de PID 1;
- `ClaimOutput`/`AckOutput` existen sólo en `protocol.rs`; Rust no los
  maneja, no hay prueba de output falso/sustituido ni limpieza posterior al
  ACK.

TASK-005 sólo se cierra cuando los cuatro subcortes de `003B-4` queden
aprobados. Estos tres slices son avance revisable; ninguno cierra un subcorte.

## Mecanismo de GO

Decisión del usuario `reviews_as_go`: este PR de plan, con Verify 7/7 sobre el
head exacto y dos reviews reales grok-4.7-medium o grok-4.7-medium-fast (autorizados
como sustituto de gpt-5.6-sol-medium) `VERDICT: APPROVED` sin P0–P3, cuenta como el GO de Sol
para implementar A, B y C en ese orden. Cada slice es un PR propio desde
`master` fresco con el mismo gate. Los receipts de cada PR viajan en el
siguiente (o en un PR docs final), como en #470/#489/#490.

## Orden y alcance

### Slice A — módulo de attestation efectiva (Rust puro)

Alcance: un tipo cerrado `EffectiveAttestation` (`Attested | Unavailable |
Unknown`) y un parser de propiedades D-Bus de la unidad y de contenidos de
archivos cgroup v2 que cubra UID/GID, `NoNewPrivileges`, namespaces
(`PrivateNetwork`, `PrivateTmp`, `PrivateDevices`), familia de sockets
(`RestrictAddressFamilies`, con la misma lectura cerrada que ya usa
`ready.rs`), `KillMode`, swap, `memory.max`, `memory.oom.group`, `pids.max`,
CPU, RLIMIT y digest de runtime contra el valor aprobado. Ausencia,
`Unknown`, valor más laxo, parseo ambiguo o archivo ilegible produce
`Unavailable`. Lee cgroup desde una raíz inyectable.

`Attested` es sólo el resultado de esta matriz de propiedades. No cubre
mount/quota ni estado terminal, no es `ReadyAttestation::Ready` y no se cablea
en este slice: `ready.rs`, la factory y la capability no cambian.

RED primero (fallan antes de implementar): una matriz de pruebas con
fixtures tmp-dir por propiedad (válido, ausente, `max` donde se exige valor,
más laxo, no numérico, desbordado, `Unknown` de la dependencia), una prueba
de que ninguna propiedad ausente puede producir `Attested` y casos explícitos
de familia de sockets y namespaces ausentes o más laxos que resultan
`Unavailable`.

Fuera: la lógica de `assert_worker_cgroup_v2` de los helpers `#[ignore]`
puede reutilizarse pero su cobertura PID 1 no cambia de forma que debilite el
job `media-broker-pid1`.

### Slice B — `ClaimOutput`/`AckOutput` en el broker (fakes de systemd)

Alcance: handlers Rust con CAS durable y matriz por estado, sin nuevas
variantes de `JobState` (el conjunto está congelado por el ADR; `Terminal`
sólo transiciona a `Quarantined`, y `JobState::allows` rechaza
`Terminal -> Terminal`).

Registro durable de claim/ACK. El registro de job del journal pasa a
`VERSION = 2` (el gate `admission.blocked` conserva su propia versión 1 y
`read_gate` sigue aceptándola; `AckLost` es un valor nuevo del byte de razón
dentro de esa versión) con una fase de salida cerrada `OutputPhase { None, Claimed, Acked }` en un byte que hoy es
reservado. Reglas: un registro v1 se carga como `None`; un valor de fase
desconocido, o un byte reservado restante distinto de cero, falla como
`InvalidReservedBytes`; las fases son monótonas (`None -> Claimed -> Acked`) y
sólo avanzan con un CAS interno nuevo (`advance_output_phase`) que conserva el
estado `Terminal`, incrementa la revisión y mantiene el principal y el
boot-id. Los handlers validan antes de llamarlo y devuelven un rechazo tipado
**sin efecto sobre admisión** (`OutputRejected`) para todo pedido inválido del
cliente: claim de un job no `Terminal`, claim repetido, claim tras el ACK, ACK
sin claim o repetido, revisión, boot-id o principal distintos. Ese rechazo no
llama a `BrokerStore::transition` ni a `block_durably`. Sólo una inconsistencia
interna (el CAS recibe un salto o retroceso que los handlers ya debieron
filtrar, o un registro con fase inválida) devuelve
`StateError::InvalidTransition` y se trata como el resto del store: cierra
admisión de forma durable. El cambio se escribe con el mismo patrón
fsync/rename/dir-fsync del journal y no usa archivos laterales (un archivo
extra rompería `BrokerStore::open` con `UnexpectedEntry`). La fase sobrevive al
reinicio.

- Sólo un job `Terminal` en fase `None` puede reclamarse. El claim y el ACK
  exigen el mismo principal, boot-id y revisión; un boot-id distinto se rechaza
  igual que una revisión vieja. El claim es de un solo uso: un segundo claim, o
  un claim tras el ACK, es un `OutputRejected` sin nueva prueba y sin cerrar
  admisión.
- Verificación sin TOCTOU: rutas derivadas sólo por el broker desde el job
  (nunca del cliente) y resueltas con `openat` desde un directorio ya abierto;
  un único `open` con `O_NOFOLLOW` por archivo, luego `fstat` y lectura/digest
  sobre ese mismo descriptor. Se rechazan symlink, directorio, device, fifo,
  socket y todo archivo no regular y `nlink != 1` en `output.bin` y en
  `result.bin`. El tamaño y el digest declarados por la request (una sola
  pareja por frame) se aplican **sólo a `output.bin`**: tamaño sobre el límite o
  distinto del declarado y digest distinto lo rechazan. `result.bin` es un
  frame distinto de otra longitud: se verifica como archivo regular con
  `nlink == 1`, dueño y bits de modo, pero no se compara con ese tamaño ni
  digest. El dueño esperado de `output.bin` y `result.bin` es el UID del worker ya ligado al job (los escribe el worker,
  como prueba el harness PID 1), nunca root ni un valor del cliente. Del modo
  del archivo del worker sólo se exige que no tenga escritura de grupo/otros
  ni setuid, setgid o sticky; el slice no exige `0444` sobre el original. El
  contenido de `result.bin` lo interpreta 4B-4.
- Copia para el contrato Kotlin (`MediaBrokerArtifactProof` exige dueño root y
  modo `0444`). El claim no entrega el archivo del worker ni `result.bin`: la
  copia y la prueba cubren sólo `output.bin`. Los bytes salen del descriptor
  ya verificado; el destino se crea con `O_CREAT|O_EXCL|O_NOFOLLOW`
  vía `openat` en un directorio del broker, modo `0444`, dueño root, se
  sincroniza y se vuelve a medir con `fstat` más una segunda lectura de ese
  descriptor de destino (no con una nueva resolución de ruta). El tamaño y el
  digest medidos deben ser iguales a los del descriptor origen; una copia
  corta, un cambio de tamaño o de metadata durante la copia, o cualquier
  diferencia, no devuelve prueba. La prueba describe la copia (dueño 0, modo
  `0444`, tamaño y digest); sus demás campos y la ubicación definitiva de la
  copia los fija 4B-4. El almacén de copia es un puerto inyectable cuya API
  recibe descriptores de directorio y nombres, no rutas completas, y devuelve
  una identidad `StoredCopy { owner, mode, size, digest }`. El adaptador real
  (4B-4/4C, con privilegios) la llena con `fstat` del descriptor de destino y
  el handler exige owner 0 y modo `0444`. El `cargo test` de este slice corre
  sin privilegios en el job `media-broker` (usuario de runner, sin PID 1) y no
  puede crear un archivo con dueño root ni debe hacer `fchown`: su fake crea un
  archivo real con modo `0444`, registra el contrato pedido (owner 0, modo
  `0444`) como `owner` y el handler compara modo, tamaño, digest y regularidad
  contra una medición real del descriptor de destino, pero el `owner` de la
  prueba proviene del contrato del fake y no de ese `fstat`. Un fake que
  reporta otro owner, otro modo, otro tamaño u otro digest debe provocar
  rechazo y cuarentena. La verificación con `fstat` del owner real de la copia
  queda explícitamente fuera de este slice y es parte de 4B-4/4C.
- Orden y fallos: verificar, copiar, volver a medir, persistir la fase
  `Claimed` y recién entonces devolver la prueba. Si persistir falla, no se
  devuelve prueba, se cierra admisión (`JournalFailure`) y la copia se retiene
  como evidencia (no se borra). Una discrepancia en cualquier paso (archivo
  sustituido, truncado, de otro dueño, modo prohibido, digest o copia
  divergente) pone el job en `Quarantined` **y** cierra la admisión global de
  forma durable (`quarantine_and_latch`), sin devolver prueba.
- ACK: sólo es válido en fase `Claimed` y del mismo principal, boot-id y
  revisión; deja el job `Terminal` con fase `Acked`. Un ACK duplicado, viejo, de
  otro principal o boot-id, o sobre un job no reclamado, se rechaza sin cerrar
  admisión y sin cambiar la fase.
- ACK perdido: una función explícita de reconciliación (evidencia de cliente
  muerto; sin TTL en este slice) sobre un job en fase `Claimed` retiene el job
  y cierra admisión con un motivo durable nuevo y exclusivo `AckLost`:
  `DurableBlockReason::AckLost` (nuevo valor de cable) que `admission_reason`
  traduce a `AdmissionBlock::AckLost`. No se guarda como
  `ReconciliationMismatch`. El gate sobrevive al reinicio: `BrokerStore::open`
  más `finish_reconciliation` lo restaura y no abre admisión hasta intervención
  explícita.
- Sin cleanup real de mounts: sólo la transición, el registro y la retención.

RED primero: claim de job no `Terminal` rechazado; boot-id distinto rechazado;
segundo claim y claim tras ACK rechazados sin prueba y sin cerrar admisión;
output de otro inode, symlink, hardlink, no regular, con otro dueño, con
escritura de grupo/otros o setuid, truncado o de otro digest rechazado, job en
cuarentena y admisión cerrada de forma durable (se reabre el store y sigue
cerrada); un caso que reemplaza la entrada de directorio después del primer
`fstat` y antes de la lectura y verifica que el digest corresponde a los bytes
previos al reemplazo y que la ruta reemplazada no se leyó, y otro que
reemplaza el origen tras el digest y antes de la copia con el mismo resultado;
un caso que reemplaza la ruta de destino antes de la nueva medición y verifica
que la prueba describe el descriptor medido; copia corta o con digest
divergente sin prueba; la prueba devuelta describe la copia (owner 0 y modo `0444` según el
contrato del fake, tamaño y digest medidos) y nunca el archivo del worker; un
fake que informa otro owner o modo provoca rechazo y cuarentena; falla al persistir `Claimed` sin prueba, con admisión
cerrada y copia retenida; ACK duplicado, con revisión vieja, boot-id o
principal distinto, o sin claim, rechazado sin cerrar admisión; reapertura del
store que todavía ve la fase `Claimed` y rechaza un segundo ACK; registro v1
cargado como `None`; un gate v1 (con cada razón existente) sigue cerrando
admisión tras `open` y `finish_reconciliation`; fase desconocida rechazada;
claim de un job no `Terminal`, claim repetido y claim tras ACK devuelven
`OutputRejected` sin llamar a `transition` ni cerrar admisión; `result.bin`
con otra longitud y digest que `output.bin` se acepta si cumple los chequeos
de archivo; ACK perdido cierra admisión
con `AckLost`, también tras reabrir el store; ningún camino borra evidencia sin
ACK.

Fuera: PID 1, D-Bus real, cleanup/unmount tras ACK, TTL, enumeración de
unidades, wiring Kotlin, campos de la prueba más allá de dueño/modo/tamaño/digest
y ubicación definitiva de la copia (4B-4).

### Slice C — esqueleto de daemon

Alcance: un binario de daemon con loader de configuración root-owned (UID/GID
backend, rutas, límites), bind de socket Unix con modo `0600` root-owned,
`SO_PEERCRED` contra el UID/GID de la configuración, rechazo del UID worker y
despacho sólo de las operaciones cerradas ya definidas en `protocol.rs`.
Cualquier operación o framing desconocido falla cerrado antes de efectos.

Confianza de la configuración y del socket: el archivo de configuración y cada
directorio padre se abren con `O_NOFOLLOW` (`openat` desde un directorio ya
verificado), deben ser regulares/directorios, dueño root, sin ningún bit de
permiso de grupo ni de otros (no sólo escritura de otros), igual que el
journal (que ya rechaza cualquier bit de grupo/otros). El directorio del
socket cumple la misma regla antes del bind. El socket se crea bajo una
`umask` restrictiva dentro de ese directorio privado y, tras el bind, se
verifica con `fstatat` sin seguir symlinks que es un socket de dueño root y
modo `0600`; si no, el daemon no arranca. Un `chmod` o reemplazo posterior de
la ruta no relaja la autenticación: cada conexión se autentica por
`SO_PEERCRED` contra la configuración, nunca por permisos de la ruta.

RED primero: configuración o directorio padre con dueño distinto de root, con
cualquier bit de grupo/otros (incluido `0660`), symlink o no regular
rechazado; directorio del socket laxo rechazado; socket creado con modo u
owner distintos de los esperados rechazado y reemplazo de la ruta entre el
bind y la verificación detectado; peer con UID worker o desconocido recibe
`PeerDenied`; una configuración que nombra el UID del worker como backend es
rechazada; opcode desconocido no produce efectos. Pruebas con directorios
temporales y `socketpair`/socket en tmp como `tests/transport.rs`.

Fuera: helper cliente `storecore-media-broker-client`, unit systemd de
instalación, runtime adapter de producción, `Ready`.

## Gate común por PR

1. Verify hospedado 7/7 sobre el head exacto, incluidos `media-broker` y
   `media-broker-pid1`.
2. Dos reviews reales independientes (arquitectura y seguridad), cada una con
   `VERDICT: APPROVED` sin P0–P3, con proveedor/modelo/esfuerzo/SHA registrados
   en `sdd/reviews/`.
3. Un hallazgo cambia el head: se re-ejecutan Verify y ambas reviews.
4. Tests RED-first: el PR debe mostrar que las pruebas del slice fallan sin la
   implementación o el commit de pruebas precede al de implementación.
5. No se marca ninguna casilla de `plan.md`/`tasks.json`; `Ready`, la factory
   Spring y la capability siguen cerradas.

## Qué sigue fuera de todo el plan

HTTP/multipart, Cloudinary, secretos y su rotación, deploy, tag, publicación,
TASK-006 a TASK-015, `blocked_external` y el cierre de `003B-4B-3`,
`003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, MEDIA-NORMALIZE-004 e issue #7.
Requieren un GO explícito del usuario o evidencia Linux real posterior.
