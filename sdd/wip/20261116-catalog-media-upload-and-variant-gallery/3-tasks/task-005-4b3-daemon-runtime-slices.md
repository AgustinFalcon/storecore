# Plan de slices — 003B-4B-3 (resto): daemon, runtime aprobado y unidades PID 1

Estado: plan, sólo documentación. No implementa nada, no marca ninguna casilla,
no cambia `plan.md` ni `tasks.json`, y no habilita HTTP, proveedor live,
secretos, deploy, Cloudinary, Kotlin ni `Ready`.

Base: `master b3c1de44e0b9fa2cbd02eaf58d3cbe7f456b7865` (TASK-005 slices A/B/C
integrados: #501 plan, #507 slice A, #512 slice B, #513 slice C).

Decisiones del usuario, 2026-12-01: D1, D2, D3 y D6 quedaron decididas, las
cuatro con la opción (a) recomendada. D4 y D5 quedaron decididas el 2026-12-02
(helper en el mismo workspace; TTL `unacked_ttl_ms` root-owned). Se registran
abajo en cada decisión. Registrar una decisión no marca ninguna casilla ni
autoriza HTTP, secretos, deploy, Cloudinary, `Ready` ni `TASK-006` a `TASK-015`.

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

- `systemd.rs`: `TransientUnits::derive(job_id, mount_root, worker, runtime)`
  deriva nombres, `Where` y `ExecStart`. Recibe además `Principal` y
  `ApprovedRuntime` (Java y jar aprobados, que `config.rs` todavía no guarda).
  `SystemdControl` (start, stop, attest). `FakeSystemd` para tests unprivileged.
  `MOUNT_BYTES = 48 MiB`, `MOUNT_INODES = 1024`. Las opciones tmpfs completas
  de `tmpfs_options` son `nosuid,nodev,noexec,size=48M,nr_inodes=1024,mode=03770,uid=0,gid=<gid del worker>`;
  `mode`, `uid` y `gid` son el contrato que hace el mount propiedad de root y
  atravesable por el worker.
- `dbus.rs`: `ZbusSystemd` (zbus bloqueante, ya presente en `Cargo.toml` con
  `blocking-api`), con tres métodos allowlisted (`StartTransientUnit`,
  `StopUnit`, `GetUnit`; tras `GetUnit` lee la propiedad `ActiveState`).
  Contiene 46 pruebas `#[ignore]` con prefijo `pid1_` que corren en el job
  `media-broker-pid1` como root contra systemd PID 1, con runtime aprobado
  instalado en `/usr/lib/storecore-media-runtime`. Cubren arranque y parada de
  tmpfs y worker, aislamiento por job, OOM, `RuntimeMax`, límites RLIMIT, y
  reinicio con unidades ausentes o activas.
- `daemon.rs`: `BrokerDaemon::start` (sealed → Starting → Running con
  attestación `Active` y rollback durable a `Terminal` o `Quarantined`).
  No existe `BrokerDaemon::terminate` ni cleanup post-ACK. Pruebas con `FakeSystemd`.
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
3. No hay `terminate` en `BrokerDaemon` ni en el `RuntimeAdapter` de producción,
   ni cleanup post-ACK. El ADR exige que el broker desmonte y elimine sólo
   después del ACK de consumo y de probar que no queda proceso.
4. La configuración root-owned no declara el runtime aprobado (rutas y digests
   de Java y jar).
5. La reconciliación de arranque (`reconcile` + `finish_reconciliation`) no está
   cableada al binario ni alimentada por un adapter real.

## Decisiones (D1, D2, D3, D4, D5 y D6 decididas)

D1, D2, D3 y D6 fueron respondidas por el usuario el 2026-12-01, todas con la
opción (a). D4 y D5 fueron respondidas el 2026-12-02: el helper vive en el
mismo workspace y el TTL es una clave root-owned `unacked_ttl_ms`.

- **D1 — DECIDIDA 2026-12-01: (a).** Los opcodes de ciclo de vida se añaden al
  protocolo del socket en un corte propio (4B-3e1), antes del cableado (4B-3e2),
  con paridad del codec Kotlin en 4B-4. Desbloquea 4B-3e1 y 4B-3e2. Texto
  original de la decisión:

  **¿Qué opcodes de ciclo de vida acepta el socket?** `protocol.rs` sólo
  tiene `SealInput`, `ClaimOutput` y `AckOutput` (`Unknown` es el fallback
  cerrado para cualquier otro byte, no un cuarto opcode). El ADR menciona
  allocate, start, terminate, inspect y quarantine como matriz cerrada. Opciones:
  (a) ampliar el protocolo con opcodes nuevos, lo que exige paridad del codec
  Kotlin en 4B-4, o (b) dejar el ciclo de vida sin opcodes de cliente y dirigirlo
  sólo desde el daemon. **Recomendación del autor: (a) con un corte aparte antes
  del cableado, porque (b) no encaja con un backend que necesita `Start` por job.**
  Bloqueaba 4B-3e; ahora está decidida.
- **D2 — DECIDIDA 2026-12-01: (a).** `ListUnitsByPatterns` se añade a la allowlist
  D-Bus limitado a exactamente `storecore-media-*.service` y
  `<escape(mount_root)>-*.mount`, con verificación de identidad exacta de cada
  resultado y una revisión de seguridad dedicada en el PR de 4B-3b. Desbloquea
  4B-3b. Texto original de la decisión:

  **¿Se permite `ListUnitsByPatterns` en la allowlist D-Bus?** Es la forma
  propuesta de enumerar sin conocer nombres de antemano. Alternativa: enumerar
  sólo desde el journal y `GetUnit` por nombre derivado, lo que no detecta
  unidades huérfanas. **Recomendación: añadirlo con exactamente dos patrones:
  `storecore-media-*.service` (worker, fijo) y `<escape(mount_root)>-*.mount`
  (mount, derivado de la clave `mount_root` ya cargada en la configuración, con el
  mismo escape de `mount_unit_name` aplicado a `mount_root/<hex>`). No se fija
  `run-storecore_media-jobs-*.mount` como constante: `mount_root` es cualquier
  ruta absoluta confiable. Cada resultado se verifica contra la identidad exacta.**
  Un patrón `storecore-media-*` solo no alcanza: no cubre los `.mount`. Bloqueaba 4B-3b;
  ahora está decidida.
- **D3 — DECIDIDA 2026-12-01: (a).** Claves nuevas root-owned en `config.rs`,
  escritas por el instalador. El conjunto cerrado de claves crece por encima de
  las 13 actuales. Escribir esas claves es responsabilidad del instalador, que
  sigue fuera de este plan. Desbloquea 4B-3a (y la lectura del runtime en 4B-3d).
  Texto original de la decisión:

  **¿Quién aprueba los digests del runtime?** Opciones: claves nuevas en
  `config.rs` escritas por el instalador (el instalador es fuera de alcance de
  slice C y de este plan), o un archivo root-owned aparte con su propio loader.
  Bloqueaba 4B-3a. La especificación de 4B-3a asumía la primera opción, que es la
  decidida; la alternativa de archivo aparte queda descartada.
- **D4 — DECIDIDA 2026-12-02: mismo workspace.** `storecore-media-broker-client`
  vive en `backend/media-broker` (ADR). Argv cerrado: ruta absoluta del socket.
  Stdin acotado; `SealInput` construye un FD regular y usa `SCM_RIGHTS`; el
  resto envía el frame sin descriptor. No habilita `Ready`.
- **D5 — DECIDIDA 2026-12-02: TTL root-configured.** Clave cerrada
  `unacked_ttl_ms` (≠ 0). En reconcile, trabajo `Terminal` sin ACK con
  terminación/unmount probada y plazo vencido cierra admisión con `AckLost`.
  `Retained` no se desaloja. No libera presupuesto.
- **D6 — DECIDIDA 2026-12-01: (a).** Estado durable nuevo `Released`, alcanzable
  sólo desde `Terminal` tras ACK durable y ausencia probada;
  `BudgetUsage::from_records` no lo cuenta. Requiere una migración de journal que
  deja intactas las migraciones ya publicadas. Se implementa en su propio slice
  (4B-3c2) y desbloquea la liberación de presupuesto y la prueba de reapertura de
  4B-3d. Texto original de la decisión:

  **¿Cómo persiste el journal que un job ya no ocupa presupuesto?** Tras un
  cleanup post-ACK exitoso el registro sigue contando job, mount, bytes e inodes
  al reabrir, porque el journal no borra registros y `Terminal` sólo pasa a
  `Quarantined`. Opciones: (a) un estado durable nuevo, por ejemplo `Released`,
  alcanzable desde `Terminal` sólo tras ACK durable y ausencia probada, que
  `BudgetUsage::from_records` no cuenta; implica un cambio de formato de journal
  con migración explícita, sin alterar migraciones ya publicadas; (b) un registro
  durable de liberación que resta presupuesto al reconstruir. **Recomendación del
  autor: (a).** Bloqueaba la liberación de presupuesto y el test de reapertura
  tras ACK de 4B-3d; ahora está decidida y se entrega en 4B-3c2.

## Regla única de mount y ACK (vinculante para 4B-3c, 4B-3c2 y 4B-3d)

- `terminate` detiene primero el worker y verifica, por `GetUnit` y por el
  inventario de 4B-3b, que no quedan PID ni cgroup del worker. Eso es lo único
  que exige `Terminal`.
- El mount no se detiene en `terminate` mientras no exista ACK persistido
  (`OutputPhase::Acked`). Sin ACK, el mount y su presupuesto se retienen, aunque
  el job quede `Terminal`, porque el backend lee los artefactos atestados del
  tmpfs después de `Terminal` (ADR-001).
- El cleanup post-ACK (stop del mount, verificación de ausencia) es un paso
  separado que sólo corre con ACK durable. La liberación del presupuesto no es
  persistible con el journal actual (`BudgetUsage::from_records` cuenta todo
  registro durable, no hay transición de `Terminal` que lo saque del presupuesto,
  y `OutputPhase::Acked` no tiene sucesor). D6 lo resuelve con el estado
  `Released` de 4B-3c2. Hasta que 4B-3c2 esté integrado, el presupuesto se
  mantiene retenido tras un cleanup exitoso: fail-closed, con el coste de que el
  slot queda ocupado.
- Estado agregado por job, que 4B-3b define y 4B-3c consume. Hoy `RuntimeState`
  sólo tiene `Absent`, `Active`, `Terminal` y `Unknown`, y un mount retenido sin
  worker se leería como `Active`. Se añade `Retained`: worker y cgroup del worker
  ausentes, mount derivado presente. `Active` sólo significa worker o cgroup del
  worker con procesos. `Retained` exige acuerdo entre systemd (`.mount` activo)
  y `mountinfo` (el `Where` visible). Si no coinciden (unidad sin mount visible,
  o mount visible sin unidad), es `Unknown`: discrepancia que cierra admisión y
  conserva evidencia, como ordena ADR-001. Un job que está `Terminal` con mount
  `Retained` y sin ACK es consistente. Un reinicio que lo leyera como `Active` lo cuarentenaría y
  rompería la lectura posterior a `Terminal` de ADR-001.
- Reglas de `reconcile` para reinicio (4B-3c):
  - `Terminal` + `Retained` sin `Acked`: consistente, admisión abierta, sin
    terminate ni cuarentena, reclamable por `ClaimOutput`.
  - `Terminal` + `Retained` con `Acked` durable: el cleanup se reanuda; pasa a
    `Absent` sólo al verificar ausencia.
  - `Terminal` + `Absent` con `Acked` durable (resultado de un cleanup de 4B-3c,
    o de un cierre tras verificar ausencia y antes de persistir `Released`,
    incluido un journal escrito por 4B-3c antes de que `Released` existiera):
    sin 4B-3c2 es consistente y el presupuesto sigue retenido (fail-closed).
    Con 4B-3c2, `reconcile` ejecuta el mismo paso de cleanup, que vuelve a
    verificar ausencia por systemd y por `mountinfo`, construye la prueba y
    persiste `Released`, liberando job, mount, bytes e inodes. Si no puede
    probar ausencia o persistir, el job queda `Terminal`, el presupuesto
    retenido y la admisión cerrada.
  - `Terminal` + runtime `Terminal` (unidades todavía cargadas pero inactivas,
    sin mount `Retained`) con `Acked` durable: el cleanup se reanuda igual que
    con `Retained`; `reconcile` detiene lo que quede, vuelve a verificar
    ausencia por systemd y `mountinfo`, construye la prueba y persiste `Released`
    con el mismo criterio que la fila anterior. Sin `Acked`, esta observación
    nunca se convierte en `Released`: queda `Terminal` consistente, con el
    presupuesto retenido, como hoy.
  - `Running`, `Starting` o `Terminating` + `Retained`: `terminate` verifica worker
    ausente y no toca el mount; luego `Terminal` con `Retained`.
  - `Allocated` o `InputSealed` + `Retained`: mismatch, cuarentena y admisión
    cerrada, mount conservado.
  - `Released` (4B-3c2) + `Absent`: consistente, admisión abierta, sin terminate
    ni cleanup. `Released` + `Active`, `Retained`, `Terminal` (unidades todavía
    cargadas pero inactivas) o `Unknown`: discrepancia; `reconcile` lo pasa a
    `Quarantined` (único sucesor de `Released`), conserva la evidencia y cierra
    admisión. El registro vuelve a contar como cualquier `Quarantined` en
    `BudgetUsage::with_record`: ocupa job y mount en los contadores globales y
    bytes e inodes sólo en el pool de cuarentena.
- La misma regla vale en todas las rutas de reinicio. Un job sin ACK (`Allocated`
  o `Running`) con unidades activas se termina sólo en su worker y el mount se
  retiene, y el job se cuarentena o termina según corresponda. Un discrepancy
  conserva la evidencia (ADR-001).
- Afecta a dos helpers de `dbus.rs` que hoy comparten `Pid1ExpectedActive::terminate`,
  el cual detiene el mount después del worker: `pid1_assert_expected_active_terminated`
  (job `Running`, test `pid1_running_job_with_active_units_is_terminated_after_restart`)
  y `pid1_assert_unexpected_active_quarantined` (job `Allocated`, test
  `pid1_allocated_job_with_active_units_is_quarantined_after_restart`). Ambos
  exigen hoy `NotLoaded` también para el mount, sin chequear ACK. En 4B-3c el
  cambio del test adapter y la reescritura de ambos helpers van en el mismo commit,
  RED primero. No se reescribe uno sin el otro.

## Slices propuestos

Orden de implementación (D1, D2, D3 y D6 decididas): 4B-3a, 4B-3b, 4B-3c,
4B-3c2, 4B-3d, 4B-3e1 y 4B-3e2. 4B-3c2 es el corte de `Released` que D6 exige
aparte; 4B-3e1 es el corte de opcodes que D1 exige antes del cableado.

### 4B-3a — runtime aprobado desde configuración root-owned (sin D-Bus)

Alcance: extender el loader con claves de runtime (rutas absolutas de Java y
jar, digests SHA-256 esperados) y construir `ApprovedRuntime` a partir de esa
configuración. Un runtime ausente, con digest distinto o con dueño distinto
impide arrancar el binario. No se toca D-Bus ni systemd.

Depende de D3, decidida (a): claves nuevas en `config.rs` escritas por el
instalador; el conjunto cerrado supera las 13 claves actuales y el loader sigue
rechazando claves desconocidas o duplicadas.

RED primero:
- configuración sin claves de runtime, con clave duplicada o con digest de
  longitud incorrecta falla con `Parse`;
- ruta de runtime relativa o con symlink falla con el error cerrado que
  corresponde; un Java o jar con dueño distinto de root, con más de un link o con
  un modo distinto de exactamente `0555` (Java) y `0444` (jar) falla con
  `ApprovedRuntime` (`Ownership`, `LinkCount`, `Permissions`). Esos modos
  conservan lectura y ejecución para el worker y ninguna escritura; la regla de
  "sin bits de grupo u otros" es sólo del archivo de configuración y de sus
  directorios privados, no de las hojas del runtime;
- un directorio padre del runtime que no sea de root o que admita escritura de
  grupo u otros falla con el error cerrado de la recorrida de confianza;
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
no termina nada en este slice: su `terminate` devuelve `Unavailable` y lo
implementa 4B-3c.

Depende de D2, decidida (a): `ListUnitsByPatterns` con exactamente los dos
patrones de la lista RED. El PR de este slice lleva una revisión de seguridad
dedicada a la ampliación de la allowlist D-Bus, además del gate común.

RED primero:
- un mountinfo con un mount bajo `mount_root` de otro dueño, otro `Where` o
  con escape raro se devuelve como `Unknown`;
- una línea de mountinfo ilegible o truncada falla completa (`Unavailable`), no
  parcial;
- un cgroup con nombre derivado pero hijos desconocidos devuelve `Unknown`;
- `ListUnitsByPatterns` no allowlisted, o con un patrón distinto de
  `storecore-media-*.service` o `<escape(mount_root)>-*.mount`, es rechazado
  antes del bus;
- con un `mount_root` no por defecto (p. ej. `/srv/media/jobs`), el patrón de
  `.mount` es el escapado de esa ruta, no `run-storecore_media-jobs-*.mount`;
- un `.mount` `<escape(mount_root)>-<hex>.mount` que systemd reporta sin estar
  montado en el namespace del broker se devuelve como `Unknown` (discrepancia),
  nunca como `Retained`; no se omite;
- un mount visible en `mountinfo` con `Where` derivado y sin unidad systemd
  también es `Unknown`;
- un mount en `mountinfo` cuyo `Where` es `mount_root/<hex>` de otro dueño, o con
  escape raro, se devuelve como `Unknown`, no sólo los `storecore-media-*`;
- un `ListUnits` que devuelve una unidad activa con nombre derivado y otra con
  nombre parecido pero distinto se distingue por identidad exacta;
- prueba PID 1 (`pid1_inventory_*`): con una unidad derivada real activa y otra
  ausente, el inventario coincide con systemd.

Privilegiado: sólo las pruebas `pid1_inventory_*`, en el job `media-broker-pid1`
existente. Los parsers son unprivileged.

### 4B-3c — terminate y cleanup posterior al ACK

Alcance: implementar `RuntimeAdapter::terminate` del adapter de producción y
`BrokerDaemon::terminate`, que siguen la regla única de mount y ACK. Terminate
detiene el worker por `StopUnit` derivado, verifica con `GetUnit` y el
inventario de 4B-3b que no quedan PID ni cgroup del worker, y transiciona a
`Terminal` retenido el mount. El cleanup del mount (stop y verificación de
ausencia) sólo corre con `OutputPhase::Acked`. La liberación de presupuesto y el
estado `Released` quedan fuera de este slice: los entrega 4B-3c2.

Depende de 4B-3b.

RED primero:
- terminate con worker activo no pasa a `Terminal` si `StopUnit` falla o si
  `GetUnit` sigue `Active`;
- terminate con PID o cgroup del worker residual pasa a `Quarantined` y cierra
  admisión;
- terminate sin ACK deja el mount y el presupuesto retenidos aunque el job quede
  `Terminal`, y no hace stop del mount;
- cleanup sin ACK no se ejecuta aunque el job esté `Terminal`;
- cleanup con ACK ejecuta el stop del mount y verifica su ausencia; la liberación
  de presupuesto no se prueba en este slice (la entrega 4B-3c2);
- mount residual tras cleanup con ACK pasa a `Quarantined` y cierra admisión;
- fallo de verificación tras cleanup retiene evidencia y no libera presupuesto;
- los tests existentes de retención con terminal sin ACK siguen verdes;
- RED de las reglas de `reconcile` con `Retained` (lista de arriba): `Terminal` +
  `Retained` sin ACK no cuarentena y no termina; `Running` + `Retained` termina
  sólo el worker; `Allocated` + `Retained` cuarentena conservando el mount;
  `Terminal` + `Retained` con ACK reanuda el cleanup;
- reescritura RED de `pid1_running_job_with_active_units_is_terminated_after_restart`
  (vía `pid1_assert_expected_active_terminated`) y de
  `pid1_allocated_job_with_active_units_is_quarantined_after_restart` (vía
  `pid1_assert_unexpected_active_quarantined`): en ambos, el mount sin ACK queda
  presente y el test adapter ya no lo detiene; el cambio va en el mismo commit.

Privilegiado: pruebas `pid1_terminate_*` y `pid1_cleanup_*` en `media-broker-pid1`.
Unprivileged: lógica con `FakeSystemd` y adapter fake.

### 4B-3c2 — estado durable `Released` y liberación de presupuesto (D6)

Alcance: añadir el estado durable `Released` al modelo de job y al journal,
alcanzable únicamente desde `Terminal` con `OutputPhase::Acked` y con una
prueba de ausencia del worker y del mount producida por el cleanup de 4B-3c (un
valor que sólo el cleanup construye tras verificar ausencia por systemd y por
`mountinfo`; sin esa prueba la transición no existe). El valor opaco
`CleanupAbsenceProof` se liga al job y revisión de CAS y se consume por valor
en el intento de liberación. Su constructor sólo está en la operación cleanup;
los tests usan esa operación con el puerto de runtime, sin constructor de
prueba alternativo. `Released` tiene un único
sucesor, `Quarantined`, que sólo usa `reconcile` si las unidades reaparecen.
`BudgetUsage::from_records` no cuenta `Released`; si pasa a `Quarantined`, el
registro vuelve a contar según `with_record` (job y mount globales, bytes e
inodes en el pool de cuarentena). El cambio de formato lleva una migración explícita que no
altera ninguna migración ya publicada: las migraciones existentes quedan
byte a byte iguales y un journal anterior se abre sin pérdida.

Depende de 4B-3c y de D6, decidida (a).

RED primero:
- `Released` sólo es alcanzable desde `Terminal` con ACK durable y con la prueba
  de ausencia del cleanup; desde cualquier otro estado, sin ACK, o con el mount o
  el worker todavía presentes, la transición se rechaza sin efecto;
- `Released` + `Absent` es consistente en `reconcile` y deja admisión abierta
  tras reabrir, con el job nuevo cabiendo en el presupuesto liberado;
- tras `Released`, un job nuevo cabe en el presupuesto de jobs, mounts, bytes e
  inodes que ocupaba el anterior, también tras reabrir el journal;
- un journal escrito antes de la migración se abre y reconstruye el mismo
  presupuesto; una migración ya publicada no cambia (comparación byte a byte);
- un journal `Terminal` + `Acked` con unidades ya ausentes, incluido uno escrito
  por 4B-3c antes de la migración, pasa a `Released` al reabrir (`reconcile` vuelve
  a verificar ausencia y a construir la prueba en el cleanup) y libera job, mount,
  bytes e inodes; si la verificación o la persistencia fallan, el job sigue
  `Terminal` con presupuesto retenido y admisión cerrada;
- un journal `Terminal` + `Acked` con runtime `Terminal` (unidades cargadas pero
  inactivas, sin mount `Retained`) reanuda el cleanup al reabrir: detiene las
  unidades restantes, re-prueba ausencia y persiste `Released`; si queda alguna
  unidad cargada o la persistencia falla, el job sigue `Terminal` con presupuesto
  retenido y admisión cerrada;
- un journal `Terminal` + runtime `Terminal` sin `Acked` no se convierte en
  `Released` en ningún reinicio (rechazo sin efecto, presupuesto retenido);
- un `Released` con unidades presentes en el inventario (`Active`, `Retained`,
  `Terminal` o `Unknown`) no se acepta: `reconcile` lo pasa a `Quarantined`,
  conserva la evidencia y cierra admisión; mientras ese registro está en
  cuarentena, un job nuevo es rechazado con `JobLimit` y `MountLimit` cuando
  esos límites están agotados, y sus bytes e inodes cuentan sólo en el pool de
  cuarentena, no en los contadores activos;
- un fallo al persistir `Released` retiene el job y el presupuesto, y cierra
  admisión durable.

Unprivileged: lógica de estado y journal. Privilegiado: sólo la prueba PID 1 de
reapertura tras cleanup con ACK, en `media-broker-pid1`.

### 4B-3d — reconciliación de arranque cableada al binario

Alcance: el binario, antes de servir, abre `BrokerStore` y llama `reconcile` una
sola vez con el adapter de producción de 4B-3b. `reconcile` ya enumera con el
adapter y llama `finish_reconciliation`; no se llama `finish_reconciliation` por
separado (una segunda llamada falla cerrada con `ReconciliationNotPending`).
Deja admisión cerrada hasta resolver mismatches. Ningún cliente se atiende antes
de terminar la reconciliación.

Depende de 4B-3b, 4B-3a y 4B-3c (el `terminate` de producción que usa
`reconcile` para jobs `Active` debe existir). La prueba de reapertura tras
cleanup con ACK depende de 4B-3c2.

RED primero:
- arranque con journal que tiene `Starting`, `Running` o `Terminating` y unidades
  ausentes deja `Quarantined` y admisión cerrada (con `FakeAdapter`);
- arranque con `Unknown` del adapter cierra admisión y no sirve pedidos;
- arranque con inventario completo y consistente abre admisión;
- el binario no atiende conexiones antes de `finish_reconciliation`
  (prueba de orden en `service::prepare`);
- reinicio con cuarentena previa sigue cerrado;
- reinicio con job `Terminal` sin ACK y mount `Retained` abre admisión (sin
  cuarentena), y una segunda apertura del mismo journal sigue igual (sin
  `RecoveryPending` espurio ni cuarentena);
- reinicio con systemd y `mountinfo` en desacuerdo (unidad sin mount visible, o
  mount visible sin unidad) cierra admisión;
- reinicio con job `Terminal` + `Acked` y runtime `Terminal` (`pid1_` o con
  `FakeAdapter`) reanuda el cleanup y libera el presupuesto sólo si la ausencia
  se re-prueba; sin `Acked` el mismo estado no se libera;
- la reapertura tras cleanup con ACK libera el presupuesto: con el job ya
  `Released`, o con un journal `Terminal` + `Acked` y unidades ausentes que
  `reconcile` pasa a `Released`, un job nuevo cabe y la admisión sigue abierta
  (`Released` + `Absent` consistente). Se escribe y se ejecuta una vez integrado
  4B-3c2.

Privilegiado: los `pid1_*` de reinicio con unidades ausentes en `dbus.rs`
(`pid1_allocated_job_survives_restart_with_absent_units` y similares) pasan a
ejecutarse contra el adapter de producción en este slice. Los de unidades
activas (`pid1_running_job_with_active_units_*` y
`pid1_allocated_job_with_active_units_*`) siguen en `Pid1ExpectedActive`
hasta que 4B-3c haya implementado el `terminate` de producción; sólo después se
mueven al adapter de producción.

### 4B-3e1 — opcodes de ciclo de vida en el protocolo (D1)

Alcance: ampliar `protocol.rs` con los opcodes de ciclo de vida tomados de la
matriz cerrada de ADR-001 (allocate, start, terminate, inspect, quarantine); el
PR enumera cuáles entran y su RED antes de implementar. Framing y límites
explícitos, sin efectos: `ClosedDispatcher` los rechaza hasta 4B-3e2. Todo
byte no definido sigue cayendo en `Unknown`. La paridad del codec Kotlin se
entrega en 4B-4, no aquí.

Depende de D1, decidida (a).

RED primero:
- cada opcode nuevo se codifica y decodifica con el mismo framing que los
  existentes, y un cuerpo de longitud incorrecta falla cerrado;
- un byte no definido sigue siendo `Unknown` y no llama a `Effect`;
- el cliente no aporta rutas, comandos ni propiedades: el cuerpo sólo lleva
  identificadores acotados;
- `ClosedDispatcher` responde `Rejected` a los opcodes nuevos sin tocar estado;
- vectores de bytes fijos del protocolo, reutilizables por el codec Kotlin de 4B-4.

Unprivileged. Sin cambio de CI.

### 4B-3e2 — cableado del daemon al servicio

Alcance: reemplazar `ClosedDispatcher` por un `Effect` real sobre `BrokerStore`,
`OutputBroker` y `BrokerDaemon`, usando los opcodes de 4B-3e1.

Depende de 4B-3e1, 4B-3d y 4B-3c2.

RED primero: se escribe al abrir el slice, sobre los opcodes ya fijados en
4B-3e1, con la lista de autoridad por `SO_PEERCRED` y de efectos cerrados.

## Requisitos de CI y de runner privilegiado

- No hay runner nuevo. El job `media-broker-pid1` existente (ubuntu-latest con
  sudo, usuarios 2101 y 2102, runtime en `/usr/lib/storecore-media-runtime`,
  Temurin 21.0.13+9) ya ejecuta
  `cargo +1.100.0 test --locked --all-targets -- --ignored --test-threads=1 pid1_`.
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
- Unidad systemd de instalación y escritura de las claves de runtime en la
  configuración root-owned (D3, el instalador sigue fuera).
- Codec Kotlin de los opcodes de ciclo de vida (D1, entra en 4B-4).
- Cambio de `Ready`, de la factory o de la capability de media.

Estos puntos requieren GO explícito del usuario o un slice posterior con su propia
revisión.
