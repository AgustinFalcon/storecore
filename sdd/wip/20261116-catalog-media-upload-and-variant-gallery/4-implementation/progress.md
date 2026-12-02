# Progreso

## 2026-12-02 — TASK-006 envelope filter (multipart limits)

- Primer corte GREEN de TASK-006: `OncePerRequestFilter` anterior al
  `DispatcherServlet` sobre `POST /api/v1/user/catalog/media-drafts/{draftId}/uploads`.
  Valida Origin, envelope de sesión USER, Content-Length y reserva cuota
  global/actor (concurrencia 1) antes de `getParts()`. Chunked se corta con
  contador de stream; las partes se parsean de esos mismos bytes contados
  (Tomcat `getParts()` no relee un CoyoteInputStream ya consumido). 413 tamaño, 429 cuota con `Retry-After`, 401/403
  sesión/origen, 400 envelope. Una sola parte file y longitudes de campos/
  headers. Spool dedicado `0700` (sin read/write/execute de grupo/otros;
  symlink rechazado). Spring `multipart.location` usa el mismo directorio.
  `max-file-size` / `max-request-size` son `10MB` (Spring `DataSize.parse` en
  6.2.12 rechaza `MiB`; `10MB` enlaza 10485760).
- No hay API de drafts/uploads (TASK-007), `Ready`, factory, capability,
  instalador D3, Cloudinary ni deploy. `plan.md` y `tasks.json` no se marcan.

## 2026-12-02 — D4 helper workspace y D5 TTL unacked

- D4: `storecore-media-broker-client` vive en el mismo workspace Rust. Binario
  `src/bin/storecore-media-broker-client.rs`. Argv cerrado (ruta absoluta de
  socket). Stdin = frame v1; `SealInput` construye un FD regular y usa
  `SCM_RIGHTS`; el resto envía el frame sin descriptor. No cablea `Ready`,
  factory ni capability. Kotlin `BrokeredMediaByteNormalizer` no arranca los
  opcodes de ciclo de vida.
- D5: clave root-owned `unacked_ttl_ms` (cerrada, ≠ 0). El reconcile de arranque
  aplica `UnackedTtl::ExpireAfter`. Trabajo `Terminal` sin ACK con
  terminación/unmount probada y plazo vencido cierra admisión con `AckLost`
  durable y retiene el job/presupuesto. Un mount `Retained` no se desaloja.
  `Released` sigue exigiendo ACK.
- `plan.md` y `tasks.json` no se marcan. Fuera: TASK-006..015, instalador D3,
  Cloudinary, deploy, HTTP.
- Validación local: `cargo +1.100.0 fmt --check`, `clippy --locked --all-targets
  -D warnings`, `test --locked --all-targets` (323 lib + bins client/daemon,
  54 pid1 ignorados) y `test --locked --doc`.

## 2026-12-02 — PR #542: admisión cerrada antes del sellado live

- Tras integrar el wiring `LiveEffect` de #547, una revisión independiente
  encontró que `seal_input` podía arrancar un mount y copiar un snapshot de B
  luego de que la limpieza no verificable de A cerrara la admisión. La
  transición final rechazaba B demasiado tarde; hallazgo trazado en #550.
- `seal_input` conserva la precedencia de principal, boot, estado y revisión,
  pero comprueba `AdmissionStatus::Open` antes de derivar unidades o realizar
  efectos. La regresión `LiveEffect::seal` usa A/B y exige rechazo, cero
  llamadas systemd, ausencia del destino y registros/presupuesto intactos.
- `cargo fmt --check`, `cargo check --all-targets` y Clippy para Linux, además
  de `git diff --check`, pasaron. El test ejecutable requiere CI Linux: el
  entorno local no dispone del linker `cc`/`link.exe`.
- Verify `46791075032` del head previo pasó seis jobs. El job PID1 fue
  cancelado al límite de 40 minutos tras 50/51 tests de biblioteca exitosos;
  aún faltaban el último test y uno de integración. El timeout del mismo job
  sube a 60 minutos sin cambiar selector, assertions ni permisos. El head
  combinado con #547 necesita dos reviews exactos y Verify completo; no se
  declara cerrado ni se habilita merge por la corrida cancelada.

## 2026-12-01 — PR #533: runtime Active reaparecido se detiene tras cuarentena durable

- La revisión de `68d5ce44` encontró que `Released` + `Active` persistía
  cuarentena y latch, pero retornaba sin detener el worker. Eso incumplía la
  reconciliación de runtime activo exigida por ADR-001:204-206. Recibo:
  `sdd/reviews/20261201-pr533-released-active-stop-changes-required.md`.
- La reserva y cuarentena se persisten antes de llamar a `stop_worker`. Stop
  verificado incrementa `terminated`; residual conserva cuarentena y latch;
  no verificable propaga `TerminationUnverified` con los mismos contadores y
  evidencia retenidos. Si el efecto se interrumpe, la reapertura ya reconstruye
  el presupuesto de cuarentena y conserva el cierre durable.
- RED confirmó que no se llamaba terminate y que el adapter de crash nunca se
  alcanzaba. GREEN focalizado `released_with_active_runtime`: 2/2 PASS, con
  stop exitoso, residual, unavailable, unknown y crash/reapertura. Suite Rust
  completa: 304 PASS, 52 ignored; doctests 3 PASS; formato y Clippy estricto
  PASS, ejecutados con Rust 1.100 en Docker descartable, uid/gid 1000.
- No hay push, aprobación propia ni cierre de tareas. Siguen pendientes dos
  reviews independientes del SHA final, Verify hosted y PID 1.

## 2026-12-01 — PR #533: cleanup espera la descarga de unidades dentro del plazo

- La revisión de `600c7a0a` encontró el P2: `ProductionAdapter::cleanup` terminaba
  el settle en el primer inventario `Terminal`, aunque systemd pudiera recoger
  las unidades y producir `Absent` dentro del presupuesto restante. El daemon
  lacheaba entonces una intervención permanente prematura. Recibo:
  `sdd/reviews/20261201-pr533-cleanup-settle-changes-required.md`.
- El settle de cleanup ahora termina anticipadamente sólo en `Absent`. No
  cambian los intentos/intervalo existentes ni el comportamiento al agotarlos:
  `Terminal` sigue no verificable para emitir proof/liberar presupuesto;
  residual e inventario desconocido conservan su clasificación final.
- RED ejecutado con fake secuenciado `Retained -> Terminal -> Absent`: falló
  por `Ok(Terminal)` frente a `Ok(Absent)`. GREEN focalizado `cleanup_`: 24 PASS,
  1 PID 1 ignored. Dos tests comprueban descarga después de uno/dos sondeos
  `Terminal`, ausencia en el último intento y agotamiento conservando `Terminal`
  sin consumir el siguiente inventario. Suite Rust: 302 PASS, 52 ignored;
  tres doctests PASS; formato y Clippy estricto PASS, uid/gid 1000 en Docker
  descartable. No se requiere cambio de CI: los tests entran en all-targets.
- Candidato local, sin push ni aprobación propia. Siguen pendientes dos reviews
  independientes del SHA final, Verify hosted y PID 1; no se cierran tareas.

## 2026-12-01 — PR #533: la API de liberación exige CleanupAbsenceProof

- La revisión de arquitectura de `3ca7b779` detectó el P2 contractual:
  `JobRecord::release` y `BrokerStore::release_after_cleanup` aceptaban sólo
  identidad/revisión/tiempo, sin el valor de ausencia exigido por ADR-001 y D6.
  Recibo: `sdd/reviews/20261201-pr533-cleanup-proof-api-changes-required.md`.
- Se agrega `CleanupAbsenceProof`, opaco y sin Copy/Clone ni constructor público.
  La única construcción ocurre en `cleanup::cleanup` tras ejecutar el puerto
  `RuntimeAdapter::cleanup` y recibir `Absent`. `CleanupOutcome` conserva los
  estados no verificados y los errores existentes. Daemon y reconcile consumen
  el proof en store/estado, que comprueba job y revisión. El intento de CAS
  consume el valor también si falla; no se reutiliza.
- Se migraron todos los callers y fixtures de liberación. Los puertos falsos
  de los tests ejecutan la misma operación cleanup, sin constructor de proof
  de test. Una prueba con `ProductionAdapter` verifica que sólo la ausencia
  completa emite proof y que `Terminal` sigue no verificable para liberar.
- RED ejecutado: un doctest `compile_fail` con la API antigua de liberación
  falló porque todavía compilaba sin proof. GREEN: 300 tests Rust PASS y 52
  privilegiados ignored; tres doctests PASS para impedir liberar sin proof,
  construirlo externamente y reutilizarlo. Cobertura de identidad y revisión
  incorrectas, formato y Clippy estricto PASS. El job media-broker de Verify
  ejecuta ahora `cargo +1.100.0 test --locked --doc`, además de all-targets.
- El candidato parte del head reconciliado `3ca7b779`, que ya incluye el
  rustdoc remoto comunicado por el coordinador. No se hace push ni se aprueba
  el propio fix; faltan dos reviews del SHA final, Verify hosted y PID 1. No se
  cierra ninguna tarea ni se cambia el formato de journal en esta corrección.

## 2026-12-01 — PR #533: cleanup no verificable cierra admisión durable

- La revisión de seguridad del candidato `722b2706` detectó otro P2: ante
  `AdapterError::Unavailable` o runtime no verificable, el daemon devolvía
  `CleanupUnverified` sin cerrar admisión. El ADR-001 exige cierre global
  durable cuando no puede acreditarse el inventario. Recibo:
  `sdd/reviews/20261201-pr533-unverified-cleanup-changes-required.md`.
- Se conserva el camino especial de `Absent` (liberación durable) y de
  `Residual` (cuarentena). Cualquier otra respuesta persiste el latch
  `ReconciliationUnavailable` antes de devolver `CleanupUnverified`, sin
  cambiar el registro ni liberar su presupuesto. Si falla el latch, se
  propaga el error de journal y queda cerrada la instancia en memoria.
- RED ejecutado: el test previo esperaba erróneamente `Open`; al exigir cierre
  durable falla por `Open` frente a `Blocked(ReconciliationUnavailable)`.
  La nueva prueba de fallo de latch también falló por `CleanupUnverified`
  frente al error de escritura. GREEN focalizado `unverifiable_cleanup`: 3/3
  PASS, cubriendo `Unavailable`, `Unknown`, otros estados no verificados y
  reapertura con presupuesto retenido. Formato/Clippy estricto PASS; suite
  Rust completa como uid/gid 1000 en Docker descartable: 297 PASS, 52 ignored.
- No se hace push ni se integra el commit remoto sólo de rustdoc comunicado
  por el coordinador (`e2de761`). La reconciliación de ramas y dos revisiones
  independientes del SHA final siguen pendientes. No hay aprobación propia,
  Verify hosted, PID 1 ni cierre de tareas en este registro.

## 2026-12-01 — PR #533: Released con runtime Unknown recupera cuarentena y presupuesto

- Una segunda revisión del PR completo sobre el candidato `82b40570` detectó
  que el filtro global de observaciones `Unknown` abortaba antes de procesar
  `Released`. El latch cerraba admisión, pero el job seguía `Released` con
  presupuesto cero, contrario al contrato de 4B-3c2. Recibo del hallazgo y de
  la corrección pendiente de revisión:
  `sdd/reviews/20261201-pr533-unknown-runtime-changes-required.md`.
- El filtro permite pasar `Unknown` únicamente si corresponde a un registro
  durable `Released`. La rama existente de `Released` con runtime no ausente
  persiste intervención, mueve a `Quarantined` y recupera jobs/mounts y el pool
  de cuarentena. Un orphan o cualquier otro estado mantiene el error cerrado
  previo `UnknownObservation`, sin efectos sobre runtime.
- RED ejecutado: `released_with_unknown_runtime` falló por estado `Released`
  frente a `Quarantined`. GREEN focalizado `unknown_runtime`: 2/2 PASS, con
  seis estados no liberados cubiertos y reapertura que conserva cuarentena,
  presupuesto y rechazo de nuevas asignaciones. Formato y Clippy estricto PASS;
  suite Rust completa como uid/gid 1000 en Docker `rust:1.100.0`: 296 PASS,
  52 ignored, 0 FAIL. Todos los contenedores de prueba usan `--rm`.
- No hay push, PR nuevo, aprobación propia ni cierre de tareas. El head final
  requiere dos revisiones independientes y los gates hosted/PID 1.

## 2026-12-01 — PR #533: cierre durable ante fallo de persistencia de Released

- La revisión de `9d466ae01a284f8f4a88d47e590ef6aabb4f3ef3` detectó un P2:
  después de cleanup con ausencia probada, un fallo del fsync de directorio al
  guardar `Released` cerraba sólo la instancia del daemon. El rename podía
  quedar visible y, al reabrir, `Released` + `Absent` abría la admisión sin latch.
  Recibo: `sdd/reviews/20261201-pr533-release-durability-changes-required.md`.
- Se conserva el error original y el registro `Terminal` con su presupuesto en
  memoria; antes de devolver el error, el daemon persiste el latch de
  intervención `ReconciliationUnavailable`. La recuperación ya usaba ese latch
  y ahora tiene una regresión explícita del mismo fallo y reapertura.
- RED ejecutado: `release_commit_failure_keeps_admission_closed_after_reopen`
  falló por `Clean` frente a `AdmissionBlocked` después del reinicio. GREEN:
  los dos tests `release_commit_failure` pasan; formato y Clippy estricto pasan;
  `cargo +1.100.0 test --locked --all-targets` pasa como uid 1000 en Docker
  `rust:1.100.0`: 294 tests pasan y 52 privilegiados quedan ignorados. Un primer
  intento con uid 0 falló cuatro supuestos existentes de ownership; se repitió
  con el usuario sin privilegios que usa la suite normal, sin cambiar tests.
- El candidato queda en una rama local aislada para dos revisiones
  independientes del head final. Este registro no aprueba el propio fix ni
  acredita Verify hosted, PID 1 o merge. No cambia ningún checkbox ni cierra
  TASK-005, `003B-4B-3` o MEDIA-NORMALIZE-004.

## 2026-12-01 — 003B-4B-3: decisiones D1, D2, D3 y D6 registradas

- #515 (`37aa4740`, head `88ea9713`, Verify `46604885445`) fue el cierre
  documental de TASK-005 A/B/C. El plan de slices
  `task-005-4b3-daemon-runtime-slices.md` llegó a `master` con #516
  (`af23344d`, head `149708a6`, Verify `46635702267` 7/7), que incluye la regla
  única de mount y ACK. Ambos con dos reviews grok-4.7 `APPROVED` sin P0–P3; los
  recibos están en `sdd/reviews/20261201-sol-pr515-*.md` y
  `20261201-sol-pr516-*.md`, con los de cabezas superadas renombrados
  `-superseded`.
- El usuario decidió D1, D2, D3 y D6 con la opción (a): opcodes de ciclo de vida
  en un corte propio con paridad Kotlin en 4B-4; `ListUnitsByPatterns` limitado a
  `storecore-media-*.service` y `<escape(mount_root)>-*.mount` con revisión de
  seguridad dedicada; claves de runtime nuevas y root-owned escritas por el
  instalador; y un estado durable `Released` sólo desde `Terminal` tras ACK y
  ausencia probada, con migración que no altera las publicadas.
- Efecto en el plan: se añade 4B-3c2 (`Released`) y 4B-3e se parte en 4B-3e1
  (opcodes) y 4B-3e2 (cableado). Orden: 4B-3a, 4B-3b, 4B-3c, 4B-3c2, 4B-3d,
  4B-3e1, 4B-3e2. D4 y D5 siguen abiertas.
- Este cambio sólo documenta. No marca ningún checkbox ni cambia `plan.md` ni
  `tasks.json`; `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005 y
  MEDIA-NORMALIZE-004 siguen abiertos. No hay HTTP, secretos, deploy,
  Cloudinary, `Ready`, 4C ni TASK-006 a TASK-015.

## 2026-12-01 — TASK-005 cierre documental A/B/C

- Los tres slices del plan `task-005-slices-abc.md` están en `master`:
  plan #501 (`1651228a`), slice A #507 (`2bb81ebd`), slice B #512 (`a846da74`)
  y slice C #513 (`b3c1de44`, head `d849f017`, Verify `46599412501` 7/7, dos
  reviews grok-4.7 `APPROVED` sin P0–P3). Los recibos de #513 quedan en
  `sdd/reviews/20261201-sol-pr513-{architecture,security}.md`.
- Este cierre sólo documenta: actualiza `STATUS.md` (bloques de slices A/B/C a
  "Integrado" y un bloque maestro con los SHA de merge) y agrega esta entrada.
  No marca ningún checkbox de `plan.md` ni cambia `tasks.json`.
- Sigue abierto: `003B-4B-3` (daemon endurecido, runtime aprobado, unidades
  transitorias `.mount`/worker vía D-Bus de PID 1, budgets tmpfs y reconciliación
  de reinicio), `003B-4B-4`, `003B-4C` (harness Linux UID A/UID B real),
  `003B-4`, TASK-005, MEDIA-NORMALIZE-004 e issue #7. Ninguno tiene GO fuera
  del alcance escrito del plan; `003B-4B-3` necesita un plan de slice propio.
- No hay HTTP, secretos, deploy, Cloudinary, cableado de `Ready` ni trabajo de
  TASK-006 a TASK-015.

## 2026-12-01 — TASK-005 slice C: esqueleto de daemon

- #512 se integró en `master a846da7429798c70a1d6f20d6a324706266a7503` con head
  `d71e2abb4961e5c011aada0627a66ca3f98894d1`, Verify `46591161812` 7/7 y dos
  reviews grok-4.7 `APPROVED` sin P0–P3. Sus recibos quedan en
  `sdd/reviews/20261201-sol-pr512-{architecture,security}.md`.
- Slice C: binario `storecore-media-broker`. `DaemonConfig::load` fija el dueño
  en uid 0 y recorre cada componente con `openat`/`O_NOFOLLOW`. El archivo de
  configuración y su directorio padre, igual que los directorios de socket,
  journal y mounts, rechazan cualquier bit de grupo u otros (`st_mode & 0o077`)
  y un dueño distinto. Los ancestros (`/`, `/run`, `/tmp`) se aceptan si son de
  root o del uid esperado y no son escribibles por grupo u otros, salvo el bit
  sticky. Una configuración que nombra el uid del worker como backend, o un uid
  o gid 0, se rechaza. El socket se crea bajo umask `0177` (restaurada al
  salir, para no recortar un `0444` posterior), se fuerza a `0600` y se vuelve
  a medir con `statat` sin seguir symlinks antes de `listen`. El reemplazo de
  la ruta entre el bind y esa medición se ve por el inodo del directorio: en
  Linux `fstat` del descriptor del socket es el inodo sockfs, no la entrada.
  `SO_PEERCRED` corre antes de leer el frame; uid worker, uid desconocido o gid
  distinto reciben `PeerDenied` y no consumen el pedido. Un opcode o framing
  desconocido, un `Claim`/`Ack` con descriptor o un `Seal` sin descriptor no
  llaman al efecto. El binario usa `ClosedDispatcher`, que responde `Rejected`
  sin journal, mounts ni systemd. `reconcile_lost_ack` no se despacha.
- RED primero: el commit de pruebas (loader, bind y despacho aún sin decisión)
  dejó las 25 pruebas nuevas en rojo. El siguiente implementa y deja
  `cargo +1.100.0 fmt --check`, `clippy --all-targets -D warnings` y
  `test --all-targets` en verde (187 pruebas lib, 46 ignoradas de PID 1 sin
  cambios).
- Fuera: helper `storecore-media-broker-client`, unit systemd de instalación,
  adaptador runtime de producción y `Ready`. El job `media-broker` sigue sin
  privilegios: `load` con uid 0 rechaza el árbol del runner, y las pruebas de
  modo, symlink e identidad usan el mismo checker con el uid del fixture. No
  hay HTTP, secretos, deploy ni Cloudinary. Ninguna casilla de `plan.md` /
  `tasks.json` se marca.

## 2026-12-01 — TASK-005 slice B: ClaimOutput/AckOutput (Rust)

- #507 se integró en `master 2bb81ebd55476582b68c334e62a0dfa8011fcbd5` con head
  `33100e836591facda31a271d6eec89564a615d1f`, Verify `46562030745` 7/7 y dos
  reviews grok-4.7-medium-fast `APPROVED` sin P0–P3. Sus recibos quedan en
  `sdd/reviews/20261201-sol-pr507-{architecture,security}.md`.
- Slice B: `state.rs` define `OutputPhase` y `JobRecord::advance_output_phase`
  (sólo `Terminal`, sucesor exacto, revisión +1, principal y boot-id
  conservados); `journal.rs` escribe records `VERSION=2` con la fase en el byte 7
  (v1 carga como `None`, fase desconocida o bytes 92..96 no nulos son
  `InvalidReservedBytes`, una fase sobre un job no `Terminal`/`Quarantined` es
  `InvalidState`), el gate sigue en `GATE_VERSION=1` y suma `AckLost` (valor 4);
  `store.rs` expone el CAS `advance_output_phase` (error interno de estado
  latchea `InvalidTransition`) y `AdmissionBlock::AckLost`; `output.rs` agrega
  `OutputBroker` con `claim`, `ack` y `reconcile_lost_ack`, el puerto
  `CopyStore`/`StoredCopy` y `ArtifactProof` (owner 0 según contrato del puerto,
  modo `0444` medido con `fstat`, tamaño y digest medidos sobre el descriptor
  destino). `output.bin` se mide contra tamaño y digest del request; `result.bin`
  sólo con chequeos de archivo (regular, nlink 1, dueño del worker, sin
  escritura de grupo/otros ni setuid/setgid/sticky). Un reemplazo de la entrada
  tras el `fstat` o tras el digest no cambia los bytes copiados (el descriptor ya
  verificado); un cambio in situ de la fuente o una copia corta/divergente es
  `SourceChanged`/`CopyMismatch` y pone el job en cuarentena con latch durable.
  Si persistir `Claimed` falla no hay prueba, admisión queda en `JournalFailure`
  y la copia se retiene.
- RED primero: el commit de pruebas (comportamiento stub) dejó 31 de 160 pruebas
  lib en rojo; el siguiente implementa y deja `cargo +1.100.0 fmt --check`,
  `clippy --all-targets -D warnings` y `test --all-targets` en verde (162
  pruebas lib, 46 ignoradas de PID 1 sin cambios).
- Ronda 1 de reviews sobre `d032485b` (Verify `46586240599` 7/7): arquitectura
  `APPROVED` sin P0–P3; seguridad `CHANGES_REQUIRED` con un P3: el puerto
  `CopyStore::create(JobId)` no imponía en producción `O_CREAT|O_EXCL|O_NOFOLLOW`
  ni el `fsync` del directorio. Ambos recibos se preservan como
  `...-d032485b-superseded.md`. Corrección: `CopyStore` expone sólo el
  descriptor del directorio de copias (`directory()`), el handler crea
  `<job hex>.out` con `openat` (`CREATE|EXCL|NOFOLLOW`, `0444`), exige por
  `fstat` archivo regular, `nlink 1`, modo `0444` y tamaño 0 antes de escribir,
  y hace `fsync` del directorio antes de persistir `Claimed`; pruebas nuevas para
  symlink en el nombre de la copia, directorio de copias ausente y la
  verificación de copia fresca.
- Residual declarado: el fake no hace `fchown`; el `fstat` real de owner root
  sobre la copia se verifica en 4B-4/4C. No hay cableado a daemon/socket.
  Ninguna casilla de `plan.md`/`tasks.json` se marca.

## 2026-11-30 — TASK-005 slice A: attestation efectiva (Rust puro)

- #501 se integró en `master 1651228ade2f02b4290e2f411ef0f61f9516e3b6` con head
  `83c5a1a9f10f45af51162940480b8f5e5a0783c1`, Verify `46556357337` 7/7 y dos
  reviews grok-4.7-medium-fast `APPROVED` sin P0–P3 (quinta ronda). Los recibos
  aprobatorios quedan en `sdd/reviews/20261130-sol-pr501-{architecture,security}.md`.
  Las rondas sobre `4e04806a`, `2eb7c5f2` y `883c35a6` se preservan sin editar
  como `...-<sha>-superseded.md`, junto a la de `a9aaae36` ya versionada. Las
  aprobaciones de seguridad sobre `2eb7c5f2` y `883c35a6` no contaron porque la
  review de arquitectura del mismo head pidió cambios.
- Slice A: `backend/media-broker/src/attestation.rs`. `EffectiveAttestation::evaluate`
  recibe las propiedades D-Bus de la unidad (`PropertyReading::{Value, Unknown,
  Unreadable}`), la raíz cgroup inyectable, la lectura del runtime
  (`Result<RuntimeReading, RuntimeError>`) y el `ApprovedWorker` (unidad
  derivada, UID/GID, digests de Java y jar). Sólo devuelve `Attested` si cada
  propiedad aparece una vez con el valor derivado exacto (las constantes de
  `dbus.rs` pasaron a `pub(crate)` sin cambiar su valor), si `ControlGroup` es
  absoluto, de componentes simples y termina en la unidad aprobada, si la raíz,
  cada componente y cada archivo cgroup se abren con `NOFOLLOW` y son regulares,
  de una sola línea y estrictamente decimales, y si los digests coinciden.
  Cualquier ausencia, duplicado, `Unknown`, valor distinto o más laxo, parseo
  ambiguo o archivo ilegible es `Unavailable`. `Unknown` sólo sale de
  `from_wire`. CPU y familias de sockets reutilizan
  `ReadyAttestation::from_effective` sin modificar `ready.rs`.
- RED primero: el commit de pruebas (stub que devuelve `Unknown`) dejó 23 de
  25 pruebas del módulo en rojo; las dos verdes son el traductor `from_wire` y
  la prueba de que `ATTESTED` no es un literal de `ReadyAttestation`. El commit
  siguiente implementa la matriz y deja `cargo +1.100.0 fmt --check`,
  `clippy --all-targets -D warnings` y `test --all-targets` en verde (122
  pruebas lib, 46 ignoradas de PID 1 sin cambios).
- Fuera: cableado a `Ready`, factory, capability, adaptador runtime de
  producción, lectura D-Bus real de propiedades, HTTP, secretos y deploy. El
  job `media-broker-pid1` no cambia. Ninguna casilla de `plan.md`/`tasks.json`
  se marca.

## 2026-11-30 — plan TASK-005 slices A/B/C y recibos de #499

- Merge #499 `cd03d5df4ab297329233eb55d35610dacc1a0290` sobre head
  `653c69d8ccdf85b96cdd1c4d965a4f7036ebee40` (Verify `46526675944` 7/7). Las
  dos reviews de `15afa581` pidieron cambios (P3: atribución de commits en
  STATUS/progress); se corrigió en `653c69d8` y ambas re-reviews aprobaron sin
  P0–P3. Este corte reemplaza los recibos `CHANGES_REQUIRED` de `15afa581`
  por los aprobatorios de `653c69d8` en
  `sdd/reviews/20261130-sol-pr499-{architecture,security}.md` y conserva los
  anteriores como `...-15afa581-superseded.md`; no cuentan como aprobación.
- Se agrega `3-tasks/task-005-slices-abc.md` con el plan de los slices A
  (attestation efectiva Rust pura), B (`ClaimOutput`/`AckOutput`) y C
  (esqueleto de daemon), derivado de una auditoría de sólo lectura que
  encontró que el broker Rust no tiene `main`, bind de socket ni manejo de
  claim/ACK y que la attestation de producción sólo evalúa cuota CPU y
  familias de direcciones. Sólo documentación: ninguna casilla cambia y
  `Ready`, la factory y HTTP siguen cerrados.
- Las dos primeras reviews del plan (head `a9aaae36`, Verify `46532814565`
  7/7) pidieron cambios: el slice B exigía dueño root al `output.bin` que
  escribe el worker, no definía el estado tras claim/ACK ni la razón de
  admisión para ACK perdido, y no ataba verificación y lectura a un único
  descriptor ni exigía boot-id; el slice A omitía familia de sockets y
  namespaces. Se corrigió el plan (head `4e04806a`, Verify `46538919309`
  7/7). Esa revisión se llevó por error al árbol los recibos
  `CHANGES_REQUIRED` de `a9aaae36`; quedan preservados como
  `sdd/reviews/20261130-sol-pr501-{architecture,security}-a9aaae36-superseded.md`
  y no cuentan como aprobación.
- Las re-reviews de `4e04806a` volvieron a pedir cambios: la fase de
  claim/ACK no tenía codificación durable posible sin una variante nueva de
  `JobState`, `AckLost` no era una razón durable del gate, el modo del
  archivo del worker y el caso de reemplazo de ruta eran ambiguos, la copia
  root `0444` no estaba atada a los descriptores origen/destino, el claim no
  era de un solo uso y el slice C aceptaba configuración con permisos de
  grupo. El plan se reescribió (head `2eb7c5f2`, Verify `46544947839` 7/7).
- La tercera pasada sobre `2eb7c5f2`: seguridad `APPROVED` sin P0–P3;
  arquitectura `CHANGES_REQUIRED` con tres P3 (el rechazo de fase debía ser un
  `OutputRejected` sin efecto sobre admisión y no `InvalidTransition`, el gate
  `admission.blocked` conserva su versión 1 y el tamaño/digest de la request
  sólo aplican a `output.bin`). Se corrigió en el head siguiente y se re-gatea
  con las dos reviews, porque una aprobación sobre un head anterior no cuenta.
- Cuarta pasada sobre `883c35a6` (Verify `46550743633` 7/7): seguridad
  `APPROVED`; arquitectura `CHANGES_REQUIRED` con un P3: el test sin
  privilegios del slice B no puede producir un archivo con dueño root, de modo
  que la prueba y su re-medición con `fstat` se contradecían. El plan ahora
  separa el contrato del fake (owner 0/modo `0444`) de la verificación real del
  owner con `fstat`, que queda para 4B-4/4C. Se re-gatea el nuevo head con
  ambas reviews.

## 2026-11-30 — persist reviews PR #490, MEDIA-NORMALIZE-004 sigue abierto

- Merge #490 `9d8c8fb2da1a4aedd252fe4f9c0c32f5500b93d6` sobre candidato
  `416e7b2a57cc8d310901017defbc01d4015ed11c` (base
  `3a808637983ee21df30c3d727bcc2a7c7e81a67e`). Verify exact-head
  `46512910436` terminó 7/7, incluido `media-broker-pid1`. Dos reviews
  independientes grok-4.7-medium-fast (sustituto autorizado de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261130-sol-pr490-architecture.md` y
  `sdd/reviews/20261130-sol-pr490-security.md`.
- Las reviews del head anterior `0c33f939` (Verify `46499165849` 7/7) pidieron
  cambios: un P2/P3 por el caso de padding WebP impar que nunca emitía un pad
  no nulo y un P3 por llamar exhaustivo a un barrido de truncado muestreado.
  El fixture de padding impar se corrigió en `872f3a78`, la redacción del
  barrido de truncado en `416e7b2a` y `e0a869b9` sólo restituyó el conteo de
  78. La review de arquitectura de ese
  head quedó preservada en
  `sdd/reviews/20261130-sol-pr490-architecture-0c33f939-superseded.md`
  (`CHANGES_REQUIRED`, superada); la de seguridad no se persistió y sus
  hallazgos están resumidos aquí. Ninguna cuenta como aprobación.
- Sólo pruebas. No se marca `MEDIA-NORMALIZE-004`: falta la evidencia Linux
  real de `003B-4C`. Siguen abiertos `003B-4B-3`, `003B-4B-4`, `003B-4C`,
  `003B-4`, TASK-005 e issue #7. No hay HTTP de media.

## 2026-11-30 — MEDIA-NORMALIZE-004 corpus adversarial en validación

- `MediaAdversarialCorpusTest` (`backend/media-worker`, 78 pruebas) fija el
  motivo cerrado de rechazo exacto para PNG, JPEG y WebP hostiles: CRC y
  framing rotos, IHDR/SOF imposibles, APNG/ANIM/ANMF/MPF, bombas de
  dimensiones (`INVALID_DIMENSIONS`, `PIXEL_LIMIT_EXCEEDED`), de metadata y
  de segmentos, padding WebP no nulo, polyglots PNG/JPEG/WebP+ZIP/HTML
  (`TRAILING_DATA`) y formatos ajenos (GIF, BMP, TIFF, SVG, HTML, PDF, ZIP,
  ELF).
- También prueba que metadata activa (`<script>`) no sobrevive a la
  normalización, que un muestreo de prefijos propios de un contenedor legal
  (paso 211 más los últimos 64 largos) se rechaza, que 360 mutaciones de
  byte con semilla fija nunca salen del
  espacio de resultados cerrado ni producen una salida que no vuelva a pasar
  el preflight estricto, y que el digest/tamaño del request se verifica antes
  de parsear.
- Validación local: `mvn -B verify` en `backend/media-worker` terminó con 114
  tests y el IT empaquetado en verde. Es un corte de sólo pruebas: sin cambios
  en engine, preflight, broker, factory ni HTTP.
- No se marca `MEDIA-NORMALIZE-004`: faltan CI exact-head, dos reviews
  independientes y la evidencia Linux real de `003B-4C`. Siguen abiertos
  `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005 e issue #7.

## 2026-11-30 — persist reviews PR #470, 003B-4C sigue abierto

- Merge #470 `67c66c7fb800906dea09e7ad6df2fcd76508e325` sobre candidato
  `704c1f6baf931abd0c01fbb4ffd7063251d20790` (base
  `943164bbb12424cee41f79d8054d671e5804abf7`). Verify exact-head
  `46454504531` terminó 7/7, incluido `media-broker-pid1`. Dos reviews
  independientes grok-4.7-medium-fast (sustituto autorizado de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261130-sol-pr470-architecture.md` y
  `sdd/reviews/20261130-sol-pr470-security.md`.
- El broker atesta `ReadyAttestation::Ready` desde cuota 100% y deny-list
  inet; la factory sigue `Unavailable`. No se marca `003B-4C`. Siguen
  abiertos `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005 e
  issue #7. No hay HTTP de media.

## 2026-11-28 — arranque 4C ReadyAttestation::Ready

- `ReadyAttestation` agrega el caso `Ready`. `from_wire("READY")` es
  `Ready`. `from_effective` lo produce cuando `CPUQuotaPerSecUSec` es
  100% y `RestrictAddressFamilies` niega `AF_INET`/`AF_INET6`.
- El harness PID 1 JobId `[0x3c;16]` evalúa esas lecturas vivas. Ausencia,
  valor más laxo o un token que no es un nombre `AF_*` cerrado sigue
  `Unavailable`.
- No se marca `003B-4C`. La factory sigue `Unavailable`. Falta HTTP de
  media.

## 2026-11-28 — cierre de TASK-003, persist reviews PR #465

- Merge #465 `1ab48f7b62005e6537b1b7d41b74afad16600600` sobre candidato
  `8722496a58a797e564b402fdcd3708a5c9de7edb`. Verify exact-head
  `46185908581` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261128-sol-pr465-architecture.md` y
  `sdd/reviews/20261128-sol-pr465-security.md`.
- TASK-003 pasa a `done`. El scheduler productivo y la revalidación del
  kill switch quedan en TASK-007. Sin HTTP, proveedor live ni cambios en
  `003B-4C`/`media-broker`.

## 2026-11-28 — TASK-003 recuperación técnica y corpus crash-replay en validación

- Auditoría del residual sobre `master@2f407724`: V27–V30, registro/replay,
  leases/fencing, CAS, locks attach/delete/GC, expiración y alta atómica ya
  estaban integrados (#299–#304). Faltaba un worker técnico que retome un
  claimant muerto entre `put` y Tx-B, el corpus PostgreSQL de puntos de crash
  y la matriz explícita de scope cruzado.
- `MediaUploadRecoveryWorker` + `claimStaleUpload`: lease vencida, asset
  `AWAITING_BYTES` y draft `OPEN` vigente; draft `SKIP LOCKED` → asset →
  upload; fence +1. `head` probado confirma Tx-B; ausente vuelve a
  `AWAITING_BYTES`; mismatch/no probado falla cerrado; indisponible conserva la
  lease. Sin migración nueva; V27–V30 inmutables.
- Evidencia local con Docker/PostgreSQL 16: recuperación/crash-replay `10/10`
  y matriz de scope `4/4` bajo `SET ROLE storecore_runtime`. CI exact-head y
  dos reviews siguen pendientes. Sin HTTP, scheduler productivo, proveedor live
  ni cambios en `003B-4C`/`media-broker`.

## 2026-11-28 — rescate de reviews PR #440, #442 y #446, 003B-4C sigue abierto

- Se rescatan a `master` las reviews Sol de 2026-11-27 que sólo vivían en
  los PRs de persistencia obsoletos y conflictivos #441, #445 y #447:
  `sdd/reviews/20261127-sol-pr440-{architecture,security}.md`,
  `sdd/reviews/20261127-sol-pr442-{architecture,security}.md` y
  `sdd/reviews/20261127-sol-pr446-{architecture,security}.md`. Los seis
  archivos son copia literal, todos `VERDICT: APPROVED`.
- Es una nota archivística: no altera el progreso de `master` ni cierra
  `003B-4C`. Siguen abiertos `003B-4B-3`, `003B-4B-4`, `003B-4C`,
  `003B-4`, TASK-005 e issue #7. No hay `Ready` ni HTTP de media.

## 2026-11-28 — arranque 4C tipos D-Bus CPUQuota y RestrictAddressFamilies

- `StartTransientUnit` deriva `CPUQuotaPerSecUSec=1000000` (`t`, 100%) y
  `RestrictAddressFamilies=(false, ["AF_INET", "AF_INET6"])` (`(bas)`),
  con `PrivateNetwork=true`. No usa el string `CPUQuota` ni `as`.
- El harness PID 1 debe atestar esas propiedades efectivas. `SELF_TEST`
  y `NORMALIZE` existentes siguen corriendo en la misma unidad. El corte
  no emite `Ready`.
- No se marca `003B-4C`. Falta `Ready` y HTTP de media.

## 2026-11-28 — persist reviews PR #464, 003B-4C sigue abierto

- Merge #464 `454da38236286cae7a99355d6625721aabad769b` sobre candidato
  `d1e125015bf34d7a32cb738919aa91ccb2607480`. Verify exact-head
  `46124265198` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261128-sol-pr464-architecture.md` y
  `sdd/reviews/20261128-sol-pr464-security.md`.
- PID 1 aplica `CPUQuotaPerSecUSec=1000000` (`t`) y
  `RestrictAddressFamilies` deny-list (`(bas)`). `ReadyAttestation`
  queda `Unavailable`. `READY` en el wire es `Unknown`. No se marca
  `003B-4C`. Faltan `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C Ready sigue Unavailable

- El harness PID 1 arranca `.mount` y worker, lee `CPUQuotaPerSecUSec` y
  `RestrictAddressFamilies` efectivos y evalúa `ReadyAttestation`. El
  resultado es `Unavailable`. `READY` en el wire es `Unknown`.
- No se marca `003B-4C`. Falta `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #462, 003B-4C sigue abierto

- Merge #462 `c85e4954839dbc7f9200df3253fcc91e06bfd49a` sobre candidato
  `afaf15dc24c4c1532fb69c9e91ed2f12c6fb4eeb`. Verify exact-head
  `46094600247` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr462-architecture.md` y
  `sdd/reviews/20261127-sol-pr462-security.md`.
- PID 1 evalúa `CPUQuotaPerSecUSec` y `RestrictAddressFamilies`;
  `ReadyAttestation` queda `Unavailable`. `READY` en el wire es `Unknown`.
  No se marca `003B-4C`. Faltan `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C CPUQuota ausente

- PID 1 no aplica `CPUQuota` al worker derivado. El harness arranca
  `.mount` y worker, lee `CPUQuotaPerSecUSec` no acotado y detiene
  ambas unidades. `LimitCPU` sigue siendo el techo interno.
- No se marca `003B-4C`. Faltan `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #460, 003B-4C sigue abierto

- Merge #460 `dd184665922981bfbad8080621e084cbf372d386` sobre candidato
  `cb34813ce124e2f88dcd88ec66e75a0892b07fb3`. Verify exact-head
  `46084963002` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr460-architecture.md` y
  `sdd/reviews/20261127-sol-pr460-security.md`.
- PID 1 no aplica `CPUQuota` (`CPUQuotaPerSecUSec` vacío, `~`,
  `infinity` o `n/a`). `LimitCPU` sigue siendo el techo interno. No se
  marca `003B-4C`. Faltan `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #458, 003B-4C sigue abierto

- Merge #458 `9ba69f7886b359b74cb28b940e6c3041ea81a711` sobre candidato
  `5c03b5f7027c9d1ea68c2df4cc6d86a619167dda`. Verify exact-head
  `46078357930` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr458-architecture.md` y
  `sdd/reviews/20261127-sol-pr458-security.md`.
- PID 1 no aplica `RestrictAddressFamilies` (vacío o `~`). No se marca
  `003B-4C`. Faltan `CPUQuota`, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C RestrictAddressFamilies ausente

- PID 1 no aplica `RestrictAddressFamilies` al worker derivado. El
  harness arranca `.mount` y worker, lee la propiedad efectiva vacía y
  detiene ambas unidades.
- No se marca `003B-4C`. Faltan `CPUQuota`, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C inventario Active inesperado

- Tras `Allocated` con `.mount` y worker Active, reabrir el journal deja
  `RecoveryPending`. `reconcile` termina las unidades, cuarentena el job
  y mantiene la admisión cerrada.
- No se marca `003B-4C`. Faltan familia de sockets, `Ready` y HTTP de
  media.

## 2026-11-27 — persist reviews PR #455, 003B-4C sigue abierto

- Merge #455 `bf41bf887e7a6b724bd6a88abd613821d4c32c75` sobre candidato
  `58730de859f8418151e93fdbbcb2e66d047de36a`. Verify exact-head
  `46071306234` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr455-architecture.md` y
  `sdd/reviews/20261127-sol-pr455-security.md`.
- Tras `Allocated` con unidades Active, reabrir el journal deja
  `RecoveryPending`; `reconcile` termina, cuarentena el job y mantiene
  la admisión cerrada. No se marca `003B-4C`. Faltan familia de sockets,
  `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #451, 003B-4C sigue abierto

- Merge #451 `f147256f8b66276b075c04a36e4ee84bf7490fc4` sobre candidato
  `207f7493eb5f1df79580d69b5216f8ca9bb72572`. Verify exact-head
  `46063548747` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr451-architecture.md` y
  `sdd/reviews/20261127-sol-pr451-security.md`.
- Tras `Running` con unidades Active, reabrir el journal deja
  `RecoveryPending`; `reconcile` termina, deja el job en `Terminal` y
  reabre la admisión. No se marca `003B-4C`. Faltan inventario Active
  inesperado, familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C inventario Active esperado

- Tras `Running` con `.mount` y worker Active, reabrir el journal deja
  `RecoveryPending`. `reconcile` termina las unidades, deja el job en
  `Terminal` y reabre la admisión.
- No se marca `003B-4C`. Faltan inventario Active inesperado, familia de
  sockets, `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #448, 003B-4C sigue abierto

- Merge #448 `69a8d53da972c5485eed44aa1c74e0c8f0a5e6b2` sobre candidato
  `db8182e134ccf4b9accba0f25021c22bc4e45925`. Verify exact-head
  `46054038347` terminó 7/7. Dos reviews independientes
  grok-4.7-medium-fast (sustituto autorizado tras cuota de
  gpt-5.6-sol-medium) aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr448-architecture.md` y
  `sdd/reviews/20261127-sol-pr448-security.md`.
- Tras `Quarantined`, reabrir el journal deja `RecoveryPending`; PID 1 no
  carga unidades; `reconcile` mantiene el job cuarentenado y la admisión
  cerrada. No se marca `003B-4C`. Faltan inventario Active esperado,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras Quarantined

- Tras `Quarantined`, reabrir el journal deja `RecoveryPending` y PID 1
  no carga `.mount` ni worker. `reconcile` con inventario ausente
  mantiene el job cuarentenado y la admisión cerrada.
- No se marca `003B-4C`. Faltan inventario Active esperado, familia de
  sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras Terminal

- Tras `Terminal`, reabrir el journal deja `RecoveryPending` y PID 1 no
  carga `.mount` ni worker. `reconcile` con inventario ausente deja el
  job en `Terminal` y reabre la admisión.
- No se marca `003B-4C`. Faltan reinicios de `Quarantined` y el resto,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras Terminating

- Tras `Terminating`, reabrir el journal deja `RecoveryPending` y PID 1
  no carga `.mount` ni worker. `reconcile` con inventario ausente
  cuarentena el job y mantiene la admisión cerrada.
- No se marca `003B-4C`. Faltan reinicios de `Terminal` y el resto,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras Running

- Tras `Running`, reabrir el journal deja `RecoveryPending` y PID 1 no
  carga `.mount` ni worker. `reconcile` con inventario ausente cuarentena
  el job y mantiene la admisión cerrada.
- No se marca `003B-4C`. Faltan reinicios de `Terminating` y el resto,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #438, 003B-4C sigue abierto

- Merge #438 `02ef551c652c842673826a2fd400330e791cef44` sobre candidato
  `966f98625cf4ea1996daf46a372a303b3ac78fb8`. Verify exact-head
  `45944646863` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr438-architecture.md` y
  `sdd/reviews/20261127-sol-pr438-security.md`.
- Tras `Starting`, reabrir el journal deja `RecoveryPending`; PID 1 no
  carga unidades; `reconcile` cuarentena y mantiene la admisión
  cerrada. No se marca `003B-4C`. Faltan reinicios de `Running` y el
  resto, familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras Starting

- Tras `Starting`, reabrir el journal deja `RecoveryPending` y PID 1 no
  carga `.mount` ni worker. `reconcile` con inventario ausente cuarentena
  el job y mantiene la admisión cerrada.
- No se marca `003B-4C`. Faltan reinicios de `Running` y el resto,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — persist reviews PR #436, 003B-4C sigue abierto

- Merge #436 `9f39872daed57e838d97ed316ed97f383e0d6816` sobre candidato
  `4038b5cd33bad11a60be587395b9c1732c28c971`. Verify exact-head
  `45936651108` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261127-sol-pr436-architecture.md` y
  `sdd/reviews/20261127-sol-pr436-security.md`.
- Tras `InputSealed`, reabrir el journal deja `RecoveryPending`; PID 1 no
  carga unidades. No se marca `003B-4C`. Faltan reinicios de `Starting`
  y el resto, familia de sockets, `Ready` y HTTP de media.

## 2026-11-27 — arranque 4C reinicio tras InputSealed

- Tras `InputSealed`, reabrir el journal deja `RecoveryPending` y PID 1
  no carga `.mount` ni worker. `reconcile` con inventario ausente reabre
  admisión y conserva el job sellado.
- No se marca `003B-4C`. Faltan reinicios de `Starting` y el resto,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-26 — persist reviews PR #433, 003B-4C sigue abierto

- Merge #433 `514b18337854b198686f3af91b8fc1c7ca1107d2` sobre candidato
  `f54c78857a6c1dd8b2a39191872338bd5b383a26`. Verify exact-head
  `45923481080` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261126-sol-pr433-architecture.md` y
  `sdd/reviews/20261126-sol-pr433-security.md`.
- Tras `Allocated`, reabrir el journal deja `RecoveryPending`; PID 1 no
  carga unidades. No se marca `003B-4C`. Faltan reinicios del resto de
  transiciones, familia de sockets, `Ready` y HTTP de media.

## 2026-11-26 — arranque 4C reinicio tras Allocated

- Tras `Allocated`, reabrir el journal deja `RecoveryPending` y PID 1 no
  carga `.mount` ni worker. `reconcile` con inventario ausente reabre
  admisión y conserva el job.
- No se marca `003B-4C`. Faltan reinicios del resto de transiciones,
  familia de sockets, `Ready` y HTTP de media.

## 2026-11-26 — persist reviews PR #430, 003B-4C sigue abierto

- Merge #430 `6e73d5afaf900a2daa3c0f0dfad91e33e2fc8135` sobre candidato
  `695dee9ddbccbe5743646820160ed174063cd7d3`. Verify exact-head
  `45916980019` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261126-sol-pr430-architecture.md` y
  `sdd/reviews/20261126-sol-pr430-security.md`.
- El snapshot del tmpfs no cambia si un mmap `MAP_SHARED` del origen se
  muta. No se marca `003B-4C`. No hay familia de sockets, reinicio,
  `Ready` ni HTTP de media.

## 2026-11-26 — arranque 4C mmap del origen tras el seal

- El harness mantiene un `mmap` `MAP_SHARED` del origen abierto y prueba
  escritura, crecimiento y truncado sin alterar el snapshot del tmpfs.
- El `unsafe` vive sólo en tests de integración: `src/lib.rs` sigue con
  `#![forbid(unsafe_code)]`.
- No se marca `003B-4C`. No hay familia de sockets, reinicio, `Ready` ni
  HTTP de media.

## 2026-11-26 — persist reviews PR #428, 003B-4C sigue abierto

- Merge #428 `a2cf84bdea16f3620148e0edebe5c670329fe270` sobre candidato
  `b800c659b315d76317374fb77fcf62dcf9bdd560`. Verify exact-head
  `45909048066` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261126-sol-pr428-architecture.md` y
  `sdd/reviews/20261126-sol-pr428-security.md`.
- El snapshot del tmpfs no cambia si el FD del origen se muta. No se
  marca `003B-4C`. No hay mmap, familia de sockets, `Ready` ni HTTP de
  media.

## 2026-11-26 — arranque 4C FD del origen tras el seal

- `copy_snapshot` publica un inode nuevo. El harness PID 1 mantiene el
  FD del origen abierto y prueba overwrite, crecimiento y truncado
  sin alterar el snapshot del tmpfs.
- No se marca `003B-4C`. No hay mmap, familia de sockets, `Ready` ni
  HTTP de media.

## 2026-11-26 — persist reviews PR #424, 003B-4C sigue abierto

- Merge #424 `abfc24c1a623707e62014279eaa6f953b857c519` sobre candidato
  `c75a7e1c959ec27459ba5d22023ae90db92df90a`. Verify exact-head
  `45898587594` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261126-sol-pr424-architecture.md` y
  `sdd/reviews/20261126-sol-pr424-security.md`.
- Un job `Terminal` sin `AckOutput` conserva la reserva; PID 1 deja
  el primer `.mount` Active. No se marca `003B-4C`. No hay FD/mmap,
  familia de sockets, `Ready` ni HTTP de media.

## 2026-11-26 — arranque 4C terminales sin ACK

- Un job `Terminal` sin `AckOutput` conserva jobs/bytes/mounts. El
  segundo allocate falla `JobLimit`. PID 1 deja el primer `.mount`
  Active y no carga el segundo.
- No se marca `003B-4C`. No hay FD/mmap, familia de sockets, `Ready`
  ni HTTP de media.

## 2026-11-26 — persist reviews PR #420, 003B-4C sigue abierto

- Merge #420 `9d2093289059784a38fdab9e9853fb56ff7c9a52` sobre candidato
  `f63631a062d4c4d986cdd3445a6811d06637f663`. Verify exact-head
  `45887600304` terminó 7/7. Dos reviews independientes
  gpt-5.6-sol-medium aprobaron sin P0–P3:
  `sdd/reviews/20261126-sol-pr420-architecture.md` y
  `sdd/reviews/20261126-sol-pr420-security.md`.
- El harness admite el primer job, rechaza el segundo con `JobLimit` y
  PID 1 no carga el segundo `.mount`. No se marca `003B-4C`. No hay
  `CPUQuota`, familia de sockets, terminales sin ACK, `Ready` ni HTTP
  de media.

## 2026-11-26 — arranque 4C cuota global de jobs

- `BrokerStore.allocate` con `jobs=1` admite el primero y rechaza el
  segundo con `BudgetError::JobLimit`. El harness PID 1 monta el
  primer job y atesta que el segundo `.mount` no está cargado.
- No se marca `003B-4C`. No hay terminales sin ACK, familia de
  sockets, `Ready` ni HTTP de media.

## 2026-11-26 — persist reviews PR #416, 003B-4C sigue abierto

- Merge #416 `36b08b83d1f80e7642a9fcdfe134a5a16794b9df` sobre candidato
  `037fadb1429a4b39bff79c95cdbba1fe2cbe1e9a`. Verify exact-head
  `45866580240` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261126-sol-pr416-architecture.md`
  y `sdd/reviews/20261126-sol-pr416-security.md`.
- El harness deriva `LimitSTACK` (`RLIMIT_STACK`, 8 MiB) y PID 1 lo
  lee. No se marca `003B-4C`. No hay `CPUQuota`, familia de sockets,
  cuota global, `Ready` ni HTTP de media.

## 2026-11-26 — arranque 4C RLIMIT STACK del worker

- El harness deriva `LimitSTACK` (`RLIMIT_STACK`, 8 MiB) y PID 1 lo
  lee. No es `LimitAS`.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-26 — persist reviews PR #413, 003B-4C sigue abierto

- Merge #413 `cca4c899936a59d602baae49ab7ec34d735778b9` sobre candidato
  `af49a66c6a2237f0dda7a7f5983a9d36f1de185a`. Verify exact-head
  `45839402157` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261126-sol-pr413-architecture.md`
  y `sdd/reviews/20261126-sol-pr413-security.md`.
- El harness deriva `LimitDATA` (`RLIMIT_DATA`, 32× heap) y PID 1 lo
  lee. No se marca `003B-4C`. No hay `CPUQuota`, familia de sockets,
  cuota global, `Ready` ni HTTP de media.

## 2026-11-26 — arranque 4C RLIMIT DATA del worker

- El harness deriva `LimitDATA` (`RLIMIT_DATA`, mismo techo 32× heap
  que `LimitAS`) y PID 1 lo lee. No es `LimitAS` ni `MemoryMax`.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-26 — persist reviews PR #411, 003B-4C sigue abierto

- Merge #411 `3aaced7ce133401286697a4c2a664646df1079fa` sobre candidato
  `ca23f75174ed3a71ab1b4efabe1a52dfdd76449a`. Verify exact-head
  `45743360147` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261126-sol-pr411-architecture.md`
  y `sdd/reviews/20261126-sol-pr411-security.md`.
- El harness deriva `LimitAS` a 32× el heap (`RLIMIT_AS`) y PID 1 lo
  lee. No se marca `003B-4C`. No hay `CPUQuota`, familia de sockets,
  cuota global, `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RLIMIT AS del worker

- El harness deriva `LimitAS` (`RLIMIT_AS`, 32× heap `IMAGE_IO_V1`) y
  PID 1 lo lee. Un techo igual a `MemoryMax` core-dump del JVM. No es
  `MemoryMax` ni `CPUQuota`.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #409, 003B-4C sigue abierto

- Merge #409 `77fbe292b26dfac7c8e22310392ad454f288817e` sobre candidato
  `dc6219c3eb0f31d7d539308a665705ddadc74621`. Verify exact-head
  `45727472681` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr409-architecture.md`
  y `sdd/reviews/20261125-sol-pr409-security.md`.
- El harness deriva `ProtectKernelModules=true` y PID 1 lo lee.
  `media-broker-pid1` usa `timeout-minutes: 40`. No se marca `003B-4C`.
  No hay `CPUQuota`, familia de sockets, cuota global, `Ready` ni HTTP
  de media.

## 2026-11-25 — arranque 4C ProtectKernelModules del worker

- El harness deriva `ProtectKernelModules=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- `media-broker-pid1` sube `timeout-minutes` de 25 a 40 porque la suite
  PID 1 ya supera los 25 min (Verify `45722480006` attempt 2 canceló el
  step a los 25m16s). No se retargetea Temurin. No se marca `003B-4C`.
  No hay familia de sockets, cuota global, `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #407, 003B-4C sigue abierto

- Merge #407 `3fd9f599c7e2e3c613f4829b09625276c12dec96` sobre candidato
  `0289b53dcdd3d83202b484b469afde7ca0183cc4`. Verify exact-head
  `45708331318` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr407-architecture.md`
  y `sdd/reviews/20261125-sol-pr407-security.md`.
- El harness deriva `ProtectKernelLogs=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectKernelLogs del worker

- El harness deriva `ProtectKernelLogs=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #405, 003B-4C sigue abierto

- Merge #405 `0fb102df9e60589ca2fe4b2c5ec5a2b9459b43c2` sobre candidato
  `8cebbfcbaf9f6c4cf0dc76f1709b2e1c02ddfb76`. Verify exact-head
  `45699737406` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr405-architecture.md`
  y `sdd/reviews/20261125-sol-pr405-security.md`.
- El harness deriva `ProtectClock=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectClock del worker

- El harness deriva `ProtectClock=true` y PID 1 lo lee. `ProtectHome`,
  `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #403, 003B-4C sigue abierto

- Merge #403 `711c8c0ae46c9c970bc40b740a3be6f249b29063` sobre candidato
  `c18fe2a92e8dfca8b622ec2c32920fc613f588dd`. Verify exact-head
  `45690798203` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr403-architecture.md`
  y `sdd/reviews/20261125-sol-pr403-security.md`.
- El harness deriva `RestrictSUIDSGID=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RestrictSUIDSGID del worker

- El harness deriva `RestrictSUIDSGID=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #401, 003B-4C sigue abierto

- Merge #401 `e3f3cd4a59df5d57371062ac4989d97b779e73ba` sobre candidato
  `80b9ff6bb3db93facccb15a3dbef8650a4dbe1ac`. Verify exact-head
  `45682148495` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr401-architecture.md`
  y `sdd/reviews/20261125-sol-pr401-security.md`.
- El harness deriva `ProtectHostname=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectHostname del worker

- El harness deriva `ProtectHostname=true` y PID 1 lo lee. `ProtectHome`,
  `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #399, 003B-4C sigue abierto

- Merge #399 `866a3dfdbaede11b65d62dd4e567a29f15c0fcc2` sobre candidato
  `b8ab5a36848c33ff7834ecd9637c85d9f4b6cb61`. Verify exact-head
  `45674345804` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr399-architecture.md`
  y `sdd/reviews/20261125-sol-pr399-security.md`.
- El harness deriva `ProtectControlGroups=true` y PID 1 lo lee. No se
  marca `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectControlGroups del worker

- El harness deriva `ProtectControlGroups=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #397, 003B-4C sigue abierto

- Merge #397 `1fad60f03fc1a17788281cce2c42d5dbe79cbf30` sobre candidato
  `8156b7c7def82711603395d80038dee904112502`. Verify exact-head
  `45661670755` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr397-architecture.md`
  y `sdd/reviews/20261125-sol-pr397-security.md`.
- El harness deriva `ProtectKernelTunables=true` y PID 1 lo lee. No se
  marca `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectKernelTunables del worker

- El harness deriva `ProtectKernelTunables=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #395, 003B-4C sigue abierto

- Merge #395 `887949dc5523d4b66e69330c9c5c4b132d876ff7` sobre candidato
  `0cd6c93a03c83020626d0d10495ef8f8ccbf90ec`. Verify exact-head
  `45651635908` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr395-architecture.md`
  y `sdd/reviews/20261125-sol-pr395-security.md`.
- El harness deriva `LockPersonality=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C LockPersonality del worker

- El harness deriva `LockPersonality=true` y PID 1 lo lee. `ProtectHome`,
  `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #393, 003B-4C sigue abierto

- Merge #393 `95d322c0f901b8cdbc7bf1b20d104b7098a1ba30` sobre candidato
  `8c006b51f6baaed3d0b0c4193629621f1727c403`. Verify exact-head
  `45643109921` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr393-architecture.md`
  y `sdd/reviews/20261125-sol-pr393-security.md`.
- El harness deriva `RestrictRealtime=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RestrictRealtime del worker

- El harness deriva `RestrictRealtime=true` y PID 1 lo lee.
  `ProtectHome`, `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #391, 003B-4C sigue abierto

- Merge #391 `5f77f39d741786ad82451528b2cc0ea24323252b` sobre candidato
  `d9d191399590618d45df860b6b8ea7b2605c1d4f`. Verify exact-head
  `45635171309` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr391-architecture.md`
  y `sdd/reviews/20261125-sol-pr391-security.md`.
- El harness deriva `PrivateDevices=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C PrivateDevices del worker

- El harness deriva `PrivateDevices=true` y PID 1 lo lee. `ProtectHome`,
  `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #389, 003B-4C sigue abierto

- Merge #389 `d6d1f9399504dbe150e9e5447e2696e9159a1247` sobre candidato
  `c847ca92a103397ca0c1178df4bdddbbd9f46e02`. Verify exact-head
  `45627692228` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr389-architecture.md`
  y `sdd/reviews/20261125-sol-pr389-security.md`.
- `ProtectHome` queda fuera (`ENXIO`). No se marca `003B-4C`. No hay
  `CPUQuota`, familia de sockets, cuota global, `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C ProtectHome queda fuera

- `ProtectHome` queda fuera: PID 1 `StartTransientUnit` responde `ENXIO`
  Unexpected message contents, igual que `RestrictAddressFamilies` y
  `CPUQuota`.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #387, 003B-4C sigue abierto

- Merge #387 `5a80863c3355ac1430ac5221a194683d7d1046c3` sobre candidato
  `733a6aeec08d58e5756d2c950bddc03ffcf91579`. Verify exact-head
  `45574676365` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr387-architecture.md`
  y `sdd/reviews/20261125-sol-pr387-security.md`.
- El harness deriva `PrivateTmp=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C PrivateTmp del worker

- El harness deriva `PrivateTmp=true` y PID 1 lo lee. `CPUQuota` y
  `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #385, 003B-4C sigue abierto

- Merge #385 `f242dff98b9f78aae8dbc1b45f8dbc083c70b37d` sobre candidato
  `792397cbdebf8e112c839ea3d16e37a427009752`. Verify exact-head
  `45569539383` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr385-architecture.md`
  y `sdd/reviews/20261125-sol-pr385-security.md`.
- El harness deriva `LimitCPU=12` (`RLIMIT_CPU`) y PID 1 lo lee. No se
  marca `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RLIMIT CPU del worker

- El harness deriva `LimitCPU=12` (`RLIMIT_CPU`) y PID 1 lo lee.
  `CPUQuota` y `RestrictAddressFamilies` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #383, 003B-4C sigue abierto

- Merge #383 `f5e27b37b587a355bfc866431fbf9d255f1d691f` sobre candidato
  `d7f773a5a88c7cc71c901433276a7a3e9910ef04`. Verify exact-head
  `45560675895` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr383-architecture.md`
  y `sdd/reviews/20261125-sol-pr383-security.md`.
- El harness deriva `LimitFSIZE` al tamaño del workspace (`48 MiB`) y
  PID 1 lo lee. No se marca `003B-4C`. No hay `CPUQuota`, familia de
  sockets, cuota global, `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RLIMIT FSIZE del worker

- El harness deriva `LimitFSIZE` al tamaño del workspace (`48 MiB`) y
  PID 1 lo lee. `RestrictAddressFamilies` y `CPUQuota` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #381, 003B-4C sigue abierto

- Merge #381 `083d8340209ad6f8f4a7f85139377df5f60338dc` sobre candidato
  `6e4d1c9709f4259575bd1c150d9e5a5d3bd3613b`. Verify exact-head
  `45556235165` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr381-architecture.md`
  y `sdd/reviews/20261125-sol-pr381-security.md`.
- El harness deriva `LimitCORE=0` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RLIMIT CORE del worker

- El harness deriva `LimitCORE=0` y PID 1 lo lee.
  `RestrictAddressFamilies` y `CPUQuota` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #379, 003B-4C sigue abierto

- Merge #379 `6704455f65e4ded6034b0ed440963a01de612146` sobre candidato
  `7b897ccbf17991d36a30783df8a370d6efd8a136`. Verify exact-head
  `45551795655` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr379-architecture.md`
  y `sdd/reviews/20261125-sol-pr379-security.md`.
- El harness deriva `LimitNPROC=64` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — arranque 4C RLIMIT NPROC del worker

- El harness deriva `LimitNPROC=64` y PID 1 lo lee.
  `RestrictAddressFamilies` y `CPUQuota` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-25 — persist reviews PR #377, 003B-4C sigue abierto

- Merge #377 `c6cf8823807680cfe8edd953bd4675947d92e5dc` sobre candidato
  `bc7bf2038da15d937820ca7bd7b2e1d10996ac89`. Verify exact-head
  `45547855613` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261125-sol-pr377-architecture.md`
  y `sdd/reviews/20261125-sol-pr377-security.md`.
- El harness deriva `PrivateNetwork=true` y PID 1 lo lee. No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-24 — arranque 4C PrivateNetwork del worker

- El harness deriva `PrivateNetwork=true` y PID 1 lo lee.
  `RestrictAddressFamilies` y `CPUQuota` quedan fuera.
- No se marca `003B-4C`. No hay familia de sockets, cuota global,
  `Ready` ni HTTP de media.

## 2026-11-24 — persist reviews PR #374, 003B-4C sigue abierto

- Merge #374 `c146fdd8c062fa0e75da219e2e84a7d287a1cc14` sobre candidato
  `69827b8ed2b41e91daf72c4ad7c50d57c26046df`. Verify exact-head
  `45541300889` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261124-sol-pr374-architecture.md`
  y `sdd/reviews/20261124-sol-pr374-security.md`.
- El harness deriva `LimitNOFILE=1024` y PID 1 lo lee.
  `RestrictAddressFamilies` queda fuera (`ENXIO`). No se marca
  `003B-4C`. No hay `CPUQuota`, familia de sockets, namespaces, cuota
  global, `Ready` ni HTTP de media.

## 2026-11-24 — arranque 4C RLIMIT NOFILE del worker

- `RestrictAddressFamilies` queda fuera: PID 1 `StartTransientUnit`
  responde `ENXIO` Unexpected message contents, igual que `CPUQuota`.
- El harness deriva `LimitNOFILE=1024` y PID 1 lo lee. `CPUQuota` y
  familia de sockets siguen fuera.
- No se marca `003B-4C`. No hay `Ready` ni HTTP de media.

## 2026-11-24 — persist reviews PR #366, 003B-4C sigue abierto

- Merge #366 `ff30b8aaffa5b6ffea077a51c8dedf335ba3e935` sobre candidato
  `0a02b5834a9b1a8ae325caf041746dab18d499db`. Verify exact-head
  `45534853760` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261124-sol-pr366-architecture.md`
  y `sdd/reviews/20261124-sol-pr366-security.md`.
- El harness deriva `KillMode=control-group` y `KillSignal=SIGKILL` y
  atesta `StopUnit` del extra. No se marca `003B-4C`. No hay `CPUQuota`,
  cuota global, `Ready` ni HTTP de media.

## 2026-11-24 — rebase 4C cgroup-kill sobre master 4b0e06a

- Rebase de #366 sobre `origin/master` (`4b0e06a`, PR #371). No se
  marca `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-24 — arranque 4C terminación del cgroup

- El harness PID 1 congela el `MainPID`, adjunta un `sleep` con
  `AttachProcessesToUnit`, deriva `KillSignal=SIGKILL` y atesta que
  `StopUnit` con `KillMode=control-group` lo mata. El extra reaped por
  `waitpid` (SIGKILL deja zombie). `CPUQuota` sigue fuera.
- No se marca `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-24 — persist reviews PR #360, 003B-4C sigue abierto

- Merge #360 `b658cf97c657efd131744befad51b824ea8da68a` sobre candidato
  `873cffc8d71d7860b770f0802bec0e51b1cc93a2`. Verify exact-head
  `45472580402` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261124-sol-pr360-architecture.md`
  y `sdd/reviews/20261124-sol-pr360-security.md`. Persist #365
  `7c2a819470ea614d4750b96afd88150a09aab5b7`.
- El harness escribe `memory.oom.group=1`, congela el `MainPID` y
  atesta oom-kill. No se marca `003B-4C`. No hay terminación del
  cgroup, `Ready` ni HTTP.

## 2026-11-24 — rebase 4C OOM sobre master 493a582

- Rebase de #360 sobre `origin/master` (`493a582`, PRs #361/#362).
  No se marca `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-22 — arranque 4C OOM del cgroup worker

- El harness PID 1 deriva `KillMode=control-group`. `MemoryOOMGroup` y
  `OOMPolicy` quedan fuera (`PropertyReadOnly`). Escribe
  `memory.oom.group=1` en el cgroup v2, congela el `MainPID`, inyecta un
  allocador y atesta oom-kill. `CPUQuota` sigue fuera.
- No se marca `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #358, 003B-4C sigue abierto

- Merge #358 `7694e77812318ab23e5fadeb13475f793c3e8e80` sobre candidato
  `cda8f48d34482af7becb25910520186d90091411`. Verify exact-head
  `45000735868` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr358-architecture.md`
  y `sdd/reviews/20261122-sol-pr358-security.md`. Persist #359
  `5e9bd629cdaed278c3a1cd5745f72f12497342ad`.
- El harness congela el `MainPID` y atesta `RuntimeMax`. No se marca
  `003B-4C`. No hay OOM, terminación del cgroup, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C timeout del worker

- El harness PID 1 deriva `RuntimeMaxUSec=12s` y `TimeoutStopUSec=1s`,
  congela el `MainPID` y atesta timeout (`Reached runtime time limit`).
  FIFO y `RemainAfterExit` sin proceso no disparan timeout.
- No se marca `003B-4C`. No hay OOM, terminación del cgroup, `Ready` ni
  HTTP.

## 2026-11-22 — persist reviews PR #355, 003B-4C sigue abierto

- Merge #355 `dceb02dcdb02dfebc41b5b48bced50b1b7301e20` sobre candidato
  `73192046a927a34a7008f824d40c3c9e260a74a3`. Verify exact-head
  `44994529755` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr355-architecture.md`
  y `sdd/reviews/20261122-sol-pr355-security.md`.
- El harness atesta `confirm() = DigestMismatch` del jar sustituido y
  no arranca el worker. No se marca `003B-4C`. No hay OOM/timeout,
  terminación del cgroup, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C rechazo de sustitución

- El harness PID 1 copia java/jar aprobados, altera el jar y atesta
  `confirm() = DigestMismatch`. No arranca el worker sustituido.
- No se marca `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #353, 003B-4C sigue abierto

- PR #354 merge `17c6544e36ce03a00186dd2cb4bc07606aa74a2d` persiste las
  reviews de PR #353. Merge #353 `94c27473d31184a26b1607734012147a83652be2`
  sobre candidato `19801483f611ac737c275519766125a08655e97b`. Verify
  exact-head `44992591084` terminó 7/7. Dos reviews independientes Grok
  4.7 aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr353-architecture.md`
  y `sdd/reviews/20261122-sol-pr353-security.md`.
- El harness atesta `UNKNOWN_EXIT` (`status=2` en journal) y reinicia el
  mismo `JobId`. No se marca `003B-4C`. No hay rechazo de sustitución,
  `Ready` ni HTTP.

## 2026-11-22 — arranque 4C fallos y reinicio

- El harness PID 1 arranca el worker sin `request.bin` y atesta
  `UNKNOWN_EXIT` (`status=2` en journal). Después coloca `SELF_TEST` y
  reinicia el mismo `JobId`.
- No se marca `003B-4C`. No hay rechazo de sustitución, `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #350, 003B-4C sigue abierto

- PR #352 merge `5c4444c4e0bbb73db96a3c3b87b80766ce57e504` persiste las
  reviews de PR #350. Merge #350 `59da884d06aabacb08f0a8e5ac056e7d512af0bd`
  sobre candidato `3fe28fed07bdbd285341b4861c00eeff69c43152`. Verify
  exact-head `44989524553` terminó 7/7. Dos reviews independientes Grok
  4.7 aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr350-architecture.md`
  y `sdd/reviews/20261122-sol-pr350-security.md`.
- Un proceso UID A no recorre el tmpfs `03770`. No se marca `003B-4C`.
  No hay fallos/reinicio, rechazo de sustitución, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C proceso UID A

- El harness PID 1 permanece euid 0 y coloca `request.bin` uid 2101. Un
  proceso `setpriv --reuid=2101` no recorre ni escribe el tmpfs `03770`
  (el handoff productivo sigue siendo `SCM_RIGHTS`).
- No se marca `003B-4C`. No hay fallos/reinicio, rechazo de sustitución,
  `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #348, 003B-4C sigue abierto

- PR #348 merge `64796e5133f7ae5361310599d07d0ed12f99f5f2` sobre candidato
  `15b9e5180014ce8649e02930e44ab3cf7309c679`. Verify exact-head
  `44986626639` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr348-architecture.md` y
  `sdd/reviews/20261122-sol-pr348-security.md`.
- Atesta dos `JobId` con `ReadWritePaths` igual al `Where` propio. No se
  marca `003B-4C`. No hay proceso UID A, fallos/reinicio, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C aislamiento entre jobs

- `worker_properties` deriva internamente `ReadWritePaths` del `Where` de
  ese `JobId`. El cliente no suministra esa property. `InaccessiblePaths`
  del directorio de jobs queda fuera: PID 1 falla en `CHDIR`.
- El harness PID 1 arranca dos jobs `SELF_TEST` y atesta que cada worker
  tiene `ReadWritePaths` igual a su propio `Where`.
- No se marca `003B-4C`. No hay `CPUQuota`, proceso UID A, fallos/reinicio,
  `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #346, 003B-4C sigue abierto

- PR #346 merge `2aa276cd7bee7a8a4b6921ed857c5ef96f59d539` sobre candidato
  `caed99fb14c9c8c3b50200f95cfce2717f8394a9`. Verify exact-head
  `44984436471` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr346-architecture.md` y
  `sdd/reviews/20261122-sol-pr346-security.md`.
- Deriva `MemoryMax=192MiB`, `MemorySwapMax=0` y `TasksMax=64`. No se
  marca `003B-4C`. No hay aislamiento, proceso UID A, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C cuota efectiva del worker

- `worker_properties` deriva internamente `MemoryMax=192MiB`,
  `MemorySwapMax=0` y `TasksMax=64`. El cliente no suministra esas
  properties. `CPUQuota` queda fuera de este corte.
- El harness PID 1 atesta `memory.max`, `memory.swap.max=0` y `pids.max`.
- No se marca `003B-4C`. No hay aislamiento, proceso UID A, `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #342, 003B-4C sigue abierto

- PR #342 merge `c2d0413fb8f6caa1a90dbf4ab38fb9f6c119dc0c` sobre candidato
  `de9f964a6fc0a9aaa1d0b54d67419903dbf0c178`. Verify exact-head
  `44975913833` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3: `sdd/reviews/20261122-sol-pr342-architecture.md` y
  `sdd/reviews/20261122-sol-pr342-security.md`.
- El harness lee `ControlGroup` y `memory.current`. No se marca
  `003B-4C`. No hay cuota, proceso UID A, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C cgroup v2 del worker

- El harness PID 1 atesta el directorio cgroup v2 del `.service` worker
  en `system.slice` (`memory` controller y `memory.current`).
- No se marca `003B-4C`. No hay cuota efectiva, aislamiento, proceso
  UID A, `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #340, 003B-4C sigue abierto

- PR #340 merge `b8d3c6250b2a0943871f61f518e9423a7c4f8f0f` sobre candidato
  `9bd0063e2ce0296afb2fbf5de162752c61f9e197`. Verify exact-head
  `44972840444` terminó 7/7 (incluye `NORMALIZE` en PID 1). Dos reviews
  independientes Grok 4.7 aprobaron sin P0–P3:
  `sdd/reviews/20261122-sol-pr340-architecture.md` y
  `sdd/reviews/20261122-sol-pr340-security.md`.
- El harness deja `input.bin`/`request.bin` uid 2101 y
  `output.bin`/`result.bin` Accepted uid 2102. No se marca `003B-4C`.
  No hay cgroup, proceso UID A, `Ready` ni HTTP.

## 2026-11-22 — arranque 4C NORMALIZE dentro de la unidad

- El harness PID 1 deja `input.bin`/`request.bin` uid 2101 y atesta
  `output.bin`/`result.bin` Accepted uid 2102.
- No se marca `003B-4C`. No hay cgroup, proceso UID A, `Ready` ni HTTP.

## 2026-11-22 — persist reviews PR #338, 003B-4C sigue abierto

- PR #338 merge `e7909f667aa6799fc3daf1fa148265b929f3749e` sobre candidato
  `df37702e74c7047f26ec6988522a88ae28115b88`. Verify exact-head
  `44969344387` terminó 7/7. Dos reviews independientes Grok 4.7
  aprobaron sin P0–P3 tras un P3 de wording:
  `sdd/reviews/20261122-sol-pr338-architecture.md` y
  `sdd/reviews/20261122-sol-pr338-security.md`.
- El harness PID 1 deja `request.bin` uid 2101 y `result.bin` uid 2102.
  No se marca `003B-4C`. No hay `NORMALIZE`, cgroup, proceso UID A,
  `Ready` ni HTTP.

## 2026-11-22 — arranque 003B-4C, request.bin UID A

- El harness PID 1 chown `request.bin` a 2101:2102 (`0640`) y atesta ese
  owner con `NOFOLLOW`. El worker sigue siendo UID B 2102.
- No se marca `003B-4C`. No hay `NORMALIZE`, cgroup, `Ready` ni HTTP.

## 2026-11-22 — PR #335 fusionado, 003B-4B-3 sigue abierto

- PR #335 merge `9030319adc16f21b0be95f38c9258593d8cbcf73` sobre candidato
  `1b143d56ac88cffa1b8bd679ad6794267a0b43a1`. Verify exact-head
  `44965939283` terminó 7/7 (incluye worker `SELF_TEST` en PID 1). Dos
  reviews independientes Grok 4.7 aprobaron sin P0–P3:
  `sdd/reviews/20261122-sol-pr335-architecture.md` y
  `sdd/reviews/20261122-sol-pr335-security.md`.
- El corte arranca el `.service` worker derivado. No se marca
  `003B-4B-3` ni `003B-4C`. No hay UID A, `NORMALIZE`, cgroup, `Ready`
  ni HTTP.

## 2026-11-21 — 003B-4B-3 worker PID 1 SELF_TEST, 4B-3 sigue abierto

- El job `media-broker-pid1` empaqueta el fat-jar, copia Temurin 21.0.13+9
  y el jar a `/usr/lib/storecore-media-runtime` root-owned (`0555`/`0444`,
  padres sin write de grupo), y corre los tests ignored `pid1_`. Arranca
  el `.service` worker derivado, escribe el vector `SELF_TEST` en el tmpfs
  y atesta `result.bin` uid 2102.
- Properties internas nuevas: `TMPDIR=<Where>` y `RemainAfterExit=true`
  para que `ProtectSystem=strict` no deje a la JVM sin tmp y el unit
  siga `Active` tras el exit del proceso.
- No se marca `003B-4B-3` ni `003B-4C`. No hay UID A, `NORMALIZE`,
  cgroup, `Ready` ni HTTP.

## 2026-11-21 — PR #332 fusionado, 003B-4B-3 sigue abierto

- PR #332 merge `0cccaaf2b2032414be79cb07bcf30f475fa47605` sobre candidato
  `d9f6dacb006eb861544d24b29b9c301cfaf36c54`. Verify exact-head
  `44960599616` terminó 7/7 (incluye `media-broker-pid1`). El P2 de
  `a8e956a` (todo `Unavailable` → `Inactive`) se cerró en `d9f6dac`. Dos
  reviews independientes Grok 4.7 aprobaron sin P0–P3:
  `sdd/reviews/20261121-sol-pr332-architecture.md` y
  `sdd/reviews/20261121-sol-pr332-security.md`.
- El corte atesta el `.mount` tmpfs derivado contra PID 1. No arranca el
  worker. No se marca `003B-4B-3` ni `003B-4C`. No hay `Ready` ni HTTP.

## 2026-11-21 — PR #331 fusionado, 003B-4B-3 sigue abierto

- PR #331 merge `223513d6788afe95b7525efef17281882e7d451e` sobre candidato
  `32d6c7c8fceb981e9a038c55a878c64047052567`. Verify exact-head
  `44955708647` terminó 6/6. El P1 de `2a3175b` (`ProtectSystem=strict`
  sin `ReadWritePaths`) se cerró en ese SHA. Dos reviews independientes
  Grok 4.7 aprobaron sin P0–P3:
  `sdd/reviews/20261121-sol-pr331-architecture.md` y
  `sdd/reviews/20261121-sol-pr331-security.md`.
- El worker deriva `ProtectSystem=strict` y `ReadWritePaths` del `Where`
  del job. No se marca `003B-4B-3`. No hay `Ready` ni HTTP.

## 2026-11-21 — 003B-4B-3 harness PID 1 del tmpfs derivado

- CI alojado como root abre el system bus y arranca/para el `.mount` tmpfs
  derivado (`ZbusSystemd::connect_system`). El job regular `media-broker`
  sigue sin `--ignored`. Este corte no arranca el worker, no prueba UID A/B,
  cgroup, `Ready` ni HTTP. `003B-4B-3` y `003B-4C` siguen abiertos.

## 2026-11-21 — PR #330 fusionado, 003B-4B-3 sigue abierto

- PR #330 merge `cc19634783ba2c59c8cd44365a37496bb5dd1dda` sobre candidato
  `e2978566a7aa6d77abece4f6e724bda4b21fe6a3`. Verify exact-head `44952793361`
  terminó 6/6. Dos reviews independientes Grok 4.7 (sustituto autorizado de
  Sol) aprobaron sin P0–P3:
  `sdd/reviews/20261121-sol-pr330-architecture.md` y
  `sdd/reviews/20261121-sol-pr330-security.md`.
- El corte deriva `mode=03770,uid=0,gid=<worker>`, `DirectoryMode=03770` y
  `NoNewPrivileges` internamente. El cliente no suministra esas properties.
  `FakeSystemd` sigue en tests; CI no abre el system bus. No se marca
  `003B-4B-3` en `plan.md`. Permanecen abiertos `003B-4B-3..4`, el agregado
  `003B-4B`, `003B-4C`, `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue #7. No hay
  `Ready` ni HTTP.

## 2026-11-21 — PR #328 fusionado, 003B-4B-3 sigue abierto

- PR #328 merge `4cbd801109e060b1918de55eb1ef16abcc2589da` sobre candidato
  `7155a8e6c755b55d5d0bbc7e9578c151370deffd`. Verify exact-head `44950931261`
  terminó 6/6. El P3 de `a42bbf4` (Starting antes de derivar `Where`) se cerró
  en ese SHA. Dos reviews independientes Grok 4.7 (sustituto autorizado de
  Sol) aprobaron sin P0–P3:
  `sdd/reviews/20261121-sol-pr328-architecture.md` y
  `sdd/reviews/20261121-sol-pr328-security.md`.
- El corte entrega nombres `.mount` escapados, worker `.service` con
  `ExecStart` interno y adapter blocking `zbus`. `FakeSystemd` sigue en tests;
  CI no abre el system bus. No se marca `003B-4B-3` en `plan.md`. Permanecen
  abiertos `003B-4B-3..4`, el agregado `003B-4B`, `003B-4C`,
  `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue #7. No hay `Ready` ni HTTP.

## 2026-11-21 — 003B-4B-3 tmpfs no world-writable y NoNewPrivileges

- Residual de seguridad de #328: el tmpfs deriva `mode=03770,uid=0,gid=<worker>`
  y `DirectoryMode=03770`; el worker envía `NoNewPrivileges`. El cliente no
  suministra esas properties. `003B-4B-3` sigue abierto: no hay PID 1 en CI,
  cgroup, `Ready` ni HTTP.

## 2026-11-21 — 003B-4B-3 nombres PID 1 y adapter zbus

- El residual de #320 queda explícito: una unidad `.mount` se nombra con el
  `Where` escapado al estilo systemd, el worker es `.service` con `ExecStart`
  interno (`java -jar` del runtime aprobado) y el adapter blocking `zbus`
  habla `StartTransientUnit`/`StopUnit`/`GetUnit` sin aceptar método, path,
  nombre ni comando del cliente. `FakeSystemd` sigue cubriendo el daemon en
  tests; no hay conexión a PID 1 en CI. `003B-4B-3` permanece abierto: este
  corte no acredita harness UID A/B, cgroup, `Ready` ni HTTP.
- Licencias: se admite MIT y duales ya revisados en el lockfile de zbus
  5.19.0; el gate sigue fallando cerrado ante una licencia no listada.

## 2026-11-20 — 003B-4B descompuesto antes de código privilegiado

- Dos auditorías GPT-6.1 Sol sobre `master e0fef105` confirmaron que JDK 21 no
  aporta una API estándar completa para `SCM_RIGHTS`; no se fingirá el handoff
  mediante paths ni JNA dentro de Spring.
- El diseño elige un workspace Rust standalone: daemon root-owned y helper
  cliente root-owned ejecutado sin privilegios. Kotlin usa un adapter de
  infrastructure y conserva el puerto `MediaByteNormalizer`.
- PID 1, no un namespace privado del broker, será dueño de las unidades `.mount`
  transitorias por job vía D-Bus. Esas unidades no son templates y el cliente no
  proporciona nombres, paths, comandos ni properties.
- `003B-4B` queda dividido en 4B-1..4B-4. El primer corte sólo prueba
  codec/transporte/FD/snapshot en Linux sin root; no instala servicio, no monta,
  no integra Spring y no habilita `Ready`.

## 2026-11-20 — 003B-4A integrado; 003B-4B/4C permanecen abiertos

- PR #313 head `649f11242b47eca59ef28b9d87febfa85f3acab3` pasó tests focales
  23/23, Verify `44814135015` 5/5 y dos reviews independientes GPT-6.1 Sol
  sin P0–P3. Los dictámenes persistidos son
  `sdd/reviews/20261120-sol-pr313-security.md` y
  `sdd/reviews/20261120-sol-pr313-architecture.md`. Merge
  `d824e0751010a5f3a5f7e3522329832f02018bd6`.
- El primer intento posmerge `44816056376` falló antes de compilar un job por
  HTTP 429 de Maven Central. El rerun del mismo SHA terminó 5/5 verde, incluido
  `productive-routes-real-e2e`; no hubo cambio de código para ocultar el fallo.
- Este resultado cierra sólo `003B-4A`. El workspace privado sigue
  intencionalmente incompatible con el UID dedicado y la capability no devuelve
  `Ready`.
- El residual aprobado se divide en `003B-4B` (broker Linux root-owned,
  autenticación kernel, snapshot sellado cross-UID, cuotas por job/globales,
  runtime versionado y reconciliación) y `003B-4C` (harness Linux UID A/UID B
  con cgroup/mount/quota/fallos/reinicio reales). Ambos siguen sin implementar.
- Dos revisiones SDD detectaron cuatro P2 en el primer borrador: autoridad del
  socket/job, seal vulnerable a FD/mmap previos, Java sin execute y falta de
  presupuesto global. El contrato fue corregido y ambas re-reviews dieron
  `APPROVE` sin P0–P3. Es aprobación de diseño, no evidencia de runtime.

## 2026-11-20 — MEDIA-NORMALIZE-003B-4 en implementación

- `MEDIA-NORMALIZE-003B-3` quedó cerrada por PR #310: head `f6bb3a3`, Verify
  `44801937465` 5/5, dos reviews exact-head y merge `28b99b7`. Post-merge
  Verify `44804049350` 5/5.
- Este corte agrega `MediaWorkerCapability` cerrado (`Ready`/`Unavailable`/
  `Unknown`), `LinuxMediaWorkerIsolationAttestor`, `SystemdMediaWorkerLauncher`
  y `MediaWorkerCapabilityFactory`. `Ready` sólo sale de un aislamiento Linux
  cgroup v2 atestado más SELF_TEST `Matched` dentro de `systemd-run`. No hay
  fallback a `java` vía ProcessBuilder. Windows queda `Unavailable`.
- Sin HTTP, Spring bean de upload, secretos, deploy ni homologación.

## 2026-11-20 — MEDIA-NORMALIZE-003B-3 implementado, gate abierto

- El protocolo V1 agrega la operación cerrada `SELF_TEST(2)` sin cambiar el
  framing ni los codecs de `NORMALIZE(1)`. El challenge contiene UUID y nonce
  de 256 bits; `WorkerMain` conserva cero argumentos y escribe `result.bin`
  con `CREATE_NEW`/`NOFOLLOW`, sin crear output.
- El reporte offline toma SHA-256 del jar realmente ejecutado mediante
  `ProtectionDomain/CodeSource`. Un jar empaquetado válido es autoritativo; la
  propiedad documentada `storecore.media.worker.jar` sólo cubre tests in-process
  cuando CodeSource no es un jar, y exige estructura ZIP con entradas. Ruta
  ausente, directorio, symlink, no-jar o propiedad distinta del CodeSource
  empaquetado falla cerrado (`Unavailable`). Incluye vendor y versión Java exactos, plataforma cerrada
  (Linux amd64/arm64 y Windows amd64 sólo para prueba), inventario exacto de
  nueve dependencias runtime, módulos TwelveMonkeys `3.15.3`, providers
  ImageIO, fingerprint de `IMAGE_IO_V1` y hashes del corpus built-in.
- `MediaWorkerAttestationEvaluator` sólo retorna `Matched`, `Unavailable` o
  `Unknown`; drift o datos desconocidos quedan `Unavailable`. Nonces y todos
  los digests se comparan mediante `MessageDigest.isEqual`. No existe resultado
  `Ready`: pertenece exclusivamente a `MEDIA-NORMALIZE-003B-4`.
- El backend CI conserva `mvn -B verify` y después ejecuta el fat jar con
  `java -jar` sobre un workspace temporal `SELF_TEST`. Evidencia local:
  `mvn -B test` inicialmente 30 tests, 0 failures/errors y 1 skip de symlink;
  el fat jar devolvió exit 0 y `result.bin` no vacío. La evidencia final se
  actualizará tras el verify completo del candidato.
- `MEDIA-NORMALIZE-003B-2` quedó cerrada por PR #309: head `b41fc7e`, Verify
  #837 5/5, dos reviews exact-head y merge `17aadc8`.
  `MEDIA-NORMALIZE-003B-3` quedó cerrada por PR #310. `003B-4`, `003B`, `003`,
  `004` y TASK-005 siguen abiertos.

## 2026-11-20 — MEDIA-NORMALIZE-003B-2 implementado, todavía inactivo

- `backend/media-worker` incorpora el protocolo V1 y tipos mínimos worker-local,
  preflight estructural, workspace `NOFOLLOW`/`CREATE_NEW`, decoder por SPI
  explícito, orientación EXIF cerrada, raster sRGB 8-bit, política sin metadata,
  encoder JPEG 0.90 baseline 4:4:4 / PNG Deflate y `WorkerMain` con el FQCN
  contractual.
- El fat jar fusiona servicios ImageIO y declara
  `MediaNormalizerWorkerMainKt`; Spring no depende del módulo. No se agregó
  `ProcessBuilder` productivo, factory, `Ready`, HTTP, DB, store, vendor,
  systemd ni activación.
- `mvn -B test` quedó verde con `24` pruebas, `0` failures, `0` errors y `1`
  skip por symlink no disponible en Windows. Incluye JPEG/PNG serial y
  concurrente, un WebP lossless real, framing adversarial, límites,
  `WorkerMain`, workspace y las pruebas supply-chain preexistentes.
- El host local es Microsoft JDK `21.0.12.1+1-LTS`, no Temurin
  `21.0.13+9`; por eso no se registran hashes golden nuevos. Se exige
  determinismo intra-run y el golden exacto queda para el runtime fijado.
- `MEDIA-NORMALIZE-003B-2` permanece abierta hasta CI y doble review exact-head.
  `003`, `003B`, `003B-3`, `003B-4`, `004` y TASK-005 siguen abiertos.
  `Ready`, launcher productivo y contención/attestación pertenecen a cortes
  posteriores.

## 2026-11-20 — merge PR #307 y arranque de MEDIA-NORMALIZE-003B-2

- PR #307 quedó fusionado. Head revisado
  `ffaaab4ebf19020d2d95845bbb0e067d7597eba4`. Merge
  `ee1fa96edc0eb1c2722000b3980acecb15706ef7` (padre adicional `96449fa` de
  PR #308). `master` contiene `ffaaab4`.
- Verify #828, run `44784133698`, 5/5 sobre `ffaaab4`. Reviews exact-head
  de arquitectura y seguridad aprobaron sin P0–P3; dictámenes en
  `sdd/reviews/20261120-sol-pr307-architecture.md` y
  `sdd/reviews/20261120-sol-pr307-security.md` fuera de ese SHA.
- `MEDIA-NORMALIZE-003B-1` queda cerrada. `MEDIA-NORMALIZE-003`, `003B`,
  `003B-2..4`, `004` y TASK-005 continúan abiertas.
- Verify post-merge #832, run `44787086178`, terminó 5/5 verde sobre
  `ee1fa96`.

## 2026-11-20 — merge PR #306 y arranque de MEDIA-NORMALIZE-003B-1

- PR #306 quedó fusionado en `master`. Head revisado
  `4efbee490736627ff6185fef4d8a99cee358d125`. Merge
  `e2571fdff4784542dabbc45918f0d2cae703e42f`.
- Verify #825, run `44548801998`, 5/5 sobre `4efbee4`. Las reviews finales
  exact-head de arquitectura y seguridad aprobaron ese SHA sin P0–P3; los
  dictámenes se registran en `sdd/reviews/20261120-sol-pr306-architecture.md` y
  `sdd/reviews/20261120-sol-pr306-security.md` para no invalidar el SHA
  fusionado. Las reviews de `6fc0312` no son evidencia de merge.
- Verify post-merge #826, run `44781802512`, terminó 5/5 verde sobre
  `e2571fd`: higiene, backend, frontend y ambas matrices E2E reales.
- `MEDIA-NORMALIZE-003A` queda cerrada. `MEDIA-NORMALIZE-003`, `003B`,
  `003B-1..4`, `004` y TASK-005 continúan abiertas.
- `MEDIA-NORMALIZE-003B-1` agrega el módulo `backend/media-worker` fuera del
  classpath de Spring: TwelveMonkeys 3.15.3 mínimo, Enforcer, SBOM CycloneDX
  JSON con hashes, allowlist de licencias, inventario ImageIO cerrado y pin
  Temurin `21.0.13+9` en CI. No hay bean, caller, endpoint, engine ni
  activación. El corte no acredita `Ready`.
- Verify #827, run `44783620909`, falló el step `Pin Temurin 21.0.13+9` en
  backend y ambas matrices E2E: `setup-java` sí resolvió
  `/opt/hostedtoolcache/Java_Temurin-Hotspot_jdk/21.0.13-9/x64`, pero el probe
  leía sólo stdout y `java -XshowSettings:properties` escribe a stderr, así
  que `java.vendor` quedó vacío. El pin ahora consume stdout+stderr. No es
  fallo del módulo ni de Trivy. `003B-1` permanece abierta hasta CI 5/5 y
  reviews exact-head.

## 2026-11-19 — cierre exact-head del protocolo del worker aislado

- PR #306 congela `MEDIA-NORMALIZE-003A` sobre head
  `6fc0312df977d2d88aa06665362a8c52b0092ec0`, basado en
  `878e17e5d745db53de0699ca1b0b62ca4a3e5ddf`.
- Verify #824, run `44546311203`, terminó 5/5 verde: higiene, backend con
  PostgreSQL/interlock, frontend y ambas matrices E2E reales.
- Las revisiones finales independientes de arquitectura y seguridad aprobaron
  el mismo SHA sin P0–P3. Los dictámenes están en
  `sdd/reviews/20261119-sol-pr306-architecture.md` y
  `sdd/reviews/20261119-sol-pr306-security.md`.
- `MEDIA-NORMALIZE-003A` queda cerrada. `MEDIA-NORMALIZE-003`, `003B`, `004` y
  TASK-005 continúan abiertas. No se acredita decoder/encoder real, launcher
  productivo, contención del SO, HTTP, base, proveedor live, secretos, deploy
  ni homologación.

## 2026-11-18 — protocolo del worker aislado en implementación

- `MEDIA-NORMALIZE-003A` agrega un manifest binario V1 con framing y consumo
  exactos, UUID y nonce de 256 bits, perfil/límites/digests tipados, bytes
  reservados en cero y estados/rechazos cerrados con `Unknown` fail-closed.
- La orquestación publica la fuente una sola vez bajo límite real, compara el
  tamaño declarado, liga la respuesta a UUID+nonce, lee la respuesta mediante
  el lease validado, exige digest/tamaño al reclamar el artefacto y traduce
  timeout, aislamiento y fallo mediante resultados cerrados.
- Los contratos compartidos separan workspace, lanzamiento y normalización.
  Producción contiene esos puertos pero no un launcher concreto: la capacidad
  permanece `Unavailable`. Un adapter ProcessBuilder sólo de test ejecuta un
  helper genérico controlado con argumentos fijos, entorno vacío, diagnóstico
  acotado, deadline y kill-tree best-effort. Sus pruebas no convierten la
  enumeración de descendientes en una garantía contra la carrera inobservable
  de un proceso que nace y se desacopla entre sondeos.
- El workspace cubre symlinks, jerarquía, sweep, ownership y lifecycle mediante
  handles `NOFOLLOW`; response y output se leen y verifican dentro del lease.
  El worker/decoder real y la contención/attestación poseída por el SO permanecen
  diferidos a `MEDIA-NORMALIZE-003B`.
- Evidencia local previa al gate: `test-compile` verde y `22/22` tests focales verdes:
  protocolo, orquestación, workspace privado y launcher controlado de test. El
  cierre exact-head está registrado en la entrada del 19 de noviembre.
- `MEDIA-NORMALIZE-003B` conserva fuera del corte el launcher productivo, worker
  ImageIO real, TwelveMonkeys, salida JPEG/PNG, self-test/SBOM y attestación
  Linux. HTTP, base, proveedor live, secretos, deploy y homologación siguen
  fuera.

## 2026-11-18 — contrato de normalización segura en implementación

- `MEDIA-NORMALIZE-001` fija mediante ADR un helper JVM aislado y perfil
  versionado, sin agregar todavía librerías ni binarios.
- Se agregan límites numéricos inmutables, perfiles/rechazos cerrados, decisión
  de dimensiones fail-closed y un puerto de normalización con artefacto opaco.
- `MEDIA-NORMALIZE-002` agrega un parser estructural puro y acotado para
  JPEG/PNG/WebP con EOF exacto, animación, límites de segmentos/metadata y
  dimensiones tipadas. Permanece en validación hasta completar sus gates.
- Worker, decoder, corpus adversarial completo, multipart, HTTP, persistencia,
  proveedor live y homologación permanecen fuera. TASK-005 continúa abierta
  hasta MEDIA-NORMALIZE-003..004 y los gates exact-head del subcorte completo.
- El candidato `ad6b5bf7cb0ad9234a65bd58f9d0f2b2002aa623` pasó Verify
  #821, run `44439086194`, con 5/5 jobs: higiene, backend
  PostgreSQL/interlock, frontend y ambas matrices E2E reales. La evidencia
  focal local fue `14/14` y `test-compile` verde.
- Cuatro rondas preventivas corrigieron límites de geometría/salida, factories
  con `copy`, framing PNG, flags/orden WebP, markers JPEG y fuerza de sus
  regresiones. Las revisiones exact-head de arquitectura/producto y seguridad
  aprobaron sin P0–P3; quedan registradas en
  `sdd/reviews/20261118-sol-pr305-architecture.md` y
  `sdd/reviews/20261118-sol-pr305-security.md`.
- MEDIA-NORMALIZE-001 y MEDIA-NORMALIZE-002 quedan cerradas. El commit
  documental de cierre debe repetir CI y revisiones exact-head antes del merge;
  MEDIA-NORMALIZE-003/004 y TASK-005 continúan abiertos.

## 2026-11-18 — cierre de carreras de alta atómica en validación

- Subcorte `MEDIA-CREATE-004` basado en `master@311098a9615643898de606a6f13412ebb1873f22`,
  merge del PR #303. No cambia el contrato productivo ni agrega HTTP, proveedor
  live, secretos, deploy u homologación.
- El corpus PostgreSQL de alta atómica crece de 7 a 11 escenarios y agrega
  carreras reales contra expiración/cleanup, borrado humano y settlement de
  upload. Cada carrera exige un único resultado serializable y comprueba que
  producto, variantes, stock, ledger, receipt, draft, asset y delete queue no
  queden en una combinación parcial.
- Se agregó una constraint trigger `DEFERRABLE INITIALLY DEFERRED` aislada en
  la base de prueba para demostrar que un fallo en commit revierte el agregado,
  el receipt y las transiciones de staging completas.
- `test-compile` quedó verde. El corpus de dominio quedó `4/4`; los 11 casos
  PostgreSQL compilaron y fueron omitidos localmente porque Docker no está
  disponible. `MEDIA-CREATE-004` permanece abierta hasta que el CI alojado
  ejecute PostgreSQL 16 sobre el SHA candidato y las revisiones exact-head den
  APPROVE.
- Dos revisiones preventivas independientes encontraron tres P2 sólo en la
  fuerza probatoria de los tests: resultado `SKIP LOCKED` demasiado rígido,
  sleeps sin concurrencia observable y excepción diferida demasiado amplia.
  Se corrigieron con pasada de reconciliación, dos sesiones bloqueadas
  observadas en `pg_stat_activity` y causa PostgreSQL `P0001` con mensaje
  exclusivo. La segunda pasada quedó APPROVED sin P0–P3; no sustituye los
  gates exact-head posteriores al CI.
- Verify #817 ejecutó el primer candidato completo: 5/5 jobs verdes y 583
  pruebas backend, incluido PostgreSQL 16 e interlock. La primera revisión
  exact-head posterior rechazó un P2 probatorio: el caso cleanup aún podía
  recorrer sólo órdenes seriales. Se reemplazó por un interlock determinista:
  creación retiene draft y espera asset, cleanup demuestra `SKIP LOCKED=0`,
  luego creación revierte y la reconciliación exige `1/1`. Este cambio invalida
  el SHA/review previo; CI y ambas revisiones deben repetirse sobre el nuevo
  candidato antes del cierre.
- El candidato corregido `b60d664be48fee4462a62508d66ea89bb6d6d2a1`
  quedó 5/5 verde en Verify #818, intento 2. El primer intento sólo falló antes
  del código por resolución transitoria de Maven Central; se reintentó el job
  fallido sin mover el SHA. Backend ejecutó el corpus PostgreSQL 16 de 11 casos
  y las dos matrices E2E reales quedaron verdes.
- Dos revisiones exact-head independientes de arquitectura/concurrencia y
  seguridad/TOCTOU aprobaron sin P0–P3. Sus dictámenes están en
  `sdd/reviews/20261118-sol-pr304-architecture.md` y
  `sdd/reviews/20261118-sol-pr304-security.md`. MEDIA-CREATE-004 queda cerrada;
  TASK-003 y TASK-008 siguen abiertas por sus residuales posteriores. El commit
  documental de cierre debe repetir CI y revisión exact-head antes del merge.

## 2026-11-18 — alta atómica local en implementación

- Baseline `master@a48ac15525f1443f65897883a87a4840da9b0fd6`, merge de PR
  #302; incluye composición CAS #301 y cleanup durable #302.
- Dos revisiones preventivas GPT-6.1 Sol confirmaron el corte create-only y
  exigieron receipt durable, replay independiente de la proyección, revalidación
  temporal posterior a esperas y ausencia de I/O externo.
- MEDIA-CREATE-001..004 quedan habilitadas. No se declara cierre ni evidencia
  exact-head hasta completar implementación, CI y reviews finales.
- MEDIA-CREATE-001..003 quedaron implementadas en el dirty tree: comando y
  ledger con estados cerrados, hash length-prefixed, codec estricto, V30 y
  adapter `REQUIRED` sin I/O externo. Los rechazos posteriores al primer write
  abortan la transacción; replay/scope previos retornan sin marcar rollback-only.
- Dos revisiones preventivas Sol detectaron y se corrigió replay dentro de
  transacción caller, mutabilidad de attributes, versión decimal/receipts sin
  límites, strings de estado y una fixture TTL inválida. La segunda pasada no
  encontró P0–P2; su P3 de evidencia se cerró observando el lock real mediante
  `pg_stat_activity` antes de dejar vencer el draft.
- `test-compile` completo verde y corpus de dominio/codec `4/4` verde. La clase
  PostgreSQL compila y contiene creación/replay histórico, rollback, permisos,
  expiración, asset inválido, duplicado concurrente, espera de asset y upgrade
  V29→V30; Testcontainers se omitió localmente porque Docker no está disponible.
  MEDIA-CREATE-004 y el gate exact-head permanecen abiertos hasta CI alojado y
  cobertura adicional de races cleanup/delete/settlement y constraint diferida.
- Candidato funcional `021d2bf36df1f544d671e992b24f6de033316002`:
  Verify #812, run `44412770320`, terminó 5/5 verde (higiene, backend
  PostgreSQL/interlock, frontend y ambas matrices E2E reales). Dos revisiones
  independientes GPT-6.1 Sol medium sobre base `a48ac155` y ese head exacto
  dieron APPROVE sin P0–P3. Los dictámenes quedan registrados en
  `sdd/reviews/20261118-sol-pr303-architecture.md` y
  `sdd/reviews/20261118-sol-pr303-security.md`.
- Este close-out sólo acredita el subcorte create-only. MEDIA-CREATE-004,
  TASK-003 y TASK-008 continúan abiertas por sus residuales expresos; no se
  habilita HTTP media, proveedor live, deploy ni homologación.

## 2026-11-18 — expiración y barrido durable de drafts en validación

- Subcorte de TASK-003 basado en `master@1506027aadab43b860c661017d20f9543da6bbab`,
  merge de PR #301 cuyo candidato final fue
  `ad077964f957a421178ea5a0703b8fe0980e0f1b`.
- El contrato técnico se amplió antes de implementar. Un puerto separado
  compone expiración OPEN→EXPIRED y registro durable de ORPHAN_GC como fases
  recuperables; ambas usan reloj PostgreSQL y lotes tipados de 1–100.
- El barrido conserva drafts, assets y comandos históricos, omite referencias
  productivas y leases upload vivas, fencea leases vencidas y reutiliza V28.
  El worker delete existente hace I/O externo y reconcilia puts tardíos.
- Locks de cleanup: assets UUID → upload → delete, sin adquirir producto ni
  draft después del asset. Claim upload toma draft antes del asset y consulta
  el reloj después de obtener el lock para rechazar expiración durante espera.
- V29 agrega índices parciales de drafts abiertos por expiry y assets candidatos
  por UUID; V1–V28 permanecen inmutables. No cambia permisos runtime.
- Compilación main/test completa aprobada; dominio focal `18/18` verde. La
  ejecución focal PostgreSQL terminó con `0` failures y `3` errores de setup:
  Docker no está disponible, por lo que no ejecutó los cuerpos de pruebas.
  Incluye tests escritos de runtime role, dos sweepers, espera draft/asset,
  attach/cleanup, rollback, reinicio, fencing/put tardío y upgrade V28→V29.
- Review estática preventiva aprobada sin P0–P3 tras corregir el cutoff del
  reloj después de todos los locks; no acredita CI ni review sobre SHA congelado.
- TASK-003 sigue abierta por alta atómica. Sin HTTP, decoder, proveedor live,
  secretos, deploy ni homologación.

## 2026-11-16

- Issue #7 y baseline single-tenant auditados.
- Confirmado: galería de producto y orden ya existen; upload, ownership de asset
  y vínculo por variante no existen en runtime.
- Especificaciones funcional y técnica creadas para revisión independiente.
- No se creó código, migración, dependencia ni configuración de proveedor.
- Cuatro rondas Astra Product/UX y Security cerradas en APPROVE, sin P0–P3.
- Plan de 15 tareas aprobado por el owner el 2026-11-16 mediante instrucción de
  continuidad total. La implementación queda habilitada en PR separado.
- Exact-head detectó interlock legacy, keyword de cierre y DAG documental; fueron
  corregidos antes del gate final. Cloudinary live continúa sin GO.
- El DAG final ejecuta E2E/CI antes de tres reviews paralelas sobre SHA congelado;
  merge/post-merge sólo se registran después de las tres aprobaciones.

## 2026-11-18 — corte de dominio y almacenamiento privado

- TASK-001 implementada en Kotlin y Angular: estados cerrados, `Unknown`
  fail-closed, IDs/digest/dimensiones/alt/URL/path tipados y seis contratos de
  pasos independientes.
- TASK-004 implementada sin proveedor live: `MediaObjectStore`, resultados
  cerrados, adapter productivo `Unconfigured` y adapter determinista aislado en
  tests. El adapter copia bytes, impide overwrite, exige digest exacto para
  borrar y sólo entrega bytes mediante un grant emitido, exacto y vigente.
- Corpus común Kotlin/TypeScript cubre forma HTTPS canónica, allowlist exacta,
  userinfo/fragmento, dot-segments, UTF-8 inválido, caracteres de formato,
  UUID canónico y enteros seguros de IDs.
- Evidencia focalizada: Maven media `7/7`; Angular media `3/3`.
- Gate frontend completo: arquitectura y smoke aprobados, lint aprobado,
  `225` archivos / `1613` tests aprobados y build productivo aprobado (warning
  preexistente: bundle inicial 705,48 kB contra budget 700 kB).
- La suite Maven completa compiló y alcanzó ejecución, pero el host local no
  tenía Docker disponible: `215` errores de infraestructura Testcontainers,
  `0` failures. El CI alojado deberá ejecutar la evidencia PostgreSQL completa.
- Las reviews coordinadas funcional/código y seguridad aprobaron el snapshot
  corregido sin P0–P3 abiertos.
- No se agregó migración, endpoint, secreto, dependencia de decoder ni adapter
  Cloudinary. El gate externo continúa cerrado.

## 2026-11-18 — corte de persistencia V27 en validación

- Rama `feat/catalog-media-schema-20261118` basada en el merge de PR #298
  (`b95913ce19e2ebbe344a1012a309284debb02a5c`).
- TASK-002 está `in_progress`: se agregó V27 forward-only sin modificar V1–V26,
  con drafts/assets/comandos, ownership compuesto, identidad inmutable,
  outcome terminal cerrado, leases/fencing, revisión positiva y asociaciones
  producto/variante.
- El upgrade legacy preserva todas las filas legales, normaliza empates por
  `(sort_order,id)`, conserva portada existente o elige la primera, mantiene
  galerías de más de veinte elementos y backfillea alt desde el nombre.
- Portadas de producto y variante se validan al commit y serializan por el padre
  autoritativo para cerrar write-skew; las pruebas incluyen dos conexiones y
  operaciones reales bajo `SET ROLE storecore_runtime`.
- El marcador catálogo avanza de 2 a 3. El gate CI construye el artefacto real
  del SHA base, migra PostgreSQL 16, persiste media `MANAGED`, exige rechazo 78
  antes del JVM y comprueba que la galería no cambió.
- Evidencia local disponible: compilación backend y test-compile aprobados;
  dominio media `3/3`; frontend arquitectura/smoke/lint, `225` archivos y
  `1613` tests, y build productivo aprobados. Docker local continúa ausente, por
  lo que clean/upgrade/concurrencia/interlock real quedan pendientes de CI.
- Reviews preliminares GPT-6.1 Sol detectaron outcome nullable, write-skew,
  ausencia de `SET ROLE` y evidencia sintética; los cuatro puntos fueron
  corregidos. El dictamen final y TASK-002 `done` requieren SHA congelado y CI.

## 2026-11-18 — persistencia integrada y comandos durables en progreso

- PR #299 quedó fusionado en `master` como `37560b8`. El SHA candidato
  `1ffdc0bb189901d1054b125dcdeb5b23c2f0720f` recibió APPROVE funcional y de
  seguridad GPT-6.1 Sol, sin P0–P3; Verify #800 terminó 5/5, incluido backend
  con 527 tests, PostgreSQL 16, interlock real, frontend y ambas matrices E2E.
- TASK-002 pasa a `done`. TASK-003 continúa `in_progress` en
  `feat/catalog-media-commands-20261118`.
- V28 agrega una cola de borrado separada del upload, con propósito/estado/
  outcome cerrados, lease, fence, intentos y tombstone durable. V27 permanece
  inmutable.
- La cola no declara ausencia remota permanente: un `put` viejo puede terminar
  después de perder su fence. Por eso `TOMBSTONED` sigue siendo reclamable y
  reconcilia periódicamente mediante `head` + `deleteIfDigest`.
- El corte actual implementa registro/replay estable, ownership de staging,
  leases/fencing de upload, Tx-B validada, recovery sin inventar bytes y worker
  delete/GC sin I/O externo dentro de transacciones.
- La revisión preliminar Sol detectó y se corrigió: reclaim de leases delete
  vencidos, settlement atómico bajo lock/fence/deadline, rollback obligatorio de
  transiciones dobles, outcomes terminales no nulos y replay independiente del
  `assetId`/key regenerado por el cliente.
- La huella del upload ahora se construye canónicamente en el dominio desde el
  scope y todos los metadatos inmutables. El flujo separa registro humano de
  ejecución post-commit y un guard explícito rechaza I/O remoto con una
  transacción activa.
- La prueba PostgreSQL se ejecuta con `SET ROLE storecore_runtime` y cubre crash
  y reclaim, claimant stale, tombstone reconciliable, checks terminales y el
  guard transaccional. Evidencia local: compile/test-compile verde y 9/9 tests
  focales sin Docker; Testcontainers queda para el CI alojado porque Docker no
  está disponible en este host.
- La tercera ronda coordinada GPT-6.1 Sol (arquitectura/funcional y
  concurrencia/seguridad) aprobó el subcorte sin P0–P3 abiertos. La aprobación
  es estática y deberá repetirse sobre el SHA exacto después del CI.
- El CAS de composición y sus locks attach/delete/GC permanecen pendientes en
  el siguiente subcorte de TASK-003. HTTP, decoder y proveedor live siguen fuera.

## 2026-11-18 — composición CAS y protocolo de locks en validación

- PR #300 quedó fusionado en `master` como `07a0717`. Su candidato exacto
  `a6d39499a18c2432fb0956db0a0da6d9432814a8` recibió dos APPROVE GPT-6.1 Sol
  sin P0–P3 y Verify #802 terminó 5/5: higiene, backend PostgreSQL/interlock,
  frontend y ambas matrices E2E reales.
- El nuevo subcorte de TASK-003 agrega un puerto separado de composición para
  productos existentes, revisión positiva segura, referencias selladas a
  imágenes publicadas o assets de staging, validación 20/12, orden contiguo y
  una portada exacta por galería no vacía.
- El CAS conserva `productImageId`, reemplaza asociaciones y auditoría en una
  transacción, permite a otro ADMIN mantener una asociación publicada sin leer
  staging ajeno y exige ownership exacto para adjuntar staging nuevo.
- Se normalizó el orden global de locks a producto → draft → variantes → assets
  UUID → upload commands → delete commands. Los joins `FOR UPDATE OF` dejaron
  de usarse como supuesto de orden; claim delete conserva su transacción corta
  command-only antes de I/O.
- Las revisiones preliminares detectaron y se corrigió: detach no re-adjuntable,
  traducción duplicada de source, `SET CONSTRAINTS ALL` filtrado a la transacción
  caller y alt legacy legal en DB pero inválido para el dominio estricto.
- La evidencia agregada cubre dos CAS con igual revisión, dos CAS en una
  transacción externa, rollback por fallo de auditoría, detach/reattach,
  attach frente a delete/GC, rol runtime y fallback legacy fail-closed.
- Evidencia local disponible: compilación completa verde y 10/10 tests de
  dominio. PostgreSQL/Testcontainers queda para CI alojado porque Docker no está
  disponible en este host. El subcorte todavía no es cierre de TASK-003 ni
  autoriza HTTP, decoder, proveedor live, deploy u homologación.

## 2026-11-20 — 003B-4 corregido tras reviews preliminares

- PR #313 permanece abierto y sin autorización de merge. Las dos reviews
  GPT-6.1 Sol del head `9c996d259859e4931ce13738c3624e4e592820cf`
  detectaron cuatro bloqueos: unidad systemd huérfana, workspace 0700
  incompatible con el UID dedicado, expectativa runtime auto-derivada del
  reporte y metadata Kotlin ficticia.
- La corrección local asigna unidad systemd propia, deadlines administrados,
  kill/stop y verificación terminal con `systemctl` atestado. Si la terminación
  no se prueba, el launcher queda cerrado, el workspace se retiene y no se
  libera admisión.
- `PrivateMediaWorkerWorkspace` conserva 0700/0600 y declara `Unavailable` para
  el principal dedicado. Por lo tanto este adapter no finge `Ready`; el handoff
  cross-UID real sigue siendo un corte posterior explícito.
- La expectativa Java es un `ApprovedMediaWorkerRuntime` independiente del
  SELF_TEST. Las pruebas negativas cubren drift de vendor, versión, OS y
  arquitectura.
- El worker empaqueta `META-INF/storecore/media-worker-runtime.properties` con
  nueve dependencias cerradas. La factory lo lee del JAR real; Kotlin ya no
  depende de un `pom.properties` inexistente.
- Evidencia local previa al SHA candidato: backend focal `30/30`; worker `36`
  ejecutados, `0` fallos y `2` skips de plataforma + IT del JAR `1/1`; factory
  contra el JAR sombreado real `1/1`. La suite backend completa alcanzó `547`
  tests con `0` failures y `218` errores de infraestructura por Docker local
  ausente (`20` skips), por lo que la evidencia PostgreSQL queda para CI.
  Falta congelar SHA, CI alojado y repetir ambas reviews exact-head antes de
  marcar `MEDIA-NORMALIZE-003B-4` como completado.

- La revisión del candidato `767d4c19fed759930bf8e47611d60efa3f0d8ee7`
  detectó un P2 adicional: si la retención insegura fallaba o lanzaba una
  excepción, `use` todavía podía cerrar y borrar un workspace cuyo proceso no
  tenía terminación confirmada. El flujo ya inhibe `close` antes de intentar
  la retención, bloquea permanentemente nuevas admisiones en normalización y
  mantiene la entrada activa si el movimiento a cuarentena no puede probarse.
- Evidencia focal posterior: `23/23` pruebas verdes para normalizador,
  capability factory y workspace privado, incluyendo retención
  `Unavailable`, `Unknown` y excepción. Esta evidencia tampoco autoriza el
  merge: el próximo commit vuelve a requerir CI y dos reviews independientes
  sobre su SHA exacto.

## 2026-11-20 — 003B-4B-1 en implementación

- El post-merge de PR #315 quedó confirmado en el SHA
  `e0fef1054f8629b8b51a6fd03e5a47b6726d36ab`: Verify `44821934780`
  terminó 5/5. Ese PR sólo documentó y aprobó el corte implementable; no cerró
  4B ni 4C.
- El primer corte sin privilegios vive en
  `feat/media-isolation-broker-contract-20261120`. Agrega un crate Rust
  separado con toolchain 1.100.0, lockfile real, dependencias/features exactas,
  formato/lints/tests Linux, revisión de licencias, SBOM CycloneDX y gate CVE.
- El wire v1 es binario y de longitud fija, con tipos cerrados Kotlin/Rust,
  `Unknown` sólo en el traductor y rechazo fail-closed en el borde. Ambas
  implementaciones consumen los mismos golden vectors.
- El transporte valida `SO_PEERCRED`, acepta exactamente un `SCM_RIGHTS`,
  rechaza truncamiento/ancillary inesperado y conserva la propiedad del FD en
  un objeto dedicado. El snapshot duplica el FD recibido, exige archivo
  regular, crea destino 0400 con `create_new`, limita bytes, verifica SHA-256 y
  tamaño, sincroniza y borra parciales ante fallo.
- Evidencia local hasta ahora: test Kotlin focal verde; `Cargo.lock` generado
  por Cargo 1.100; metadata y 16 licencias revisadas; `cargo fmt` verde;
  `cargo check --all-targets` y `cargo clippy -D warnings` verdes contra
  `x86_64-unknown-linux-gnu`. Los tests Linux ejecutables, SBOM/CVE y reviews
  exact-head quedan pendientes de CI alojado; por eso `003B-4B-1` sigue
  abierto y no habilita root, mount, D-Bus, wiring Spring ni `Ready`.
- Las tres reviews independientes del primer candidato
  `f3dba8f083b316ec10b241eeb48fbdb5918f1322` devolvieron REQUEST_CHANGES con
  tres P2 coincidentes: descriptores sin `CLOEXEC`, rango wire `u64` no
  representable por Kotlin y ausencia de fingerprint de metadata fuente
  antes/después del snapshot. El CI general de ese SHA se canceló para no
  consumir recursos; sólo el job `media-broker` había terminado verde.
- La corrección usa `CMSG_CLOEXEC` y `F_DUPFD_CLOEXEC`, prueba flag y no
  herencia tras `exec`, limita revisión a `1..Long.MAX_VALUE` con vectores
  compartidos de frontera, usa `pread` para no compartir offset y compara
  identidad, owner, modo, links, tamaño, mtime y ctime del FD antes/después.
  Una mutación determinista durante copia devuelve `SourceChanged` y elimina
  el parcial. El próximo SHA requiere nuevamente CI completo y reviews
  exact-head; los dictámenes del candidato anterior no lo aprueban.

## 2026-11-20 — 003B-4B-1 integrado con evidencia exacta

- El candidato corregido `be7b822581aff1f7c26463c938e6eef35fe81c02`
  pasó Verify `44826977557` 6/6. El job `media-broker` ejecutó 14 pruebas
  Rust en Linux, revisó 16 licencias, generó el SBOM CycloneDX y no detectó
  vulnerabilidades HIGH/CRITICAL. Backend, frontend, higiene y ambas matrices
  reales también quedaron verdes.
- Tres reviews exact-head independientes (bug/arquitectura, arquitectura y
  seguridad) aprobaron sin P0–P3. Revalidaron `CMSG_CLOEXEC`/
  `F_DUPFD_CLOEXEC`, el rango wire común `1..Long.MAX_VALUE` y el snapshot con
  `pread`, fingerprint antes/después y limpieza del parcial ante mutación.
- PR #316 fue fusionado en `master` mediante
  `df13f2dda89440a77bd7bcec7b48f1b1c139fe25`. El Verify post-merge
  `44828593553` terminó 6/6 sobre ese SHA.
- Se cierra exclusivamente `003B-4B-1`. Permanecen abiertos `003B-4B-2..4`,
  el agregado `003B-4B`, `003B-4C`, `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue
  #7. Este corte no autoriza daemon root, mounts, D-Bus, wiring Spring ni
  capability `Ready`.

## 2026-11-20 — 003B-4B-1 documentado; 003B-4B-2 en implementación

- PR documental #317 head `ebee63611c26238c945ce1e75a977c090a635372`
  registró exclusivamente el cierre de 4B-1. Pasó Verify `44830331207` 6/6,
  fue fusionado mediante `444afd374e00c1416eeb72bbf412e184cfdfec0b` y
  su post-merge `44831963810` terminó 6/6.
- La rama `feat/media-broker-durable-state-20261120` implementa el alcance
  puro de 4B-2: estados cerrados y transiciones monotónicas, binding durable
  de job/principal/boot-id, CAS por revisión y presupuestos agregados de jobs,
  mounts, bytes, inodos y cuarentena. Trabajo terminal sin ACK conserva su
  reserva.
- El journal v1 es binario, de longitud fija y checksum SHA-256. Abre un
  directorio privado con `NOFOLLOW`, deriva nombres desde `JobId`, exige owner,
  modo, archivo regular y un solo hardlink, y persiste mediante
  `create_new`/file-fsync/rename/dir-fsync. Entrada desconocida, temporal de
  crash, checksum, versión, estado o metadata inválidos fallan cerrados.
- La reconciliación recibe un inventario exacto mediante un adapter testeable.
  Termina runtimes esperados tras reinicio; huérfanos, duplicados, estados
  desconocidos, ausencia inesperada o terminación no verificable bloquean
  admisión y retienen/cuarentenan evidencia cuando corresponde.
- Evidencia local previa al SHA candidato: `cargo fmt` verde y
  `cargo check --all-targets`/`cargo clippy -D warnings` verdes contra
  `x86_64-unknown-linux-gnu` con Rust 1.100 GNU. Los tests ejecutables Linux,
  CI completo y reviews exact-head siguen pendientes; por eso 4B-2, 4B, 4C,
  TASK-005 e issue #7 continúan abiertos. No existe daemon, mount, D-Bus,
  wiring Spring ni capability `Ready` en este corte.
- Las tres reviews exact-head del primer candidato
  `6dca213d9f3307920154fa47ef63b87137e76413` devolvieron REQUEST_CHANGES con
  cuatro P2 convergentes: journal sin escritor exclusivo, admisión abierta
  antes de reconciliar y tras cuarentena durable, transiciones públicas
  permitidas con el gate bloqueado, y apertura bloqueante de un FIFO con nombre
  `.job` válido. El job Linux de ese SHA ejecutó 32 tests y quedó verde, pero
  no cubría esos escenarios y por ello no autoriza merge.
- La corrección mantiene un `flock` exclusivo durante toda la vida del journal,
  abre entradas con `NONBLOCK`, introduce `RecoveryPending` y sólo habilita
  admisión al terminar una reconciliación limpia. Cuarentena durable,
  transición inválida/`Unknown` y commit incierto conservan el gate cerrado.
  Las pruebas nuevas cubren doble store, FIFO, restart pendiente, cuarentena
  tras restart y fallo inyectado después de `rename` antes de dir-fsync. El
  siguiente SHA vuelve a requerir CI completo y las tres reviews exact-head.
- El segundo candidato exact-head
  `4a10f15b8164d978f5f74e18a7c374e1f2cab1fa` ejecutó 40 tests Linux verdes
  en el job broker de Verify `44835298978`, pero las tres reviews independientes
  volvieron a rechazarlo con dos P2 convergentes: la precondición
  `RecoveryPending` se comprobaba después de efectos del adapter y un huérfano
  sin `JobRecord` sólo bloqueaba RAM, por lo que un reinicio con inventario vacío
  podía reabrir admisión. Ese SHA tampoco autoriza merge.
- La corrección en curso mueve la precondición antes de enumerar el runtime y
  agrega un latch global `admission.blocked`, binario, checksummed, persistido
  con file-fsync/rename/dir-fsync y una razón cerrada traducida una sola vez en
  el borde. Discrepancias, inventario no verificable y transición pública
  inválida requieren intervención aun después de reiniciar; no existe operación
  normal que elimine el latch. Las pruebas agregadas cubren rechazo antes de
  cualquier efecto del adapter, huérfano activo que sigue bloqueado tras un
  reinicio con inventario limpio y rechazo de una razón wire desconocida.
  `cargo fmt`, `cargo check --all-targets` y `cargo clippy -D warnings` están
  verdes localmente para `x86_64-unknown-linux-gnu`; CI exact-head y tres nuevas
  aprobaciones siguen pendientes, por lo que `003B-4B-2` permanece abierto.
- Las tres reviews exact-head del tercer candidato
  `d3fa5f8c41b7cbb67db4c97856c8ef5985694ff8` convergieron en otro P2 de
  ordering: el latch se escribía en `finish_reconciliation`, después de poder
  terminar un huérfano o runtime inesperado. Un crash entre el efecto externo
  y el latch podía consumir la evidencia. El job broker de Verify
  `44836626734` pasó 44 tests, licencias y CVEs, pero el workflow se canceló
  tras el rechazo para ahorrar recursos; ese SHA no autoriza merge.
- La corrección en curso separa persistir la intención de bloquear de cerrar la
  admisión: ante cada mismatch, acredita primero el latch durable mientras el
  store sigue en `RecoveryPending`, y sólo después permite terminación o
  cuarentena. Si crear el latch falla, no se invoca el adapter. Las regresiones
  simulan un crash en la frontera de terminación y un fallo anterior a crear el
  marker; el reinicio permanece bloqueado en el primer caso y no ocurre el
  efecto externo en el segundo. Este nuevo candidato vuelve a requerir CI 6/6
  y tres aprobaciones exact-head; 4B-2 continúa abierto hasta entonces.

## 2026-11-20 — 003B-4B-2 cerrado: Grok 4.7 APPROVED y post-merge 6/6

- El candidato final `9e77bcf8de7b2a874d0998cd43435f999050f85b`
  persiste la intención durable antes de cualquier terminación o cuarentena que
  pueda consumir evidencia. `RecoveryPending` permite completar sólo la
  remediación interna; allocation y transición pública permanecen cerradas. Si
  el latch no puede acreditarse, el adapter no recibe el efecto.
- PR #319 pasó Verify `44837144576` 6/6. El job `media-broker`
  `136636396565` pasó 46 tests Linux, fmt/clippy, 16 licencias y el gate sin
  HIGH/CRITICAL. Se fusionó como
  `381296d6e267d4c2813345f3bb635ad927a1aff5` sin archivos Sol persistidos
  (cupo de gpt-5.6-sol-medium agotado).
- Dos reviews independientes Grok 4.7 (autorizadas explícitamente como
  sustituto de Sol) devolvieron APPROVED sin P0–P3 sobre el SHA exacto:
  arquitectura y seguridad. El modelo, el cupo de Sol y la autorización
  quedan en los archivos de evidencia. No hubo tres reviews GPT-6.1 Sol
  de este SHA.
- El Verify post-merge `44838436904` sobre `381296d` terminó 6/6. Con esas
  dos APPROVED exact-head se marca `003B-4B-2` en `plan.md`. Permanecen
  abiertos `003B-4B-3..4`, el agregado `003B-4B`, `003B-4C`,
  `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue #7. No hay `Ready`. Este corte
  no acredita daemon privilegiado, mounts, D-Bus, wiring Spring ni capability
  `Ready`.

## 2026-11-20 — 003B-4B-3 en implementación

- `003B-4B-3` arranca en `feat/media-broker-daemon-4b3-20261120`: tipos cerrados
  de unidad/D-Bus/runtime, nombres `.mount`/`.scope` derivados sólo del JobId,
  runtime Java/jar `NOFOLLOW` 0555/0444 con digest, y daemon que arranca unidades
  transitorias vía un controlador PID 1 testeable. El cliente no puede pasar
  path, unit name ni ExecStart. No hay zbus todavía (lockfile); el adapter real
  D-Bus queda para el mismo corte cuando Cargo Linux pueda resolverlo. No hay
  `Ready`, wiring Spring ni helper privilegiado.

## 2026-11-21 — PR #320 fusionado, 003B-4B-3 sigue abierto

- PR #320 merge `1526201285bebfd5c8c4b5ee44a5bf0f05a38aba` sobre candidato
  `35b8ce711a6c07e7a1aa5e4b418c9031f9024070`. Verify exact-head `44856904469`
  terminó 6/6. Dos reviews Grok 4.7 (sustituto autorizado de Sol) aprobaron
  sin P0–P3: `sdd/reviews/20261120-sol-pr320-architecture.md` y
  `sdd/reviews/20261120-sol-pr320-security.md`.
- El corte entrega el arranque del daemon, runtime aprobado y unidades
  derivadas. `FakeSystemd` no es PID 1. No se marca `003B-4B-3` en `plan.md`.
  Permanecen abiertos `003B-4B-3..4`, el agregado `003B-4B`, `003B-4C`,
  `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue #7. No hay `Ready`.

## 2026-11-21 — PR #326 fusionado, 003B-4B-4 sigue abierto

- PR #326 merge `29940436175451e7db40e79210613970ff82b056` sobre candidato
  `7afcbfa0cc1b9bf7b9a5efc25d7a3af319d18fd5`. Verify exact-head `44940481556`
  terminó 6/6. Dos reviews Grok 4.7 (sustituto autorizado de Sol) aprobaron
  sin P0–P3 tras el P2 de `67551c9`: `sdd/reviews/20261121-sol-pr326-architecture.md`
  y `sdd/reviews/20261121-sol-pr326-security.md`.
- El corte entrega el adapter Kotlin, vectores CLAIM/ACK y ACK sólo tras
  `Accepted`. `BrokeredMediaCapabilityFactory` no devuelve `Ready`. No se
  marca `003B-4B-4` en `plan.md`. Permanecen abiertos `003B-4B-3..4`, el
  agregado `003B-4B`, `003B-4C`, `MEDIA-NORMALIZE-003B-4`, TASK-005 e issue
  #7. No hay `Ready`.
