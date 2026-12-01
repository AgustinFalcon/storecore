# PR #533 — Released con runtime Unknown

- Head con el hallazgo: `82b405706b8f8142bd64655cf64716f238b21e35`.
- Hallazgo comunicado por el coordinador desde la segunda revisión del PR
  completo. No se atribuyen aquí modelo, esfuerzo o identidad verificable del
  reviewer que este subagente no recibió.
- Veredicto sobre ese head: **CHANGES_REQUIRED**, P2.
- Implementador del candidato posterior: subagente Codex
  `/root/pr533_fix_review_b`. Este recibo no constituye aprobación de su fix.

## P2 — Unknown evita recuperar el presupuesto del Released

El filtro global de `backend/media-broker/src/reconcile.rs:153-159` del head
revisado retornaba `UnknownObservation` antes de alcanzar la rama `Released`
de `reconcile_non_running`. Aunque persistía el cierre de admisión, conservaba
el registro `Released` y presupuesto cero. El plan
`task-005-4b3-daemon-runtime-slices.md:378-385` exige pasar a `Quarantined` si el
runtime de un `Released` reaparece como `Active`, `Retained`, `Terminal` o
`Unknown`, recuperar su reserva y conservar el latch durable al reiniciar.

RED ejecutado antes de cambiar producción, como uid/gid 1000 en un contenedor
descartable `rust:1.100.0`:

```text
cargo +1.100.0 test --locked --all-targets released_with_unknown_runtime
FAILED: left Released, right Quarantined
```

## Candidato de corrección — pendiente de dos revisiones independientes

El filtro de `Unknown` hace una excepción únicamente para una identidad con
registro durable `Released`. La rama existente de runtime no ausente persiste
intervención y cuarentena y recupera jobs/mounts y bytes/inodes de cuarentena.
Los orphans y estados distintos de `Released` conservan el error anterior;
no se solicita terminate ni cleanup sobre evidencia desconocida.

La regresión nueva verifica los contadores activos y de cuarentena, el
registro y latch persistidos, una segunda reapertura con inventario ausente y
el rechazo de otra asignación. Otro test verifica que `Allocated`,
`InputSealed`, `Starting`, `Running`, `Terminating` y `Terminal` con `Unknown`
mantienen `UnknownObservation`, estado y presupuesto, sin efectos de runtime.
La prueba existente de orphan desconocido sigue cubierta por la suite.

Validación local ejecutada:

- `cargo +1.100.0 test --locked --all-targets unknown_runtime`: 2/2 PASS.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets --quiet`: 296 PASS, 52 ignored,
  0 FAIL, ejecutado como uid/gid 1000 en Docker `rust:1.100.0` con `--rm`.

No se ejecutaron aquí Verify hosted ni el gate privilegiado PID 1. No se hizo
push ni se actualizó el PR. La corrección permanece pendiente de dos reviews
independientes del head final.
