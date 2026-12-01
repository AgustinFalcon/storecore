# Plan de slices — 003B-4B-3 (resto): daemon, runtime aprobado y unidades PID 1

Estado: plan, sólo documentación. No implementa nada, no marca ninguna casilla,
no cambia `plan.md` ni `tasks.json`, y no habilita HTTP, proveedor live,
secretos, deploy, Cloudinary, Kotlin ni `Ready`.

Base: `master b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (TASK-005 slices A/B/C
integrados: #501 plan, #507 slice A, #512 slice B, #513 slice C).

## Por qué

`003B-4B-3` quedó abierto en `plan.md` con tres promesas: daemon endurecido,
runtime aprobado y unidades transitorias `.mount` y worker administradas por PID 1
vía D-Bus, sin que el cliente aporte comandos, paths ni properties. El plan de
slices A/B/C declara explícitamente fuera de alcance PID 1, D-Bus real, cleanup
posterior al ACK, TTL, enumeración de unidades y cableado, así que ninguno de
esos puntos está autorizado por el GO anterior.

Este documento parte la parte que falta en slices pequeños. Cada slice es un PR
propio desde `master` fresco, RED primero, con el gate común de este documento.

## Qué ya existe en master (no reimplementar)

Verificado en `backend/media-broker/src` al crear este plan:

- `systemd.rs`: `TransientUnits::derive` deriva nombres, `Where` y `ExecStart`
  sólo desde el `JobId` y la configuración. `SystemdControl` (start, stop,
  attest). `FakeSystemd` para tests unprivileged. `MOUNT_BYTES = 48 MiB`,
  `MOUNT_INODES = 1024`, opciones tmpfs `nosuid,nodev,noexec,size=48M,nr_inodes=1024`.
- `dbus.rs`: `ZbusSystemd` (zbus bloqueante, ya presente en `Cargo.toml` con
  `blocking-api`), con tres métodos allowlisted (`StartTransientUnit`,
  `StopUnit`, `GetUnit`). Contiene más de cuarenta pruebas `#[ignore]` con
  prefijo `pid1_` que corren en el job `media-broker-pid1` como root contra
  systemd PID 1, con runtime aprobado instalado en `/usr/lib/storecore-media-runtime`.
  Cubren arranque y parada de tmpfs y worker, aislamiento por job, OOM,
  `RuntimeMax`, límites RLIMIT, y reinicio con unidades ausentes o activas.
- `daemon.rs`: `BrokerDaemon::start` (sealed → Starting → Running con
  attestación `Active` y rollback durable a `Terminal` o `Quarantined`).
  Pruebas con `FakeSystemd`.
- `runtime.rs`: `ApprovedRuntime::open` y `confirm` (Java y jar con
  `NOFOLLOW`, dueño esperado, modo, un solo link y digest; reabre y compara
  identidad en cada arranque de job).
- `store.rs`, `journal.rs`, `budget.rs`, `state.rs`: `allocate`, `transition`,
  `quarantine_and_latch`, `finish_reconciliation`, presupuestos globales de
  jobs, mounts, bytes, inodes y cuarentena. `pid1_global_job_budget_rejects_second_allocation`
  y `pid1_terminal_without_ack_retains_the_mount_and_job_budget` ya existen.
- `reconcile.rs`: trait `RuntimeAdapter` (`enumerate`, `terminate`) y función
  `reconcile`. Sólo tiene implementaciones de prueba.
- `config.rs` (slice C): loader root-owned con 13 claves cerradas (uids, gids,
  socket, journal, mount_root, jobs, mounts, bytes, inodes, quarantine). No tiene
  claves de runtime.
- `service.rs` + `bin/storecore-media-broker.rs` (slice C): el binario sólo
  despacha con `ClosedDispatcher`, que responde `Rejected` y no toca estado.

## Qué falta (lo que este plan cubre)

1. El binario no crea ni consulta `BrokerDaemon`, ni `ApprovedRuntime` ni
   `BrokerStore` reales. El `Effect` del servicio sigue cerrado.
2. No hay `RuntimeAdapter` de producción. Enumerar el inventario completo
   (unidades, cgroups y mounts por identidad exacta) requiere un método D-Bus
   que hoy no está en la allowlist (p. ej. `ListUnitsByPatterns`) y un lector de
   `mountinfo` y cgroups.
3. No hay `terminate` ni cleanup post-ACK en `BrokerDaemon`. El ADR exige que el
   broker desmonte y elimine sólo después del ACK y de probar ausencia de
   procesos, cgroup y mount.
4. La configuración root-owned no declara el runtime aprobado (rutas y digests
   de Java y jar).
5. La reconciliación de arranque (`reconcile` + `finish_reconciliation`) no está
   cableada al binario ni alimentada por un adapter real.

## Decisiones abiertas (bloquean slices marcados)

Estas decisiones no las toma este plan. Cada una requiere respuesta explícita
antes del slice que la usa. Ninguna se resuelve por defecto.

- **D1 — ¿Qué opcodes de ciclo de vida acepta el socket?** `protocol.rs` sólo
  tiene `SealInput`, `ClaimOutput` y `AckOutput`. El ADR menciona allocate,
  start, terminate, inspect y quarantine como matriz cerrada. Opciones:
  (a) ampliar el protocolo con opcodes nuevos, lo que exige paridad del codec
  Kotlin en 4B-4, o (b) dejar el ciclo de vida sin opcodes de cliente y dirigirlo
  sólo desde el daemon. **Recomendación del autor: (a) con un corte aparte antes
  del cableado, porque (b) no encaja con un backend que necesita `Start` por job.**
  Bloquea el slice 4B-3e.
- **D2 — ¿Se permite `ListUnitsByPatterns` en la allowlist D-Bus?** Es la única
  forma de enumerar sin conocer nombres de antemano. Alternativa: enumerar sólo
  desde el journal y `GetUnit` por nombre derivado, lo que no detecta unidades
  huérfanas. **Recomendación: añadirlo, limitado por patrón `storecore-media-*`
  y verificando cada resultado contra la identidad exacta.** Bloquea 4B-3b.
- **D3 — ¿Quién aprueba los digests del runtime?** Opciones: claves nuevas en
  `config.rs` escritas por el instalador (el instalador es fuera de alcance de
  slice C y de este plan), o un archivo root-owned aparte con su propio loader.
  Bloquea 4B-3a.
- **D4 — ¿Dónde vive `storecore-media-broker-client`?** El ADR lo pone en el
  mismo workspace, pero el plan de slice C lo dejó fuera. Este documento no lo
  incluye. Requiere decisión antes de 4B-4.
- **D5 — TTL del trabajo terminal sin ACK.** El ADR lo exige "root-configured".
  Este plan no lo implementa. Retener indefinidamente es el comportamiento seguro
  por defecto; un TTL es un GO separado.

## Slices propuestos

Orden recomendado: 4B-3a, 4B-3b, 4B-3c, 4B-3d, y 4B-3e sólo si D1 se resuelve.

### 4B-3a — runtime aprobado desde configuración root-owned (sin D-Bus)

Alcance: extender el loader con claves de runtime (rutas absolutas de Java y
jar, digests SHA-256 esperados) y construir `ApprovedRuntime` a partir de esa
configuración. Un runtime ausente, con digest distinto o con dueño distinto
impide arrancar el binario. No se toca D-Bus ni systemd.

Depende de D3.

RED primero:
- configuración sin claves de runtime, con clave duplicada o con digest de
  longitud incorrecta falla con `Parse`;
- ruta de runtime relativa, con symlink, con dueño distinto de root o con bits
  de grupo u otros falla con el error cerrado que corresponde;
- digest de jar distinto del aprobado falla con `RuntimeError` y no se construye
  `ApprovedRuntime`;
- `confirm` tras reemplazar el jar con otro inode devuelve `IdentityDrift`;
- la configuración de producción no acepta un runtime en el árbol del runner
  (`Ownership`), igual que hoy con el resto de la configuración.

Pruebas: unprivileged, con fixtures de uid del runner. Sin cambio en CI.

### 4B-3b — adaptador `RuntimeAdapter` de producción (inventario)

Alcance: implementar `RuntimeAdapter::enumerate` sobre `ZbusSystemd` y lectores
de `/proc/self/mountinfo` y de cgroups bajo raíz inyectable. Cada entrada se
clasifica por identidad exacta derivada (`UnitName`, `Where`, cgroup). Cualquier
ítem que no se pueda clasificar devuelve `Unknown`, nunca se omite. El adapter
no termina nada en este slice (`terminate` devuelve `Unavailable`).

Depende de D2.

RED primero:
- un mountinfo con un mount `storecore-media-*` de otro dueño, otro `Where` o
  con escape raro se devuelve como `Unknown`;
- una línea de mountinfo ilegible o truncada falla completa (`Unavailable`), no
  parcial;
- un cgroup con nombre derivado pero hijos desconocidos devuelve `Unknown`;
- `ListUnitsByPatterns` no allowlisted ni con patrón distinto de
  `storecore-media-*` es rechazado antes del bus;
- un `ListUnits` que devuelve una unidad activa con nombre derivado y otra con
  nombre parecido pero distinto se distingue por identidad exacta;
- prueba PID 1 (`pid1_inventory_*`): con una unidad derivada real activa y otra
  ausente, el inventario coincide con systemd.

Privilegiado: sólo las pruebas `pid1_inventory_*`, en el job `media-broker-pid1`
existente. Los parsers son unprivileged.

### 4B-3c — terminate y cleanup posterior al ACK

Alcance: `BrokerDaemon::terminate` que detiene worker y luego mount por
`StopUnit` derivado, verifica con `GetUnit` y el inventario de 4B-3b que no
quedan PID, cgroup ni mount, y sólo entonces transiciona a `Terminal`. El
cleanup del mount (desmontaje y eliminación de la raíz) ocurre únicamente si el
job ya tiene ACK persistido (`OutputPhase::Acked`). Si no hay ACK, el mount y el
presupuesto se retienen.

Depende de 4B-3b.

RED primero:
- terminate con worker activo no pasa a `Terminal` si `StopUnit` falla o si
  `GetUnit` sigue `Active`;
- terminate con cgroup residual o mount residual pasa a `Quarantined` y cierra
  admisión;
- cleanup sin ACK no se ejecuta aunque el job esté `Terminal`;
- cleanup con ACK ejecuta el stop del mount y luego verifica ausencia;
- fallo de verificación tras cleanup retiene evidencia y no libera presupuesto;
- los tests existentes de retención con terminal sin ACK siguen verdes.

Privilegiado: pruebas `pid1_terminate_*` y `pid1_cleanup_*` en `media-broker-pid1`.
Unprivileged: lógica con `FakeSystemd` y adapter fake.

### 4B-3d — reconciliación de arranque cableada al binario

Alcance: el binario, antes de servir, abre `BrokerStore`, ejecuta el inventario
de 4B-3b, llama `reconcile` y `finish_reconciliation`, y deja admisión cerrada
hasta resolver mismatches. Ningún cliente se atiende antes de terminar la
reconciliación.

Depende de 4B-3b y 4B-3a.

RED primero:
- arranque con journal que tiene `Starting`, `Running` o `Terminating` y unidades
  ausentes deja `Quarantined` y admisión cerrada (con `FakeAdapter`);
- arranque con `Unknown` del adapter cierra admisión y no sirve pedidos;
- arranque con inventario completo y consistente abre admisión;
- el binario no atiende conexiones antes de `finish_reconciliation`
  (prueba de orden en `service::prepare`);
- reinicio con cuarentena previa sigue cerrado.

Privilegiado: reutilizar los `pid1_*` de reinicio existentes en `dbus.rs`
(`pid1_allocated_job_survives_restart_with_absent_units` y similares) pero
ejecutados contra el adapter de producción, no contra `Pid1AbsentUnits`.

### 4B-3e — cableado del daemon al servicio (bloqueado por D1)

Alcance: reemplazar `ClosedDispatcher` por un `Effect` real sobre `BrokerStore`,
`OutputBroker` y `BrokerDaemon`. Sólo después de que D1 defina los opcodes de
ciclo de vida. No se implementa sin esa decisión.

RED primero: sólo se escribe después de D1. Lista pendiente.

## Requisitos de CI y de runner privilegiado

- No hay runner nuevo. El job `media-broker-pid1` existente (ubuntu-latest con
  sudo, usuarios 2101 y 2102, runtime en `/usr/lib/storecore-media-runtime`,
  Temurin 21.0.13+9) ya ejecuta `cargo test -- --ignored --test-threads=1 pid1_`.
  Cualquier prueba privilegiada nueva debe llamarse `pid1_*` o no se ejecutará.
- El job tiene `timeout-minutes: 40`. Añadir pruebas `pid1_*` puede acercarse al
  límite; si ocurre, se parte el job antes de subir el número de pruebas. Esto
  es un cambio de workflow y requiere GO explícito.
- Ninguna dependencia nueva. `zbus` ya está en `=5.19.0` con `blocking-api`.
  Cualquier crate nuevo exige ADR de dependencia, licencia y SBOM.
- `ListUnitsByPatterns` (D2) amplía la superficie D-Bus. Requiere revisión de
  seguridad propia en el PR, no sólo el gate general.
- Ningún test privilegiado crea usuarios, cambia `/etc/group` ni instala runtime
  fuera del job existente.

## Gate común por PR

1. Verify hospedado 7/7 sobre el head exacto, incluidos `media-broker` y
   `media-broker-pid1`.
2. Dos reviews reales independientes (arquitectura y seguridad), cada una con
   `VERDICT: APPROVED` sin P0–P3, con proveedor, modelo, esfuerzo y SHA en
   `sdd/reviews/`.
3. Un hallazgo cambia el head: se repiten Verify y ambas reviews.
4. RED primero: el commit de pruebas precede al de implementación.
5. Ninguna casilla de `plan.md` o `tasks.json` se marca. `Ready`, la factory
   Spring y la capability siguen cerradas.
6. Cada slice nombra en su PR la sección de ADR-001 que cumple.

## Fuera de este plan

- HTTP y multipart; `TASK-006` a `TASK-015`.
- Cloudinary, secretos, rotación de credenciales y `blocked_external`.
- Deploy, tag y publicación.
- `BrokeredMediaByteNormalizer`, lifecycle de artefacto con ACK en Kotlin y
  traducción wire única (`003B-4B-4`).
- Harness Linux UID A/UID B real (`003B-4C`) y cierre de `003B-4`, TASK-005,
  MEDIA-NORMALIZE-004 e issue #7.
- Helper `storecore-media-broker-client` (decisión D4).
- Unidad systemd de instalación y provisión del runtime aprobado (D3).
- TTL del trabajo terminal sin ACK (D5).
- Cambio de `Ready`, de la factory o de la capability de media.

Estos puntos requieren GO explícito del usuario o un slice posterior con su propia
revisión.
