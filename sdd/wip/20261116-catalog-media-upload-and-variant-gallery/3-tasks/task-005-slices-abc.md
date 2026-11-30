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

Alcance: handlers Rust con CAS de revisión y matriz por estado, sin nuevas
variantes de `JobState` (el conjunto está congelado por el ADR; `Terminal`
sólo transiciona a `Quarantined`). Un claim exitoso y su ACK dejan el job en
`Terminal`; el claim y el ACK se registran junto a ese estado (journal), no
como un estado nuevo.

- Sólo un job `Terminal` puede reclamarse. El claim y el ACK exigen el mismo
  principal y boot-id además de la revisión; un boot-id distinto se rechaza
  igual que una revisión vieja (el CAS de `store.rs` ya lo hace y los handlers
  deben conservarlo).
- Verificación del artefacto sin TOCTOU: rutas derivadas sólo por el broker
  desde el job; un único `open` con `O_NOFOLLOW`, luego `fstat` y lectura/digest
  sobre ese mismo descriptor. Se rechazan symlink, directorio, device, fifo y
  todo archivo no regular, `nlink != 1`, tamaño sobre el límite o distinto del
  declarado, y digest distinto. El dueño esperado de `output.bin` y `result.bin`
  es el UID del worker ya ligado al job (los escribe el worker, como prueba el
  harness PID 1), nunca root ni un valor del cliente.
- El contrato con el cliente Kotlin (`MediaBrokerArtifactProof`) exige dueño
  root y modo `0444`. Por eso el claim no entrega el archivo del worker: tras
  verificar el descriptor único, copia con límite a un inode nuevo
  `CREATE_EXCL` del broker, `0444` root-owned, vuelve a medir, y la prueba que
  devuelve describe esa copia (dueño 0, modo `0444`, tamaño y digest). El
  directorio exacto de la copia lo fija 4B-4; este slice lo modela con un
  almacén fake inyectable.
- Una discrepancia en el claim (archivo sustituido, truncado, de otro dueño,
  modo o digest) pone el job en `Quarantined` **y** cierra la admisión global
  (`quarantine_and_latch`), no sólo el job.
- ACK: sólo es válido tras un claim del mismo principal, boot-id y revisión. Un
  ACK duplicado, viejo o de otro principal se rechaza sin cerrar admisión. Un ACK
  perdido (evidencia de cliente muerto, modelada por una función explícita de
  reconciliación sin TTL en este slice) retiene el job y cierra admisión con un
  `AdmissionBlock` nuevo y exclusivo (`AckLost`), distinto de
  `ReconciliationMismatch`.
- Sin cleanup real de mounts: sólo la transición, el registro y la retención.

RED primero: claim de job no `Terminal` rechazado; boot-id distinto rechazado;
output reemplazado por otro inode, symlink, hardlink, no regular, con otro
dueño o modo, truncado o de otro digest rechazado, job en cuarentena y
admisión cerrada; un caso que reemplaza la entrada de directorio después del
primer `fstat` y antes de la lectura y debe fallar por usar el mismo
descriptor; la prueba devuelta describe una copia root `0444` y nunca el
archivo del worker; ACK duplicado, con revisión vieja, boot-id o principal
distinto rechazado sin cerrar admisión; ACK perdido cierra admisión con
`AckLost`; ningún camino borra evidencia sin ACK.

Fuera: PID 1, D-Bus real, cleanup/unmount tras ACK, TTL, enumeración de
unidades, wiring Kotlin, ubicación definitiva de la copia (4B-4).

### Slice C — esqueleto de daemon

Alcance: un binario de daemon con loader de configuración root-owned (UID/GID
backend, rutas, límites; rechaza archivo o directorio no root-owned o
escribible por otros), bind de socket Unix con modo `0600` root-owned,
`SO_PEERCRED` contra el UID/GID de la configuración, rechazo del UID worker y
despacho sólo de las operaciones cerradas ya definidas en `protocol.rs`.
Cualquier operación o framing desconocido falla cerrado antes de efectos.

RED primero: configuración no root-owned o con permisos laxos rechazada;
socket creado con modo y owner distintos de los esperados rechazado; peer con
UID worker o desconocido recibe `PeerDenied`; opcode desconocido no produce
efectos. Pruebas con directorios temporales y `socketpair`/socket en tmp como
`tests/transport.rs`.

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
