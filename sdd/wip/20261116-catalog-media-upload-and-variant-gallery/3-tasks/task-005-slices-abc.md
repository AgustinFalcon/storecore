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
archivos cgroup v2 que cubra UID/GID, `NoNewPrivileges`, `KillMode`, swap,
`memory.max`, `memory.oom.group`, `pids.max`, CPU, RLIMIT y digest de runtime
contra el valor aprobado. Ausencia, `Unknown`, valor más laxo, parseo
ambiguo o archivo ilegible produce `Unavailable`. Lee cgroup desde una raíz
inyectable.

RED primero (fallan antes de implementar): una matriz de pruebas con
fixtures tmp-dir por propiedad (válido, ausente, `max` donde se exige valor,
más laxo, no numérico, desbordado, `Unknown` de la dependencia) y una prueba
de que ninguna propiedad ausente puede producir `Attested`.

Fuera: no se cablea `ready.rs`, la factory ni la capability; la lógica de
`assert_worker_cgroup_v2` de los helpers `#[ignore]` puede reutilizarse pero
su cobertura PID 1 no cambia de forma que debilite el job `media-broker-pid1`.

### Slice B — `ClaimOutput`/`AckOutput` en el broker (fakes de systemd)

Alcance: handlers Rust con CAS de revisión y matriz por estado: sólo un job
`Terminal` puede ser reclamado; el claim hace `fstat` por `NOFOLLOW` de
`output.bin` y `result.bin` (owner root, modo exacto, tamaño y digest) y
rechaza un archivo sustituido o truncado; el ACK sólo es válido tras un claim
del mismo principal y revisión, y un ACK perdido o inválido deja el job
retenido y cierra admisión. Sin cleanup real de mounts en este slice: sólo la
transición y la retención.

RED primero: claim de job no `Terminal` rechazado; output reemplazado por
otro inode, con otro owner o modo, truncado o de otro digest rechazado y el
job en cuarentena; ACK duplicado, con revisión vieja o de otro principal
rechazado; ACK perdido cierra admisión; ningún camino borra evidencia sin ACK.

Fuera: PID 1, D-Bus real, cleanup/unmount tras ACK, TTL, enumeración de
unidades, wiring Kotlin.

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
