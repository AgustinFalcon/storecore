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

## Decisiones abiertas (bloquean slices marcados)

Estas decisiones no las toma este plan. Cada una requiere respuesta explícita
antes del slice que la usa. Ninguna se resuelve por defecto.

- **D1 — ¿Qué opcodes de ciclo de vida acepta el socket?** `protocol.rs` sólo
  tiene `SealInput`, `ClaimOutput` y `AckOutput` (`Unknown` es el fallback
  cerrado para cualquier otro byte, no un cuarto opcode). El ADR menciona
  allocate, start, terminate, inspect y quarantine como matriz cerrada. Opciones:
  (a) ampliar el protocolo con opcodes nuevos, lo que exige paridad del codec
  Kotlin en 4B-4, o (b) dejar el ciclo de vida sin opcodes de cliente y dirigirlo
  sólo desde el daemon. **Recomendación del autor: (a) con un corte aparte antes
  del cableado, porque (b) no encaja con un backend que necesita `Start` por job.**
  Bloquea el slice 4B-3e.
- **D2 — ¿Se permite `ListUnitsByPatterns` en la allowlist D-Bus?** Es la forma
  propuesta de enumerar sin conocer nombres de antemano. Alternativa: enumerar
  sólo desde el journal y `GetUnit` por nombre derivado, lo que no detecta
  unidades huérfanas. **Recomendación: añadirlo con exactamente dos patrones:
  `storecore-media-*.service` (worker, fijo) y `<escape(mount_root)>-*.mount`
  (mount, derivado de la clave `mount_root` ya cargada en la configuración, con el
  mismo escape de `mount_unit_name` aplicado a `mount_root/<hex>`). No se fija
  `run-storecore_media-jobs-*.mount` como constante: `mount_root` es cualquier
  ruta absoluta confiable. Cada resultado se verifica contra la identidad exacta.**
  Un patrón `storecore-media-*` solo no alcanza: no cubre los `.mount`. Bloquea 4B-3b.
- **D3 — ¿Quién aprueba los digests del runtime?** Opciones: claves nuevas en
  `config.rs` escritas por el instalador (el instalador es fuera de alcance de
  slice C y de este plan), o un archivo root-owned aparte con su propio loader.
  Bloquea 4B-3a. La especificación de 4B-3a asume la primera opción; si D3
  elige archivo aparte, 4B-3a se reescribe con su propia lista RED antes de
  implementar.
- **D4 — ¿Dónde vive `storecore-media-broker-client`?** El ADR lo pone en el
  mismo workspace, pero el plan de slice C lo dejó fuera. Este documento no lo
  incluye. Requiere decisión antes de 4B-4.
- **D5 — TTL del trabajo terminal sin ACK.** El ADR lo exige "root-configured".
  Este plan no lo implementa. Retener indefinidamente es el comportamiento seguro
  por defecto; un TTL es un GO separado.
- **D6 — ¿Cómo persiste el journal que un job ya no ocupa presupuesto?** Tras un
  cleanup post-ACK exitoso el registro sigue contando job, mount, bytes e inodes
  al reabrir, porque el journal no borra registros y `Terminal` sólo pasa a
  `Quarantined`. Opciones: (a) un estado durable nuevo, por ejemplo `Released`,
  alcanzable desde `Terminal` sólo tras ACK durable y ausencia probada, que
  `BudgetUsage::from_records` no cuenta; implica un cambio de formato de journal
  con migración explícita, sin alterar migraciones ya publicadas; (b) un registro
  durable de liberación que resta presupuesto al reconstruir. **Recomendación del
  autor: (a).** Bloquea la parte de liberación de 4B-3c y el test de reapertura
  tras ACK de 4B-3d.

## Regla única de mount y ACK (vinculante para 4B-3c y 4B-3d)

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
  y `OutputPhase::Acked` no tiene sucesor). Por eso requiere D6 antes de
  implementarse. Sin D6, el presupuesto se mantiene retenido tras un cleanup
  exitoso: fail-closed, con el coste de que el slot queda ocupado.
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
  - `Running`, `Starting` o `Terminating` + `Retained`: `terminate` verifica worker
    ausente y no toca el mount; luego `Terminal` con `Retained`.
  - `Allocated` o `InputSealed` + `Retained`: mismatch, cuarentena y admisión
    cerrada, mount conservado.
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

Orden recomendado: 4B-3a, 4B-3b, 4B-3c, 4B-3d, y 4B-3e sólo si D1 se resuelve.
La liberación de presupuesto de 4B-3c (y su prueba en 4B-3d) espera a D6; el
resto de 4B-3c no.

### 4B-3a — runtime aprobado desde configuración root-owned (sin D-Bus)

Alcance: extender el loader con claves de runtime (rutas absolutas de Java y
jar, digests SHA-256 esperados) y construir `ApprovedRuntime` a partir de esa
configuración. Un runtime ausente, con digest distinto o con dueño distinto
impide arrancar el binario. No se toca D-Bus ni systemd.

Depende de D3 (supuesto: claves nuevas en `config.rs`).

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
no termina nada en este slice: su `terminate` devuelve `Unavailable` y lo
implementa 4B-3c.

Depende de D2. Si D2 elige la alternativa (journal más `GetUnit`), la lista RED
de `ListUnitsByPatterns` no aplica y se escribe una lista nueva antes de
implementar.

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
ausencia) sólo corre con `OutputPhase::Acked`. La liberación de presupuesto
queda fuera de este slice hasta D6.

Depende de 4B-3b. La liberación de presupuesto depende de D6.

RED primero:
- terminate con worker activo no pasa a `Terminal` si `StopUnit` falla o si
  `GetUnit` sigue `Active`;
- terminate con PID o cgroup del worker residual pasa a `Quarantined` y cierra
  admisión;
- terminate sin ACK deja el mount y el presupuesto retenidos aunque el job quede
  `Terminal`, y no hace stop del mount;
- cleanup sin ACK no se ejecuta aunque el job esté `Terminal`;
- cleanup con ACK ejecuta el stop del mount y verifica su ausencia; la liberación
  de presupuesto no se prueba en este slice (D6);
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

### 4B-3d — reconciliación de arranque cableada al binario

Alcance: el binario, antes de servir, abre `BrokerStore` y llama `reconcile` una
sola vez con el adapter de producción de 4B-3b. `reconcile` ya enumera con el
adapter y llama `finish_reconciliation`; no se llama `finish_reconciliation` por
separado (una segunda llamada falla cerrada con `ReconciliationNotPending`).
Deja admisión cerrada hasta resolver mismatches. Ningún cliente se atiende antes
de terminar la reconciliación.

Depende de 4B-3b, 4B-3a y 4B-3c (el `terminate` de producción que usa
`reconcile` para jobs `Active` debe existir).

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
- la reapertura tras cleanup con ACK no restaura el presupuesto: bloqueado por D6,
  lista pendiente.

Privilegiado: los `pid1_*` de reinicio con unidades ausentes en `dbus.rs`
(`pid1_allocated_job_survives_restart_with_absent_units` y similares) pasan a
ejecutarse contra el adapter de producción en este slice. Los de unidades
activas (`pid1_running_job_with_active_units_*` y
`pid1_allocated_job_with_active_units_*`) siguen en `Pid1ExpectedActive`
hasta que 4B-3c haya implementado el `terminate` de producción; sólo después se
mueven al adapter de producción.

### 4B-3e — cableado del daemon al servicio (bloqueado por D1)

Alcance: reemplazar `ClosedDispatcher` por un `Effect` real sobre `BrokerStore`,
`OutputBroker` y `BrokerDaemon`. Sólo después de que D1 defina los opcodes de
ciclo de vida. No se implementa sin esa decisión.

RED primero: sólo se escribe después de D1. Lista pendiente.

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
- Helper `storecore-media-broker-client` (decisión D4).
- Unidad systemd de instalación y provisión del runtime aprobado (D3).
- TTL del trabajo terminal sin ACK (D5).
- Liberación persistente de presupuesto tras cleanup con ACK (D6).
- Cambio de `Ready`, de la factory o de la capability de media.

Estos puntos requieren GO explícito del usuario o un slice posterior con su propia
revisión.
